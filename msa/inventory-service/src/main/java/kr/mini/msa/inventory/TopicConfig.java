package kr.mini.msa.inventory;

import kr.mini.msa.common.Events;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

@Configuration
public class TopicConfig {
    @Bean NewTopic stockTopic() { return TopicBuilder.name(Events.STOCK_TOPIC).partitions(3).replicas(1).build(); }
    @Bean NewTopic journalTopic() { return TopicBuilder.name(Events.JOURNAL_TOPIC).partitions(3).replicas(1).build(); }
    @Bean NewTopic journalDlt() { return TopicBuilder.name(Events.JOURNAL_TOPIC + ".DLT").partitions(3).replicas(1).build(); }
}
