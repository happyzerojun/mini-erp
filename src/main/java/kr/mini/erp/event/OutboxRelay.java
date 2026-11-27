package kr.mini.erp.event;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 폴링으로 outbox를 비운다. 배치가 가득 차 있으면 쉬지 않고 이어서 돈다. */
@Component
@ConditionalOnProperty(name = "erp.kafka.enabled", havingValue = "true")
public class OutboxRelay {
    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);
    private final OutboxPublisher publisher;

    public OutboxRelay(OutboxPublisher publisher) { this.publisher = publisher; }

    @Scheduled(fixedDelayString = "${erp.outbox.poll-ms}")
    public void poll() {
        try {
            int n;
            do { n = publisher.publishBatch(); } while (n >= publisher.batchSize());
        } catch (Exception e) {
            log.warn("outbox 릴레이 배치 실패(다음 주기에 재시도): {}", e.toString());
        }
    }
}
