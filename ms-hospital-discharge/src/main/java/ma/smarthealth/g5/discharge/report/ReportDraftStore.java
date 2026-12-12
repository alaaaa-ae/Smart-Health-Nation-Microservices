package ma.smarthealth.g5.discharge.report;

import java.time.Instant;
import java.util.Optional;
import ma.smarthealth.g5.discharge.dto.request.DischargeReportRequest;
import ma.smarthealth.g5.discharge.prescription.PrescriptionDraftRequest;
import ma.smarthealth.g5.discharge.instructions.InstructionsDraftRequest;

/** G5-owned document persistence; the Scribe source itself remains in Scribe and is referenced by event. */
public interface ReportDraftStore {
    record Draft(DischargeReportRequest content, Instant updatedAt, String updatedBy) {
        public Draft(DischargeReportRequest content, Instant updatedAt) { this(content, updatedAt, null); }
    }
    Optional<Draft> find(long workflowId);
    void put(long workflowId, Draft draft);
    void restore(long workflowId, Optional<Draft> previous);
    record PrescriptionDraft(PrescriptionDraftRequest content, Instant updatedAt, String updatedBy) {
        public PrescriptionDraft(PrescriptionDraftRequest content, Instant updatedAt) { this(content, updatedAt, null); }
    }
    Optional<PrescriptionDraft> findPrescription(long workflowId);
    void putPrescription(long workflowId, PrescriptionDraft draft);
    void restorePrescription(long workflowId, Optional<PrescriptionDraft> previous);
    record InstructionsDraft(InstructionsDraftRequest content, Instant updatedAt, String updatedBy) {
        public InstructionsDraft(InstructionsDraftRequest content, Instant updatedAt) { this(content, updatedAt, null); }
    }
    Optional<InstructionsDraft> findInstructions(long workflowId);
    void putInstructions(long workflowId, InstructionsDraft draft);
    void restoreInstructions(long workflowId, Optional<InstructionsDraft> previous);
    record MedicalDecision(String observations, String actorId, Instant validatedAt) {
        @Override public String toString() { return "MedicalDecision[clinical content redacted]"; }
    }
    record MedicalDecisionDraft(String observations, String actorId, Instant updatedAt) {
        @Override public String toString() { return "MedicalDecisionDraft[clinical content redacted]"; }
    }
    Optional<MedicalDecisionDraft> findDecisionDraft(long workflowId);
    void putDecisionDraft(long workflowId, MedicalDecisionDraft draft);
    void restoreDecisionDraft(long workflowId, Optional<MedicalDecisionDraft> previous);
    Optional<MedicalDecision> findDecision(long workflowId);
    void putDecision(long workflowId, MedicalDecision decision);
    void restoreDecision(long workflowId, Optional<MedicalDecision> previous);
}
