package kr.mini.erp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import jakarta.persistence.EntityManager;
import java.lang.reflect.Field;
import java.util.List;
import kr.mini.erp.accounting.JournalEntry;
import kr.mini.erp.accounting.JournalEntryRepository;
import kr.mini.erp.accounting.JournalService;
import kr.mini.erp.accounting.JournalService.LineCmd;
import kr.mini.erp.accounting.JournalService.PostCmd;
import kr.mini.erp.accounting.JournalService.TrialBalanceRow;
import kr.mini.erp.accounting.PeriodService;
import kr.mini.erp.common.ErpExceptions.*;
import kr.mini.erp.master.AccountSeeder;
import kr.mini.erp.master.Item;
import kr.mini.erp.stock.StockStrategy;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.support.TransactionTemplate;

class AccountingTest extends ErpTestBase {
    @Autowired JournalService journals;
    @Autowired PeriodService periods;
    @Autowired JournalEntryRepository entries;
    @Autowired EntityManager em;
    @Autowired TransactionTemplate tx;

    @Test
    void 입고와_출고가_복식부기_전표를_자동으로_만든다() {
        Item item = itemWithStock("AC-1", 100, 10); // 입고 10개 x 100원 = 1,000원
        inventory.ship(item.getId(), 4, 150, NOV, StockStrategy.CONDITIONAL); // 매출 600, 원가 400

        List<TrialBalanceRow> tb = journals.trialBalance();
        assertThat(row(tb, AccountSeeder.INVENTORY)).containsExactly(1000L, 400L);
        assertThat(row(tb, AccountSeeder.PAYABLE)).containsExactly(0L, 1000L);
        assertThat(row(tb, AccountSeeder.RECEIVABLE)).containsExactly(600L, 0L);
        assertThat(row(tb, AccountSeeder.REVENUE)).containsExactly(0L, 600L);
        assertThat(row(tb, AccountSeeder.COGS)).containsExactly(400L, 0L);
        assertThat(tb.stream().mapToLong(TrialBalanceRow::debit).sum())
                .isEqualTo(tb.stream().mapToLong(TrialBalanceRow::credit).sum());
        assertThat(count("journal_entry")).isEqualTo(2);
        assertThat(count("journal_line")).isEqualTo(2 + 4);
    }

    private long[] row(List<TrialBalanceRow> tb, String code) {
        TrialBalanceRow r = tb.stream().filter(x -> x.accountCode().equals(code)).findFirst().orElseThrow();
        return new long[]{r.debit(), r.credit()};
    }

    @Test
    void 차대가_맞지_않는_전표는_서비스에서_거부된다() {
        PostCmd bad = new PostCmd(NOV, "MANUAL", "T-1", List.of(LineCmd.dr(AccountSeeder.INVENTORY, 100), LineCmd.cr(AccountSeeder.PAYABLE, 90)));
        assertThatThrownBy(() -> journals.post(bad)).isInstanceOf(UnbalancedJournalException.class).hasMessageContaining("100").hasMessageContaining("90");
        PostCmd oneLine = new PostCmd(NOV, "MANUAL", "T-2", List.of(LineCmd.dr(AccountSeeder.INVENTORY, 100)));
        assertThatThrownBy(() -> journals.post(oneLine)).isInstanceOf(UnbalancedJournalException.class);
        PostCmd bothSides = new PostCmd(NOV, "MANUAL", "T-3", List.of(new LineCmd(AccountSeeder.INVENTORY, 100, 100), LineCmd.cr(AccountSeeder.PAYABLE, 0)));
        assertThatThrownBy(() -> journals.post(bothSides)).isInstanceOf(UnbalancedJournalException.class);
        assertThat(count("journal_entry")).isZero();
    }

    @Test
    void 서비스를_우회해_음수나_양쪽_금액을_넣어도_DB_CHECK가_막는다() {
        jdbc.update("insert into journal_entry(entry_date, period_ym, source_type, created_at, created_by) values ('2026-11-10','2026-11','RAW', current_timestamp, 'x')");
        Long eid = jdbc.queryForObject("select max(id) from journal_entry", Long.class);
        Long aid = jdbc.queryForObject("select id from account where code = '1100'", Long.class);
        assertThatThrownBy(() -> jdbc.update("insert into journal_line(entry_id, account_id, debit, credit) values (?,?,?,?)", eid, aid, 100, 100))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("insert into journal_line(entry_id, account_id, debit, credit) values (?,?,?,?)", eid, aid, -5, 0))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void 마감된_달에는_입고_출고_수동전표_역분개가_모두_막히고_다음_달은_열려_있다() {
        Item item = itemWithStock("AC-2", 100, 10);
        JournalEntry shipped = entries.findAll().get(0);
        periods.close("2026-11");

        assertThatThrownBy(() -> inventory.receive(item.getId(), 1, 100, NOV)).isInstanceOf(PeriodClosedException.class);
        assertThatThrownBy(() -> inventory.ship(item.getId(), 1, 150, NOV, StockStrategy.CONDITIONAL)).isInstanceOf(PeriodClosedException.class);
        assertThatThrownBy(() -> journals.post(new PostCmd(NOV, "MANUAL", "T", List.of(LineCmd.dr("1100", 1), LineCmd.cr("2100", 1)))))
                .isInstanceOf(PeriodClosedException.class);
        assertThatThrownBy(() -> journals.reverse(shipped.getId(), NOV)).isInstanceOf(PeriodClosedException.class);
        assertThat(qty(item.getId())).as("차단된 요청은 재고를 건드리지 않는다").isEqualTo(10);

        // 정정은 열린 달(12월)에 역분개 전표로
        JournalEntry rev = journals.reverse(shipped.getId(), DEC);
        assertThat(rev.getReversesId()).isEqualTo(shipped.getId());
        assertThat(journals.trialBalance().stream().mapToLong(TrialBalanceRow::debit).sum())
                .isEqualTo(journals.trialBalance().stream().mapToLong(TrialBalanceRow::credit).sum());
        assertThatThrownBy(() -> journals.reverse(shipped.getId(), DEC)).isInstanceOf(ConflictException.class);
        inventory.ship(item.getId(), 1, 150, DEC, StockStrategy.CONDITIONAL);
        assertThatThrownBy(() -> periods.close("2026-11")).isInstanceOf(ConflictException.class);
    }

    @Test
    void 저장된_전표는_JPA로_수정하거나_삭제할_수_없다() throws Exception {
        itemWithStock("AC-3", 100, 5);
        Long id = entries.findAll().get(0).getId();
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> {
            JournalEntry e = em.find(JournalEntry.class, id);
            set(e, "sourceType", "HACKED");
            em.flush();
        })).isInstanceOf(IllegalStateException.class).hasMessageContaining("INSERT 전용");
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> {
            em.remove(em.find(JournalEntry.class, id));
            em.flush();
        })).hasMessageContaining("INSERT 전용");
        assertThat(entries.findById(id).orElseThrow().getSourceType()).isEqualTo("RECEIPT");
    }

    private static void set(Object o, String field, Object v) {
        try {
            Field f = o.getClass().getDeclaredField(field);
            f.setAccessible(true);
            f.set(o, v);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}
