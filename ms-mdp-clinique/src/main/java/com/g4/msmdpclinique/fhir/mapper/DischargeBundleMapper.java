package com.g4.msmdpclinique.fhir.mapper;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.g4.msmdpclinique.entity.Consultation;
import com.g4.msmdpclinique.entity.Patient;
import com.g4.msmdpclinique.web.BadRequestException;
import com.g4.msmdpclinique.web.dto.fhir.FhirBundle;
import com.g4.msmdpclinique.web.dto.fhir.FhirDocumentReference;
import com.g4.msmdpclinique.web.dto.fhir.FhirEncounter;
import com.g4.msmdpclinique.web.dto.fhir.FhirPatient;
import com.g4.msmdpclinique.web.dto.fhir.FhirTypes;
import org.springframework.stereotype.Component;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.g4.msmdpclinique.fhir.mapper.FhirValues.instant;
import static com.g4.msmdpclinique.fhir.mapper.FhirValues.isBlank;
import static com.g4.msmdpclinique.fhir.mapper.FhirValues.localDate;

/**
 * G5's discharge Bundle (Topic B) to our own Patient and Consultation. It reads the {@code Patient}, the
 * {@code Encounter}s and the {@code DocumentReference}s; every other resource and field is ignored. Nothing is
 * looked up or stored here.
 *
 * <p>A value the Bundle does not carry is left null, so that ingesting it leaves the stored one alone. The
 * {@code text/plain} and JSON documents of an encounter make its visit report, one section each (JSON is turned
 * into labelled lines); the others are returned as attachments. G5's discharge prescription is in the report like
 * the other documents, and also gives its encounter one active prescription per medicine
 * ({@link DischargePrescription}).
 */
@Component
public class DischargeBundleMapper {

