package ma.healthnation.pharmacy.dto;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import ma.healthnation.pharmacy.entity.AdverseEventOutcome;
import ma.healthnation.pharmacy.entity.AdverseEventSeverity;
import ma.healthnation.pharmacy.entity.PharmacovigilanceReportStatus;
import ma.healthnation.pharmacy.entity.PharmacovigilanceAuthority;
import ma.healthnation.pharmacy.entity.PharmacovigilanceSubmissionStatus;

public record PharmacovigilanceReportResponse(
        UUID id,
        String medicationSystem,
        String medicationCode,
        String suspectedProductName,
        String dosageAndRoute,
        LocalDate treatmentStartedOn,
        LocalDate treatmentEndedOn,
        LocalDate reactionOnsetDate,
        String reactionDescription,
        AdverseEventSeverity reporterAssessedSeverity,
        AdverseEventOutcome reporterReportedOutcome,
        String correctiveAction,
        PharmacovigilanceReportStatus status,
        Instant reportedAt,
        PharmacovigilanceAuthority destination,
        PharmacovigilanceSubmissionStatus submissionStatus,
        String authorityReference,
        Instant submittedAt,
        String submissionMessage) {
}
