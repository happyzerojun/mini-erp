package kr.mini.msa.accounting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import kr.mini.msa.common.Events;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.test.annotation.DirtiesContext;

@SpringBootTest(properties = "msa.kafka.retry-interval-ms=100")
@EmbeddedKafka(partitions = 3, bootstrapServersProperty = "spring.kafka.bootstrap-servers")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AccountingServiceTest {
    @Autowired KafkaTemplate<String, String> kafka;
    @Autowired JdbcTemplate jdbc;
    @Autowired AccountingService service;
    @Value("${spring.kafka.bootstrap-servers}") String bootstrap;

    String shipment(String eventId, String docNo, String date, long amount, long cost) {
        return "{\"eventId\":\"" + eventId + "\",\"docNo\":\"" + docNo + "\",\"itemId\":7,\"type\":\"SHIPMENT\",\"qty\":2,\"amount\":" + amount
                + ",\"cost\":" + cost + ",\"date\":\"" + date + "\",\"occurredAt\":\"2026-11-27T00:00:00Z\"}";
    }

    long count(String sql, Object... a) { return jdbc.queryForObject(sql, Long.class, a); }

    List<ConsumerRecord<String, String>> read(String topic, Predicate<String> match) {
        Map<String, Object> props = Map.of("bootstrap.servers", bootstrap, "group.id", "t-" + UUID.randomUUID(), "auto.offset.reset", "earliest",
                "key.deserializer", StringDeserializer.class, "value.deserializer", StringDeserializer.class);
        List<ConsumerRecord<String, String>> out = new ArrayList<>();
        try (KafkaConsumer<String, String> c = new KafkaConsumer<>(props)) {
            c.subscribe(List.of(topic));
            long end = System.currentTimeMillis() + 15_000;
            while (out.isEmpty() && System.currentTimeMillis() < end)
                c.poll(Duration.ofMillis(300)).forEach(r -> { if (match.test(r.value())) out.add(r); });
        }
        return out;
    }

    @Test
    void 출고_이벤트로_차대가_맞는_전표가_생기고_중복_이벤트는_무시한다() throws Exception {
        String doc = "SHP-" + UUID.randomUUID(), ev = UUID.randomUUID().toString();
        for (int i = 0; i < 3; i++) kafka.send(Events.STOCK_TOPIC, "7", shipment(ev, doc, "2026-11-10", 300, 200));
        await().atMost(20, TimeUnit.SECONDS).until(() -> count("select count(*) from journal_entry where doc_no = ?", doc) == 1);
        Thread.sleep(800);
        assertThat(count("select count(*) from journal_entry where doc_no = ?", doc)).isEqualTo(1);
        assertThat(count("select count(*) from journal_line l join journal_entry e on e.id = l.entry_id where e.doc_no = ?", doc)).isEqualTo(4);
        assertThat(count("select sum(debit) from journal_line l join journal_entry e on e.id = l.entry_id where e.doc_no = ?", doc))
                .isEqualTo(count("select sum(credit) from journal_line l join journal_entry e on e.id = l.entry_id where e.doc_no = ?", doc)).isEqualTo(500);
    }

    @Test
    void 마감된_달의_출고는_전표를_만들지_않고_거절_알림을_보낸다() {
        service.close("2026-10");
        String doc = "SHP-" + UUID.randomUUID();
        kafka.send(Events.STOCK_TOPIC, "7", shipment(UUID.randomUUID().toString(), doc, "2026-10-15", 300, 200));
        var rejected = read(Events.JOURNAL_TOPIC, v -> v.contains(doc));
        assertThat(rejected).hasSize(1);
        assertThat(rejected.get(0).value()).contains("\"type\":\"SHIPMENT\"").contains("마감된 기간 2026-10");
        assertThat(count("select count(*) from journal_entry where doc_no = ?", doc)).isZero();
    }

    @Test
    void 파싱이_안_되는_메시지는_재시도_없이_DLT로_간다() {
        kafka.send(Events.STOCK_TOPIC, "bad", "not-json{");
        assertThat(read(Events.STOCK_TOPIC + ".DLT", v -> v.equals("not-json{"))).hasSize(1);
    }
}
