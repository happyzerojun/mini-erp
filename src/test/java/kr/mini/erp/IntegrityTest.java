package kr.mini.erp;

import static org.assertj.core.api.Assertions.assertThat;

import kr.mini.erp.master.Item;
import kr.mini.erp.stock.StockStrategy;
import kr.mini.erp.web.IntegrityService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class IntegrityTest extends ErpTestBase {
    @Autowired IntegrityService integrity;

    @Test
    void 정상_데이터는_불일치가_없고_손상하면_점검이_잡아낸다() {
        Item item = itemWithStock("IN-1", 100, 10);
        inventory.ship(item.getId(), 3, 150, NOV, StockStrategy.CONDITIONAL);
        assertThat(integrity.stockMismatches()).isEmpty();
        assertThat(integrity.unbalancedEntries()).isEmpty();

        jdbc.update("update stock set qty = qty + 5 where item_id = ?", item.getId());           // 재고만 바뀜(수불 없음)
        jdbc.update("update journal_line set debit = debit + 1 where id = (select min(id) from journal_line where debit > 0)");
        assertThat(integrity.stockMismatches()).hasSize(1);
        assertThat(integrity.unbalancedEntries()).hasSize(1);
    }
}
