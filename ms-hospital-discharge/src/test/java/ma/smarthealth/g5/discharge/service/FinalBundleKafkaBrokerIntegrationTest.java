package ma.smarthealth.g5.discharge.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import ma.smarthealth.g5.discharge.domain.FinalBundleOutbox;
import ma.smarthealth.g5.discharge.domain.DischargeStatus;
import ma.smarthealth.g5.discharge.domain.DischargeWorkflow;
import ma.smarthealth.g5.discharge.repository.FinalBundleOutboxRepository;
import ma.smarthealth.g5.discharge.repository.DischargeWorkflowRepository;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.data.domain.Pageable;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.SimpleTransactionStatus;

class FinalBundleKafkaBrokerIntegrationTest {
    @Test
    void publishesAndCanReplayTheSameFinalBundleToARealBroker() throws Exception {
        String bootstrap = System.getenv("G5_KAFKA_IT_BOOTSTRAP");
        Assumptions.assumeTrue(bootstrap != null && !bootstrap.isBlank(),
                "Set G5_KAFKA_IT_BOOTSTRAP to run against an isolated real Kafka broker");
        String topic = "g5.discharge.finalized.it." + UUID.randomUUID().toString().replace("-", "");
        String eventId = "g5-discharge-900001-finalized-v1";
        String payload = """
                {"eventId":"g5-discharge-900001-finalized-v1","eventType":"g5.discharge.final-bundle.finalized","schemaVersion":1,"occurredAt":"2026-12-09T12:00:00Z","dischargeId":900001,"bundle":{"resourceType":"Bundle","type":"collection","id":"g5-discharge-900001","entry":[]}}
                """.trim();
        try (AdminClient admin = AdminClient.create(Map.of("bootstrap.servers", bootstrap))) {
            admin.createTopics(List.of(new NewTopic(topic, 1, (short) 1))).all().get(15, TimeUnit.SECONDS);
        }

        var row = new FinalBundleOutbox(eventId, 900001L, topic, payload);
        var outbox = mock(FinalBundleOutboxRepository.class);
        when(outbox.lockPending(any(Pageable.class))).thenReturn(List.of(row));
        var workflow = new DischargeWorkflow();
        workflow.setId(900001L);
        workflow.setStatus(DischargeStatus.WAITING_PUBLICATION);
        var workflows = mock(DischargeWorkflowRepository.class);
        when(workflows.findLockedById(900001L)).thenReturn(java.util.Optional.of(workflow));
        var tx = mock(PlatformTransactionManager.class);
        when(tx.getTransaction(any(TransactionDefinition.class))).thenReturn(new SimpleTransactionStatus());
        var producerFactory = new DefaultKafkaProducerFactory<String, String>(Map.of(
                ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrap,
                ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class,
                ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class,
                ProducerConfig.ACKS_CONFIG, "all",
                ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, true));
        var template = new KafkaTemplate<>(producerFactory);
        var relay = new FinalBundleOutboxRelay(outbox, workflows, template, tx, 10000);
        var consumerProperties = Map.<String, Object>of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrap,
                ConsumerConfig.GROUP_ID_CONFIG, "g5-readiness-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest",
                ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false,
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        try (var consumer = new KafkaConsumer<String, String>(consumerProperties)) {
            consumer.subscribe(List.of(topic));
            assertThat(relay.pollOnce()).isEqualTo(1);
            assertThat(workflow.getStatus()).isEqualTo(DischargeStatus.PUBLISHED);
            var first = receive(consumer);
            assertThat(first.topic()).isEqualTo(topic);
            assertThat(first.key()).isEqualTo(eventId);
            assertThat(first.value()).isEqualTo(payload);
            assertThat(new String(first.headers().lastHeader("event-id").value())).isEqualTo(eventId);
            assertThat(new String(first.headers().lastHeader("event-type").value()))
                    .isEqualTo("g5.discharge.final-bundle.finalized");
            assertThat(new String(first.headers().lastHeader("schema-version").value())).isEqualTo("1");
            assertThat(new String(first.headers().lastHeader("content-type").value())).isEqualTo("application/json");
            assertThat(new String(first.headers().lastHeader("source").value())).isEqualTo("ms-hospital-discharge");

            // Model the crash window after broker acknowledgement but before the outbox DB commit.
            row.setPublishedAt(null);
            workflow.setStatus(DischargeStatus.WAITING_PUBLICATION);
            var restartedRelay = new FinalBundleOutboxRelay(outbox, workflows, template, tx, 10000);
            assertThat(restartedRelay.pollOnce()).isEqualTo(1);
            assertThat(workflow.getStatus()).isEqualTo(DischargeStatus.PUBLISHED);
            var duplicate = receive(consumer);
            assertThat(duplicate.key()).isEqualTo(first.key());
            assertThat(duplicate.value()).isEqualTo(first.value());
        } finally {
            template.destroy();
            try (AdminClient admin = AdminClient.create(Map.of("bootstrap.servers", bootstrap))) {
                admin.deleteTopics(List.of(topic)).all().get(15, TimeUnit.SECONDS);
            }
        }
    }

    private org.apache.kafka.clients.consumer.ConsumerRecord<String, String> receive(
            KafkaConsumer<String, String> consumer) {
        long deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();
        while (System.nanoTime() < deadline) {
            var records = consumer.poll(Duration.ofMillis(250));
            if (!records.isEmpty()) return records.iterator().next();
        }
        throw new AssertionError("No Kafka record received within 15 seconds");
    }
}
