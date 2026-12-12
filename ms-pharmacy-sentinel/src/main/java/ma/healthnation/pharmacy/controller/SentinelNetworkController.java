package ma.healthnation.pharmacy.controller;

import java.util.List;
import ma.healthnation.pharmacy.repository.SentinelNetworkRepository;
import ma.healthnation.pharmacy.service.SentinelNetworkService;
import org.springframework.http.ProblemDetail;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Administration of the sentinel network (ADMIN_PHARMACIE only). */
@RestController
@RequestMapping("/api/v1/sentinel")
class SentinelNetworkController {
    private final SentinelNetworkService service;

    SentinelNetworkController(SentinelNetworkService service) {
        this.service = service;
    }

    @GetMapping("/sentinel-network")
    List<SentinelNetworkRepository.Member> members(@AuthenticationPrincipal Jwt jwt) {
        PharmacyController.requireAdmin(jwt);
        return service.members();
    }

    @GetMapping("/pharmacies/{code}/sentinel")
    SentinelNetworkService.Status status(@AuthenticationPrincipal Jwt jwt, @PathVariable String code) {
        PharmacyController.requireAdmin(jwt);
        return service.status(code);
    }

    @PutMapping("/pharmacies/{code}/sentinel")
    SentinelNetworkService.Status enroll(@AuthenticationPrincipal Jwt jwt, @PathVariable String code) {
        PharmacyController.requireAdmin(jwt);
        return service.enroll(code, actorUid(jwt));
    }

    @DeleteMapping("/pharmacies/{code}/sentinel")
    SentinelNetworkService.Status leave(@AuthenticationPrincipal Jwt jwt, @PathVariable String code) {
        PharmacyController.requireAdmin(jwt);
        return service.leave(code, actorUid(jwt));
    }

    private static String actorUid(Jwt jwt) {
        String uid = jwt.getClaimAsString("uid");
        return uid == null || uid.isBlank() ? jwt.getSubject() : uid;
    }

    @ExceptionHandler(ResponseStatusException.class)
    ProblemDetail businessError(ResponseStatusException error) {
        return ProblemDetail.forStatusAndDetail(error.getStatusCode(), error.getReason());
    }
}
