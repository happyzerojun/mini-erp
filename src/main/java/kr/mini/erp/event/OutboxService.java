package kr.mini.erp.event;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OutboxService {
    private final OutboxRepository outbox;
    private final ObjectMapper json;

    public OutboxService(OutboxRepository outbox, ObjectMapper json) {
        this.outbox = outbox; this.json = json;
    }

    /** 반드시 업무 트랜잭션 안에서만 호출한다. 업무가 롤백되면 이 행도 같이 사라진다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void add(String type, long itemId, String docNo, long qty, long balanceAfter, Long journalId) {
        String eventId = UUID.randomUUID().toString();
        StockMoved ev = new StockMoved(eventId, docNo, itemId, type.equals(StockMoved.RECEIVED) ? "RECEIPT" : "SHIPMENT",
                qty, balanceAfter, journalId, Instant.now());
        try {
            outbox.save(new OutboxEvent(eventId, type, String.valueOf(itemId), json.writeValueAsString(ev)));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
