package ma.smarthealth.g5.discharge.report;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.util.Optional;
import ma.smarthealth.g5.discharge.domain.DischargeStep;
import ma.smarthealth.g5.discharge.domain.DischargeStepType;
import ma.smarthealth.g5.discharge.exception.DischargeStepNotFoundException;
import ma.smarthealth.g5.discharge.instructions.InstructionsDraftRequest;
import ma.smarthealth.g5.discharge.prescription.PrescriptionDraftRequest;
import ma.smarthealth.g5.discharge.dto.request.DischargeReportRequest;
import ma.smarthealth.g5.discharge.repository.DischargeStepRepository;
import org.springframework.stereotype.Component;

/** Stores one JSON document on each existing discharge_steps row. All writes join the caller's JPA transaction. */
@Component
public class JpaReportDraftStore implements ReportDraftStore {
    private final DischargeStepRepository steps;
    private final ObjectMapper mapper;

    public JpaReportDraftStore(DischargeStepRepository steps, ObjectMapper mapper) {
        this.steps = steps;
        this.mapper = mapper;
    }

    private record Stored<T>(T content, Instant updatedAt, String updatedBy) {}

    private DischargeStep row(long id, DischargeStepType type) {
        return steps.findByDischarge_IdAndStepType(id, type).orElseThrow(DischargeStepNotFoundException::new);
    }

    private <T> Optional<Stored<T>> read(long id, DischargeStepType type, Class<T> valueType) {
        JsonNode envelope = row(id, type).getDocumentContent();
        if (envelope == null || !envelope.hasNonNull("content")) return Optional.empty();
        return stored(envelope, envelope.get("content"), valueType);
    }

    private <T> Optional<Stored<T>> stored(JsonNode envelope, JsonNode value, Class<T> valueType) {
        if (value == null || value.isNull()) return Optional.empty();
        T content = mapper.convertValue(value, valueType);
        JsonNode time = envelope.hasNonNull("updatedAt") ? envelope.get("updatedAt")
                : value.hasNonNull("updatedAt") ? value.get("updatedAt") : value.get("validatedAt");
        Instant updatedAt = time == null || time.isNull() ? null : Instant.parse(time.asText());
        String updatedBy = envelope.hasNonNull("updatedBy") ? envelope.get("updatedBy").asText()
                : value.hasNonNull("actorId") ? value.get("actorId").asText() : null;
        return Optional.of(new Stored<>(content, updatedAt, updatedBy));
    }

    private <T> Optional<Stored<T>> readDecisionValue(long id, String key, Class<T> valueType, boolean draft) {
        JsonNode envelope = row(id, DischargeStepType.MEDICAL_DECISION).getDocumentContent();
        if (envelope == null) return Optional.empty();
        JsonNode value = envelope.get(key);
        if (value != null) return stored(envelope, value, valueType);

        // Older releases stored either the draft or the validated decision under `content`.
        JsonNode legacy = envelope.get("content");
        if (legacy == null) return Optional.empty();
        boolean wasValidated = legacy.hasNonNull("validatedAt");
        return wasValidated == !draft ? stored(envelope, legacy, valueType) : Optional.empty();
    }

    private void writeDecisionValue(long id, String key, Object content) {
        DischargeStep step = row(id, DischargeStepType.MEDICAL_DECISION);
        ObjectNode envelope = step.getDocumentContent() instanceof ObjectNode existing
                ? existing : mapper.createObjectNode();

        // Keep historical content when first upgrading a row, and classify it by its timestamp field.
        JsonNode legacy = envelope.get("content");
        if (legacy != null && !legacy.isNull()) {
            if (legacy.hasNonNull("validatedAt")) envelope.set("decision", legacy.deepCopy());
            else if (legacy.hasNonNull("updatedAt")) envelope.set("decisionDraft", legacy.deepCopy());
            envelope.remove("content");
        }
        envelope.set(key, mapper.valueToTree(content));
        step.setDocumentContent(envelope);
        steps.save(step);
    }

    private void write(long id, DischargeStepType type, Object content, Instant updatedAt, String updatedBy) {
        ObjectNode envelope = mapper.createObjectNode();
        envelope.set("content", mapper.valueToTree(content));
        if (updatedAt != null) envelope.put("updatedAt", updatedAt.toString());
        if (updatedBy != null) envelope.put("updatedBy", updatedBy);
        DischargeStep step = row(id, type);
        step.setDocumentContent(envelope);
        steps.save(step);
    }

    @Override public Optional<Draft> find(long id) {
        return read(id, DischargeStepType.REPORT, DischargeReportRequest.class)
            .map(v -> new Draft(v.content(), v.updatedAt(), v.updatedBy()));
    }
    @Override public void put(long id, Draft draft) {
        write(id, DischargeStepType.REPORT, draft.content(), draft.updatedAt(), draft.updatedBy());
    }
    @Override public void restore(long id, Optional<Draft> previous) { /* JPA transaction rollback restores the row. */ }

    @Override public Optional<PrescriptionDraft> findPrescription(long id) {
        return read(id, DischargeStepType.PRESCRIPTION, PrescriptionDraftRequest.class)
            .map(v -> new PrescriptionDraft(v.content(), v.updatedAt(), v.updatedBy()));
    }
    @Override public void putPrescription(long id, PrescriptionDraft draft) {
        write(id, DischargeStepType.PRESCRIPTION, draft.content(), draft.updatedAt(), draft.updatedBy());
    }
    @Override public void restorePrescription(long id, Optional<PrescriptionDraft> previous) { /* JPA transaction rollback restores the row. */ }

    @Override public Optional<InstructionsDraft> findInstructions(long id) {
        return read(id, DischargeStepType.INSTRUCTIONS, InstructionsDraftRequest.class)
            .map(v -> new InstructionsDraft(v.content(), v.updatedAt(), v.updatedBy()));
    }
    @Override public void putInstructions(long id, InstructionsDraft draft) {
        write(id, DischargeStepType.INSTRUCTIONS, draft.content(), draft.updatedAt(), draft.updatedBy());
    }
    @Override public void restoreInstructions(long id, Optional<InstructionsDraft> previous) { /* JPA transaction rollback restores the row. */ }

    @Override public Optional<MedicalDecisionDraft> findDecisionDraft(long id) {
        return readDecisionValue(id, "decisionDraft", MedicalDecisionDraft.class, true)
            .map(v -> new MedicalDecisionDraft(v.content().observations(), v.content().actorId(), v.updatedAt()));
    }
    @Override public void putDecisionDraft(long id, MedicalDecisionDraft draft) {
        writeDecisionValue(id, "decisionDraft", draft);
    }
    @Override public void restoreDecisionDraft(long id, Optional<MedicalDecisionDraft> previous) { /* JPA transaction rollback restores the row. */ }

    @Override public Optional<MedicalDecision> findDecision(long id) {
        return readDecisionValue(id, "decision", MedicalDecision.class, false)
            .map(Stored::content);
    }
    @Override public void putDecision(long id, MedicalDecision decision) {
        writeDecisionValue(id, "decision", decision);
    }
    @Override public void restoreDecision(long id, Optional<MedicalDecision> previous) { /* JPA transaction rollback restores the row. */ }
}
