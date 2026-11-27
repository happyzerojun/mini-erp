package kr.mini.msa.inventory;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import kr.mini.msa.common.OutboxRepository;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class InventoryController {
    public record ItemReq(@NotBlank String code, @PositiveOrZero long standardCost) {}
    public record ReceiptReq(@Positive long itemId, @Positive long qty, @Positive long unitCost, LocalDate date) {}
    public record ShipmentReq(@Positive long itemId, @Positive long qty, @Positive long unitPrice, LocalDate date) {}

    private final InventoryService service;
    private final StockRepository stocks;
    private final StockLedgerRepository ledger;
    private final OutboxRepository outbox;

    public InventoryController(InventoryService service, StockRepository stocks, StockLedgerRepository ledger, OutboxRepository outbox) {
        this.service = service; this.stocks = stocks; this.ledger = ledger; this.outbox = outbox;
    }

    @PostMapping("/items")
    public Map<String, Object> item(@Valid @RequestBody ItemReq r) {
        Item i = service.createItem(r.code(), r.standardCost());
        return Map.of("id", i.getId(), "code", i.getCode());
    }

    @PostMapping("/stock/receipts")
    public InventoryService.Result receive(@Valid @RequestBody ReceiptReq r) {
        return service.receive(r.itemId(), r.qty(), r.unitCost(), r.date() == null ? LocalDate.now() : r.date());
    }

    @PostMapping("/stock/shipments")
    public InventoryService.Result ship(@Valid @RequestBody ShipmentReq r) {
        return service.ship(r.itemId(), r.qty(), r.unitPrice(), r.date() == null ? LocalDate.now() : r.date());
    }

    @GetMapping("/stocks/{itemId}")
    public Map<String, Object> stock(@PathVariable Long itemId) {
        long qty = stocks.findQty(itemId).orElseThrow(() -> new Errors.NotFound("재고 없음: " + itemId));
        return Map.of("itemId", itemId, "qty", qty, "ledgerSum", ledger.sumChange(itemId), "outboxPending", outbox.countByPublishedAtIsNull());
    }

    @GetMapping("/stock-ledger")
    public List<StockLedger> ledger(@RequestParam Long itemId) { return ledger.findByItemIdOrderByIdAsc(itemId); }
}
