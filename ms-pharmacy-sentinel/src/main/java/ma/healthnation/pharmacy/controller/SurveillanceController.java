package ma.healthnation.pharmacy.controller;

import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import ma.healthnation.pharmacy.repository.SanitarySignalRepository.Signal;
import ma.healthnation.pharmacy.service.RegionLabels;
import ma.healthnation.pharmacy.service.SanitarySurveillanceService;
import org.springframework.http.ProblemDetail;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Review of sanitary signals by the pharmacy administration (ADMIN_PHARMACIE only). */
@RestController
@RequestMapping("/api/v1/sentinel/surveillance")
class SurveillanceController {
    private final SanitarySurveillanceService service;

    SurveillanceController(SanitarySurveillanceService service) {
        this.service = service;
    }

    @GetMapping("/signals")
    List<SignalView> signals(@AuthenticationPrincipal Jwt jwt, @RequestParam(required = false) String status,
                             @RequestParam(required = false) String region,
                             @RequestParam(required = false) Integer limit) {
        PharmacyController.requireAdmin(jwt);
        return service.list(status, region, limit).stream().map(SignalView::of).toList();
    }

    @GetMapping("/signals/{id}")
    SignalView signal(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        PharmacyController.requireAdmin(jwt);
        return SignalView.of(service.get(id));
    }

    @PostMapping("/signals/{id}/dismiss")
    SignalView dismiss(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
                       @RequestBody(required = false) ReviewRequest request) {
        PharmacyController.requireAdmin(jwt);
        return SignalView.of(service.dismiss(id, actorUid(jwt), request == null ? null : request.note()));
    }

    @PostMapping("/signals/{id}/escalate")
    SignalView escalate(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
                        @RequestBody(required = false) ReviewRequest request) {
        PharmacyController.requireAdmin(jwt);
        return SignalView.of(service.escalate(id, actorUid(jwt), request == null ? null : request.note()));
    }

    /** Runs the detection now (the same job also runs every night). */
    @PostMapping("/run")
    SanitarySurveillanceService.RunResult run(@AuthenticationPrincipal Jwt jwt) {
        PharmacyController.requireAdmin(jwt);
        return service.run();
    }

    private static String actorUid(Jwt jwt) {
        String uid = jwt.getClaimAsString("uid");
        return uid == null || uid.isBlank() ? jwt.getSubject() : uid;
    }

    @ExceptionHandler(ResponseStatusException.class)
    ProblemDetail businessError(ResponseStatusException error) {
        return ProblemDetail.forStatusAndDetail(error.getStatusCode(), error.getReason());
    }

    record ReviewRequest(@Size(max = 500) String note) {}

    record SignalView(UUID id, String type, String regionCode, String regionLabel, String subject,
                      LocalDate periodStart, LocalDate periodEnd, BigDecimal observed, BigDecimal expected,
                      BigDecimal score, String status, Instant detectedAt, String reviewedByUid,
                      Instant reviewedAt, String reviewNote) {
        static SignalView of(Signal s) {
            return new SignalView(s.id(), s.type(), s.regionCode(), RegionLabels.label(s.regionCode()), s.subject(),
                    s.periodStart(), s.periodEnd(), s.observed(), s.expected(), s.score(), s.status(),
                    s.detectedAt(), s.reviewedByUid(), s.reviewedAt(), s.reviewNote());
        }
    }
}
