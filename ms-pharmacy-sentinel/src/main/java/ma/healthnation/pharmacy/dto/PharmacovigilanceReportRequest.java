package ma.healthnation.pharmacy.dto;

import java.time.LocalDate;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import ma.healthnation.pharmacy.entity.AdverseEventOutcome;
import ma.healthnation.pharmacy.entity.AdverseEventSeverity;
import ma.healthnation.pharmacy.entity.PharmacovigilanceAuthority;

/** Input deliberately excludes patient names, contact details, CIN, INS, and attachments. */
public record PharmacovigilanceReportRequest(
        @NotBlank @Size(max = 255) String medicationSystem,
        @NotBlank @Size(max = 128) String medicationCode,
        @NotBlank @Size(max = 200) String suspectedProductName,
        @Size(max = 200) String dosageAndRoute,
        LocalDate treatmentStartedOn,
        LocalDate treatmentEndedOn,
        @NotNull LocalDate reactionOnsetDate,
        @NotBlank @Size(max = 4000) String reactionDescription,
        @NotNull AdverseEventSeverity reporterAssessedSeverity,
        @NotNull AdverseEventOutcome reporterReportedOutcome,
        @Size(max = 1000) String correctiveAction,
        @NotNull PharmacovigilanceAuthority destination) {
}
