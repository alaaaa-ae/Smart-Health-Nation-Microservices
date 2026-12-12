package ma.smarthealth.g5.discharge.service;

import ma.smarthealth.g5.discharge.repository.DischargeEventRepository;
import ma.smarthealth.g5.discharge.domain.DischargeStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/** Immediate after-commit attempt plus durable polling recovery after a crash/restart. */
@Component
public class DischargeBundlePreparationListener {
    private static final Logger LOG = LoggerFactory.getLogger(DischargeBundlePreparationListener.class);
    private final DischargeFinalBundleService bundles;
    private final DischargeEventRepository events;

    public DischargeBundlePreparationListener(DischargeFinalBundleService bundles, DischargeEventRepository events) {
        this.bundles = bundles;
        this.events = events;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onDepartureConfirmed(DepartureConfirmedG5Event event) {
        attempt(event.dischargeId());
    }

    @Scheduled(fixedDelayString = "${discharge.bundle.retry-delay-ms:30000}")
    public void retryPending() {
        events.findAllByEventTypeAndDischarge_StatusInAndDischarge_FinalBundleJsonIsNullOrderByCreatedAtAscIdAsc(
                        "DEPARTURE_CONFIRMED_G5",
                        java.util.List.of(DischargeStatus.WAITING_PUBLICATION, DischargeStatus.WAITING_G4_SYNC),
                        PageRequest.of(0, 100))
                .forEach(event -> attempt(event.getDischarge().getId()));
    }

    private void attempt(long dischargeId) {
        try {
            bundles.prepareAfterDeparture(dischargeId);
        } catch (RuntimeException exception) {
            // Departure has committed; failures keep WAITING_PUBLICATION and are retried from the durable event.
            LOG.warn("Final discharge Bundle preparation remains pending for workflow {} ({})",
                    dischargeId, exception.getClass().getSimpleName());
        }
    }
}
