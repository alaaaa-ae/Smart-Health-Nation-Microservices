package com.g4.msmdpclinique.config;

import com.g4.msmdpclinique.integration.kafka.DispensationRejected;
import com.g4.msmdpclinique.integration.kafka.TopicBRejected;
import org.apache.kafka.common.TopicPartition;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

/**
 * The error handling shared by our Kafka consumers. Spring Boot builds the consumer and producer factories and
 * the {@code KafkaTemplate} (String keys and values) from {@code spring.kafka.*}; a bean of this type is applied
 * to every listener container.
 *
 * <p>A refused message ({@link DispensationRejected}, {@link TopicBRejected}) goes straight to {@code <topic>.dlq},
 * on the same partition. Any other failure (MongoDB briefly down...) is retried, then also dead-lettered, so that one
 * bad message never blocks the partition.
 */
@Configuration
public class KafkaConfig {

    static final String DEAD_LETTER_SUFFIX = ".dlq";
    private static final long RETRY_INTERVAL_MS = 1_000;
    private static final long RETRIES = 3;

    @Bean
    DefaultErrorHandler kafkaErrorHandler(KafkaOperations<Object, Object> template) {
        DeadLetterPublishingRecoverer deadLetters = new DeadLetterPublishingRecoverer(template,
                (record, failure) -> new TopicPartition(record.topic() + DEAD_LETTER_SUFFIX, record.partition()));
        DefaultErrorHandler handler = new DefaultErrorHandler(deadLetters,
                new FixedBackOff(RETRY_INTERVAL_MS, RETRIES));
        handler.addNotRetryableExceptions(DispensationRejected.class, TopicBRejected.class);
        return handler;
    }
}
