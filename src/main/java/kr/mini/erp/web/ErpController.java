package kr.mini.erp.web;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import kr.mini.erp.accounting.JournalEntry;
import kr.mini.erp.accounting.JournalService;
import kr.mini.erp.accounting.JournalService.TrialBalanceRow;
import kr.mini.erp.accounting.PeriodService;
import kr.mini.erp.audit.AuditLog;
import kr.mini.erp.audit.AuditLogRepository;
import kr.mini.erp.common.ErpExceptions.NotFoundException;
import kr.mini.erp.master.Item;
import kr.mini.erp.master.ItemService;
import kr.mini.erp.stock.*;
import kr.mini.erp.stock.InventoryTx.Result;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class ErpController {
    public record ItemReq(@NotBlank String code, @NotBlank String name, @PositiveOrZero long standardCost) {}
    public record ReceiptReq(@Positive long itemId, @Positive long qty, @Positive long unitCost, LocalDate date) {}
    public record ShipmentReq(@Positive long itemId, @Positive long qty, @Positive long unitPrice, LocalDate date, StockStrategy strategy) {}
    public record ReverseReq(LocalDate date) {}

    private final ItemService itemService;
    private final InventoryService inventory;
    private final StockRepository stocks;
    private final StockLedgerRepository ledger;
    private final JournalService journals;
    private final PeriodService periods;
    private final AuditLogRepository audits;

    public ErpController(ItemService itemService, InventoryService inventory, StockRepository stocks,
                         StockLedgerRepository ledger, JournalService journals, PeriodService periods, AuditLogRepository audits) {
        this.itemService = itemService; this.inventory = inventory; this.stocks = stocks;
        this.ledger = ledger; this.journals = journals; this.periods = periods; this.audits = audits;
    }

    @PostMapping("/items")
    public Map<String, Object> createItem(@Valid @RequestBody ItemReq r) {
        Item i = itemService.create(r.code(), r.name(), r.standardCost());
        return Map.of("id", i.getId(), "code", i.getCode());
    }

    @PostMapping("/stock/receipts")
    public Result receive(@Valid @RequestBody ReceiptReq r) {
        return inventory.receive(r.itemId(), r.qty(), r.unitCost(), r.date() == null ? LocalDate.now() : r.date());
    }

    @PostMapping("/stock/shipments")
    public Result ship(@Valid @RequestBody ShipmentReq r) {
        return inventory.ship(r.itemId(), r.qty(), r.unitPrice(), r.date() == null ? LocalDate.now() : r.date(),
                r.strategy() == null ? StockStrategy.CONDITIONAL : r.strategy());
    }

    @GetMapping("/stocks/{itemId}")
    public Map<String, Object> stock(@PathVariable Long itemId) {
        Stock s = stocks.findByItemId(itemId).orElseThrow(() -> new NotFoundException("재고 없음: " + itemId));
        return Map.of("itemId", itemId, "qty", s.getQty(), "version", s.getVersion(), "ledgerSum", ledger.sumChange(itemId));
    }

    @GetMapping("/stock-ledger")
    public List<StockLedger> ledger(@RequestParam Long itemId) { return ledger.findByItemIdOrderByIdAsc(itemId); }

    @PostMapping("/journal-entries/{id}/reverse")
    public Map<String, Object> reverse(@PathVariable Long id, @RequestBody ReverseReq r) {
        JournalEntry e = journals.reverse(id, r.date() == null ? LocalDate.now() : r.date());
        return Map.of("id", e.getId(), "reversesId", id);
    }

    @PostMapping("/periods/{ym}/close")
    public Map<String, String> close(@PathVariable String ym) {
        periods.close(ym);
        return Map.of("ym", ym, "status", "CLOSED");
    }

    @GetMapping("/reports/trial-balance")
    public List<TrialBalanceRow> trialBalance() { return journals.trialBalance(); }

    @GetMapping("/audit-logs")
    public List<AuditLog> auditLogs() { return audits.findTop100ByOrderByIdDesc(); }
}
