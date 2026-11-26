package kr.mini.erp.audit;

import jakarta.persistence.*;
import java.time.Instant;
import kr.mini.erp.common.AppendOnlyListener;

@Entity
@EntityListeners(AppendOnlyListener.class)
@Table(name = "audit_log", indexes = {
        @Index(name = "ix_audit_entity", columnList = "entity_type, entity_id"),
        @Index(name = "ix_audit_created", columnList = "created_at")})
public class AuditLog {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false, length = 50)
    private String actor;
    @Column(nullable = false, length = 30)
    private String action;
    @Column(name = "entity_type", nullable = false, length = 30)
    private String entityType;
    @Column(name = "entity_id", length = 50)
    private String entityId;
    @Column(name = "before_value", length = 500)
    private String beforeValue;
    @Column(name = "after_value", length = 500)
    private String afterValue;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected AuditLog() {}

    public AuditLog(String actor, String action, String entityType, String entityId, String before, String after) {
        this.actor = actor; this.action = action; this.entityType = entityType; this.entityId = entityId;
        this.beforeValue = before; this.afterValue = after; this.createdAt = Instant.now();
    }

    public Long getId() { return id; }
    public String getActor() { return actor; }
    public String getAction() { return action; }
    public String getEntityType() { return entityType; }
    public String getEntityId() { return entityId; }
    public String getBeforeValue() { return beforeValue; }
    public String getAfterValue() { return afterValue; }
    public Instant getCreatedAt() { return createdAt; }
}
