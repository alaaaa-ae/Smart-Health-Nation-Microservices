package ma.smarthealth.g5.discharge.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import ma.smarthealth.g5.discharge.client.G4DpiClient;
import ma.smarthealth.g5.discharge.client.g4.dto.G4PatientDto;
import ma.smarthealth.g5.discharge.domain.DischargeStatus;
import ma.smarthealth.g5.discharge.domain.DischargeStep;
import ma.smarthealth.g5.discharge.domain.DischargeStepStatus;
import ma.smarthealth.g5.discharge.domain.DischargeStepType;
import ma.smarthealth.g5.discharge.domain.DischargeWorkflow;
import ma.smarthealth.g5.discharge.dto.response.PreparedDischargeBundleResponse;
import ma.smarthealth.g5.discharge.exception.ApiException;
import ma.smarthealth.g5.discharge.exception.DischargeNotFoundException;
import ma.smarthealth.g5.discharge.exception.DischargeStepNotFoundException;
import ma.smarthealth.g5.discharge.repository.DischargeEventRepository;
import ma.smarthealth.g5.discharge.repository.DischargeStepRepository;
import ma.smarthealth.g5.discharge.repository.DischargeWorkflowRepository;
import ma.smarthealth.g5.discharge.repository.FinalBundleOutboxRepository;
import ma.smarthealth.g5.discharge.domain.FinalBundleOutbox;
import ma.smarthealth.g5.discharge.report.ReportDraftStore;
import ma.smarthealth.g5.discharge.report.ScribeReportLink;
import ma.smarthealth.g5.discharge.report.ScribeReportClient;
import org.springframework.beans.factory.ObjectProvider;
import ma.smarthealth.g5.discharge.security.CurrentUserContext;
import ma.smarthealth.g5.discharge.security.CurrentUserProvider;
import ma.smarthealth.g5.discharge.validation.MedicalValidationResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.annotation.Transactional;

/** Captures G4 data under the doctor's G1 JWT, then assembles automatically after departure. */
@Service
public class DischargeFinalBundleService {
    private final CurrentUserProvider users;
    private final DischargeWorkflowRepository workflows;
    private final DischargeStepRepository steps;
    private final DischargeEventRepository events;
    private final G4DpiClient g4;
    private final ObjectProvider<ReportDraftStore> stores;
    private final ScribeReportLink scribe;
    private final FinalDischargeBundleBuilder builder;
    private final ObjectMapper mapper;
    private final Duration maxSnapshotAge;
    private final FinalBundleOutboxRepository outbox;
    private final String finalBundleTopic;

    public DischargeFinalBundleService(CurrentUserProvider users, DischargeWorkflowRepository workflows,
            DischargeStepRepository steps, DischargeEventRepository events, G4DpiClient g4,
            ObjectProvider<ReportDraftStore> stores, ScribeReportLink scribe,
            FinalDischargeBundleBuilder builder, ObjectMapper mapper,
            FinalBundleOutboxRepository outbox,
            @Value("${discharge.kafka.final-bundle-topic:g5.discharge.finalized}") String finalBundleTopic,
            @Value("${discharge.bundle.snapshot-max-age-ms:86400000}") long maxSnapshotAgeMs) {
        this.users = users;
        this.workflows = workflows;
        this.steps = steps;
        this.events = events;
        this.g4 = g4;
        this.stores = stores;
        this.scribe = scribe;
        this.builder = builder;
        this.mapper = mapper;
        this.outbox = outbox;
        this.finalBundleTopic = finalBundleTopic;
        this.maxSnapshotAge = Duration.ofMillis(maxSnapshotAgeMs);
    }

