package ma.healthnation.pharmacy.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import ma.healthnation.pharmacy.entity.ShortageAvailability;

/** The medicine identifier is an opaque system/code pair until the official catalogue is connected. */
public record ShortageReportRequest(
        @NotBlank @Size(max = 255) String medicationSystem,
        @NotBlank @Size(max = 128) String medicationCode,
        @NotNull ShortageAvailability availability) {
}
