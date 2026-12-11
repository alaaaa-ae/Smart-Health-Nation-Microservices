package com.g4.msmdpclinique.service;

import com.g4.msmdpclinique.entity.AuditEvent;
import com.g4.msmdpclinique.entity.Consultation;
import com.g4.msmdpclinique.entity.Patient;
import com.g4.msmdpclinique.fhir.mapper.DischargeBundleMapper;
import com.g4.msmdpclinique.integration.kafka.TopicBMessageReader;
import com.g4.msmdpclinique.integration.kafka.TopicBRejected;
import com.g4.msmdpclinique.integration.minio.MinioStorageService;
import com.g4.msmdpclinique.repository.ConsultationRepository;
import com.g4.msmdpclinique.repository.PatientRepository;
import org.bson.Document;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.mongodb.core.MongoOperations;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.io.ByteArrayInputStream;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * Topic B: G5 sends a finalized discharge as a FHIR Bundle. The patient and the consultations are upserted, the
 * consume is audited and the dossier goes to Topic A when the patient consented. G5 expects no answer.
 *
 * <p>The dossier is the one that holds the Bundle's INS; a new one takes the Bundle's patient id. The Bundle's
 * patient and encounters are a copy of our dossier that G5 took at medical validation and sends after the patient
 * left, so what we hold wins: they create what we do not have and fill the values that are empty here, no more. What
 * the discharge brings is written: the visit report, the files and the discharge prescription. A report it replaces
 * joins {@code compte_rendu_history}; its prescriptions are added, and those already held are never rewritten, so the
 * {@code dispensations[]} Topic C stored stay. The patient's {@code insurance} and {@code research_consent} are never
 * written (a new patient starts without consent).
 * Writes are targeted, never a save of the whole document, so what the entities do not map is kept. An
 * {@code eventId} already applied is a replay: nothing is written, audited or published.
 */
@Service
public class TopicBIngestionService {

    /** The caller of every Topic B audit event is a G5 service, not a user (conventions.md §4). */
    static final String GROUP_E_PREFIX = "groupe-e.";
    static final String UNKNOWN_SOURCE = "unknown";
    static final String SCOPE = "dossier.sync";
    static final String REASON = "dossier_ingested";

    private static final Logger log = LoggerFactory.getLogger(TopicBIngestionService.class);

    private final TopicBMessageReader reader;
    private final ProcessedEventStore events;
    private final PatientRepository patients;
    private final ConsultationRepository consultations;
    private final MongoOperations mongo;
    private final MinioStorageService storage;
    private final AuditEventService audit;
    private final DossierPublicationService dossierPublication;

    public TopicBIngestionService(TopicBMessageReader reader, ProcessedEventStore events, PatientRepository patients,
                                  ConsultationRepository consultations, MongoOperations mongo,
                                  MinioStorageService storage, AuditEventService audit,
                                  DossierPublicationService dossierPublication) {
        this.reader = reader;
        this.events = events;
        this.patients = patients;
        this.consultations = consultations;
        this.mongo = mongo;
        this.storage = storage;
        this.audit = audit;
        this.dossierPublication = dossierPublication;
    }

    /**
     * @throws TopicBRejected when the message is refused for good (already audited)
     */
    public void ingest(String payload) {
        TopicBMessageReader.Finalized message;
        try {
            message = reader.read(payload);
        } catch (TopicBRejected rejected) {
            refused(rejected.source(), null);
            throw rejected;
        }
        if (events.seen(message.eventId())) {
            log.info("Topic B event {} already applied, ignored", message.eventId());
            return;
        }
        DischargeBundleMapper.Discharge discharge = message.discharge();
        Patient patient = discharge.patient();

        // Everything that can refuse the message is checked before the first write.
        Patient held = patients.findByIns(patient.ins()).orElse(null);
        String patientId = held != null ? held.id() : patient.id();
        if (held == null && patients.existsById(patientId)) {
            throw rejected(patientId, "L'identifiant du patient appartient à un dossier d'un autre INS.");
        }
        Map<Consultation, Consultation> pending = new LinkedHashMap<>();
        for (Consultation incoming : discharge.consultations()) {
            Consultation stored = consultations.findById(incoming.id()).orElse(null);
            if (stored != null && !patientId.equals(stored.patientId())) {
                throw rejected(patientId, "La consultation " + incoming.id() + " appartient à un autre patient.");
            }
            pending.put(incoming, stored);
        }

        // The files first: their keys depend only on the message, so a retry writes the same ones again.
        Map<Consultation, Consultation> merged = new LinkedHashMap<>();
        for (Map.Entry<Consultation, Consultation> next : pending.entrySet()) {
            Consultation incoming = next.getKey();
            List<DischargeBundleMapper.Attachment> files = discharge.attachments().stream()
                    .filter(file -> file.consultationId().equals(incoming.id())).toList();
            merged.put(filed(incoming, patientId, attach(patientId, next.getValue(), files)), next.getValue());
        }

        boolean created = upsert(patientId, patient, discharge.active(), held);
        merged.forEach(this::upsert);
        audit.record(created ? AuditEventService.ACTION_CREATE : AuditEventService.ACTION_UPDATE,
                AuditEventService.OUTCOME_SUCCESS, caller(null), null,
                new AuditEvent.EntityRef("Patient", patientId, patientId), SCOPE, REASON);
        events.mark(message.eventId());
        dossierPublication.publishIfConsented(patientId);
    }

