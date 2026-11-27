package kr.mini.erp.stock;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import kr.mini.erp.accounting.JournalEntry;
import kr.mini.erp.accounting.JournalService;
import kr.mini.erp.accounting.JournalService.LineCmd;
import kr.mini.erp.accounting.JournalService.PostCmd;
import kr.mini.erp.accounting.PeriodService;
import kr.mini.erp.audit.AuditService;
import kr.mini.erp.common.ActorContext;
import kr.mini.erp.common.ErpExceptions.*;
import kr.mini.erp.event.OutboxService;
import kr.mini.erp.event.StockMoved;
import kr.mini.erp.master.AccountSeeder;
import kr.mini.erp.master.Item;
import kr.mini.erp.master.ItemRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 입출고 한 건 = 한 트랜잭션: 기간 검사 → 재고 변경 → 수불 이력 → 전표 → 감사 로그.
 * 어느 단계든 예외가 나면 전부 롤백된다.
 */
@Service
public class InventoryTx {
    public record Result(String docNo, long balanceAfter, Long journalId) {}

    private final StockRepository stocks;
    private final StockLedgerRepository ledger;
    private final ItemRepository items;
    private final PeriodService periods;
    private final JournalService journals;
    private final AuditService audit;
    private final JdbcTemplate jdbc;
    private final OutboxService outbox;

    public InventoryTx(StockRepository stocks, StockLedgerRepository ledger, ItemRepository items,
                       PeriodService periods, JournalService journals, AuditService audit, JdbcTemplate jdbc,
                       OutboxService outbox) {
        this.stocks = stocks; this.ledger = ledger; this.items = items;
        this.periods = periods; this.journals = journals; this.audit = audit; this.jdbc = jdbc;
        this.outbox = outbox;
    }

    @Transactional
    public Result receive(Long itemId, long qty, long unitCost, LocalDate date) {
        periods.requireOpen(date);
        items.findById(itemId).orElseThrow(() -> new NotFoundException("품목 없음: " + itemId));
        long before = stocks.findQty(itemId).orElseThrow(() -> new NotFoundException("재고 없음: " + itemId));
        stocks.increase(itemId, qty);
        long after = stocks.findQty(itemId).orElseThrow();
        String docNo = "RCV-" + UUID.randomUUID();
        ledger.save(new StockLedger(itemId, qty, after, "RECEIPT", docNo, date, ActorContext.current()));
        long amount = qty * unitCost;
        JournalEntry je = journals.post(new PostCmd(date, "RECEIPT", docNo,
                List.of(LineCmd.dr(AccountSeeder.INVENTORY, amount), LineCmd.cr(AccountSeeder.PAYABLE, amount))));
        audit.record("STOCK_RECEIVE", "STOCK", itemId, String.valueOf(before), String.valueOf(after));
        outbox.add(StockMoved.RECEIVED, itemId, docNo, qty, after, je.getId()); // 같은 트랜잭션: 롤백되면 이벤트도 없다
        return new Result(docNo, after, je.getId());
    }

    @Transactional
    public Result ship(Long itemId, long qty, long unitPrice, LocalDate date, StockStrategy strategy) {
        periods.requireOpen(date);
        Item item = items.findById(itemId).orElseThrow(() -> new NotFoundException("품목 없음: " + itemId));
        long after = decrease(itemId, qty, strategy);
        String docNo = "SHP-" + UUID.randomUUID();
        ledger.save(new StockLedger(itemId, -qty, after, "SHIPMENT", docNo, date, ActorContext.current()));
        long sales = qty * unitPrice;
        long cost = qty * item.getStandardCost();
        List<LineCmd> lines = cost > 0
                ? List.of(LineCmd.dr(AccountSeeder.RECEIVABLE, sales), LineCmd.cr(AccountSeeder.REVENUE, sales),
                          LineCmd.dr(AccountSeeder.COGS, cost), LineCmd.cr(AccountSeeder.INVENTORY, cost))
                : List.of(LineCmd.dr(AccountSeeder.RECEIVABLE, sales), LineCmd.cr(AccountSeeder.REVENUE, sales));
        JournalEntry je = journals.post(new PostCmd(date, "SHIPMENT", docNo, lines));
        audit.record("STOCK_SHIP", "STOCK", itemId, String.valueOf(after + qty), String.valueOf(after));
        outbox.add(StockMoved.SHIPPED, itemId, docNo, qty, after, je.getId());
        return new Result(docNo, after, je.getId());
    }

    private long decrease(Long itemId, long qty, StockStrategy strategy) {
        switch (strategy) {
            case CONDITIONAL -> {
                if (stocks.decreaseIfEnough(itemId, qty) == 0) {
                    long have = stocks.findQty(itemId).orElseThrow(() -> new NotFoundException("재고 없음: " + itemId));
                    throw new InsufficientStockException(itemId, have, qty);
                }
                return stocks.findQty(itemId).orElseThrow();
            }
            case OPTIMISTIC -> {
                Stock s = stocks.findByItemId(itemId).orElseThrow(() -> new NotFoundException("재고 없음: " + itemId));
                s.decrease(qty);
                stocks.saveAndFlush(s); // 버전이 달라졌으면 여기서 ObjectOptimisticLockingFailureException
                return s.getQty();
            }
            case PESSIMISTIC -> {
                Stock s = stocks.findForUpdate(itemId).orElseThrow(() -> new NotFoundException("재고 없음: " + itemId));
                s.decrease(qty);
                return s.getQty();
            }
            case NAIVE -> {
                Long have = jdbc.queryForObject("select qty from stock where item_id = ?", Long.class, itemId);
                if (have == null) throw new NotFoundException("재고 없음: " + itemId);
                if (have < qty) throw new InsufficientStockException(itemId, have, qty);
                jdbc.update("update stock set qty = ? where item_id = ?", have - qty, itemId); // 절대값 덮어쓰기
                return have - qty;
            }
            default -> throw new IllegalArgumentException();
        }
    }
}
