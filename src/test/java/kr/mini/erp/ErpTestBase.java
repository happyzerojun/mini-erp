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
import org.springframework.test.context.ContextConfiguration;

@SpringBootTest
@ContextConfiguration(initializers = kr.mini.erp.support.PostgresContainerInitializer.class)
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
        for (String t : new String[]{"audit_log", "journal_line", "journal_entry", "stock_ledger", "stock", "item", "accounting_period"}) {
            jdbc.update("delete from " + t);
        }
        inventory.resetCounters();
        ActorContext.set("tester");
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