    /** G5's consultation under our patient id, with its list of files. */
    private static Consultation filed(Consultation incoming, String patientId,
                                      List<Consultation.AttachedDocument> documents) {
        return new Consultation(incoming.id(), patientId, incoming.status(), incoming.encounterClass(),
                incoming.type(), incoming.motif(), incoming.startDate(), incoming.endDate(), incoming.doctor(),
                incoming.organization(), incoming.observations(), incoming.diagnoses(), incoming.procedures(),
                incoming.prescriptions(), incoming.compteRendu(), documents);
    }

    /**
     * The consultation's documents with the discharge's added, or null when it brings none. A document already
     * listed under the same id keeps a file S4 stored itself; only one that came from Topic B is replaced.
     */
    private List<Consultation.AttachedDocument> attach(String patientId, Consultation stored,
                                                       List<DischargeBundleMapper.Attachment> files) {
        if (files.isEmpty()) {
            return null;
        }
        Map<String, Consultation.AttachedDocument> documents = new LinkedHashMap<>();
        if (stored != null) {
            orEmpty(stored.attachedDocuments()).stream().filter(Objects::nonNull)
                    .forEach(document -> documents.put(document.id(), document));
        }
        for (DischargeBundleMapper.Attachment file : files) {
            Consultation.AttachedDocument existing = documents.get(file.id());
            String key = file.content() == null ? null : FileWriteService.keyPrefix(patientId, file.consultationId())
                    + "g5-" + file.id() + "." + file.format();
            if (existing != null && (key == null
                    || existing.storageKey() != null && !existing.storageKey().equals(key))) {
                continue;
            }
            if (key != null) {
                storage.store(key, new ByteArrayInputStream(file.content()), file.content().length,
                        file.contentType());
            }
            Instant uploadedAt = file.date() != null ? file.date()
                    : existing != null ? existing.uploadedAt() : Instant.now().truncatedTo(ChronoUnit.MILLIS);
            documents.put(file.id(), new Consultation.AttachedDocument(file.id(), file.type(), file.format(), key,
                    uploadedAt, null, file.description()));
        }
        return new ArrayList<>(documents.values());
    }

    /**
     * Creates the patient, or fills what is empty on the one we hold ({@code held}). Insurance and consent are left
     * alone; a new patient starts without consent.
     */
    private boolean upsert(String patientId, Patient patient, Boolean active, Patient held) {
        Update update = new Update()
                .set("ins", patient.ins())
                .setOnInsert("researchConsent", new Patient.ResearchConsent(false, Instant.now(), "system"))
                .setOnInsert("allergies", List.of())
                .setOnInsert("conditions", List.of());
        if (held == null && active != null) {
            update.set("active", active);
        } else {
            update.setOnInsert("active", true);
        }
        fill(update, "cin", patient.cin(), held, Patient::cin);
        fill(update, "nom", patient.nom(), held, Patient::nom);
        fill(update, "prenom", patient.prenom(), held, Patient::prenom);
        fill(update, "gender", patient.gender(), held, Patient::gender);
        fill(update, "birthDate", patient.birthDate(), held, Patient::birthDate);
        fill(update, "address", patient.address(), held, Patient::address);
        fill(update, "ville", patient.ville(), held, Patient::ville);
        fill(update, "phoneNumber", patient.phoneNumber(), held, Patient::phoneNumber);
        fill(update, "email", patient.email(), held, Patient::email);
        return mongo.upsert(Query.query(where("_id").is(patientId)), update, Patient.class)
                .getUpsertedId() != null;
    }

