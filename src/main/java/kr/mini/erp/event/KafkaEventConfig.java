package kr.mini.erp.event;

import com.fasterxml.jackson.core.JsonProcessingException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.util.backoff.FixedBackOff;

@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "erp.kafka.enabled", havingValue = "true")
public class KafkaEventConfig {

    @Bean
    org.apache.kafka.clients.admin.NewTopic stockEventsTopic(@Value("${erp.kafka.topic}") String topic,
                                                             @Value("${erp.kafka.partitions}") int partitions) {
        return TopicBuilder.name(topic).partitions(partitions).replicas(1).build();
    }

    /** DLT는 원 토픽과 같은 파티션 번호로 보내므로 파티션 수를 맞춘다. */
    @Bean
    org.apache.kafka.clients.admin.NewTopic stockEventsDlt(@Value("${erp.kafka.topic}") String topic,
                                                           @Value("${erp.kafka.partitions}") int partitions) {
        return TopicBuilder.name(topic + ".DLT").partitions(partitions).replicas(1).build();
    }

    /** 재시도 N회 뒤에도 실패하거나, 재시도해도 소용없는 오류(파싱·필수값 누락)는 곧바로 DLT로 보낸다. */
    @Bean
    DefaultErrorHandler kafkaErrorHandler(KafkaOperations<Object, Object> template,
                                          @Value("${erp.kafka.retry-interval-ms}") long interval,
                                          @Value("${erp.kafka.retry-max-attempts}") long attempts) {
        DefaultErrorHandler h = new DefaultErrorHandler(new DeadLetterPublishingRecoverer(template,
                (rec, ex) -> new org.apache.kafka.common.TopicPartition(rec.topic() + ".DLT", rec.partition())), new FixedBackOff(interval, attempts));
        h.addNotRetryableExceptions(JsonProcessingException.class, IllegalArgumentException.class);
        return h;
    }
}
