package ma.healthnation.pharmacy.entity;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Candidate immutable stock movement for receipts, dispensing, corrections, and returns. */
public record InventoryMovementEntity(
        UUID id,
        String pharmacyCode,
        String medicationSystem,
        String medicationCode,
        InventoryMovementType type,
        BigDecimal quantityDelta,
        String source,
        String externalReference,
        Instant occurredAt) {
}
