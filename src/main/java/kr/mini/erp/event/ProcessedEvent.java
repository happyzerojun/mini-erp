package kr.mini.erp.event;

import jakarta.persistence.*;
import java.time.Instant;
import org.springframework.data.domain.Persistable;

/** 소비를 끝낸 이벤트. event_id PK가 멱등 소비의 마지막 방어선이다. */
@Entity
@Table(name = "processed_event")
public class ProcessedEvent implements Persistable<String> {
    @Id @Column(name = "event_id", length = 40)
    private String eventId;
    @Column(name = "processed_at", nullable = false)
    private Instant processedAt;
    /** 이벤트 발생(업무 트랜잭션 안)부터 소비 완료까지 걸린 시간 */
    @Column(name = "latency_ms", nullable = false)
    private long latencyMs;
    @Transient
    private boolean isNew = true;

    protected ProcessedEvent() {}

    public ProcessedEvent(String eventId, Instant processedAt, long latencyMs) {
        this.eventId = eventId; this.processedAt = processedAt; this.latencyMs = latencyMs;
    }

    @Override public String getId() { return eventId; }
    @Override public boolean isNew() { return isNew; }
    @PostLoad @PostPersist void markNotNew() { this.isNew = false; }
    public long getLatencyMs() { return latencyMs; }
}
