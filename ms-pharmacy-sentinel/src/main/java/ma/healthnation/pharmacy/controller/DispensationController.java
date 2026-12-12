package ma.healthnation.pharmacy.controller;

import ma.healthnation.pharmacy.service.DispensationService;

import java.util.UUID;
import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.ProblemDetail;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import static ma.healthnation.pharmacy.dto.DispensationContracts.*;

@RestController
@RequestMapping("/api/v1/sentinel/dispensation")
class DispensationController {
    private final DispensationService service;

    DispensationController(DispensationService service) {
        this.service = service;
    }

    @PostMapping("/identification")
    Eligibility identify(@AuthenticationPrincipal Jwt jwt,
                      @RequestHeader(name = PharmacyActorContextResolver.OFFICE_HEADER, required = false) String office, @Valid @RequestBody Identify request) {
        return service.identify(jwt, office, request);
    }

    @GetMapping("/{contextId}/prescription")
    Prescription read(@AuthenticationPrincipal Jwt jwt,
                      @RequestHeader(name = PharmacyActorContextResolver.OFFICE_HEADER, required = false) String office, @PathVariable UUID contextId,
                      @RequestParam @NotBlank @Size(max = 128) String reference) {
        return service.prescription(jwt, office, contextId, reference);
    }

    @PostMapping("/confirm")
    Status confirm(@AuthenticationPrincipal Jwt jwt,
                      @RequestHeader(name = PharmacyActorContextResolver.OFFICE_HEADER, required = false) String office, @Valid @RequestBody Confirm request) {
        return service.confirm(jwt, office, request);
    }

    @GetMapping("/{contextId}/prescriptions")
    List<Prescription> prescriptions(@AuthenticationPrincipal Jwt jwt,
                     @RequestHeader(name = PharmacyActorContextResolver.OFFICE_HEADER, required = false) String office,
                     @PathVariable UUID contextId) {
        return service.prescriptions(jwt, office, contextId);
    }

    @GetMapping("/{id}")
    Status status(@AuthenticationPrincipal Jwt jwt,
                      @RequestHeader(name = PharmacyActorContextResolver.OFFICE_HEADER, required = false) String office, @PathVariable UUID id) {
        return service.status(jwt, office, id);
    }

    @ExceptionHandler(ResponseStatusException.class)
    ProblemDetail businessError(ResponseStatusException failure) {
        return ProblemDetail.forStatusAndDetail(failure.getStatusCode(), failure.getReason());
    }
}
