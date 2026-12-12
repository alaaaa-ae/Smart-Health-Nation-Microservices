package ma.smarthealth.g5.discharge.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import ma.smarthealth.g5.discharge.domain.DischargeStatus;
import ma.smarthealth.g5.discharge.domain.DischargeWorkflow;
import ma.smarthealth.g5.discharge.domain.FinalBundleOutbox;
import ma.smarthealth.g5.discharge.repository.FinalBundleOutboxRepository;
import ma.smarthealth.g5.discharge.repository.DischargeWorkflowRepository;
import org.apache.kafka.common.KafkaException;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Pageable;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.SimpleTransactionStatus;

class FinalBundleOutboxRelayTest {
    private final FinalBundleOutboxRepository outbox = mock(FinalBundleOutboxRepository.class);
    private final DischargeWorkflowRepository workflows = mock(DischargeWorkflowRepository.class);
    @SuppressWarnings("unchecked")
    private final KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
    private final PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
    private final FinalBundleOutbox row = new FinalBundleOutbox("g5-discharge-77-finalized-v1", 77L,
            "g5.discharge.finalized", "{\"eventType\":\"g5.discharge.final-bundle.finalized\",\"bundle\":{\"resourceType\":\"Bundle\"}}");
    private final DischargeWorkflow workflow = workflow();
    private final FinalBundleOutboxRelay relay = new FinalBundleOutboxRelay(outbox, workflows, kafka, transactions, 100);

    @BeforeEach
    void transactionIsAvailable() throws Exception {
        when(transactions.getTransaction(any(TransactionDefinition.class))).thenReturn(new SimpleTransactionStatus());
        when(outbox.lockPending(any(Pageable.class))).thenReturn(List.of(row));
        when(workflows.findLockedById(77L)).thenReturn(Optional.of(workflow));
    }

    @Test
    void publishesOnlyStoredFinalBundleWithStableTopicAndDeduplicationKey() {
        when(kafka.send(any(ProducerRecord.class)))
                .thenReturn(CompletableFuture.completedFuture(null));

        assertThat(relay.pollOnce()).isEqualTo(1);

        assertThat(row.getPublishedAt()).isNotNull();
        assertThat(row.getAttempts()).isZero();
        assertThat(workflow.getStatus()).isEqualTo(DischargeStatus.PUBLISHED);
        var captor = org.mockito.ArgumentCaptor.forClass(ProducerRecord.class);
        verify(kafka).send(captor.capture());
        var record = captor.getValue();
        assertThat(record.topic()).isEqualTo("g5.discharge.finalized");
        assertThat(record.key()).isEqualTo(row.getEventId());
        assertThat(record.value()).isEqualTo(row.getPayloadJson());
        assertThat(new String(record.headers().lastHeader("event-id").value())).isEqualTo(row.getEventId());
        assertThat(new String(record.headers().lastHeader("event-type").value())).isEqualTo("g5.discharge.final-bundle.finalized");
        assertThat(new String(record.headers().lastHeader("schema-version").value())).isEqualTo("1");
        assertThat(new String(record.headers().lastHeader("content-type").value())).isEqualTo("application/json");
        assertThat(new String(record.headers().lastHeader("source").value())).isEqualTo("ms-hospital-discharge");
        verify(outbox).saveAll(List.of(row));
    }

    @Test
    void brokerFailureLeavesDurableRetryAndNextAcknowledgementPublishesSameEventKey() {
        when(kafka.send(any(ProducerRecord.class)))
                .thenReturn(CompletableFuture.failedFuture(new KafkaException("broker unavailable")))
                .thenReturn(CompletableFuture.completedFuture(null));

        assertThat(relay.pollOnce()).isZero();
        assertThat(row.getPublishedAt()).isNull();
        assertThat(row.getAttempts()).isEqualTo(1);
        assertThat(row.getLastError()).isEqualTo("KafkaException");
        assertThat(workflow.getStatus()).isEqualTo(DischargeStatus.WAITING_PUBLICATION);

        assertThat(relay.pollOnce()).isEqualTo(1);
        assertThat(row.getPublishedAt()).isNotNull();
        assertThat(row.getAttempts()).isEqualTo(1);
        assertThat(workflow.getStatus()).isEqualTo(DischargeStatus.PUBLISHED);
        var records = org.mockito.ArgumentCaptor.forClass(ProducerRecord.class);
        verify(kafka, org.mockito.Mockito.times(2)).send(records.capture());
        assertThat(records.getAllValues()).allSatisfy(record -> {
            assertThat(record.key()).isEqualTo(row.getEventId());
            assertThat(record.value()).isEqualTo(row.getPayloadJson());
        });
    }

    private DischargeWorkflow workflow() {
        var value = new DischargeWorkflow();
        value.setId(77L);
        value.setStatus(DischargeStatus.WAITING_PUBLICATION);
        return value;
    }
}
