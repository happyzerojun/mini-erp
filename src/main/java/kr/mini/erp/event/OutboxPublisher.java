package kr.mini.erp.event;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.PageRequest;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.concurrent.CompletableFuture;

/**
 * 한 배치 = 한 트랜잭션: 발행 대기 행을 잠그고 → Kafka로 보내 모든 ack를 받고 → published_at을 채운다.
 * ack 후 커밋 전에 죽으면 같은 이벤트가 다시 나간다(at-least-once). 중복은 소비자가 event_id로 거른다.
 */
@Component
@ConditionalOnProperty(name = "erp.kafka.enabled", havingValue = "true")
public class OutboxPublisher {
    private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);

    private final OutboxRepository outbox;
    private final KafkaTemplate<String, String> kafka;
    private final String topic;
    private final int batchSize;
    private final Counter published;
    private final Counter failed;

    public OutboxPublisher(OutboxRepository outbox, KafkaTemplate<String, String> kafka, MeterRegistry meters,
                           @Value("${erp.kafka.topic}") String topic, @Value("${erp.outbox.batch-size}") int batchSize) {
        this.outbox = outbox; this.kafka = kafka; this.topic = topic; this.batchSize = batchSize;
        this.published = meters.counter("erp.outbox.published");
        this.failed = meters.counter("erp.outbox.send.failed");
    }

    public int batchSize() { return batchSize; }

    /** @return 이번 배치에서 발행 완료로 표시한 건수 */
    @Transactional
    public int publishBatch() {
        List<OutboxEvent> batch = outbox.findByPublishedAtIsNullOrderByIdAsc(PageRequest.of(0, batchSize));
        if (batch.isEmpty()) return 0;

        List<CompletableFuture<SendResult<String, String>>> inflight = new ArrayList<>();
        for (OutboxEvent e : batch) {
            ProducerRecord<String, String> rec = new ProducerRecord<>(topic, e.getAggregateKey(), e.getPayload());
            rec.headers().add("event-id", e.getEventId().getBytes(StandardCharsets.UTF_8));
            try {
                inflight.add(kafka.send(rec));
            } catch (Exception ex) { // 브로커에 못 붙으면 send() 자체가 던진다
                failed.increment();
                log.warn("outbox send 실패 id={}: {}", e.getId(), ex.toString());
                break;
            }
        }

        List<Long> done = new ArrayList<>();
        for (int i = 0; i < inflight.size(); i++) {
            OutboxEvent e = batch.get(i);
            try {
                RecordMetadata md = inflight.get(i).get(15, TimeUnit.SECONDS).getRecordMetadata();
                if (md == null) throw new IllegalStateException("메타데이터 없음");
                done.add(e.getId());
            } catch (Exception ex) {
                // 순서를 지키려고 첫 실패에서 멈춘다. 뒤쪽 이벤트가 이미 브로커에 갔더라도 다음 배치에서 다시 나가고, 소비자가 거른다.
                failed.increment();
                outbox.bumpAttempts(e.getId());
                log.warn("outbox ack 실패 id={}: {}", e.getId(), ex.toString());
                break;
            }
        }
        if (!done.isEmpty()) {
            outbox.markPublished(done, Instant.now());
            published.increment(done.size());
        }
        return done.size();
    }
}
