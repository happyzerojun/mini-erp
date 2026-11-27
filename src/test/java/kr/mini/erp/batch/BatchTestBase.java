package kr.mini.erp.batch;

import kr.mini.erp.common.ActorContext;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

@SpringBootTest
abstract class BatchTestBase {
    static final LocalDate NOV = LocalDate.of(2026, 11, 10);
    static final LocalDate DEC = LocalDate.of(2026, 12, 3);

    @Autowired protected JdbcTemplate jdbc;
    @Autowired protected MonthCloseService service;
    @Autowired protected FaultInjector fault;

    @BeforeEach
    void clean() {
        for (String t : new String[]{"stock_snapshot", "close_run_lock", "audit_log", "journal_line", "journal_entry", "stock_ledger", "stock", "item", "accounting_period"}) {
            jdbc.update("delete from " + t);
        }
        for (String t : new String[]{"BATCH_STEP_EXECUTION_CONTEXT", "BATCH_STEP_EXECUTION", "BATCH_JOB_EXECUTION_CONTEXT", "BATCH_JOB_EXECUTION_PARAMS", "BATCH_JOB_EXECUTION", "BATCH_JOB_INSTANCE"}) {
            jdbc.update("delete from " + t);
        }
        fault.clear();
        ActorContext.set("tester");
    }

    /** JDBC 배치로 품목·재고·원장을 직접 넣는다(서비스 경유는 느려서 대량 데이터에 못 쓴다). 11월 원장은 입고 1건씩 + 12월 원장 1건씩. */
    protected void seed(int items, int ledgerPerItem) {
        List<Object[]> it = new ArrayList<>();
        for (int i = 1; i <= items; i++) it.add(new Object[]{"C" + i, "품목" + i});
        jdbc.batchUpdate("insert into item (code, name, standard_cost) values (?, ?, 100)", it);
        List<Long> ids = jdbc.queryForList("select id from item order by id", Long.class);
        List<Object[]> st = new ArrayList<>(), lg = new ArrayList<>();
        Timestamp now = Timestamp.from(java.time.Instant.now());
        for (Long id : ids) {
            long bal = 0;
            for (int k = 0; k < ledgerPerItem; k++) {
                bal += 10;
                lg.add(new Object[]{id, 10, bal, "RECEIPT", "SEED-" + id + "-" + k, NOV.plusDays(k % 15), now, "seed"});
            }
            lg.add(new Object[]{id, 5, bal + 5, "RECEIPT", "SEED-DEC-" + id, DEC, now, "seed"}); // 12월분: 11월 스냅샷에 들어가면 안 된다
            st.add(new Object[]{id, bal + 5});
        }
        jdbc.batchUpdate("insert into stock (item_id, qty, version) values (?, ?, 0)", st);
        jdbc.batchUpdate("insert into stock_ledger (item_id, change_qty, balance_after, ref_type, ref_no, move_date, created_at, created_by) values (?,?,?,?,?,?,?,?)", lg);
    }

    protected long snapRows() { return jdbc.queryForObject("select count(*) from stock_snapshot", Long.class); }
    protected long snapSum() { return jdbc.queryForObject("select coalesce(sum(closing_qty),0) from stock_snapshot", Long.class); }
}
