package ma.smarthealth.g5.discharge.dto.request;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
public record CreateDischargeRequest(@NotBlank @Size(max = 100) String encounterId,
        @jakarta.validation.constraints.Pattern(regexp="[A-Za-z0-9-]{3,64}") String patientIns) {
    public CreateDischargeRequest(String encounterId) { this(encounterId,null); }
}