    /** Reads remote G4/Scribe resources before acquiring the medical-validation row lock. */
    public CapturedInputs fetchInputsForValidation(long dischargeId, CurrentUserContext user) {
        DischargeWorkflow workflow = workflows.findById(dischargeId).orElseThrow(DischargeNotFoundException::new);
        authorize(workflow, user);
        List<DischargeStep> rows = steps.findByDischargeIdOrderByIdAsc(dischargeId);
        DischargeStep reportStep = step(rows, DischargeStepType.REPORT);
        DischargeStep prescriptionStep = step(rows, DischargeStepType.PRESCRIPTION);
        DischargeStep instructionStep = step(rows, DischargeStepType.INSTRUCTIONS);
        List<FinalDischargeBundleBuilder.ClinicalDocument> documents = new ArrayList<>();
        var scribeReport = scribe.read(workflow);
        if (scribeReport.isPresent()) documents.add(scribeDocument(scribeReport.get(), reportStep, workflow));
        else {
            var draft = store().find(dischargeId).orElseThrow(() -> incomplete("Compte rendu validé introuvable dans le stockage G5."));
            if (reportStep.getStatus() != DischargeStepStatus.COMPLETED) throw incomplete("Le compte rendu doit Ãªtre validÃ©.");
            documents.add(clinical("REPORT", "Compte rendu m\u00e9dical valid\u00e9", draft.content(), workflow.getDoctorInpe(),
                    reportStep.getCompletedBy(), reportStep.getCompletedAt()));
        }
        var prescription = store().findPrescription(dischargeId)
                .orElseThrow(() -> incomplete("Ordonnance validée introuvable dans le stockage G5."));
        documents.add(prescriptionDocument(prescription, prescriptionStep, workflow));
        var instruction = store().findInstructions(dischargeId)
                .orElseThrow(() -> incomplete("Consignes validées introuvables dans le stockage G5."));
        documents.add(instructionDocument(instruction, instructionStep, workflow));

        // These REST calls run while the physician's validated G1 JWT is still on the request.
        G4PatientDto patient = g4.getPatientByIns(workflow.getPatientIns());
        if (patient == null || !workflow.getPatientIns().equals(patient.patientIns())) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "G4_PATIENT_MISMATCH", "G4 Patient does not match the discharge patient");
        }
        JsonNode source = g4.getEverythingBundle(workflow.getPatientIns(), workflow.getEncounterId());
        Instant capturedAt = Instant.now();
        return new CapturedInputs(capturedAt, patient, source, documents, fingerprints(rows));
    }

    /** Persists the captured resources and all validated documents in the validation transaction. */
    @Transactional
    public void captureValidatedInputs(long dischargeId, CurrentUserContext user,
            MedicalValidationResponse decision, CapturedInputs captured) {
        DischargeWorkflow workflow = workflows.findLockedById(dischargeId).orElseThrow(DischargeNotFoundException::new);
        authorize(workflow, user);
        if (workflow.getMedicalValidatedAt() == null || decision == null || captured == null
                || decision.status() != DischargeStatus.WAITING_DEPARTURE
                || !workflow.getMedicalValidatedAt().equals(decision.medicalValidatedAt())) {
            throw new ApiException(HttpStatus.CONFLICT, "MEDICAL_VALIDATION_REQUIRED", "La validation médicale doit être enregistrée avant la capture G4.");
        }
        List<DischargeStep> rows = steps.findByDischargeIdOrderByIdAsc(dischargeId);
        verifyFingerprints(rows, captured.stepVersions());
        List<FinalDischargeBundleBuilder.ClinicalDocument> documents = new ArrayList<>(captured.documents());
        documents.add(decisionDocument(decision, step(rows, DischargeStepType.MEDICAL_DECISION), workflow));
        // Validate the G4 snapshot and references before the medical validation commits.
        builder.build(dischargeId, workflow.getPatientIns(), workflow.getEncounterId(), workflow.getHospitalId(),
                decision.medicalValidatedAt(), captured.source(), captured.patient(), documents, workflow.getDoctorInpe());
        try {
            workflow.setFinalBundleInputsJson(mapper.writeValueAsString(new PreparationInputs(
                    captured.capturedAt(), captured.patient(), captured.source(), documents)));
            workflows.saveAndFlush(workflow);
        } catch (JsonProcessingException exception) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "FINAL_BUNDLE_INPUTS_INVALID", "Les données validées ne peuvent pas être conservées.");
        }
    }

    /** Explicit physician retry/read path; it reuses the immutable snapshot and never re-reads G4/Scribe. */
    @Transactional
    public synchronized PreparedDischargeBundleResponse prepare(long dischargeId) {
        CurrentUserContext user = users.requireDoctor();
        DischargeWorkflow workflow = lockedAuthorized(dischargeId, user);
        requireDeparture(workflow);
        return assemble(workflow, user.doctorInpe());
    }

    /** Trusted internal path invoked after commit and by the durable retry scan. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    public synchronized void prepareAfterDeparture(long dischargeId) {
        DischargeWorkflow workflow = workflows.findLockedById(dischargeId)
                .orElseThrow(DischargeNotFoundException::new);
        requireDeparture(workflow);
        assemble(workflow, "G5_HOSPITAL_DISCHARGE");
    }

    @Transactional(readOnly = true)
    public PreparedDischargeBundleResponse getPrepared(long dischargeId) {
        CurrentUserContext user = users.requireDoctor();
        DischargeWorkflow workflow = workflows.findById(dischargeId).orElseThrow(DischargeNotFoundException::new);
        authorize(workflow, user);
        requireDeparture(workflow);
        if (workflow.getFinalBundleJson() == null || workflow.getFinalBundleJson().isBlank()) {
            throw new ApiException(HttpStatus.NOT_FOUND, "FINAL_BUNDLE_NOT_PREPARED", "Final FHIR Bundle has not been prepared");
        }
        return response(workflow, user.doctorInpe(), true);
    }

    /** Backfills durable publication intents for final Bundles prepared before V4 was deployed. */
    @Scheduled(fixedDelayString = "${discharge.kafka.outbox-backfill-delay-ms:30000}")
    @Transactional
    public void backfillFinalizedBundleOutbox() {
        workflows.findByFinalBundleJsonIsNotNullOrderByIdAsc(PageRequest.of(0, 100)).forEach(candidate -> {
            DischargeWorkflow workflow = workflows.findLockedById(candidate.getId()).orElse(null);
            if (workflow != null && workflow.getFinalBundleJson() != null
                    && !workflow.getFinalBundleJson().isBlank() && workflow.getDepartureConfirmedAt() != null) {
                enqueueFinalBundle(workflow);
            }
        });
    }

    private PreparedDischargeBundleResponse assemble(DischargeWorkflow workflow, String preparedBy) {
        if (workflow.getFinalBundleJson() != null && !workflow.getFinalBundleJson().isBlank()) {
            enqueueFinalBundle(workflow);
            return response(workflow, preparedBy, true);
        }
        PreparationInputs inputs = readInputs(workflow.getFinalBundleInputsJson());
        Instant departedAt = workflow.getDepartureConfirmedAt();
        Duration age = Duration.between(inputs.capturedAt(), departedAt);
        if (age.isNegative() || age.compareTo(maxSnapshotAge) > 0) {
            throw new ApiException(HttpStatus.CONFLICT, "G4_SNAPSHOT_STALE",
                    "La capture G4 effectuée sous le JWT du médecin est trop ancienne pour finaliser la sortie automatiquement.");
        }
        String bundle = builder.build(workflow.getId(), workflow.getPatientIns(), workflow.getEncounterId(),
                workflow.getHospitalId(), departedAt, inputs.source(), inputs.patient(), inputs.documents(),
                workflow.getDoctorInpe());
        workflow.setFinalBundleJson(bundle);
        workflows.saveAndFlush(workflow);
        enqueueFinalBundle(workflow);
        return response(workflow, preparedBy, false);
    }

    private void enqueueFinalBundle(DischargeWorkflow workflow) {
        if (outbox.existsByDischargeId(workflow.getId())) return;
        try {
            // Allocate once inside the locked workflow transaction. Retries and historical
            // replays use the persisted outbox identity, never the database sequence.
            String eventId = java.util.UUID.randomUUID().toString();
            JsonNode bundle = mapper.readTree(workflow.getFinalBundleJson());
            var payload = mapper.createObjectNode()
                    .put("eventId", eventId)
                    .put("eventType", "g5.discharge.final-bundle.finalized")
                    .put("schemaVersion", 1)
                    .put("occurredAt", workflow.getDepartureConfirmedAt().toString())
                    .put("dischargeId", workflow.getId());
            payload.set("bundle", bundle);
            outbox.save(new FinalBundleOutbox(eventId, workflow.getId(), finalBundleTopic, payload.toString()));
        } catch (JsonProcessingException exception) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "FINAL_BUNDLE_OUTBOX_INVALID",
                    "Le Bundle final ne peut pas être sérialisé pour sa publication persistante.");
        }
    }

    private PreparationInputs readInputs(String json) {
        if (json == null || json.isBlank()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "FINAL_BUNDLE_INPUTS_MISSING",
                    "Aucune capture G4 authentifiée n'a été conservée pendant la validation médicale.");
        }
        try {
            PreparationInputs inputs = mapper.readValue(json, PreparationInputs.class);
            if (inputs.capturedAt() == null || inputs.patient() == null || inputs.source() == null || inputs.documents() == null) {
                throw new JsonProcessingException("Missing bundle preparation input") {};
            }
            return inputs;
        } catch (JsonProcessingException exception) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "FINAL_BUNDLE_INPUTS_INVALID", "La capture G4 conservée est invalide.");
        }
    }

    private DischargeWorkflow lockedAuthorized(long id, CurrentUserContext user) {
        DischargeWorkflow workflow = workflows.findLockedById(id).orElseThrow(DischargeNotFoundException::new);
        authorize(workflow, user);
        return workflow;
    }

    private void authorize(DischargeWorkflow workflow, CurrentUserContext user) {
        if (!workflow.getHospitalId().equals(user.hospitalId())
                || !workflow.getDoctorInpe().equals(user.doctorInpe())) throw new AccessDeniedException("Access denied");
    }

    private void requireDeparture(DischargeWorkflow workflow) {
        boolean event = events.findAllByDischarge_IdAndEventTypeOrderByCreatedAtDescIdDesc(
                workflow.getId(), "DEPARTURE_CONFIRMED_G5", PageRequest.of(0, 1)).hasContent();
        if (!event || (workflow.getStatus() != DischargeStatus.WAITING_PUBLICATION
                && workflow.getStatus() != DischargeStatus.WAITING_G4_SYNC
                && workflow.getStatus() != DischargeStatus.PUBLISHED)
                || workflow.getDepartureConfirmedAt() == null || workflow.getConfirmedBy() == null
                || workflow.getConfirmedBy().isBlank() || workflow.getMedicalValidatedAt() == null
                || workflow.getInvoiceId() == null || workflow.getInvoiceStatus() != ma.smarthealth.g5.discharge.domain.InvoiceStatus.CREATED) {
            throw new ApiException(HttpStatus.CONFLICT, "DEPARTURE_NOT_READY",
                    "Le Bundle final exige la validation médicale, la facture et le départ G5 confirmé.");
        }
    }

    private DischargeStep step(List<DischargeStep> rows, DischargeStepType type) {
        return rows.stream().filter(row -> row.getStepType() == type).findFirst().orElseThrow(DischargeStepNotFoundException::new);
    }

    private FinalDischargeBundleBuilder.ClinicalDocument prescriptionDocument(
            ReportDraftStore.PrescriptionDraft value,
            DischargeStep step, DischargeWorkflow workflow) {
        boolean notApplicable = step.getStatus() == DischargeStepStatus.NOT_APPLICABLE;
        if ((!notApplicable && step.getStatus() != DischargeStepStatus.COMPLETED) || value == null || value.content() == null)
            throw incomplete("Ordonnance de sortie absente ou non validée.");
        if (notApplicable && (!Boolean.FALSE.equals(value.content().prescriptionRequired())
                || value.content().justification() == null || value.content().justification().isBlank()))
            throw incomplete("L'absence d'ordonnance doit être justifiée.");
        Instant date = step.getCompletedAt() == null ? value.updatedAt() : step.getCompletedAt();
        requireDocument(mapper.valueToTree(value.content()), step.getCompletedBy(), date, "ordonnance");
        return clinical("PRESCRIPTION", "Ordonnance de sortie", value.content(), workflow.getDoctorInpe(), step.getCompletedBy(), date);
    }

    private FinalDischargeBundleBuilder.ClinicalDocument instructionDocument(
            ReportDraftStore.InstructionsDraft value,
            DischargeStep step, DischargeWorkflow workflow) {
        if (step.getStatus() != DischargeStepStatus.COMPLETED || value == null || value.content() == null)
            throw incomplete("Les consignes de sortie doivent être validées.");
        requireDocument(mapper.valueToTree(value.content()), step.getCompletedBy(), step.getCompletedAt(), "consignes");
        return clinical("INSTRUCTIONS", "Consignes de sortie validées", value.content(), workflow.getDoctorInpe(), step.getCompletedBy(), step.getCompletedAt());
    }

    private FinalDischargeBundleBuilder.ClinicalDocument decisionDocument(
            MedicalValidationResponse value, DischargeStep step, DischargeWorkflow workflow) {
        if (step.getStatus() != DischargeStepStatus.COMPLETED || value == null
                || (value.status() != DischargeStatus.WAITING_DEPARTURE
                    && value.status() != DischargeStatus.WAITING_PUBLICATION
                    && value.status() != DischargeStatus.WAITING_G4_SYNC)
                || value.medicalValidatedAt() == null || value.publishedToG4())
            throw incomplete("La validation médicale du dossier n'est pas finalisée.");
        requireDocument(mapper.valueToTree(value), step.getCompletedBy(), value.medicalValidatedAt(), "décision médicale");
        return clinical("MEDICAL_DECISION", "Décision médicale de sortie validée", value,
                workflow.getDoctorInpe(), step.getCompletedBy(), value.medicalValidatedAt());
    }

    private FinalDischargeBundleBuilder.ClinicalDocument clinical(String kind, String title, Object value,
            String author, String validator, Instant date) {
        try {
            return new FinalDischargeBundleBuilder.ClinicalDocument(kind, title,
                    mapper.writeValueAsString(value), author, date, validator);
        } catch (JsonProcessingException exception) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "FINAL_BUNDLE_DOCUMENT_INVALID", "Unable to serialize a validated discharge document");
        }
    }

    private void requireDocument(JsonNode content, String validator, Instant date, String label) {
        if (content == null || !content.isObject() || validator == null || validator.isBlank() || date == null)
            throw incomplete("Contenu, validateur ou date manquant : " + label);
    }

    private ApiException incomplete(String message) {
        return new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "FINAL_BUNDLE_INCOMPLETE", message);
    }

    private PreparedDischargeBundleResponse response(DischargeWorkflow workflow, String preparedBy, boolean existing) {
        try {
            JsonNode bundle = mapper.readTree(workflow.getFinalBundleJson());
            Instant preparedAt = Instant.parse(bundle.path("timestamp").asText());
            return new PreparedDischargeBundleResponse(workflow.getId(), "PREPARED", preparedAt, preparedBy, bundle, existing);
        } catch (JsonProcessingException | RuntimeException exception) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "FINAL_BUNDLE_STORAGE_INVALID", "Stored final discharge Bundle is invalid");
        }
    }

    public record PreparationInputs(Instant capturedAt, G4PatientDto patient, JsonNode source,
            List<FinalDischargeBundleBuilder.ClinicalDocument> documents) {}
    public record CapturedInputs(Instant capturedAt, G4PatientDto patient, JsonNode source,
            List<FinalDischargeBundleBuilder.ClinicalDocument> documents, List<StepVersion> stepVersions) {}
    public record StepVersion(DischargeStepType type, DischargeStepStatus status, Instant completedAt, String completedBy) {}

    private List<StepVersion> fingerprints(List<DischargeStep> rows) {
        return rows.stream().filter(s -> s.getStepType() == DischargeStepType.REPORT
                || s.getStepType() == DischargeStepType.PRESCRIPTION || s.getStepType() == DischargeStepType.INSTRUCTIONS)
                .map(s -> new StepVersion(s.getStepType(), s.getStatus(), s.getCompletedAt(), s.getCompletedBy())).toList();
    }
    private void verifyFingerprints(List<DischargeStep> rows, List<StepVersion> versions) {
        if (versions == null || !fingerprints(rows).equals(versions))
            throw new ApiException(HttpStatus.CONFLICT, "DISCHARGE_DOCUMENTS_CHANGED", "Les documents ont changÃ© pendant la validation mÃ©dicale.");
    }
    private FinalDischargeBundleBuilder.ClinicalDocument scribeDocument(
            ScribeReportClient.Report report, DischargeStep step, DischargeWorkflow workflow) {
        if (step.getStatus() != DischargeStepStatus.COMPLETED || report == null
                || !workflow.getDoctorInpe().equals(report.validatedBy())
                || !workflow.getPatientIns().equals(report.patientIns()) || !workflow.getEncounterId().equals(report.encounterId()))
            throw incomplete("Le rapport Scribe validÃ© ne correspond pas au mÃ©decin, patient ou sÃ©jour.");
        requireDocument(report.draft(), report.validatedBy(), report.validatedAt(), "compte rendu Scribe");
        return clinical("REPORT", "Compte rendu m\u00e9dical valid\u00e9", report, report.validatedBy(), report.validatedBy(), report.validatedAt());
    }
    private FinalDischargeBundleBuilder.ClinicalDocument reportDocument(
            ReportDraftStore.Draft report, DischargeStep step, DischargeWorkflow workflow) {
        if (step.getStatus() != DischargeStepStatus.COMPLETED || report == null || report.content() == null)
            throw incomplete("Le compte rendu doit Ãªtre validÃ© avant de prÃ©parer le dossier final.");
        String validator = step.getCompletedBy() == null ? report.updatedBy() : step.getCompletedBy();
        Instant date = step.getCompletedAt() == null ? report.updatedAt() : step.getCompletedAt();
        requireDocument(mapper.valueToTree(report.content()), validator, date, "compte rendu");
        return clinical("REPORT", "Compte rendu m\u00e9dical valid\u00e9", report.content(), workflow.getDoctorInpe(), validator, date);
    }
    private ReportDraftStore store() {
        ReportDraftStore value = stores.getIfAvailable();
        if (value == null) throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "DOCUMENT_STORAGE_UNAVAILABLE", "Stockage des documents indisponible.");
        return value;
    }
}
