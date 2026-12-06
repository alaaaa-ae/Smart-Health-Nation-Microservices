package ma.healthnation.pharmacy.entity;

import java.util.UUID;

/** Catalogue entry with a stable external system/code reference. */
public record MedicationEntity(
        UUID id,
        String system,
        String code,
        String internationalNonproprietaryName,
        String brandName,
        String strength,
        String pharmaceuticalForm,
        String atcCode,
        String dispensingUnit,
        String productClass,
        boolean ordonnanceRequise,
        boolean active) {
}
