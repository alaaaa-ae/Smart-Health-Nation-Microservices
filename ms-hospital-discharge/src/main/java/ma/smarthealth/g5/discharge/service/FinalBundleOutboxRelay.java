package ma.smarthealth.g5.discharge.service;

import java.time.Instant;
import java.util.concurrent.TimeUnit;
import ma.smarthealth.g5.discharge.domain.FinalBundleOutbox;
import ma.smarthealth.g5.discharge.repository.FinalBundleOutboxRepository;
import ma.smarthealth.g5.discharge.repository.DischargeWorkflowRepository;
import ma.smarthealth.g5.discharge.domain.DischargeStatus;
import ma.smarthealth.g5.discharge.domain.DischargeStatusTransitionPolicy;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.internals.RecordHeader;
import org.apache.kafka.common.KafkaException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.PageRequest;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** At-least-once outbox relay. Broker outages only retain pending rows for a later retry. */
@Component
@ConditionalOnProperty(name = "discharge.kafka.enabled", havingValue = "true")
public class FinalBundleOutboxRelay {
    private static final Logger LOG = LoggerFactory.getLogger(FinalBundleOutboxRelay.class);
    private static final int BATCH_SIZE = 20;
    private final FinalBundleOutboxRepository outbox;
    private final DischargeWorkflowRepository workflows;
    private final KafkaTemplate<String, String> kafka;
    private final TransactionTemplate transaction;
    private final long sendTimeoutMs;

    public FinalBundleOutboxRelay(FinalBundleOutboxRepository outbox, DischargeWorkflowRepository workflows,
            KafkaTemplate<String, String> kafka,
            PlatformTransactionManager transactionManager,
            @org.springframework.beans.factory.annotation.Value("${discharge.kafka.send-timeout-ms:5000}") long sendTimeoutMs) {
        this.outbox = outbox;
        this.workflows = workflows;
        this.kafka = kafka;
        this.transaction = new TransactionTemplate(transactionManager);
        this.sendTimeoutMs = sendTimeoutMs;
    }

    @Scheduled(fixedDelayString = "${discharge.kafka.relay-delay-ms:1000}")
    public void scheduledPoll() { pollOnce(); }

    /** Sends pending finalized Bundles and persists broker acknowledgements or retry state. */
    public int pollOnce() {
        Integer count = transaction.execute(status -> {
            var pending = outbox.lockPending(PageRequest.of(0, BATCH_SIZE));
            int sent = 0;
            for (FinalBundleOutbox row : pending) {
                try {
                    ProducerRecord<String, String> record = new ProducerRecord<>(
                            row.getTopic(), null, row.getEventId(), row.getPayloadJson());
                    record.headers().add(new RecordHeader("event-id", row.getEventId().getBytes(java.nio.charset.StandardCharsets.UTF_8)));
                    record.headers().add(new RecordHeader("event-type", "g5.discharge.final-bundle.finalized".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
                    record.headers().add(new RecordHeader("schema-version", "1".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
                    record.headers().add(new RecordHeader("content-type", "application/json".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
                    record.headers().add(new RecordHeader("source", "ms-hospital-discharge".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
                    kafka.send(record)
                            .get(sendTimeoutMs, TimeUnit.MILLISECONDS);
                    markPublished(row.getDischargeId());
                    row.setPublishedAt(Instant.now());
                    row.setLastError(null);
                    sent++;
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    recordFailure(row, exception);
                    break;
                } catch (Exception exception) {
                    recordFailure(row, exception);
                }
            }
            outbox.saveAll(pending);
            return sent;
        });
        return count == null ? 0 : count;
    }

    /** Repairs pre-existing rows acknowledged before G5 tracked publication as a workflow status. */
    @Scheduled(fixedDelayString = "${discharge.kafka.reconcile-delay-ms:30000}")
    public void reconcileAcknowledgedRows() {
        transaction.executeWithoutResult(status -> outbox
                .findAcknowledgedWithPendingWorkflow(PageRequest.of(0, BATCH_SIZE))
                .forEach(row -> markPublished(row.getDischargeId())));
    }

    private void markPublished(Long dischargeId) {
        var workflow = workflows.findLockedById(dischargeId)
                .orElseThrow(() -> new IllegalStateException("Outbox references a missing discharge workflow"));
        if (workflow.getStatus() == DischargeStatus.PUBLISHED) return;
        if (workflow.getStatus() != DischargeStatus.WAITING_PUBLICATION
                && workflow.getStatus() != DischargeStatus.WAITING_G4_SYNC) {
            throw new IllegalStateException("Discharge is not waiting for Bundle publication");
        }
        DischargeStatusTransitionPolicy.requireAllowed(workflow.getStatus(), DischargeStatus.PUBLISHED);
        workflow.setStatus(DischargeStatus.PUBLISHED);
        workflows.save(workflow);
    }

    private void recordFailure(FinalBundleOutbox row, Exception exception) {
        row.incrementAttempts();
        Throwable cause = exception.getCause() == null ? exception : exception.getCause();
        // Never include broker exception messages; they can contain record metadata.
        row.setLastError(cause.getClass().getSimpleName());
        LOG.warn("Final Bundle outbox delivery pending: eventId={}, attempts={}, error={}",
                row.getEventId(), row.getAttempts(), cause.getClass().getSimpleName());
    }
}
