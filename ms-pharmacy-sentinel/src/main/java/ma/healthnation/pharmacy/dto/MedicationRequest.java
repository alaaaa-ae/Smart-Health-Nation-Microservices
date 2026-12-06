package ma.healthnation.pharmacy.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record MedicationRequest(
        @NotBlank @Size(max = 255) String system,
        @NotBlank @Size(max = 128) String code,
        @NotBlank @Size(max = 160) String internationalNonproprietaryName,
        @NotBlank @Size(max = 160) String brandName,
        @NotBlank @Size(max = 80) String strength,
        @NotBlank @Size(max = 80) String pharmaceuticalForm,
        @Size(max = 32) String atcCode,
        @NotBlank @Size(max = 64) String dispensingUnit,
        @NotBlank @Size(max = 120) String productClass,
        @NotNull Boolean ordonnanceRequise) {
}
