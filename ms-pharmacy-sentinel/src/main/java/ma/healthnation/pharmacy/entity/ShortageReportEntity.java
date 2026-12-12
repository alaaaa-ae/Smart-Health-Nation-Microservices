package ma.healthnation.pharmacy.entity;

import java.time.Instant;
import java.util.UUID;

/** Persistence model for one pharmacy's shortage report. */
public record ShortageReportEntity(
        UUID id,
        String pharmacyCode,
        String medicationSystem,
        String medicationCode,
        ShortageAvailability availability,
        ShortageStatus status,
        ShortageSource source,
        String reporterUid,
        Instant reportedAt,
        String resolvedByUid,
        Instant resolvedAt) {
}
