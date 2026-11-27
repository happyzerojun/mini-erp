package kr.mini.erp.event;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.*;

@Tag(name = "이벤트(Kafka)", description = "outbox 적체와 이벤트로 만든 읽기 모델 조회")
@RestController
@RequestMapping("/api/events")
public class EventController {
    private final OutboxRepository outbox;
    private final SummaryRepository summaries;
    private final ProcessedRepository processed;

    public EventController(OutboxRepository outbox, SummaryRepository summaries,
                           ProcessedRepository processed, MeterRegistry meters) {
        this.outbox = outbox; this.summaries = summaries; this.processed = processed;
        Gauge.builder("erp.outbox.pending", outbox, OutboxRepository::countByPublishedAtIsNull)
                .description("아직 Kafka로 나가지 않은 이벤트 수").register(meters);
    }

    @Operation(summary = "outbox 적체 건수와 처리 완료 건수")
    @GetMapping("/status")
    public Map<String, Object> status() {
        return Map.of("outboxPending", outbox.countByPublishedAtIsNull(), "outboxTotal", outbox.count(), "processed", processed.count());
    }

    @Operation(summary = "이벤트로 만든 품목별 누적 입출고(읽기 모델)")
    @GetMapping("/summary")
    public List<ItemMovementSummary> summary() { return summaries.findAll(); }
}
