package kr.mini.erp.audit;

import kr.mini.erp.common.ActorContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 호출한 서비스와 같은 트랜잭션에 기록한다. 업무가 롤백되면 로그도 함께 사라진다(로그만 남는 일이 없다). */
@Service
public class AuditService {
    private final AuditLogRepository repo;

    public AuditService(AuditLogRepository repo) { this.repo = repo; }

    @Transactional
    public void record(String action, String entityType, Object entityId, String before, String after) {
        repo.save(new AuditLog(ActorContext.current(), action, entityType, String.valueOf(entityId), before, after));
    }
}
