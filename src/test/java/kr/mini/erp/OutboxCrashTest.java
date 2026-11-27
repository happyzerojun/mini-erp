package kr.mini.erp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.util.concurrent.TimeUnit;
import kr.mini.erp.event.ItemMovementSummary;
import kr.mini.erp.event.OutboxPublisher;
import kr.mini.erp.event.ProjectionService;
import kr.mini.erp.event.SummaryRepository;
import kr.mini.erp.master.Item;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 릴레이가 "Kafka ack는 받았는데 published_at 커밋 전에 죽는" 순간을 재현한다.
 * 자동 릴레이는 사실상 꺼 두고(poll 1시간) 배치를 직접 호출한다.
 */
@SpringBootTest(properties = {"erp.kafka.enabled=true", "erp.outbox.poll-ms=3600000"})
@org.springframework.test.annotation.DirtiesContext(classMode = org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
@EmbeddedKafka(partitions = 3, bootstrapServersProperty = "spring.kafka.bootstrap-servers")
class OutboxCrashTest extends ErpTestBase {
    @Autowired OutboxPublisher publisher;
    @Autowired TransactionTemplate tx;
    @Autowired SummaryRepository summaries;

    @Test
    void 발행_후_커밋_전에_죽으면_같은_이벤트가_또_나가고_소비자가_거른다() {
        Item item = itemWithStock("CR-1", 100, 10);
        assertThat(count("outbox_event")).isEqualTo(1);

        // 1차: 보내고 ack까지 받았지만 바깥 트랜잭션이 롤백 = published_at이 안 남음
        tx.executeWithoutResult(st -> {
            assertThat(publisher.publishBatch()).isEqualTo(1);
            st.setRollbackOnly();
        });
        assertThat(jdbc.queryForObject("select count(*) from outbox_event where published_at is null", Long.class))
                .as("커밋이 사라졌으니 아직 미발행으로 보인다").isEqualTo(1);

        // 2차: 재기동 후 릴레이가 같은 행을 다시 보낸다
        assertThat(publisher.publishBatch()).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from outbox_event where published_at is null", Long.class)).isZero();

        // 브로커에는 같은 event_id 메시지가 두 번 들어갔지만 반영은 한 번
        await().atMost(20, TimeUnit.SECONDS).until(() -> count("processed_event") == 1);
        inventory.receive(item.getId(), 1, 100, NOV);   // 순서상 뒤에 오는 이벤트가 처리되면 앞의 중복도 끝난 것
        publisher.publishBatch();
        await().atMost(20, TimeUnit.SECONDS).until(() -> count("processed_event") == 2);
        ItemMovementSummary s = summaries.findById(item.getId()).orElseThrow();
        assertThat(s.getEventCount()).isEqualTo(2);
        assertThat(s.getReceivedQty()).isEqualTo(11);
    }
}
