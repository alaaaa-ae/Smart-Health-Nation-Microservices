package ma.smarthealth.g5.discharge.validation;

import java.time.Instant;

public record MedicalDecisionDraftResponse(long dischargeId, String observations, String updatedBy, Instant updatedAt) {
    @Override public String toString() { return "MedicalDecisionDraftResponse[clinical content redacted]"; }
}
