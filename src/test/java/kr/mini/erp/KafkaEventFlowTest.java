package kr.mini.erp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import java.util.concurrent.TimeUnit;
import kr.mini.erp.common.ErpExceptions.InsufficientStockException;
import kr.mini.erp.common.ErpExceptions.NotFoundException;
import kr.mini.erp.event.ItemMovementSummary;
import kr.mini.erp.event.ProjectionService;
import kr.mini.erp.event.SummaryRepository;
import kr.mini.erp.master.Item;
import kr.mini.erp.stock.StockStrategy;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.test.context.EmbeddedKafka;

/** 인메모리 Kafka(KRaft)로 입출고 → outbox → 토픽 → 읽기 모델까지 한 줄로 확인한다. */
@SpringBootTest(properties = {"erp.kafka.enabled=true"})
@org.springframework.test.annotation.DirtiesContext(classMode = org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
@EmbeddedKafka(partitions = 3, bootstrapServersProperty = "spring.kafka.bootstrap-servers")
class KafkaEventFlowTest extends ErpTestBase {
    @Autowired SummaryRepository summaries;

    @Test
    void 입출고는_이벤트로_나가고_읽기모델이_원장과_같은_숫자를_만든다() {
        Item item = itemWithStock("EV-1", 100, 100);       // 입고 100
        inventory.ship(item.getId(), 30, 150, NOV, StockStrategy.CONDITIONAL);
        inventory.ship(item.getId(), 20, 150, NOV, StockStrategy.PESSIMISTIC);
        inventory.receive(item.getId(), 5, 100, NOV);

        await().atMost(20, TimeUnit.SECONDS).untilAsserted(() ->
                assertThat(summaries.findById(item.getId())).isPresent()
                        .get().extracting(ItemMovementSummary::getEventCount).isEqualTo(4L));
        ItemMovementSummary s = summaries.findById(item.getId()).orElseThrow();
        assertThat(s.getReceivedQty()).isEqualTo(105);
        assertThat(s.getShippedQty()).isEqualTo(50);
        assertThat(s.getLastBalance()).as("이벤트를 순서대로 받았다면 마지막 잔량이 현재고와 같다").isEqualTo(qty(item.getId())).isEqualTo(55);
        await().atMost(10, TimeUnit.SECONDS).untilAsserted(() ->
                assertThat(jdbc.queryForObject("select count(*) from outbox_event where published_at is null", Long.class)).isZero());
    }

    @Test
    void 업무가_롤백되면_이벤트도_만들어지지_않는다() throws Exception {
        Item item = itemWithStock("EV-2", 100, 10);
        await().atMost(20, TimeUnit.SECONDS).until(() -> count("processed_event") == 1);
        long outboxBefore = count("outbox_event");

        // 전표 단계에서 실패 → 재고·수불·감사·outbox가 같이 롤백
        jdbc.update("update account set code = '5100X' where code = '5100'");
        try {
            assertThatThrownBy(() -> inventory.ship(item.getId(), 3, 150, NOV, StockStrategy.CONDITIONAL))
                    .isInstanceOf(NotFoundException.class);
        } finally {
            jdbc.update("update account set code = '5100' where code = '5100X'");
        }
        // 재고 부족도 마찬가지
        assertThatThrownBy(() -> inventory.ship(item.getId(), 99, 150, NOV, StockStrategy.CONDITIONAL))
                .isInstanceOf(InsufficientStockException.class);

        Thread.sleep(1500); // 릴레이가 몇 번 돌 시간
        assertThat(count("outbox_event")).isEqualTo(outboxBefore);
        assertThat(count("processed_event")).isEqualTo(1);
        assertThat(summaries.findById(item.getId()).orElseThrow().getShippedQty()).isZero();
    }

    @Test
    void 같은_이벤트가_두_번_와도_읽기모델은_한_번만_반영된다() {
        Item item = itemWithStock("EV-3", 100, 10);
        await().atMost(20, TimeUnit.SECONDS).until(() -> count("processed_event") == 1);
        String payload = jdbc.queryForObject("select payload from outbox_event order by id desc limit 1", String.class);

        for (int i = 0; i < 3; i++) kafkaTemplate.send("erp.stock.events", String.valueOf(item.getId()), payload); // 같은 메시지 3번 더
        // 같은 키라 같은 파티션에서 순서대로 처리된다. 뒤따르는 진짜 이벤트가 반영되면 앞의 중복도 다 처리된 것이다.
        inventory.receive(item.getId(), 1, 100, NOV);
        await().atMost(20, TimeUnit.SECONDS).until(() -> count("processed_event") == 2);

        ItemMovementSummary s = summaries.findById(item.getId()).orElseThrow();
        assertThat(s.getEventCount()).isEqualTo(2);
        assertThat(s.getReceivedQty()).isEqualTo(11);
    }

    @Autowired org.springframework.kafka.core.KafkaTemplate<String, String> kafkaTemplate;
}
