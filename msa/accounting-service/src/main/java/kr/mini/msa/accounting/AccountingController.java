package kr.mini.msa.accounting;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/accounting")
public class AccountingController {
    private final AccountingService service;
    private final JournalEntryRepository entries;
    private final JournalLineRepository lines;
    /** 실험용 결함 주입: 조회 응답을 이만큼 늦춘다(ms). 운영에서 쓰면 안 된다. */
    private final AtomicLong faultDelayMs = new AtomicLong();

    public AccountingController(AccountingService service, JournalEntryRepository entries, JournalLineRepository lines) {
        this.service = service; this.entries = entries; this.lines = lines;
    }

    @PostMapping("/periods/{ym}/close")
    public Map<String, String> close(@PathVariable String ym) { service.close(ym); return Map.of("ym", ym, "status", "CLOSED"); }

    @GetMapping("/journals/count")
    public Map<String, Object> count() { delay(); return Map.of("entries", entries.count()); }

    @GetMapping("/trial-balance")
    public List<Map<String, Object>> trial() {
        delay();
        return lines.trialBalance().stream().map(r -> Map.<String, Object>of("code", r.getCode(), "debit", r.getDebit(), "credit", r.getCredit())).toList();
    }

    @PostMapping("/admin/fault-delay")
    public Map<String, Long> fault(@RequestParam long ms) { faultDelayMs.set(ms); return Map.of("delayMs", ms); }

    private void delay() {
        long ms = faultDelayMs.get();
        if (ms > 0) try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }
}
