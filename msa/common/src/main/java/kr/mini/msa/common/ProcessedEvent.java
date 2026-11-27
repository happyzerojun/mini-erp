package kr.mini.msa.common;

import jakarta.persistence.*;
import java.time.Instant;
import org.springframework.data.domain.Persistable;

/** 멱등 소비 기록. 서비스마다 자기 DB에 둔다. */
@Entity
@Table(name = "processed_event")
public class ProcessedEvent implements Persistable<String> {
    @Id @Column(name = "event_id", length = 40)
    private String eventId;
    @Column(name = "processed_at", nullable = false)
    private Instant processedAt = Instant.now();
    @Transient
    private boolean isNew = true;

    protected ProcessedEvent() {}
    public ProcessedEvent(String eventId) { this.eventId = eventId; }

    @Override public String getId() { return eventId; }
    @Override public boolean isNew() { return isNew; }
    @PostLoad @PostPersist void markNotNew() { this.isNew = false; }
}
