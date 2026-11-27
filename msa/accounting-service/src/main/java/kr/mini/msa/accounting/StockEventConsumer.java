package kr.mini.msa.accounting;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import kr.mini.msa.common.Events;
import kr.mini.msa.common.Events.StockMoved;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
public class StockEventConsumer {
    private final ObjectMapper json;
    private final AccountingService service;

    public StockEventConsumer(ObjectMapper json, AccountingService service) { this.json = json; this.service = service; }

    @KafkaListener(topics = Events.STOCK_TOPIC)
    public void onMessage(String payload) throws JsonProcessingException {
        service.post(json.readValue(payload, StockMoved.class));
    }
}
