package kr.mini.erp.audit;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AuditLogRepository extends JpaRepository<AuditLog, Long> {
    List<AuditLog> findByEntityTypeAndEntityIdOrderByIdAsc(String entityType, String entityId);
    List<AuditLog> findTop100ByOrderByIdDesc();
}
