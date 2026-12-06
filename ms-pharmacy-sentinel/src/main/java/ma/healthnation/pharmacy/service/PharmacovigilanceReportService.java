package ma.healthnation.pharmacy.service;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import ma.healthnation.pharmacy.controller.PharmacyActorContextResolver;
import ma.healthnation.pharmacy.dto.PharmacovigilanceReportRequest;
import ma.healthnation.pharmacy.dto.PharmacovigilanceReportResponse;
import ma.healthnation.pharmacy.entity.PharmacovigilanceReportEntity;
import ma.healthnation.pharmacy.entity.PharmacovigilanceReportStatus;
import ma.healthnation.pharmacy.entity.PharmacovigilanceSubmissionStatus;
import ma.healthnation.pharmacy.integration.PharmacovigilanceAuthorityClient;
import ma.healthnation.pharmacy.repository.PharmacovigilanceReportRepository;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class PharmacovigilanceReportService {
    private final PharmacovigilanceReportRepository reports;
    private final PharmacyActorContextResolver actorResolver;
    private final PharmacovigilanceAuthorityClient authorityClient;

    public PharmacovigilanceReportService(
            PharmacovigilanceReportRepository reports,
            PharmacyActorContextResolver actorResolver,
            PharmacovigilanceAuthorityClient authorityClient) {
        this.reports = reports;
        this.actorResolver = actorResolver;
        this.authorityClient = authorityClient;
    }

    @Transactional
    public PharmacovigilanceReportResponse report(Jwt jwt, PharmacovigilanceReportRequest request) {
        var actor = actorResolver.resolve(jwt);
        if (request.treatmentStartedOn() != null && request.treatmentEndedOn() != null
                && request.treatmentEndedOn().isBefore(request.treatmentStartedOn())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "La fin du traitement ne peut pas preceder son debut");
        }
        if (request.treatmentStartedOn() != null && request.treatmentStartedOn().isAfter(request.reactionOnsetDate())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Le debut du traitement ne peut pas suivre la date de l'effet declare");
        }

        var report = new PharmacovigilanceReportEntity(
                UUID.randomUUID(),
                actor.officeCode(),
                actor.uid(),
                request.medicationSystem(),
                request.medicationCode(),
                request.suspectedProductName().trim(),
                trimToNull(request.dosageAndRoute()),
                request.treatmentStartedOn(),
                request.treatmentEndedOn(),
                request.reactionOnsetDate(),
                request.reactionDescription().trim(),
                request.reporterAssessedSeverity(),
                request.reporterReportedOutcome(),
                trimToNull(request.correctiveAction()),
                PharmacovigilanceReportStatus.LOCAL_RECORDED,
                Instant.now(),
                request.destination(),
                PharmacovigilanceSubmissionStatus.NOT_SUBMITTED,
                null,
                null,
                null);
        reports.insert(report);

        var receipt = authorityClient.submit(request.destination(), report);
        Instant submittedAt = receipt.status() == PharmacovigilanceSubmissionStatus.FAILED ? null : Instant.now();
        reports.updateSubmission(report.id(), receipt.status(), receipt.reference(),
                submittedAt == null ? null : OffsetDateTime.ofInstant(submittedAt, ZoneOffset.UTC),
                receipt.message());
        return response(new PharmacovigilanceReportEntity(
                report.id(), report.pharmacyCode(), report.reporterUid(), report.medicationSystem(),
                report.medicationCode(), report.suspectedProductName(), report.dosageAndRoute(),
                report.treatmentStartedOn(), report.treatmentEndedOn(), report.reactionOnsetDate(),
                report.reactionDescription(), report.reporterAssessedSeverity(), report.reporterReportedOutcome(),
                report.correctiveAction(), report.status(), report.reportedAt(), request.destination(),
                receipt.status(), receipt.reference(), submittedAt, receipt.message()));
    }

    @Transactional(readOnly = true)
    public List<PharmacovigilanceReportResponse> listOwn(Jwt jwt, int limit) {
        var actor = actorResolver.resolve(jwt);
        return reports.findByReporter(actor.uid(), limit).stream().map(this::response).toList();
    }

    @Transactional(readOnly = true)
    public PharmacovigilanceReportResponse getOwn(Jwt jwt, UUID id) {
        var actor = actorResolver.resolve(jwt);
        return reports.findByIdAndReporter(id, actor.uid()).map(this::response)
                .orElseThrow(this::notFound);
    }

    @Transactional
    public PharmacovigilanceReportResponse retryOwn(Jwt jwt, UUID id) {
        var actor = actorResolver.resolve(jwt);
        var report = reports.findByIdAndReporter(id, actor.uid()).orElseThrow(this::notFound);
        if (report.submissionStatus() != PharmacovigilanceSubmissionStatus.FAILED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Seules les transmissions en echec peuvent etre relancees");
        }
        var receipt = authorityClient.submit(report.destination(), report);
        Instant submittedAt = receipt.status() == PharmacovigilanceSubmissionStatus.FAILED ? null : Instant.now();
        reports.updateSubmission(report.id(), receipt.status(), receipt.reference(),
                submittedAt == null ? null : OffsetDateTime.ofInstant(submittedAt, ZoneOffset.UTC),
                receipt.message());
        return response(new PharmacovigilanceReportEntity(
                report.id(), report.pharmacyCode(), report.reporterUid(), report.medicationSystem(),
                report.medicationCode(), report.suspectedProductName(), report.dosageAndRoute(),
                report.treatmentStartedOn(), report.treatmentEndedOn(), report.reactionOnsetDate(),
                report.reactionDescription(), report.reporterAssessedSeverity(), report.reporterReportedOutcome(),
                report.correctiveAction(), report.status(), report.reportedAt(), report.destination(),
                receipt.status(), receipt.reference(), submittedAt, receipt.message()));
    }

    private PharmacovigilanceReportResponse response(PharmacovigilanceReportEntity report) {
        return new PharmacovigilanceReportResponse(
                report.id(), report.medicationSystem(), report.medicationCode(), report.suspectedProductName(),
                report.dosageAndRoute(), report.treatmentStartedOn(), report.treatmentEndedOn(),
                report.reactionOnsetDate(), report.reactionDescription(), report.reporterAssessedSeverity(),
                report.reporterReportedOutcome(), report.correctiveAction(), report.status(), report.reportedAt(),
                report.destination(), report.submissionStatus(), report.authorityReference(), report.submittedAt(),
                report.submissionMessage());
    }

    private String trimToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Declaration introuvable");
    }
}
