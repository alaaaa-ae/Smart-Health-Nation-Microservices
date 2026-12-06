package ma.healthnation.pharmacy.entity;

import java.time.Instant;
import java.util.UUID;

/** Candidate technical audit event; avoid storing tokens, patient data, or full request payloads. */
public record AuditEventEntity(
        UUID id,
        String actorUid,
        String action,
        String targetType,
        String targetReference,
        String outcome,
        Instant occurredAt) {
}
