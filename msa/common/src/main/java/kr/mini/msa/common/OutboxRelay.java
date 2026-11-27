package kr.mini.msa.common;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class OutboxRelay {
    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);
    private final OutboxPublisher publisher;

    public OutboxRelay(OutboxPublisher publisher) { this.publisher = publisher; }

    @Scheduled(fixedDelayString = "${msa.outbox.poll-ms:100}")
    public void poll() {
        try {
            int n;
            do { n = publisher.publishBatch(); } while (n >= publisher.batchSize());
        } catch (Exception e) { log.warn("릴레이 배치 실패(다음 주기에 재시도): {}", e.toString()); }
    }
}
