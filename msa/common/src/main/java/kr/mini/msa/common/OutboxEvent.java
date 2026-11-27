package kr.mini.msa.common;

import jakarta.persistence.*;
import java.time.Instant;

/** 서비스마다 자기 DB에 가지는 발행 대기 이벤트. 업무 트랜잭션과 같이 INSERT된다. */
@Entity
@Table(name = "outbox_event", indexes = @Index(name = "ix_outbox_pending", columnList = "published_at, id"))
public class OutboxEvent {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "event_id", nullable = false, unique = true, length = 40)
    private String eventId;
    @Column(nullable = false, length = 60)
    private String topic;
    @Column(name = "aggregate_key", nullable = false, length = 50)
    private String aggregateKey;
    @Column(nullable = false, length = 2000)
    private String payload;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();
    @Column(name = "published_at")
    private Instant publishedAt;
    @Column(nullable = false)
    private int attempts;

    protected OutboxEvent() {}

    public OutboxEvent(String eventId, String topic, String aggregateKey, String payload) {
        this.eventId = eventId; this.topic = topic; this.aggregateKey = aggregateKey; this.payload = payload;
    }

    public Long getId() { return id; }
    public String getEventId() { return eventId; }
    public String getTopic() { return topic; }
    public String getAggregateKey() { return aggregateKey; }
    public String getPayload() { return payload; }
}
