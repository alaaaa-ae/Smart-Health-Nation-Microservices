package com.g4.msmdpclinique.fhir.mapper;

import com.g4.msmdpclinique.entity.Consultation;
import com.g4.msmdpclinique.web.BadRequestException;
import com.g4.msmdpclinique.web.dto.fhir.FhirEncounter;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.g4.msmdpclinique.fhir.mapper.FhirValues.PATIENT_REFERENCE;
import static com.g4.msmdpclinique.fhir.mapper.FhirValues.instant;
import static com.g4.msmdpclinique.fhir.mapper.FhirValues.isBlank;
import static com.g4.msmdpclinique.fhir.mapper.FhirValues.referencedId;

/** FHIR Encounter to the internal Consultation. The read direction belongs here too. */
@Component
public class EncounterMapper {

    /** A new encounter has no doctor yet, so it cannot already be finished or cancelled. */
    private static final Set<String> STATUSES_ON_CREATE = Set.of("planned", "arrived", "in-progress");
    private static final Set<String> STATUSES = Set.of("planned", "arrived", "in-progress", "finished", "cancelled");
    private static final Set<String> CLASSES = Set.of("AMB", "IMP", "EMER");
    private static final Pattern ORGANIZATION = Pattern.compile("Organization/([A-Za-z0-9.-]{1,64})");
    private static final Pattern PRACTITIONER = Pattern.compile("Practitioner/(INPE\\d{9})");
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9.-]{1,64}");
    private static final String INPE_SYSTEM = "urn:ma:inpe";

    /** For audit entries: a caller-supplied id is only recorded when it is shaped like a FHIR id. */
    public static String idOrNull(String value) {
        return value != null && ID.matcher(value).matches() ? value : null;
    }

    public String patientId(FhirEncounter encounter) {
        return referencedId(referenceOf(encounter.subject()), PATIENT_REFERENCE, "subject.reference",
                "Patient/{id}");
    }

    public String organizationId(FhirEncounter encounter) {
        return referencedId(referenceOf(encounter.serviceProvider()), ORGANIZATION, "serviceProvider.reference",
                "Organization/{id}");
    }

    /**
     * The read projection, also returned as the PATCH response. Participant carries the stored doctor: the INPE
     * both in {@code reference} and in {@code identifier}, and the name.
     */
    public FhirEncounter toFhir(Consultation consultation) {
        if (consultation == null) {
            throw new IllegalArgumentException("consultation ne peut pas être null");
        }
        FhirEncounter.Coding encounterClass = consultation.encounterClass() == null
                ? null
                : new FhirEncounter.Coding(null, consultation.encounterClass(), null);
        List<FhirEncounter.CodeableConcept> type = consultation.type() == null
                ? null
                : List.of(new FhirEncounter.CodeableConcept(consultation.type()));
        FhirEncounter.Reference subject = consultation.patientId() == null
                ? null
                : new FhirEncounter.Reference("Patient/" + consultation.patientId());
        Consultation.Doctor doctor = consultation.doctor();
        List<FhirEncounter.Participant> participants =
                doctor != null && doctor.inpe() != null
                        ? List.of(new FhirEncounter.Participant(new FhirEncounter.Individual(
                                "Practitioner/" + doctor.inpe(), new FhirEncounter.Identifier(INPE_SYSTEM, doctor.inpe()),
                                doctor.nom(), doctor.prenom(), doctor.specialite())))
                        : null;
        FhirEncounter.Period period = (consultation.startDate() == null && consultation.endDate() == null)
                ? null
                : new FhirEncounter.Period(
                        formatInstant(consultation.startDate()),
                        formatInstant(consultation.endDate()));
        List<FhirEncounter.CodeableConcept> reasonCode = consultation.motif() == null
                ? null
                : List.of(new FhirEncounter.CodeableConcept(consultation.motif()));
        FhirEncounter.Reference serviceProvider =
                consultation.organization() != null && consultation.organization().id() != null
                        ? new FhirEncounter.Reference("Organization/" + consultation.organization().id())
                        : null;

        return new FhirEncounter(
                "Encounter",
                consultation.id(),
                consultation.status(),
                encounterClass,
                type,
                subject,
                participants,
                period,
                reasonCode,
                serviceProvider);
    }

    private static String formatInstant(Instant instant) {
        return instant == null ? null : DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(instant.atOffset(ZoneOffset.UTC));
    }

    /** The result has no id yet, and no doctor: a doctor is assigned by a later PATCH. */
    public Consultation fromFhir(FhirEncounter encounter, Consultation.Organization organization) {
        requireEncounter(encounter);
        if (encounter.participant() != null && !encounter.participant().isEmpty()) {
            throw new BadRequestException(
                    "participant n'est pas accepté à la création : le médecin est associé par PATCH.");
        }
        if (encounter.status() == null || !STATUSES_ON_CREATE.contains(encounter.status())) {
            throw new BadRequestException("status doit valoir planned, arrived ou in-progress à la création.");
        }
        String encounterClass = encounter.encounterClass() == null ? null : encounter.encounterClass().code();
        if (encounterClass == null || !CLASSES.contains(encounterClass)) {
            throw new BadRequestException("class.code doit valoir AMB, IMP ou EMER.");
        }
        if (encounter.period() == null || encounter.period().start() == null) {
            throw new BadRequestException("period.start est obligatoire.");
        }
        Instant start = instant(encounter.period().start(), "period.start");
        Instant end = encounter.period().end() == null ? null : instant(encounter.period().end(), "period.end");
        if (end != null && end.isBefore(start)) {
            throw new BadRequestException("period.end ne peut pas précéder period.start.");
        }
        return new Consultation(null, patientId(encounter), encounter.status(), encounterClass,
                firstText(encounter.type()), firstText(encounter.reasonCode()), start, end, null, organization,
                List.of(), List.of(), List.of(), List.of(), null, List.of());
    }

    public void requireEncounter(FhirEncounter encounter) {
        if (!"Encounter".equals(encounter.resourceType())) {
            throw new BadRequestException("resourceType doit valoir « Encounter ».");
        }
    }

    /** The doctor carried by a PATCH: stored as received, nothing is looked up. */
    public Consultation.Doctor doctorFromParticipant(FhirEncounter patch) {
        List<FhirEncounter.Participant> participants = patch.participant();
        if (participants.size() != 1 || participants.get(0) == null || participants.get(0).individual() == null) {
            throw new BadRequestException("participant doit contenir exactement une entrée avec « individual ».");
        }
        FhirEncounter.Individual doctor = participants.get(0).individual();
        Matcher matcher = doctor.reference() == null ? null : PRACTITIONER.matcher(doctor.reference());
        if (matcher == null || !matcher.matches()) {
            throw new BadRequestException(
                    "participant.individual.reference est obligatoire, au format Practitioner/INPE et 9 chiffres.");
        }
        if (isBlank(doctor.nom()) || isBlank(doctor.prenom())) {
            throw new BadRequestException("participant.individual.nom et prenom sont obligatoires.");
        }
        return new Consultation.Doctor(matcher.group(1), doctor.nom(), doctor.prenom(), doctor.specialite());
    }

    /** The first field of a PATCH that would change something no PATCH may change. Repeating a value is allowed. */
    public Optional<String> changedImmutableField(FhirEncounter patch, Consultation current) {
        if (patch.id() != null && !patch.id().equals(current.id())) {
            return Optional.of("id");
        }
        if (patch.subject() != null
                && !("Patient/" + current.patientId()).equals(patch.subject().reference())) {
            return Optional.of("subject");
        }
        if (patch.encounterClass() != null
                && !Objects.equals(patch.encounterClass().code(), current.encounterClass())) {
            return Optional.of("class");
        }
        if (patch.type() != null && !patch.type().isEmpty()
                && !Objects.equals(firstText(patch.type()), current.type())) {
            return Optional.of("type");
        }
        if (patch.reasonCode() != null && !patch.reasonCode().isEmpty()
                && !Objects.equals(firstText(patch.reasonCode()), current.motif())) {
            return Optional.of("reasonCode");
        }
        if (patch.serviceProvider() != null && (current.organization() == null
                || !("Organization/" + current.organization().id()).equals(patch.serviceProvider().reference()))) {
            return Optional.of("serviceProvider");
        }
        if (patch.period() != null && patch.period().start() != null
                && !instant(patch.period().start(), "period.start").equals(current.startDate())) {
            return Optional.of("period.start");
        }
        return Optional.empty();
    }

    /** The new status of a PATCH, or null when it does not change the status. */
    public String statusChange(FhirEncounter patch) {
        if (patch.status() != null && !STATUSES.contains(patch.status())) {
            throw new BadRequestException(
                    "status doit valoir planned, arrived, in-progress, finished ou cancelled.");
        }
        return patch.status();
    }

    /** The new end date of a PATCH, or null when it does not change it. */
    public Instant endChange(FhirEncounter patch, Instant start) {
        if (patch.period() == null || patch.period().end() == null) {
            return null;
        }
        Instant end = instant(patch.period().end(), "period.end");
        if (start != null && end.isBefore(start)) {
            throw new BadRequestException("period.end ne peut pas précéder period.start.");
        }
        return end;
    }

    private static String referenceOf(FhirEncounter.Reference reference) {
        return reference == null ? null : reference.reference();
    }

    private static String firstText(List<FhirEncounter.CodeableConcept> concepts) {
        return concepts == null || concepts.isEmpty() || concepts.get(0) == null ? null : concepts.get(0).text();
    }
}
