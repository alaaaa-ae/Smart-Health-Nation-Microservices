package ma.healthnation.pharmacy.entity;

import java.time.Instant;
import java.util.UUID;

/** Candidate outbox delivery state; recipients are referenced through their owning service. */
public record NotificationDeliveryEntity(
        UUID id,
        String recipientReference,
        String channel,
        String eventType,
        String status,
        int attemptCount,
        Instant createdAt,
        Instant deliveredAt) {
}
