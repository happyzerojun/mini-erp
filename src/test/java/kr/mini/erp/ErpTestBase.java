package kr.mini.erp;

import java.time.LocalDate;
import kr.mini.erp.common.ActorContext;
import kr.mini.erp.master.Item;
import kr.mini.erp.master.ItemService;
import kr.mini.erp.stock.InventoryService;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest
abstract class ErpTestBase {
    static final LocalDate NOV = LocalDate.of(2026, 11, 10);
    static final LocalDate DEC = LocalDate.of(2026, 12, 3);

    @Autowired protected JdbcTemplate jdbc;
    @Autowired protected ItemService itemService;
    @Autowired protected InventoryService inventory;
    @Autowired org.springframework.core.env.Environment env;

    protected String dbName() { return env.acceptsProfiles(org.springframework.core.env.Profiles.of("oracle")) ? "oracle" : env.acceptsProfiles(org.springframework.core.env.Profiles.of("postgres")) ? "postgres" : "h2"; }

    @BeforeEach
    void clean() {
        withoutAppendOnlyTriggers(() -> {
            for (String t : new String[]{"audit_log", "journal_line", "journal_entry", "stock_ledger", "stock", "item", "accounting_period"}) {
                jdbc.update("delete from " + t);
            }
        });
        inventory.resetCounters();
        ActorContext.set("tester");
    }

    /**
     * Oracle에 INSERT 전용 트리거(db/oracle/02_triggers.sql)가 설치돼 있으면 테스트 정리용 DELETE가 막힌다.
     * 이 구간에서만 트리거를 끄고 끝나면 다시 켠다. 트리거가 없는 DB에서는 그냥 실행한다.
     */
    protected void withoutAppendOnlyTriggers(Runnable work) {
        java.util.List<String> triggers = "oracle".equals(dbName())
                ? jdbc.queryForList("select trigger_name from user_triggers where trigger_name like '%\\_APPEND\\_ONLY' escape '\\'", String.class)
                : java.util.List.of();
        triggers.forEach(t -> jdbc.execute("alter trigger " + t + " disable"));
        try {
            work.run();
        } finally {
            triggers.forEach(t -> jdbc.execute("alter trigger " + t + " enable"));
        }
    }

    /** 품목을 만들고 initialQty만큼 입고한다(입고 전표 1건 생김). */
    protected Item itemWithStock(String code, long standardCost, long initialQty) {
        Item item = itemService.create(code, code + " 품목", standardCost);
        if (initialQty > 0) inventory.receive(item.getId(), initialQty, standardCost == 0 ? 100 : standardCost, NOV);
        return item;
    }

    protected long count(String table) { return jdbc.queryForObject("select count(*) from " + table, Long.class); }
    protected long qty(Long itemId) { return jdbc.queryForObject("select qty from stock where item_id = ?", Long.class, itemId); }
}
