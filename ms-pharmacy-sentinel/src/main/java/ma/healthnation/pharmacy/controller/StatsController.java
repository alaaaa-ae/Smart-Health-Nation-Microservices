package ma.healthnation.pharmacy.controller;

import java.util.Arrays;
import java.util.Collection;
import java.util.Set;
import java.util.stream.Stream;
import ma.healthnation.pharmacy.dto.StatsResponse;
import ma.healthnation.pharmacy.service.PharmacyStatsService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * Platform statistics (pharmacy-stats-v2 contract), read by the data warehouse and the admin dashboard.
 * Same access rule as the G1 /stats endpoint, plus the pharmacy administrator role.
 */
@RestController
class StatsController {
    private final PharmacyStatsService stats;

    StatsController(PharmacyStatsService stats) {
        this.stats = stats;
    }

    @GetMapping("/api/v1/sentinel/stats")
    StatsResponse stats(@AuthenticationPrincipal Jwt jwt) {
        if (!StatsAccess.allows(jwt)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Accès aux statistiques refusé.");
        }
        return stats.generate();
    }

    @ExceptionHandler(ResponseStatusException.class)
    ProblemDetail businessError(ResponseStatusException error) {
        return ProblemDetail.forStatusAndDetail(error.getStatusCode(), error.getReason());
    }

    /** Warehouse client tokens (client_credentials) carry the stats.read scope but no uid nor roles. */
    static final class StatsAccess {
        private static final Set<String> SCOPES = Set.of("stats.read", "SCOPE_stats.read");
        private static final Set<String> ROLES = Set.of("ADMIN_PHARMACIE", "SUPER_ADMIN", "SUPERVISION");

        private StatsAccess() {}

        static boolean allows(Jwt jwt) {
            if (jwt == null) return false;
            return claimValues(jwt.getClaims().get("scope")).anyMatch(SCOPES::contains)
                    || claimValues(jwt.getClaims().get("scp")).anyMatch(SCOPES::contains)
                    || claimValues(jwt.getClaims().get("roles")).anyMatch(ROLES::contains);
        }

        private static Stream<String> claimValues(Object claim) {
            if (claim instanceof String value) return Arrays.stream(value.split("\\s+"));
            if (claim instanceof Collection<?> values) {
                return values.stream().filter(String.class::isInstance).map(String.class::cast);
            }
            return Stream.empty();
        }
    }
}
