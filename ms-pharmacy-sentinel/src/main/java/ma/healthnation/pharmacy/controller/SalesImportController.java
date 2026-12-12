package ma.healthnation.pharmacy.controller;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.net.URI;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import ma.healthnation.pharmacy.dto.SalesBatchResponse;
import ma.healthnation.pharmacy.dto.SalesImportRequest;
import ma.healthnation.pharmacy.repository.SalesRepository;
import ma.healthnation.pharmacy.service.SalesImportService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * Sales collection. Pharmacist endpoints follow the stock pattern
 * (/pharmacist/offices/{office}/...): the office is checked against the caller's assignment.
 */
@Validated
@RestController
class SalesImportController {
    private final SalesImportService service;
    private final PharmacyActorContextResolver actors;

    SalesImportController(SalesImportService service, PharmacyActorContextResolver actors) {
        this.service = service;
        this.actors = actors;
    }

    @PostMapping("/api/v1/sentinel/pharmacist/offices/{office}/sales/imports/preview")
    PreviewResponse preview(@AuthenticationPrincipal Jwt jwt, @PathVariable String office,
                            @Valid @RequestBody SalesImportRequest request) {
        actors.resolve(jwt, office);
        var preview = service.preview(request);
        return new PreviewResponse(preview.valid(), preview.dateErrors(), preview.rows());
    }

    @PostMapping("/api/v1/sentinel/pharmacist/offices/{office}/sales/imports")
    ResponseEntity<CommitResponse> commit(@AuthenticationPrincipal Jwt jwt, @PathVariable String office,
                                          @Valid @RequestBody SalesImportRequest request) {
        var actor = actors.resolve(jwt, office);
        var result = service.commit(actor, request, "CSV");
        var body = new CommitResponse(result.outcome(), result.batch(), result.rows());
        return switch (result.outcome()) {
            case ACCEPTED -> ResponseEntity.created(URI.create(
                    "/api/v1/sentinel/pharmacist/offices/" + actor.officeCode() + "/sales/imports/" + result.batch().id()))
                    .body(body);
            case ALREADY_IMPORTED -> ResponseEntity.ok(body);
            case REJECTED -> ResponseEntity.unprocessableEntity().body(body);
        };
    }

    @GetMapping("/api/v1/sentinel/pharmacist/offices/{office}/sales/imports")
    List<SalesBatchResponse> history(@AuthenticationPrincipal Jwt jwt, @PathVariable String office,
                                     @RequestParam(defaultValue = "50") @Min(1) @Max(100) int limit) {
        return service.history(actors.resolve(jwt, office), limit);
    }

    @GetMapping("/api/v1/sentinel/pharmacist/offices/{office}/sales/imports/{batch}/lines")
    List<SalesRepository.LineView> lines(@AuthenticationPrincipal Jwt jwt, @PathVariable String office,
                                         @PathVariable UUID batch) {
        return service.lines(actors.resolve(jwt, office), batch);
    }

    /** Administration: every batch received for one sales day. */
    @GetMapping("/api/v1/sentinel/sales/imports")
    List<SalesBatchResponse> batchesOfDay(@AuthenticationPrincipal Jwt jwt,
                                          @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        PharmacyController.requireAdmin(jwt);
        return service.batchesOfDay(date);
    }

    @ExceptionHandler(ResponseStatusException.class)
    ProblemDetail businessError(ResponseStatusException error) {
        return ProblemDetail.forStatusAndDetail(error.getStatusCode(), error.getReason());
    }

    record PreviewResponse(boolean valid, List<String> dateErrors, List<SalesImportService.Row> rows) {}

    record CommitResponse(SalesImportService.Outcome outcome, SalesBatchResponse batch,
                          List<SalesImportService.Row> rows) {}
}