    /** Resource ids become {@code _id}s and parts of storage keys: only what FHIR allows as an id is taken. */
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9.-]{1,64}");
    private static final Pattern CHARSET = Pattern.compile("(?i);\\s*charset=\"?([A-Za-z0-9._-]+)");
    private static final String INS_SYSTEM = "urn:ma:ins";
    private static final String CIN_SYSTEM = "urn:ma:cin";
    private static final String REPORT_TITLE = "Compte rendu de sortie";

    private final ObjectMapper json;

    public DischargeBundleMapper(ObjectMapper json) {
        this.json = json.copy().configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
    }

    /**
     * @param patient       carries the Bundle's own patient id: which dossier it is, is the caller's to resolve
     * @param active        null when the Bundle does not say
     * @param consultations one per Encounter, with the report its text and JSON documents make and the prescriptions
     *                      of G5's discharge prescription, null when there are none
     * @param attachments   the other documents, each on one of those consultations
     */
    public record Discharge(Patient patient, Boolean active, List<Consultation> consultations,
                            List<Attachment> attachments) {
    }

    /**
     * @param content null when there is no file to store (no inline data, or a format we do not keep): the
     *                document is then only listed
     */
    public record Attachment(String consultationId, String id, String type, String format, String contentType,
                             String description, Instant date, byte[] content) {
    }

    /**
     * @param fallbackId prefix of the id given to a document that has none; the same event must give the same one
     * @throws BadRequestException or IllegalArgumentException when the Bundle cannot be stored
     */
    public Discharge map(FhirBundle bundle, Instant occurredAt, String fallbackId) {
        require(bundle != null && "Bundle".equals(bundle.resourceType()), "bundle (FHIR Bundle) est obligatoire.");
        List<Map<?, ?>> patients = new ArrayList<>();
        List<FhirEncounter> encounters = new ArrayList<>();
        List<Map<?, ?>> documents = new ArrayList<>();
        for (FhirBundle.Entry entry : bundle.entry() == null ? List.<FhirBundle.Entry>of() : bundle.entry()) {
            if (entry == null || !(entry.resource() instanceof Map<?, ?> resource)) {
                continue;
            }
            if ("Patient".equals(resource.get("resourceType"))) {
                patients.add(resource);
            } else if ("Encounter".equals(resource.get("resourceType"))) {
                encounters.add(json.convertValue(resource, FhirEncounter.class));
            } else if ("DocumentReference".equals(resource.get("resourceType"))) {
                documents.add(resource);
            }
        }
        require(patients.size() == 1, "Le bundle doit contenir exactement un Patient.");
        FhirPatient source = json.convertValue(patients.get(0), FhirPatient.class);
        Patient patient = patient(source);

        Map<String, Consultation> consultations = new LinkedHashMap<>();
        for (FhirEncounter encounter : encounters) {
            Consultation consultation = consultation(encounter, patient.id());
            require(consultations.put(consultation.id(), consultation) == null,
                    "L'Encounter " + consultation.id() + " figure deux fois.");
        }

        Map<String, List<Consultation.Section>> reports = new LinkedHashMap<>();
        List<Attachment> attachments = new ArrayList<>();
        Map<String, List<Consultation.Prescription>> prescriptions = new LinkedHashMap<>();
        Set<String> ids = new LinkedHashSet<>();
        for (int index = 0; index < documents.size(); index++) {
            FhirDocumentReference document = json.convertValue(documents.get(index), FhirDocumentReference.class);
            String encounter = document(document, patient.id(), consultations.keySet(), fallbackId + "-" + (index + 1),
                    reports, attachments, ids);
            String dischargeId = DischargePrescription.dischargeId(documents.get(index));
            if (encounter != null && dischargeId != null) {
                prescriptions.computeIfAbsent(encounter, key -> new ArrayList<>())
                        .addAll(prescriptions(document, dischargeId, occurredAt));
            }
        }
        reports.forEach((consultationId, sections) -> consultations.computeIfPresent(consultationId,
                (id, consultation) -> consultation.withCompteRendu(report(sections, occurredAt))));
        prescriptions.forEach((consultationId, entries) -> consultations.computeIfPresent(consultationId,
                (id, consultation) -> entries.isEmpty() ? consultation
                        : consultation.withPrescriptions(List.copyOf(entries))));

        return new Discharge(patient, source.active(), List.copyOf(consultations.values()), attachments);
    }

    private static Patient patient(FhirPatient patient) {
        String id = patient.id();
        require(id != null && ID.matcher(id).matches(), "Patient.id est obligatoire (identifiant FHIR).");
        String ins = identifier(patient, INS_SYSTEM);
        if (ins == null) {
            ins = patient.identifier() == null ? null : patient.identifier().stream()
                    .filter(i -> i != null && !CIN_SYSTEM.equals(i.system()) && !isBlank(i.value()))
                    .map(FhirPatient.Identifier::value).findFirst().orElse(null);
        }
        require(ins != null, "Patient.identifier.value (INS) est obligatoire.");

        FhirPatient.HumanName name = first(patient.name());
        FhirPatient.Address address = first(patient.address());
        LocalDate birthDate = isBlank(patient.birthDate()) ? null
                : localDate(patient.birthDate(), "Patient.birthDate");
        return new Patient(id, ins, identifier(patient, CIN_SYSTEM), true,
                name == null ? null : text(name.family()),
                name == null || name.given() == null ? null : text(String.join(" ",
                        name.given().stream().filter(Objects::nonNull).toList())),
                gender(patient.gender()), birthDate,
                address == null || address.line() == null ? null : text(String.join(", ",
                        address.line().stream().filter(Objects::nonNull).toList())),
                address == null ? null : text(address.city()),
                telecom(patient, "phone"), telecom(patient, "email"), null, null, null, null);
    }

    private static String identifier(FhirPatient patient, String system) {
        return patient.identifier() == null ? null : patient.identifier().stream()
                .filter(i -> i != null && system.equals(i.system()) && !isBlank(i.value()))
                .map(FhirPatient.Identifier::value).findFirst().orElse(null);
    }

    private static String telecom(FhirPatient patient, String system) {
        return patient.telecom() == null ? null : patient.telecom().stream()
                .filter(t -> t != null && system.equals(t.system()) && !isBlank(t.value()))
                .map(FhirPatient.ContactPoint::value).findFirst().orElse(null);
    }

    /** Stored as {@code F} / {@code M}; {@code other} and {@code unknown} do not replace what is stored. */
    private static String gender(String gender) {
        if (gender == null) {
            return null;
        }
        return switch (gender.trim().toLowerCase()) {
            case "female", "f" -> "F";
            case "male", "m" -> "M";
            default -> null;
        };
    }

    private static Consultation consultation(FhirEncounter encounter, String patientId) {
        String id = encounter.id();
        require(id != null && ID.matcher(id).matches(), "Encounter.id est obligatoire (identifiant FHIR).");
        String encounterClass = encounter.encounterClass() == null ? null : encounter.encounterClass().code();
        require(!isBlank(encounter.status()) && !isBlank(encounterClass),
                "Encounter.status et Encounter.class.code sont obligatoires pour " + id + ".");
        requireSubject(encounter.subject() == null ? null : encounter.subject().reference(), patientId,
                "Encounter " + id);
        FhirEncounter.Period period = encounter.period();
        Instant start = period == null || period.start() == null ? null : instant(period.start(), "period.start");
        Instant end = period == null || period.end() == null ? null : instant(period.end(), "period.end");
        return new Consultation(id, patientId, encounter.status(), encounterClass, concept(encounter.type()),
                concept(encounter.reasonCode()), start, end, null, null, null, null, null, null, null, null);
    }

    private static String concept(List<FhirEncounter.CodeableConcept> concepts) {
        FhirEncounter.CodeableConcept concept = first(concepts);
        return concept == null ? null : text(concept.text());
    }

    private static void requireSubject(String reference, String patientId, String resource) {
        require(reference == null || reference.equals("Patient/" + patientId),
                resource + " ne désigne pas le patient du bundle.");
    }

    /**
     * Files one document under its encounter: the one its {@code context} names, else the Bundle's only one. A
     * document with content that cannot be placed refuses the message; one without content is ignored.
     *
     * @return the encounter it was filed under, null when it was not filed
     */
    private String document(FhirDocumentReference document, String patientId, Set<String> encounters,
                                 String fallbackId, Map<String, List<Consultation.Section>> reports,
                                 List<Attachment> attachments, Set<String> ids) {
        if (document.status() != null && !"current".equals(document.status())) {
            return null;
        }
        String baseId = document.id() == null ? fallbackId : document.id();
        require(ID.matcher(baseId).matches(), "DocumentReference.id doit être un identifiant FHIR.");
        requireSubject(document.subject() == null ? null : document.subject().reference(), patientId,
                "DocumentReference " + baseId);

        String encounter = null;
        FhirTypes.Reference context = document.context() == null ? null : first(document.context().encounter());
        if (context != null && context.reference() != null) {
            Matcher matcher = Pattern.compile("Encounter/(.+)").matcher(context.reference());
            encounter = matcher.matches() && encounters.contains(matcher.group(1)) ? matcher.group(1) : null;
        } else if (encounters.size() == 1) {
            encounter = encounters.iterator().next();
        }

        String code = DocumentReferenceMapper.typeCode(document.type());
        Instant date = lenientInstant(document.date());
        int part = 0;
        for (FhirDocumentReference.Content content : document.content() == null
                ? List.<FhirDocumentReference.Content>of() : document.content()) {
            FhirTypes.Attachment attachment = content == null ? null : content.attachment();
            if (attachment == null) {
                continue;
            }
            String id = part++ == 0 ? baseId : baseId + "." + part;
            byte[] bytes = decode(attachment.data(), id);
            if (encounter == null) {
                require(bytes == null, "DocumentReference " + id
                        + " : context.encounter doit désigner un Encounter du bundle.");
                continue;
            }
            require(ids.add(encounter + "/" + id), "Le DocumentReference " + id + " figure deux fois.");

            String contentType = attachment.contentType() == null ? null
                    : attachment.contentType().split(";")[0].trim().toLowerCase();
            String title = text(attachment.title()) != null ? attachment.title().trim()
                    : text(document.description());
            boolean isJson = "application/json".equals(contentType) || "application/fhir+json".equals(contentType);
            if (bytes != null && (isJson || "text/plain".equals(contentType))) {
                String text = new String(bytes, charset(attachment.contentType()));
                reports.computeIfAbsent(encounter, key -> new ArrayList<>()).add(new Consultation.Section(
                        title == null ? REPORT_TITLE : title, loinc(document.type()),
                        isJson ? DischargeDocumentText.of(text, json) : text));
                continue;
            }
            String format = DocumentReferenceMapper.formatOf(contentType);
            attachments.add(new Attachment(encounter, id,
                    code != null && DocumentReferenceMapper.TYPES.contains(code) ? code : "other",
                    format, contentType, text(document.description()) != null ? document.description().trim() : title,
                    date, format == null ? null : bytes));
        }
        return encounter;
    }

    /** The prescriptions of the JSON G5's prescription document carries. */
    private List<Consultation.Prescription> prescriptions(FhirDocumentReference document, String dischargeId,
                                                         Instant departure) {
        for (FhirDocumentReference.Content content : document.content() == null
                ? List.<FhirDocumentReference.Content>of() : document.content()) {
            FhirTypes.Attachment attachment = content == null ? null : content.attachment();
            if (attachment == null || attachment.contentType() == null
                    || !attachment.contentType().trim().toLowerCase().startsWith("application/json")) {
                continue;
            }
            byte[] bytes = decode(attachment.data(), dischargeId);
            if (bytes != null) {
                return DischargePrescription.of(new String(bytes, charset(attachment.contentType())), dischargeId,
                        departure, json);
            }
        }
        return List.of();
    }

    /** A section's code is read back as a LOINC code: a document type written in words is not one. */
    private static String loinc(FhirTypes.CodeableConcept type) {
        FhirTypes.Coding coding = type == null ? null : first(type.coding());
        return coding == null ? null : coding.code();
    }

    private static Consultation.CompteRendu report(List<Consultation.Section> sections, Instant validatedAt) {
        String title = sections.size() == 1 ? sections.get(0).title() : REPORT_TITLE;
        return new Consultation.CompteRendu(title, "final", null, List.copyOf(sections), null, validatedAt, null);
    }

    private static byte[] decode(String data, String id) {
        if (isBlank(data)) {
            return null;
        }
        try {
            return Base64.getDecoder().decode(data.replaceAll("\\s", ""));
        } catch (IllegalArgumentException e) {
            throw new BadRequestException("DocumentReference " + id + " : attachment.data n'est pas du base64.");
        }
    }

    private static Charset charset(String contentType) {
        Matcher matcher = CHARSET.matcher(contentType);
        return matcher.find() && Charset.isSupported(matcher.group(1))
                ? Charset.forName(matcher.group(1)) : StandardCharsets.UTF_8;
    }

    private static Instant lenientInstant(String value) {
        try {
            return value == null ? null : OffsetDateTime.parse(value).toInstant().truncatedTo(ChronoUnit.MILLIS);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static <T> T first(List<T> values) {
        return values == null || values.isEmpty() ? null : values.get(0);
    }

    private static String text(String value) {
        return isBlank(value) ? null : value.trim();
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new BadRequestException(message);
        }
    }
}