    /**
     * Creates the consultation, or, on the one we hold ({@code stored}), fills what is empty and writes what the
     * discharge brings: the visit report, the files and the prescriptions.
     */
    private void upsert(Consultation consultation, Consultation stored) {
        if (consultation.compteRendu() != null) {
            // Only a different report is archived: an event applied again must not archive its own.
            Document report = CompositionWriteService.asStored(mongo, consultation.compteRendu());
            CompositionWriteService.archiveAndReplace(mongo, new Document("_id", consultation.id())
                    .append("compte_rendu", new Document("$nin", Arrays.asList(null, report))), report);
        }
        Update update = new Update().set("patientId", consultation.patientId());
        fill(update, "status", consultation.status(), stored, Consultation::status);
        fill(update, "encounterClass", consultation.encounterClass(), stored, Consultation::encounterClass);
        fill(update, "type", consultation.type(), stored, Consultation::type);
        fill(update, "motif", consultation.motif(), stored, Consultation::motif);
        fill(update, "startDate", consultation.startDate(), stored, Consultation::startDate);
        fill(update, "endDate", consultation.endDate(), stored, Consultation::endDate);
        fill(update, "doctor", consultation.doctor(), stored, Consultation::doctor);
        fill(update, "organization", consultation.organization(), stored, Consultation::organization);
        setIfPresent(update, "compteRendu", consultation.compteRendu());
        setList(update, "observations", consultation.observations());
        setList(update, "diagnoses", consultation.diagnoses());
        setList(update, "procedures", consultation.procedures());
        update.setOnInsert("prescriptions", List.of());
        setList(update, "attachedDocuments", consultation.attachedDocuments());
        mongo.upsert(Query.query(where("_id").is(consultation.id())), update, Consultation.class);
        orEmpty(consultation.prescriptions()).forEach(prescription -> add(consultation.id(), prescription));
    }

    /**
     * One atomic push, so that what the stay holds is not touched. Nothing is added twice, nor to a cancelled
     * consultation, which takes no clinical content.
     */
    private void add(String consultationId, Consultation.Prescription prescription) {
        mongo.updateFirst(Query.query(where("_id").is(consultationId).and("status").ne("cancelled")
                        .and("prescriptions.id").ne(prescription.id())),
                new Update().push("prescriptions", prescription), Consultation.class);
    }

    private static void setIfPresent(Update update, String field, Object value) {
        if (value != null) {
            update.set(field, value);
        }
    }

    /** Sets a value of the Bundle's copy only where we hold none. */
    private static <T> void fill(Update update, String field, Object value, T held, Function<T, Object> current) {
        Object ours = held == null ? null : current.apply(held);
        if (ours == null || ours instanceof String text && text.isBlank()) {
            setIfPresent(update, field, value);
        }
    }

    /** A new consultation starts with an empty list, as the write endpoints create it. */
    private static void setList(Update update, String field, List<?> values) {
        if (values != null) {
            update.set(field, values);
        } else {
            update.setOnInsert(field, List.of());
        }
    }

    private TopicBRejected rejected(String patientId, String message) {
        refused(null, patientId);
        return new TopicBRejected(null, message);
    }

    /** {@code patientId} is null when the message could not even be read. */
    private void refused(String source, String patientId) {
        audit.record(AuditEventService.ACTION_UPDATE, AuditEventService.OUTCOME_REFUSED, caller(source), null,
                new AuditEvent.EntityRef("Patient", null, patientId), SCOPE, TopicBRejected.INVALID_EVENT);
    }

    /** The service the message declares, not a verified one. */
    private static AuthenticatedUser caller(String source) {
        String name = source == null || source.isBlank() ? UNKNOWN_SOURCE : source;
        return new AuthenticatedUser("system", null, GROUP_E_PREFIX + name, null, null, null, List.of(), null);
    }

    private static <T> List<T> orEmpty(List<T> values) {
        return values == null ? List.of() : values;
    }
}
