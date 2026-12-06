package ma.healthnation.pharmacy.entity;

import java.math.BigDecimal;
import java.time.Instant;

/** Candidate stock balance for one medication reference at one pharmacy. */
public record InventoryEntity(
        String pharmacyCode,
        String medicationSystem,
        String medicationCode,
        BigDecimal quantityOnHand,
        BigDecimal reorderThreshold,
        String unit,
        Instant updatedAt) {
}
