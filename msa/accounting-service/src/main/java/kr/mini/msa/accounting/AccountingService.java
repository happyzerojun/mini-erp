package kr.mini.msa.accounting;

import java.util.List;
import kr.mini.msa.common.Events;
import kr.mini.msa.common.Events.JournalRejected;
import kr.mini.msa.common.Events.StockMoved;
import kr.mini.msa.common.OutboxService;
import kr.mini.msa.common.ProcessedEvent;
import kr.mini.msa.common.ProcessedRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 재고 이벤트를 받아 전표를 만든다. 마감된 달이면 전표 대신 거절 알림을 outbox에 남긴다. */
@Service
public class AccountingService {
    private final ProcessedRepository processed;
    private final AccountingPeriodRepository periods;
    private final JournalEntryRepository entries;
    private final JournalLineRepository lines;
    private final OutboxService outbox;

    public AccountingService(ProcessedRepository processed, AccountingPeriodRepository periods,
                             JournalEntryRepository entries, JournalLineRepository lines, OutboxService outbox) {
        this.processed = processed; this.periods = periods; this.entries = entries; this.lines = lines; this.outbox = outbox;
    }

    /** @return 전표를 만들었으면 true, 중복이거나 거절했으면 false */
    @Transactional
    public boolean post(StockMoved ev) {
        if (ev.eventId() == null || ev.docNo() == null || ev.date() == null) throw new IllegalArgumentException("필수값 없음");
        if (processed.existsById(ev.eventId())) return false;
        processed.save(new ProcessedEvent(ev.eventId()));

        String ym = ev.date().toString().substring(0, 7);
        if (periods.findById(ym).map(AccountingPeriod::isClosed).orElse(false)) {
            String id = OutboxService.newId();
            outbox.add(Events.JOURNAL_TOPIC, String.valueOf(ev.itemId()), id,
                    new JournalRejected(id, ev.docNo(), ev.itemId(), ev.type(), ev.qty(), "마감된 기간 " + ym));
            return false;
        }
        JournalEntry e = entries.save(new JournalEntry(ev.docNo(), ev.date(), ev.type()));
        long id = e.getId();
        if ("RECEIPT".equals(ev.type())) {
            lines.saveAll(List.of(new JournalLine(id, "1100", ev.amount(), 0), new JournalLine(id, "2100", 0, ev.amount())));
        } else {
            lines.save(new JournalLine(id, "1200", ev.amount(), 0));
            lines.save(new JournalLine(id, "4100", 0, ev.amount()));
            if (ev.cost() > 0) {
                lines.save(new JournalLine(id, "5100", ev.cost(), 0));
                lines.save(new JournalLine(id, "1100", 0, ev.cost()));
            }
        }
        return true;
    }

    @Transactional
    public void close(String ym) {
        AccountingPeriod p = periods.findById(ym).orElseGet(() -> new AccountingPeriod(ym, false));
        p.close();
        periods.save(p);
    }
}
