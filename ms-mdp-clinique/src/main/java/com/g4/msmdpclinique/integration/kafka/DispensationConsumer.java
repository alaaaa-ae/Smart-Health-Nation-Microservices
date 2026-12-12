package com.g4.msmdpclinique.integration.kafka;

import com.g4.msmdpclinique.service.DispensationService;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Topic C, owned by G2 (DPI_Reference.md §4.6): one topic for private pharmacies and one for public ones. The names
 * are a setting (comma-separated); the default is {@code g2.dispensation.private.completed} and
 * {@code g4.dispensation.public.completed}. Failures are left to propagate: the error handler of
 * {@code KafkaConfig} sends each to the dead-letter topic of the topic it came from.
 */
@Component
public class DispensationConsumer {

    private final DispensationService dispensations;

    public DispensationConsumer(DispensationService dispensations) {
        this.dispensations = dispensations;
    }

    @KafkaListener(topics = "#{'${mdp.kafka.topics.inbound-c}'.split(',')}")
    public void onDispensation(String payload) {
        dispensations.record(payload);
    }
}
