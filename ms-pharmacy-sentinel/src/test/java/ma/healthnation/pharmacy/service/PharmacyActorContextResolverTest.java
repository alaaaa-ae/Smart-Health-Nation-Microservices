package ma.healthnation.pharmacy.service;

import java.util.List;
import java.util.Map;

import ma.healthnation.pharmacy.config.DispensationSettings;
import ma.healthnation.pharmacy.controller.PharmacyActorContextResolver;
import ma.healthnation.pharmacy.repository.PharmacyAssignmentRepository;
import ma.healthnation.pharmacy.repository.PharmacyAssignmentRepository.Office;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PharmacyActorContextResolverTest {
    private final PharmacyAssignmentRepository assignments = mock();
    private final DispensationSettings settings =
            new DispensationSettings(null, null, null, Map.of("42", "DEMO"), Map.of(), Map.of());
    private final Jwt jwt = Jwt.withTokenValue("test").header("alg", "RS256")
            .claim("roles", List.of("PHARMACIEN")).claim("uid", "42").claim("inpe", "INPE42").build();

    @Test
    void multipleOfficesRequireExplicitAuthorizedSelection() {
        var resolver = new PharmacyActorContextResolver(settings, assignments, false);
        when(assignments.accessibleOffices("42", "INPE42")).thenReturn(List.of(
                new Office("RAB-1", "Rabat"), new Office("CAS-1", "Casablanca")));
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseStatusException.class,
                () -> resolver.resolve(jwt, null)).getStatusCode());
        assertEquals("CAS-1", resolver.resolve(jwt, "cas-1").officeCode());
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class,
                () -> resolver.resolve(jwt, "OTHER")).getStatusCode());
    }

    @Test
    void endingLastAssignmentDoesNotRestoreDemoAccess() {
        var resolver = new PharmacyActorContextResolver(settings, assignments, true);
        when(assignments.accessibleOffices("42", "INPE42")).thenReturn(List.of());
        when(assignments.hasAssignmentHistory("42")).thenReturn(true);
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class,
                () -> resolver.resolve(jwt, "DEMO")).getStatusCode());
    }
}
