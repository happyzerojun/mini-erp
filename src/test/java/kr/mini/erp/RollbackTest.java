package kr.mini.erp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import kr.mini.erp.common.ErpExceptions.InsufficientStockException;
import kr.mini.erp.common.ErpExceptions.NotFoundException;
import kr.mini.erp.master.Item;
import kr.mini.erp.stock.StockStrategy;
import org.junit.jupiter.api.Test;

class RollbackTest extends ErpTestBase {

    @Test
    void 전표_생성이_실패하면_재고_수불_감사로그까지_전부_롤백된다() {
        Item item = itemWithStock("RB-1", 100, 10);
        long ledger = count("stock_ledger"), journals = count("journal_entry"), audits = count("audit_log");
        // 재고 차감 뒤 단계(전표)에서 실패하도록 매출원가 계정을 잠시 없앤다
        jdbc.update("update account set code = '5100X' where code = '5100'");
        try {
            assertThatThrownBy(() -> inventory.ship(item.getId(), 3, 150, NOV, StockStrategy.CONDITIONAL))
                    .isInstanceOf(NotFoundException.class);
        } finally {
            jdbc.update("update account set code = '5100' where code = '5100X'");
        }
        assertThat(qty(item.getId())).as("차감된 재고가 되돌아와야 한다").isEqualTo(10);
        assertThat(count("stock_ledger")).isEqualTo(ledger);
        assertThat(count("journal_entry")).isEqualTo(journals);
        assertThat(count("audit_log")).as("업무가 롤백되면 감사 로그도 같이 롤백").isEqualTo(audits);
    }

    @Test
    void 재고_부족이면_아무것도_남지_않는다() {
        Item item = itemWithStock("RB-2", 100, 2);
        long ledger = count("stock_ledger"), journals = count("journal_entry");
        for (StockStrategy s : new StockStrategy[]{StockStrategy.CONDITIONAL, StockStrategy.OPTIMISTIC, StockStrategy.PESSIMISTIC}) {
            assertThatThrownBy(() -> inventory.ship(item.getId(), 5, 150, NOV, s)).isInstanceOf(InsufficientStockException.class);
        }
        assertThat(qty(item.getId())).isEqualTo(2);
        assertThat(count("stock_ledger")).isEqualTo(ledger);
        assertThat(count("journal_entry")).isEqualTo(journals);
    }
}
