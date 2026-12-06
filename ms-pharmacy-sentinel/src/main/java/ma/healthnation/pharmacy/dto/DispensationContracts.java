package ma.healthnation.pharmacy.dto;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.UUID;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

public final class DispensationContracts {
    private DispensationContracts() {}

    public record Identify(@NotBlank @Size(max = 16) String cnie) {}
    public record Eligibility(UUID contextId, String organismeAmo, boolean droitsOuverts) {}
    public record Confirm(@NotNull UUID dispensationId, @NotNull UUID contextId,
                   @NotBlank @Size(max = 128) String prescriptionRef,
                   @NotEmpty @Size(max = 50) List<@NotNull @Valid SelectedLine> lines) {}
    public record SelectedLine(@NotBlank @Size(max = 128) String lineRef, @Positive int quantity) {}
    public record Prescription(String prescriptionRef, List<PrescriptionLine> lines) {}
    public record PrescriptionLine(String lineRef, String medicationCode, String name, String dosage,
                            java.math.BigDecimal prescribedQuantity, String unit) {}
    public record DpiPrescription(Prescription view, String subject, JsonNode medication, String quantityCode) {}
    public record DispensedLine(String prescriptionLineRef, String medicationCode, int quantityDispensed, String unit) {}
    public record Status(UUID dispensationId, String dpi, String facturation) {}
}
