package ma.healthnation.pharmacy.dto;

import java.time.Instant;
import java.util.UUID;
import ma.healthnation.pharmacy.entity.ShortageAvailability;
import ma.healthnation.pharmacy.entity.ShortageStatus;

/** Public response fields for an authorized pharmacy user; internal actor and office IDs are omitted. */
public record ShortageReportResponse(
        UUID id,
        String medicationSystem,
        String medicationCode,
        ShortageAvailability availability,
        ShortageStatus status,
        Instant reportedAt,
        Instant resolvedAt) {
}
