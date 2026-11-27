package kr.mini.erp.event;

import jakarta.persistence.*;
import java.time.Instant;

/** 업무 트랜잭션과 같은 트랜잭션에서 INSERT되는 발행 대기 이벤트. 릴레이가 Kafka로 보낸 뒤 publishedAt을 채운다. */
@Entity
@Table(name = "outbox_event", indexes = @Index(name = "ix_outbox_pending", columnList = "published_at, id"))
public class OutboxEvent {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "event_id", nullable = false, unique = true, length = 40)
    private String eventId;
    @Column(name = "event_type", nullable = false, length = 30)
    private String eventType;
    /** Kafka 메시지 키. 같은 키는 같은 파티션으로 가서 순서가 지켜진다. */
    @Column(name = "aggregate_key", nullable = false, length = 50)
    private String aggregateKey;
    @Column(nullable = false, length = 2000)
    private String payload;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
    @Column(name = "published_at")
    private Instant publishedAt;
    @Column(nullable = false)
    private int attempts;

    protected OutboxEvent() {}

    public OutboxEvent(String eventId, String eventType, String aggregateKey, String payload) {
        this.eventId = eventId; this.eventType = eventType; this.aggregateKey = aggregateKey;
        this.payload = payload; this.createdAt = Instant.now();
    }

    public Long getId() { return id; }
    public String getEventId() { return eventId; }
    public String getEventType() { return eventType; }
    public String getAggregateKey() { return aggregateKey; }
    public String getPayload() { return payload; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getPublishedAt() { return publishedAt; }
    public int getAttempts() { return attempts; }
}
