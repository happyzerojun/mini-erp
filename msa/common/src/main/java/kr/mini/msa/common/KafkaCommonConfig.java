package kr.mini.msa.common;

import com.fasterxml.jackson.core.JsonProcessingException;
import org.apache.kafka.common.TopicPartition;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.util.backoff.FixedBackOff;

@Configuration
@EnableScheduling
public class KafkaCommonConfig {
    /** 재시도 후에도 실패하거나 재시도해도 소용없는 메시지는 <토픽>.DLT로 보낸다. */
    @Bean
    DefaultErrorHandler kafkaErrorHandler(KafkaOperations<Object, Object> template,
                                          @Value("${msa.kafka.retry-interval-ms:200}") long interval,
                                          @Value("${msa.kafka.retry-max-attempts:3}") long attempts) {
        DefaultErrorHandler h = new DefaultErrorHandler(new DeadLetterPublishingRecoverer(template,
                (rec, ex) -> new TopicPartition(rec.topic() + ".DLT", rec.partition())), new FixedBackOff(interval, attempts));
        h.addNotRetryableExceptions(JsonProcessingException.class, IllegalArgumentException.class);
        return h;
    }
}
