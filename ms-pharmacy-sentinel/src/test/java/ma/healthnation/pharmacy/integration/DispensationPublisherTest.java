package ma.healthnation.pharmacy.integration;

import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

import ma.healthnation.pharmacy.repository.DispensationOutboxRepository;
import ma.healthnation.pharmacy.repository.DispensationOutboxRepository.Event;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import static org.mockito.Mockito.*;

class DispensationPublisherTest {
    private final DispensationOutboxRepository outbox = mock(DispensationOutboxRepository.class);
    private final TransactionTemplate tx = mock(TransactionTemplate.class);
    @SuppressWarnings("unchecked")
    private final KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
    private final String topic = "g2.dispensation.completed";
    private final Event event = new Event(UUID.randomUUID(), "pres-108", "{}");

    @Test
    void usesPrescriptionKeyAndMarksOnlyAnAcknowledgedEventAsPublished() {
        prepare();
        var future = CompletableFuture.completedFuture(
                (org.springframework.kafka.support.SendResult<String, String>) null);
        when(kafka.send(topic, event.prescriptionRef(), event.payload())).thenReturn(future);

        new DispensationPublisher(outbox, tx, kafka, topic).publishPending();

        verify(kafka).send(topic, "pres-108", "{}");
        verify(outbox).markPublished(event.id());
        verify(outbox, never()).defer(any());
    }

    @Test
    void defersDeliveryFailureForRetry() {
        prepare();
        when(kafka.send(topic, event.prescriptionRef(), event.payload()))
                .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("broker unavailable")));

        new DispensationPublisher(outbox, tx, kafka, topic).publishPending();

        verify(outbox).defer(event.id());
        verify(outbox, never()).markPublished(any());
    }

    private void prepare() {
        when(outbox.lockNext()).thenReturn(Optional.of(event));
        doAnswer(call -> {
            call.<Consumer<TransactionStatus>>getArgument(0).accept(null);
            return null;
        }).when(tx).executeWithoutResult(any());
    }
}
