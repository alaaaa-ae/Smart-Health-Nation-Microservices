package ma.healthnation.pharmacy.entity;

import java.time.Instant;
import java.util.UUID;

/** Candidate territorial roll-up derived from local shortage reports, not an official decision. */
public record ShortageConsolidationEntity(
        UUID id,
        String territoryCode,
        String medicationSystem,
        String medicationCode,
        int reportingPharmacyCount,
        int outOfStockPharmacyCount,
        Instant periodStart,
        Instant periodEnd,
        String status,
        Instant computedAt) {
}
