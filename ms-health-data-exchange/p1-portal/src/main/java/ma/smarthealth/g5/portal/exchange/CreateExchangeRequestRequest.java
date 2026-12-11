package ma.smarthealth.g5.portal.exchange;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record CreateExchangeRequestRequest(
        @NotBlank @Pattern(regexp = "[A-Za-z0-9-]{3,64}") String patientIns,
        @NotBlank @Pattern(regexp = "[A-Za-z0-9._:-]{1,100}") String patientReference,
        @Pattern(regexp = "[A-Za-z0-9._:-]{1,100}") String encounterId,
        @NotBlank @Pattern(regexp = "[A-Za-z0-9._:-]{1,64}") String sourceHospitalId,
        @NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{2,64}") String documentCategory,
        @NotBlank @Size(min = 10, max = 500) String reason) {
}
