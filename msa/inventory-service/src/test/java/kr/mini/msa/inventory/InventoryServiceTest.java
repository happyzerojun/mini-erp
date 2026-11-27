package kr.mini.msa.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import kr.mini.msa.common.Events;
import kr.mini.msa.common.Events.JournalRejected;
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

@SpringBootTest
@EmbeddedKafka(partitions = 3, bootstrapServersProperty = "spring.kafka.bootstrap-servers")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class InventoryServiceTest {
    static final LocalDate D = LocalDate.of(2026, 11, 10);
    @Autowired InventoryService service;
    @Autowired StockRepository stocks;
    @Autowired StockLedgerRepository ledger;
    @Autowired JdbcTemplate jdbc;
    @Autowired KafkaTemplate<String, String> kafka;
    @Value("${spring.kafka.bootstrap-servers}") String bootstrap;

    Item item(long stock) {
        Item i = service.createItem("T-" + UUID.randomUUID(), 100);
        if (stock > 0) service.receive(i.getId(), stock, 100, D);
        return i;
    }

    @Test
    void 출고는_재고와_수불과_이벤트를_한_트랜잭션으로_남긴다() {
        Item i = item(10);
        var r = service.ship(i.getId(), 3, 150, D);
        assertThat(r.balanceAfter()).isEqualTo(7);
        assertThat(stocks.findQty(i.getId())).contains(7L);
        assertThat(ledger.sumChange(i.getId())).isEqualTo(7);
        assertThat(jdbc.queryForObject("select count(*) from outbox_event where payload like ?", Long.class, "%" + r.docNo() + "%")).isEqualTo(1);
    }

    @Test
    void 재고가_부족하면_아무것도_남지_않는다() {
        Item i = item(2);
        long outbox = jdbc.queryForObject("select count(*) from outbox_event", Long.class);
        long rows = jdbc.queryForObject("select count(*) from stock_ledger", Long.class);
        assertThatThrownBy(() -> service.ship(i.getId(), 5, 150, D)).isInstanceOf(Errors.Insufficient.class);
        assertThat(stocks.findQty(i.getId())).contains(2L);
        assertThat(jdbc.queryForObject("select count(*) from outbox_event", Long.class)).isEqualTo(outbox);
        assertThat(jdbc.queryForObject("select count(*) from stock_ledger", Long.class)).isEqualTo(rows);
    }

    @Test
    void 출고_이벤트가_재고_토픽으로_나간다() {
        Item i = item(10);
        String docNo = service.ship(i.getId(), 1, 150, D).docNo();
        Map<String, Object> props = Map.of("bootstrap.servers", bootstrap, "group.id", "t-" + UUID.randomUUID(), "auto.offset.reset", "earliest",
                "key.deserializer", StringDeserializer.class, "value.deserializer", StringDeserializer.class);
        List<ConsumerRecord<String, String>> got = new ArrayList<>();
        try (KafkaConsumer<String, String> c = new KafkaConsumer<>(props)) {
            c.subscribe(List.of(Events.STOCK_TOPIC));
            long end = System.currentTimeMillis() + 15_000;
            while (got.isEmpty() && System.currentTimeMillis() < end)
                c.poll(Duration.ofMillis(300)).forEach(r -> { if (r.value().contains(docNo)) got.add(r); });
        }
        assertThat(got).hasSize(1);
        assertThat(got.get(0).key()).isEqualTo(String.valueOf(i.getId()));
    }

    @Test
    void 회계가_거절하면_재고를_되돌리고_같은_알림이_또_와도_한_번만_되돌린다() throws Exception {
        Item i = item(10);
        var r = service.ship(i.getId(), 4, 150, D);
        assertThat(stocks.findQty(i.getId())).contains(6L);
        String id = UUID.randomUUID().toString();
        String json = "{\"eventId\":\"" + id + "\",\"docNo\":\"" + r.docNo() + "\",\"itemId\":" + i.getId() + ",\"type\":\"SHIPMENT\",\"qty\":4,\"reason\":\"마감\"}";
        for (int n = 0; n < 3; n++) kafka.send(Events.JOURNAL_TOPIC, String.valueOf(i.getId()), json);
        await().atMost(20, TimeUnit.SECONDS).untilAsserted(() -> assertThat(stocks.findQty(i.getId())).contains(10L));
        Thread.sleep(1000);
        assertThat(stocks.findQty(i.getId())).as("중복 알림이어도 한 번만 보상").contains(10L);
        assertThat(ledger.findByItemIdOrderByIdAsc(i.getId())).extracting(StockLedger::getReason)
                .containsExactly("RECEIPT", "SHIPMENT", "COMPENSATION");
        assertThat(ledger.sumChange(i.getId())).isEqualTo(10);
    }
}
