package ma.healthnation.pharmacy.entity;

import java.math.BigDecimal;
import java.time.Instant;

/** Candidate de-identified aggregate; no patient-level sale details belong in this model. */
public record SalesAggregateEntity(
        String territoryCode,
        String medicationSystem,
        String medicationCode,
        Instant periodStart,
        Instant periodEnd,
        BigDecimal quantitySold,
        int contributingPharmacyCount,
        Instant computedAt) {
}
