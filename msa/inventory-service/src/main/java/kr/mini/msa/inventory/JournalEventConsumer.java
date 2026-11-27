package kr.mini.msa.inventory;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import kr.mini.msa.common.Events;
import kr.mini.msa.common.Events.JournalRejected;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
public class JournalEventConsumer {
    private final ObjectMapper json;
    private final InventoryService service;

    public JournalEventConsumer(ObjectMapper json, InventoryService service) { this.json = json; this.service = service; }

    @KafkaListener(topics = Events.JOURNAL_TOPIC)
    public void onMessage(String payload) throws JsonProcessingException {
        service.compensate(json.readValue(payload, JournalRejected.class));
    }
}
