package kr.mini.erp.event;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.time.Instant;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 이벤트 한 건을 읽기 모델에 반영한다. 처리 기록과 반영이 한 트랜잭션이라 "반영됐는데 기록 없음"이 생기지 않는다. */
@Service
public class ProjectionService {

    private final ProcessedRepository processed;
    private final SummaryRepository summaries;
    private final Timer e2e;
    private final Counter duplicates;

    public ProjectionService(ProcessedRepository processed, SummaryRepository summaries, MeterRegistry meters) {
        this.processed = processed; this.summaries = summaries;
        this.e2e = Timer.builder("erp.event.e2e").description("업무 확정부터 소비 완료까지")
                .publishPercentiles(0.5, 0.95, 0.99).register(meters);
        this.duplicates = meters.counter("erp.event.duplicates");
    }

    /** @return 이번 호출에서 실제로 반영했으면 true, 이미 처리한 이벤트라 건너뛰었으면 false */
    @Transactional
    public boolean apply(StockMoved ev) {
        if (ev.eventId() == null || ev.eventId().isBlank()) throw new IllegalArgumentException("eventId 없음");
        if (processed.existsById(ev.eventId())) {
            duplicates.increment();
            return false;
        }
        Instant now = Instant.now();
        long latency = Duration.between(ev.occurredAt(), now).toMillis();
        processed.save(new ProcessedEvent(ev.eventId(), now, latency)); // PK 충돌이면 커밋에서 실패 → 재시도 때 위 분기로 건너뜀
        ItemMovementSummary s = summaries.findById(ev.itemId()).orElseGet(() -> new ItemMovementSummary(ev.itemId()));
        s.apply(ev);
        summaries.save(s);
        e2e.record(Duration.ofMillis(latency));
        return true;
    }
}
