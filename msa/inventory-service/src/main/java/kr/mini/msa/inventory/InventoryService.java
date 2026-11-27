package kr.mini.msa.inventory;

import java.time.Instant;
import java.time.LocalDate;
import kr.mini.msa.common.Events;
import kr.mini.msa.common.Events.JournalRejected;
import kr.mini.msa.common.Events.StockMoved;
import kr.mini.msa.common.OutboxService;
import kr.mini.msa.common.ProcessedEvent;
import kr.mini.msa.common.ProcessedRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 재고 서비스의 업무. 재고 변경, 수불, outbox가 한 트랜잭션이다. 전표는 회계 서비스가 이벤트를 받아 만든다. */
@Service
public class InventoryService {
    public record Result(String docNo, long balanceAfter) {}

    private final ItemRepository items;
    private final StockRepository stocks;
    private final StockLedgerRepository ledger;
    private final OutboxService outbox;
    private final ProcessedRepository processed;

    public InventoryService(ItemRepository items, StockRepository stocks, StockLedgerRepository ledger,
                            OutboxService outbox, ProcessedRepository processed) {
        this.items = items; this.stocks = stocks; this.ledger = ledger; this.outbox = outbox; this.processed = processed;
    }

    @Transactional
    public Item createItem(String code, long standardCost) {
        Item i = items.save(new Item(code, standardCost));
        stocks.save(new Stock(i.getId(), 0));
        return i;
    }

    @Transactional
    public Result receive(long itemId, long qty, long unitCost, LocalDate date) {
        items.findById(itemId).orElseThrow(() -> new Errors.NotFound("품목 없음: " + itemId));
        stocks.increase(itemId, qty);
        long after = stocks.findQty(itemId).orElseThrow();
        String docNo = "RCV-" + OutboxService.newId();
        ledger.save(new StockLedger(itemId, qty, after, "RECEIPT", docNo));
        String eventId = OutboxService.newId();
        outbox.add(Events.STOCK_TOPIC, String.valueOf(itemId), eventId,
                new StockMoved(eventId, docNo, itemId, "RECEIPT", qty, qty * unitCost, 0, date, Instant.now()));
        return new Result(docNo, after);
    }

    @Transactional
    public Result ship(long itemId, long qty, long unitPrice, LocalDate date) {
        Item item = items.findById(itemId).orElseThrow(() -> new Errors.NotFound("품목 없음: " + itemId));
        if (stocks.decreaseIfEnough(itemId, qty) == 0)
            throw new Errors.Insufficient("재고 부족: item=" + itemId + " 요청=" + qty + " 현재=" + stocks.findQty(itemId).orElse(0L));
        long after = stocks.findQty(itemId).orElseThrow();
        String docNo = "SHP-" + OutboxService.newId();
        ledger.save(new StockLedger(itemId, -qty, after, "SHIPMENT", docNo));
        String eventId = OutboxService.newId();
        outbox.add(Events.STOCK_TOPIC, String.valueOf(itemId), eventId,
                new StockMoved(eventId, docNo, itemId, "SHIPMENT", qty, qty * unitPrice, qty * item.getStandardCost(), date, Instant.now()));
        return new Result(docNo, after);
    }

    /** 회계가 전표를 거절한 출고는 재고를 되돌린다(보상). 같은 알림이 다시 와도 한 번만 처리한다. */
    @Transactional
    public boolean compensate(JournalRejected r) {
        if (r.eventId() == null || r.docNo() == null) throw new IllegalArgumentException("필수값 없음");
        if (processed.existsById(r.eventId())) return false;
        processed.saveAndFlush(new ProcessedEvent(r.eventId())); // flush 필수: 아래 clearAutomatically UPDATE가 미반영 INSERT를 버린다
        if ("SHIPMENT".equals(r.type())) {
            stocks.increase(r.itemId(), r.qty());
            long after = stocks.findQty(r.itemId()).orElseThrow();
            ledger.save(new StockLedger(r.itemId(), r.qty(), after, "COMPENSATION", r.docNo()));
        }
        return true;
    }
}
