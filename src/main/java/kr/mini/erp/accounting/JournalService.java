package kr.mini.erp.accounting;

import java.time.LocalDate;
import java.util.List;
import kr.mini.erp.audit.AuditService;
import kr.mini.erp.common.ActorContext;
import kr.mini.erp.common.ErpExceptions.*;
import kr.mini.erp.master.Account;
import kr.mini.erp.master.AccountRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class JournalService {
    public record LineCmd(String accountCode, long debit, long credit) {
        public static LineCmd dr(String code, long amount) { return new LineCmd(code, amount, 0); }
        public static LineCmd cr(String code, long amount) { return new LineCmd(code, 0, amount); }
    }

    public record PostCmd(LocalDate date, String sourceType, String sourceNo, List<LineCmd> lines) {}

    public record TrialBalanceRow(String accountCode, long debit, long credit) {}

    private final JournalEntryRepository entries;
    private final AccountRepository accounts;
    private final PeriodService periods;
    private final AuditService audit;

    public JournalService(JournalEntryRepository entries, AccountRepository accounts, PeriodService periods, AuditService audit) {
        this.entries = entries; this.accounts = accounts; this.periods = periods; this.audit = audit;
    }

    /** 차변합 = 대변합을 서비스에서 먼저 검증하고, 라인 CHECK 제약이 DB에서 한 번 더 막는다. */
    @Transactional
    public JournalEntry post(PostCmd cmd) {
        return save(cmd, null, "JOURNAL_POST");
    }

    /** 정정은 원전표를 고치지 않고 차대를 뒤집은 새 전표를 열려 있는 기간에 올린다. */
    @Transactional
    public JournalEntry reverse(Long entryId, LocalDate date) {
        JournalEntry orig = entries.findById(entryId).orElseThrow(() -> new NotFoundException("전표 없음: " + entryId));
        if (entries.findByReversesId(entryId).isPresent()) throw new ConflictException("이미 역분개된 전표입니다: " + entryId);
        List<LineCmd> flipped = orig.getLines().stream()
                .map(l -> new LineCmd(l.getAccount().getCode(), l.getCredit(), l.getDebit())).toList();
        return save(new PostCmd(date, "REVERSAL", orig.getSourceNo(), flipped), entryId, "JOURNAL_REVERSE");
    }

    @Transactional(readOnly = true)
    public List<TrialBalanceRow> trialBalance() {
        return entries.trialBalanceRows().stream()
                .map(r -> new TrialBalanceRow((String) r[0], ((Number) r[1]).longValue(), ((Number) r[2]).longValue())).toList();
    }

    private JournalEntry save(PostCmd cmd, Long reversesId, String auditAction) {
        periods.requireOpen(cmd.date());
        validateBalanced(cmd.lines());
        JournalEntry e = new JournalEntry(cmd.date(), cmd.sourceType(), cmd.sourceNo(), reversesId, ActorContext.current());
        for (LineCmd l : cmd.lines()) {
            Account a = accounts.findByCode(l.accountCode()).orElseThrow(() -> new NotFoundException("계정과목 없음: " + l.accountCode()));
            e.addLine(new JournalLine(e, a, l.debit(), l.credit()));
        }
        entries.save(e);
        long total = cmd.lines().stream().mapToLong(LineCmd::debit).sum();
        audit.record(auditAction, "JOURNAL", e.getId(), null, cmd.sourceType() + " " + cmd.sourceNo() + " 합계=" + total);
        return e;
    }

    static void validateBalanced(List<LineCmd> lines) {
        if (lines == null || lines.size() < 2) throw new UnbalancedJournalException("전표 라인은 2개 이상이어야 합니다");
        long dr = 0, cr = 0;
        for (LineCmd l : lines) {
            if (l.debit() < 0 || l.credit() < 0) throw new UnbalancedJournalException("금액은 음수일 수 없습니다");
            if ((l.debit() > 0) == (l.credit() > 0)) throw new UnbalancedJournalException("한 라인은 차변 또는 대변 중 하나만 가져야 합니다");
            dr += l.debit(); cr += l.credit();
        }
        if (dr != cr) throw new UnbalancedJournalException("차변합 " + dr + " != 대변합 " + cr);
    }
}
