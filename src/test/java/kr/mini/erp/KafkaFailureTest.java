package kr.mini.erp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import kr.mini.erp.event.ItemMovementSummary;
import kr.mini.erp.event.ProjectionService;
import kr.mini.erp.event.SummaryRepository;
import kr.mini.erp.master.Item;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/** 소비 실패: 일시 오류는 재시도로 살아나고, 계속 실패하거나 재시도해도 소용없는 메시지는 DLT로 빠지고 소비가 막히지 않는다. */
@SpringBootTest(properties = {"erp.kafka.enabled=true", "erp.kafka.retry-interval-ms=100"})
@org.springframework.test.annotation.DirtiesContext(classMode = org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
@EmbeddedKafka(partitions = 3, bootstrapServersProperty = "spring.kafka.bootstrap-servers")
class KafkaFailureTest extends ErpTestBase {
    static final String DLT = "erp.stock.events.DLT";

    @Autowired KafkaTemplate<String, String> kafka;
    @Autowired SummaryRepository summaries;
    @MockitoSpyBean ProjectionService projection;
    @Value("${spring.kafka.bootstrap-servers}") String bootstrap;

    List<ConsumerRecord<String, String>> readDlt(java.util.function.Predicate<String> match, int expected) {
        Map<String, Object> props = Map.of("bootstrap.servers", bootstrap, "group.id", "dlt-" + UUID.randomUUID(),
                "auto.offset.reset", "earliest", "key.deserializer", StringDeserializer.class,
                "value.deserializer", StringDeserializer.class);
        List<ConsumerRecord<String, String>> out = new ArrayList<>();
        try (KafkaConsumer<String, String> c = new KafkaConsumer<>(props)) {
            c.subscribe(List.of(DLT));
            long end = System.currentTimeMillis() + 15_000;
            while (out.size() < expected && System.currentTimeMillis() < end) c.poll(Duration.ofMillis(300)).forEach(r -> { if (match.test(r.value())) out.add(r); });
        }
        return out;
    }

    @Test
    void 일시_오류는_재시도로_복구되고_DLT로_가지_않는다() {
        doThrow(new TransientDataAccessResourceException("일시 장애 1"))
                .doThrow(new TransientDataAccessResourceException("일시 장애 2"))
                .doCallRealMethod().when(projection).apply(any());
        Item item = itemWithStock("FL-1", 100, 10);

        await().atMost(20, TimeUnit.SECONDS).untilAsserted(() ->
                assertThat(summaries.findById(item.getId())).isPresent());
        verify(projection, times(3)).apply(any()); // 실패 2번 + 성공 1번
        assertThat(readDlt(v -> v.contains("\"itemId\":" + item.getId()), 1)).as("복구됐으니 이 품목의 DLT 기록은 없어야 한다").isEmpty();
    }

    @Test
    void 계속_실패하는_메시지는_재시도_뒤_DLT로_가고_뒤따르는_이벤트는_막히지_않는다() {
        doThrow(new TransientDataAccessResourceException("계속 실패")).when(projection).apply(any());
        Item item = itemWithStock("FL-2", 100, 10);
        List<ConsumerRecord<String, String>> dlt = readDlt(v -> v.contains("\"itemId\":" + item.getId()), 1);
        assertThat(dlt).hasSize(1);
        assertThat(dlt.get(0).value()).contains("\"itemId\":" + item.getId());
        verify(projection, times(4)).apply(any()); // 최초 1 + 재시도 3

        // 장애가 풀리면 같은 키의 다음 이벤트는 정상 소비
        doCallRealMethod().when(projection).apply(any());
        inventory.receive(item.getId(), 5, 100, NOV);
        await().atMost(20, TimeUnit.SECONDS).untilAsserted(() ->
                assertThat(summaries.findById(item.getId()).map(ItemMovementSummary::getReceivedQty)).contains(5L));
    }

    @Test
    void 파싱이_안_되는_메시지는_재시도_없이_바로_DLT로_간다() {
        doCallRealMethod().when(projection).apply(any());
        kafka.send("erp.stock.events", "bad", "not-json{");
        List<ConsumerRecord<String, String>> dlt = readDlt(v -> v.equals("not-json{"), 1);
        assertThat(dlt).hasSize(1);
        assertThat(dlt.get(0).value()).isEqualTo("not-json{");
        verify(projection, times(0)).apply(any());
    }
}
