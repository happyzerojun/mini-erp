package kr.mini.erp.event;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "erp.kafka.enabled", havingValue = "true")
public class StockEventConsumer {
    private final ObjectMapper json;
    private final ProjectionService projection;

    public StockEventConsumer(ObjectMapper json, ProjectionService projection) {
        this.json = json; this.projection = projection;
    }

    @KafkaListener(topics = "${erp.kafka.topic}")
    public void onMessage(String payload) throws JsonProcessingException {
        projection.apply(json.readValue(payload, StockMoved.class));
    }
}
