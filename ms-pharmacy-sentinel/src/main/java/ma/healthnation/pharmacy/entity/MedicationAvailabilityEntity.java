package ma.healthnation.pharmacy.entity;

import java.time.Instant;

/** Candidate observed availability; distinct from a shortage report, which is a pharmacist declaration. */
public record MedicationAvailabilityEntity(
        String pharmacyCode,
        String medicationSystem,
        String medicationCode,
        AvailabilityState state,
        String source,
        Instant observedAt) {
}
