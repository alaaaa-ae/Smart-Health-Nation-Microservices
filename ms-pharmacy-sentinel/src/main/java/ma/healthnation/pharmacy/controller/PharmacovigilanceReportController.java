package ma.healthnation.pharmacy.controller;

import java.net.URI;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import ma.healthnation.pharmacy.dto.PharmacovigilanceReportRequest;
import ma.healthnation.pharmacy.dto.PharmacovigilanceReportResponse;
import ma.healthnation.pharmacy.service.PharmacovigilanceReportService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Validated
@RestController
@RequestMapping("/api/v1/sentinel/pharmacovigilance/reports")
public class PharmacovigilanceReportController {
    private final PharmacovigilanceReportService service;

    public PharmacovigilanceReportController(PharmacovigilanceReportService service) {
        this.service = service;
    }

    @PostMapping
    public ResponseEntity<PharmacovigilanceReportResponse> report(
            @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody PharmacovigilanceReportRequest request) {
        var response = service.report(jwt, request);
        return ResponseEntity.created(URI.create("/api/v1/sentinel/pharmacovigilance/reports/" + response.id()))
                .body(response);
    }

    @GetMapping
    public List<PharmacovigilanceReportResponse> listOwn(
            @AuthenticationPrincipal Jwt jwt,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int limit) {
        return service.listOwn(jwt, limit);
    }

    @GetMapping("/{id}")
    public PharmacovigilanceReportResponse getOwn(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return service.getOwn(jwt, id);
    }

    @PostMapping("/{id}/retry")
    public PharmacovigilanceReportResponse retryOwn(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return service.retryOwn(jwt, id);
    }
}
