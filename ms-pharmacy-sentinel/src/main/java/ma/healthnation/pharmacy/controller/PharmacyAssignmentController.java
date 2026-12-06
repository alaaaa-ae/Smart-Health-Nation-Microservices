package ma.healthnation.pharmacy.controller;

import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import ma.healthnation.pharmacy.integration.G1PharmacistDirectory.PharmacistPage;
import ma.healthnation.pharmacy.repository.PharmacyAssignmentRepository.Assignment;
import ma.healthnation.pharmacy.repository.PharmacyAssignmentRepository.Office;
import ma.healthnation.pharmacy.service.PharmacyAssignmentService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/sentinel")
class PharmacyAssignmentController {
    private final PharmacyAssignmentService service;
    private final PharmacyActorContextResolver actors;

    PharmacyAssignmentController(PharmacyAssignmentService service, PharmacyActorContextResolver actors) {
        this.service = service;
        this.actors = actors;
    }

    @GetMapping("/pharmacists")
    PharmacistPage pharmacists(@AuthenticationPrincipal Jwt jwt, @RequestParam(defaultValue = "0") @Min(0) int page) {
        PharmacyController.requireAdmin(jwt);
        return service.pharmacists(page);
    }

    @GetMapping("/pharmacies/{code}/assignments")
    List<Assignment> assignments(@AuthenticationPrincipal Jwt jwt, @PathVariable String code) {
        PharmacyController.requireAdmin(jwt);
        return service.list(code);
    }

    @PostMapping("/pharmacies/{code}/assignments")
    @ResponseStatus(HttpStatus.CREATED)
    Assignment create(@AuthenticationPrincipal Jwt jwt, @PathVariable String code,
                      @Valid @RequestBody Assign request) {
        PharmacyController.requireAdmin(jwt);
        return service.create(code, request.pharmacistUid());
    }

    @PutMapping("/pharmacies/{code}/assignments/{id}/end")
    Assignment end(@AuthenticationPrincipal Jwt jwt, @PathVariable String code, @PathVariable UUID id) {
        PharmacyController.requireAdmin(jwt);
        return service.end(code, id);
    }

    @GetMapping("/me/pharmacies")
    List<Office> accessible(@AuthenticationPrincipal Jwt jwt) {
        return actors.accessibleOffices(jwt);
    }

    @ExceptionHandler(ResponseStatusException.class)
    ProblemDetail businessError(ResponseStatusException error) {
        return ProblemDetail.forStatusAndDetail(error.getStatusCode(), error.getReason());
    }

    record Assign(@NotNull @Positive Long pharmacistUid) {}
}
