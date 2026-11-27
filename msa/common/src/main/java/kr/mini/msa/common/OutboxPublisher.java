package kr.mini.msa.common;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** 모놀리스 때와 같은 폴링 릴레이. 한 배치 = 한 트랜잭션, ack 후 published_at 표시. */
@Component
public class OutboxPublisher {
    private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);
    private final OutboxRepository outbox;
    private final KafkaTemplate<String, String> kafka;
    private final int batchSize;

    public OutboxPublisher(OutboxRepository outbox, KafkaTemplate<String, String> kafka,
                           @Value("${msa.outbox.batch-size:200}") int batchSize) {
        this.outbox = outbox; this.kafka = kafka; this.batchSize = batchSize;
    }

    public int batchSize() { return batchSize; }

    @Transactional
    public int publishBatch() {
        List<OutboxEvent> batch = outbox.findByPublishedAtIsNullOrderByIdAsc(PageRequest.of(0, batchSize));
        if (batch.isEmpty()) return 0;
        List<CompletableFuture<SendResult<String, String>>> inflight = new ArrayList<>();
        for (OutboxEvent e : batch) {
            ProducerRecord<String, String> rec = new ProducerRecord<>(e.getTopic(), e.getAggregateKey(), e.getPayload());
            rec.headers().add("event-id", e.getEventId().getBytes(StandardCharsets.UTF_8));
            try { inflight.add(kafka.send(rec)); } catch (Exception ex) { log.warn("send 실패 id={}: {}", e.getId(), ex.toString()); break; }
        }
        List<Long> done = new ArrayList<>();
        for (int i = 0; i < inflight.size(); i++) {
            try { inflight.get(i).get(15, TimeUnit.SECONDS); done.add(batch.get(i).getId()); }
            catch (Exception ex) { outbox.bumpAttempts(batch.get(i).getId()); log.warn("ack 실패 id={}: {}", batch.get(i).getId(), ex.toString()); break; }
        }
        if (!done.isEmpty()) outbox.markPublished(done, Instant.now());
        return done.size();
    }
}
