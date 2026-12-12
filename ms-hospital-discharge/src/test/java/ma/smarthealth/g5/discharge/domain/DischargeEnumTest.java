package ma.smarthealth.g5.discharge.domain;

import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class DischargeEnumTest {
    @Test void valuesMatchOfficialSql() {
        assertThat(DischargeStatus.values()).extracting(Enum::name).containsExactly(
                "PREPARING", "WAITING_MEDICAL_VALIDATION", "WAITING_DEPARTURE", "WAITING_PUBLICATION", "PUBLISHED", "WAITING_G4_SYNC", "COMPLETED", "CANCELLED");
        assertThat(DischargeStepType.values()).extracting(Enum::name).containsExactly(
                "REPORT", "PRESCRIPTION", "MEDICAL_DECISION", "INSTRUCTIONS");
        assertThat(DischargeStepStatus.values()).extracting(Enum::name).containsExactly("PENDING", "COMPLETED", "NOT_APPLICABLE");
        assertThat(InvoiceStatus.values()).extracting(Enum::name).containsExactly("NOT_CREATED", "CREATED", "FAILED");
    }
}
