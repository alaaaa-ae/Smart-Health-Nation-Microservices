package com.g4.msmdpclinique.fhir.mapper;

import com.g4.msmdpclinique.entity.Consultation;
import com.g4.msmdpclinique.web.BadRequestException;
import com.g4.msmdpclinique.web.dto.fhir.FhirObservation;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import static com.g4.msmdpclinique.fhir.mapper.FhirValues.PATIENT_REFERENCE;
import static com.g4.msmdpclinique.fhir.mapper.FhirValues.instant;
import static com.g4.msmdpclinique.fhir.mapper.FhirValues.isBlank;
import static com.g4.msmdpclinique.fhir.mapper.FhirValues.referencedId;

/**
 * FHIR Observation to an entry of {@code consultation.observations[]}. The read
 * direction belongs here too.
 */
@Component
public class ObservationMapper {

    private static final Set<String> CATEGORIES = Set.of("vital-signs", "laboratory", "exam");
    private static final Pattern ENCOUNTER_REFERENCE = Pattern.compile("Encounter/([A-Za-z0-9.-]{1,64})");

    public void requireObservation(FhirObservation observation) {
        if (!"Observation".equals(observation.resourceType())) {
            throw new BadRequestException("resourceType doit valoir « Observation ».");
        }
    }

    public String encounterId(FhirObservation observation) {
        return referencedId(observation.encounter() == null ? null : observation.encounter().reference(),
                ENCOUNTER_REFERENCE, "encounter.reference", "Encounter/{id}");
    }

    public String patientId(FhirObservation observation) {
        return referencedId(observation.subject() == null ? null : observation.subject().reference(),
                PATIENT_REFERENCE, "subject.reference", "Patient/{id}");
    }

    /**
     * The result has no id yet: it depends on the entries already stored on the
     * consultation.
     */
    public Consultation.Observation fromFhir(FhirObservation observation) {
        requireObservation(observation);
        // No status is stored, so anything but "final" (e.g. entered-in-error) would be
        // silently lost.
        if (observation.status() != null && !"final".equals(observation.status())) {
            throw new BadRequestException("status doit être absent ou valoir final.");
        }
        FhirObservation.Coding category = firstCoding(observation.category() == null
                || observation.category().isEmpty() ? null : observation.category().get(0));
        if (category == null || category.code() == null || !CATEGORIES.contains(category.code())) {
            throw new BadRequestException("category.coding.code doit valoir vital-signs, laboratory ou exam.");
        }
        FhirObservation.Coding code = firstCoding(observation.code());
        if (code == null || isBlank(code.code())) {
            throw new BadRequestException("code.coding.code (LOINC) est obligatoire.");
        }
        String display = isBlank(code.display()) ? observation.code().text() : code.display();
        if (isBlank(display)) {
            throw new BadRequestException("code.coding.display ou code.text est obligatoire.");
        }
        if (observation.effectiveDateTime() == null) {
            throw new BadRequestException("effectiveDateTime est obligatoire.");
        }
        Instant dateTime = instant(observation.effectiveDateTime(), "effectiveDateTime");

        FhirObservation.Quantity quantity = observation.valueQuantity();
        if ((quantity == null) == (observation.valueString() == null)) {
            throw new BadRequestException("La requête doit contenir soit valueQuantity, soit valueString.");
        }
        Object value = quantity == null ? text(observation.valueString()) : number(quantity);
        String unit = quantity == null ? null : quantity.unit() != null ? quantity.unit() : quantity.code();
        return new Consultation.Observation(null, code.code(), display, category.code(), value, unit, dateTime);
    }

    /**
     * The stored entry as returned after a create. It differs from {@link #toFhir},
     * the read projection: no LOINC {@code system}, and the date is formatted
     * differently.
     */
    public FhirObservation toFhirSummary(Consultation.Observation observation, String consultationId,
            String patientId) {
        Object value = observation.value();
        return new FhirObservation("Observation", observation.id(), "final",
                List.of(new FhirObservation.CodeableConcept(
                        List.of(new FhirObservation.Coding(null, observation.category(), null)), null)),
                new FhirObservation.CodeableConcept(
                        List.of(new FhirObservation.Coding(null, observation.code(), observation.display())), null),
                new FhirObservation.Reference("Patient/" + patientId),
                new FhirObservation.Reference("Encounter/" + consultationId),
                observation.dateTime().toString(),
                value instanceof Number number
                        ? new FhirObservation.Quantity(number, null, observation.unit(), null)
                        : null,
                value instanceof String string ? string : null);
    }

    private static String text(String value) {
        if (value.isBlank()) {
            throw new BadRequestException("valueString ne peut pas être vide.");
        }
        return value;
    }

    /**
     * Only the numeric types MongoDB stores as numbers: a BigInteger or an infinite
     * double is refused.
     */
    private static Number number(FhirObservation.Quantity quantity) {
        Number value = quantity.value();
        boolean storable = value instanceof Integer || value instanceof Long
                || value instanceof Double decimal && Double.isFinite(decimal);
        if (!storable) {
            throw new BadRequestException("valueQuantity.value doit être un nombre.");
        }
        if (quantity.comparator() != null) {
            throw new BadRequestException(
                    "valueQuantity.comparator n'est pas pris en charge : utiliser valueString (ex. « <5 »).");
        }
        return value;
    }

    private static FhirObservation.Coding firstCoding(FhirObservation.CodeableConcept concept) {
        return concept == null || concept.coding() == null || concept.coding().isEmpty()
                ? null
                : concept.coding().get(0);
    }

    public FhirObservation toFhir(Consultation.Observation observation, String patientId, String encounterId) {
        Object value = observation.value();
        FhirObservation.Quantity quantity = value instanceof Number number
                ? new FhirObservation.Quantity(number, null, observation.unit(), null)
                : null;
        String valueString = value instanceof Number ? null : (value == null ? null : value.toString());

        return new FhirObservation(
                "Observation",
                observation.id(),
                "final",
                observation.category() == null ? null
                        : List.of(new FhirObservation.CodeableConcept(
                                List.of(new FhirObservation.Coding(null, observation.category(), null)), null)),
                new FhirObservation.CodeableConcept(
                        List.of(new FhirObservation.Coding("http://loinc.org", observation.code(),
                                observation.display())),
                        null),
                patientId == null ? null : new FhirObservation.Reference("Patient/" + patientId),
                encounterId == null ? null : new FhirObservation.Reference("Encounter/" + encounterId),
                FhirMappingSupport.formatInstant(observation.dateTime()),
                quantity,
                valueString);
    }
}
