package ma.healthnation.pharmacy.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record PublicPharmacyCreateRequest(
        @NotNull @Valid PharmacyDto pharmacy,
        @NotNull @Valid Pharmacist pharmacist) {

    public record Pharmacist(
            @NotBlank @Size(max = 80) String nom,
            @NotBlank @Size(max = 80) String prenom,
            @NotBlank @Pattern(regexp = "^[A-Za-z]{1,2}[0-9]{3,8}$") String cin,
            @NotBlank @Email @Size(max = 254) String email,
            @Pattern(regexp = "^\\+?[0-9]{8,15}$") String telephone) {
    }
}
