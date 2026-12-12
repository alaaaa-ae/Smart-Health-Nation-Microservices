package com.g4.msmdpclinique.integration.kafka;

import com.g4.msmdpclinique.service.TopicBIngestionService;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Topic B, owned by G5: finalized discharges. The topic name is a setting; its default is
 * {@code g5.discharge.finalized}. Failures are left to propagate: the error handler of {@code KafkaConfig} sends
 * them to the dead-letter topic and tells G5 they failed.
 */
@Component
public class TopicBConsumer {

    private final TopicBIngestionService ingestion;

    public TopicBConsumer(TopicBIngestionService ingestion) {
        this.ingestion = ingestion;
    }

    @KafkaListener(topics = "${mdp.kafka.topics.inbound-b}")
    public void onDischargeFinalized(String payload) {
        ingestion.ingest(payload);
    }
}
