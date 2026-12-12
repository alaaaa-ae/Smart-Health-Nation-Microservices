package ma.healthnation.pharmacy.dto;

import java.math.BigDecimal;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import ma.healthnation.pharmacy.entity.PharmacySector;

public record PharmacyDto(
        @NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{1,64}") String code,
        @NotBlank @Size(max = 160) String name,
        @NotBlank @Size(max = 255) String address,
        @NotBlank @Size(max = 32) String regionCode,
        @NotBlank @Size(max = 32) String provinceCode,
        @Size(max = 32) String communeCode,
        @Size(max = 32) String phone,
        @NotNull(groups = ManualEntry.class) @DecimalMin("-90") @DecimalMax("90") BigDecimal latitude,
        @NotNull(groups = ManualEntry.class) @DecimalMin("-180") @DecimalMax("180") BigDecimal longitude,
        PharmacySector sector) {

    public interface ManualEntry extends jakarta.validation.groups.Default {}

    public PharmacyDto(String code, String name, String address, String regionCode, String provinceCode,
                       String communeCode, String phone, BigDecimal latitude, BigDecimal longitude) {
        this(code, name, address, regionCode, provinceCode, communeCode, phone, latitude, longitude,
                PharmacySector.PRIVATE);
    }
}
