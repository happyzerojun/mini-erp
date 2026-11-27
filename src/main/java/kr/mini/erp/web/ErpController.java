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
import kr.mini.erp.batch.MonthCloseService;
import kr.mini.erp.stock.*;
import kr.mini.erp.stock.InventoryTx.Result;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.*;

@Tag(name = "미니 ERP", description = "가상 데이터 학습용 API. 재고 409, 마감 423, 차대 불일치 422")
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
    private final IntegrityService integrity;
    private final MonthCloseService monthClose;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;

    public ErpController(ItemService itemService, InventoryService inventory, StockRepository stocks,
                         StockLedgerRepository ledger, JournalService journals, PeriodService periods, AuditLogRepository audits,
                         IntegrityService integrity, MonthCloseService monthClose, org.springframework.jdbc.core.JdbcTemplate jdbc) {
        this.integrity = integrity; this.monthClose = monthClose; this.jdbc = jdbc;
        this.itemService = itemService; this.inventory = inventory; this.stocks = stocks;
        this.ledger = ledger; this.journals = journals; this.periods = periods; this.audits = audits;
    }

    @Operation(summary = "품목 등록(재고 행도 같이 생성)")
    @PostMapping("/items")
    public Map<String, Object> createItem(@Valid @RequestBody ItemReq r) {
        Item i = itemService.create(r.code(), r.name(), r.standardCost());
        return Map.of("id", i.getId(), "code", i.getCode());
    }

    @Operation(summary = "입고: 재고 증가 + 수불 + 입고 전표 + 감사 로그를 한 트랜잭션으로")
    @PostMapping("/stock/receipts")
    public Result receive(@Valid @RequestBody ReceiptReq r) {
        return inventory.receive(r.itemId(), r.qty(), r.unitCost(), r.date() == null ? LocalDate.now() : r.date());
    }

    @Operation(summary = "출고: strategy = CONDITIONAL(기본) | OPTIMISTIC | PESSIMISTIC | NAIVE(비교용, 운영 금지)")
    @PostMapping("/stock/shipments")
    public Result ship(@Valid @RequestBody ShipmentReq r) {
        return inventory.ship(r.itemId(), r.qty(), r.unitPrice(), r.date() == null ? LocalDate.now() : r.date(),
                r.strategy() == null ? StockStrategy.CONDITIONAL : r.strategy());
    }

    @Operation(summary = "현재고와 수불 합계")
    @GetMapping("/stocks/{itemId}")
    public Map<String, Object> stock(@PathVariable Long itemId) {
        Stock s = stocks.findByItemId(itemId).orElseThrow(() -> new NotFoundException("재고 없음: " + itemId));
        return Map.of("itemId", itemId, "qty", s.getQty(), "version", s.getVersion(), "ledgerSum", ledger.sumChange(itemId));
    }

    @Operation(summary = "수불 이력")
    @GetMapping("/stock-ledger")
    public List<StockLedger> ledger(@RequestParam Long itemId) { return ledger.findByItemIdOrderByIdAsc(itemId); }

    @Operation(summary = "역분개 전표 생성(원전표는 수정하지 않음)")
    @PostMapping("/journal-entries/{id}/reverse")
    public Map<String, Object> reverse(@PathVariable Long id, @RequestBody ReverseReq r) {
        JournalEntry e = journals.reverse(id, r.date() == null ? LocalDate.now() : r.date());
        return Map.of("id", e.getId(), "reversesId", id);
    }

    @Operation(summary = "월 마감(예: 2026-11). 이후 해당 월 쓰기는 423")
    @PostMapping("/periods/{ym}/close")
    public Map<String, String> close(@PathVariable String ym) {
        periods.close(ym);
        return Map.of("ym", ym, "status", "CLOSED");
    }

    public record MonthCloseReq(@NotBlank String ym, String mode, @Positive Integer chunkSize, Integer attempt) {}

    @Operation(summary = "월 마감 배치 실행(스냅샷 → 검증 → 기간 마감). 같은 ym·attempt를 다시 보내면 409")
    @PostMapping("/batch/month-close")
    public MonthCloseService.Outcome monthClose(@Valid @RequestBody MonthCloseReq r) {
        return monthClose.run(r.ym(), r.mode() == null ? "AGGREGATE" : r.mode(),
                r.chunkSize() == null ? 1000 : r.chunkSize(), r.attempt() == null ? 0 : r.attempt());
    }

    @Operation(summary = "월말 재고 스냅샷 요약(행 수, 합)")
    @GetMapping("/batch/snapshots/{ym}")
    public Map<String, Object> snapshots(@PathVariable String ym) {
        return jdbc.queryForMap("select count(*) as rows_count, coalesce(sum(closing_qty), 0) as total_qty from stock_snapshot where ym = ?", ym);
    }

    @Operation(summary = "시산표(계정별 차변·대변 합)")
    @GetMapping("/reports/trial-balance")
    public List<TrialBalanceRow> trialBalance() { return journals.trialBalance(); }

    @Operation(summary = "감사 로그 최근 100건")
    @GetMapping("/audit-logs")
    public List<AuditLog> auditLogs() { return audits.findTop100ByOrderByIdDesc(); }

    @Operation(summary = "정합성 점검: 현재고≠수불합 품목, 차대 불일치 전표")
    @GetMapping("/reports/integrity")
    public Map<String, Object> integrity() {
        return Map.of("stockMismatches", integrity.stockMismatches(), "unbalancedEntries", integrity.unbalancedEntries());
    }
}
