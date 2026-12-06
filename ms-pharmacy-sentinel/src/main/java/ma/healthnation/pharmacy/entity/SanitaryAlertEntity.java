package ma.healthnation.pharmacy.entity;

import java.time.Instant;
import java.util.UUID;

/** Candidate internally reviewed sanitary alert; publication state is tracked separately. */
public record SanitaryAlertEntity(
        UUID id,
        String title,
        String description,
        String severity,
        String status,
        String territoryCode,
        Instant validFrom,
        Instant validUntil,
        String createdByUid,
        Instant createdAt) {
}
