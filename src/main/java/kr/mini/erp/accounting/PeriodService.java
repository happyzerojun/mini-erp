package kr.mini.erp.accounting;

import java.time.LocalDate;
import java.time.YearMonth;
import kr.mini.erp.accounting.AccountingPeriod.Status;
import kr.mini.erp.audit.AuditService;
import kr.mini.erp.common.ActorContext;
import kr.mini.erp.common.ErpExceptions.ConflictException;
import kr.mini.erp.common.ErpExceptions.PeriodClosedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 기간 행이 없으면 OPEN으로 본다(마감할 때 행을 만든다).
 * 알려진 한계: 마감 행이 아직 없는 달을 마감하는 순간에는 이미 진행 중인 입출고 트랜잭션이
 * 마감 직후에 커밋될 수 있다. 완전히 막으려면 기간 행을 미리 만들고 입출고가 공유 락을 잡아야 한다.
 */
@Service
public class PeriodService {
    private final AccountingPeriodRepository repo;
    private final AuditService audit;

    public PeriodService(AccountingPeriodRepository repo, AuditService audit) {
        this.repo = repo; this.audit = audit;
    }

    public static String ymOf(LocalDate d) { return YearMonth.from(d).toString(); }

    @Transactional(readOnly = true)
    public void requireOpen(LocalDate date) {
        String ym = ymOf(date);
        repo.findByYm(ym).ifPresent(p -> {
            if (p.getStatus() == Status.CLOSED) throw new PeriodClosedException(ym);
        });
    }

    @Transactional
    public AccountingPeriod close(String ym) {
        YearMonth.parse(ym);
        AccountingPeriod p = repo.findByYmForUpdate(ym).orElseGet(() -> repo.saveAndFlush(new AccountingPeriod(ym)));
        if (p.getStatus() == Status.CLOSED) throw new ConflictException("이미 마감된 기간입니다: " + ym);
        p.close(ActorContext.current());
        audit.record("PERIOD_CLOSE", "PERIOD", ym, "OPEN", "CLOSED");
        return p;
    }
}
