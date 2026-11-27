package kr.mini.msa.common;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OutboxService {
    private final OutboxRepository outbox;
    private final ObjectMapper json;

    public OutboxService(OutboxRepository outbox, ObjectMapper json) { this.outbox = outbox; this.json = json; }

    /** 업무 트랜잭션 안에서만 호출한다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void add(String topic, String key, String eventId, Object payload) {
        try {
            outbox.save(new OutboxEvent(eventId, topic, key, json.writeValueAsString(payload)));
        } catch (JsonProcessingException e) { throw new IllegalStateException(e); }
    }

    public static String newId() { return UUID.randomUUID().toString(); }
}
