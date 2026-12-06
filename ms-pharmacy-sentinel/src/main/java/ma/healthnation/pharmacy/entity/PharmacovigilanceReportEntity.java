package ma.healthnation.pharmacy.entity;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** Confidential local report; contains no direct patient identifier and is not a CAPM submission. */
public record PharmacovigilanceReportEntity(
        UUID id,
        String pharmacyCode,
        String reporterUid,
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
