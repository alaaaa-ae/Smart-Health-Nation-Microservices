package ma.smarthealth.g5.portal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import ma.smarthealth.g5.portal.exchange.ExchangeRequest;
import ma.smarthealth.g5.portal.exchange.ExchangeRequestMode;
import ma.smarthealth.g5.portal.exchange.ExchangeRequestStatus;
import ma.smarthealth.g5.portal.exchange.MockG4ExchangeDocumentClient;
import ma.smarthealth.g5.portal.security.UserContext;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class MockG4ExchangeDocumentClientTests {
    private static final String CATEGORY = "COMPTE_RENDU";

    private final MockG4ExchangeDocumentClient client = new MockG4ExchangeDocumentClient();
    private final UserContext doctor = new UserContext(
            "doctor-100", "INPE-DEMO-001", "Dr Amine Démo", "MEDECIN", List.of("MEDECIN"),
            List.of("HOSPITAL-RABAT", "HOSPITAL-CASA"), "HOSPITAL-RABAT", "fake-demo-token");

    @Test
    void supportsClearlySimulatedEmergencyAndReadsOnlyWithinActiveScope() {
        ExchangeRequest request = authorizedEmergencyRequest();

        assertThat(client.supportsEmergencyAuthorization()).isTrue();
        assertThat(client.checksAuthorizationOnDocumentRead()).isTrue();
        var document = client.findDocument(request, CATEGORY, doctor).get(0);
        var content = client.readDocument(request, document.documentReference(), doctor);

        assertThat(new String(content.content(), java.nio.charset.StandardCharsets.UTF_8))
                .contains("DOCUMENT FICTIF G5", "EMERGENCY", CATEGORY);
    }

    @Test
    void refusesAnotherDoctorOrHospital() {
        ExchangeRequest request = authorizedEmergencyRequest();
        UserContext anotherDoctor = new UserContext(
                "doctor-other", "INPE-OTHER", "Autre médecin", "MEDECIN", List.of("MEDECIN"),
                List.of("HOSPITAL-RABAT"), "HOSPITAL-RABAT", "fake-demo-token");

        assertForbidden(() -> client.findDocument(request, CATEGORY, anotherDoctor));

        UserContext anotherHospital = new UserContext(
                "doctor-100", "INPE-DEMO-001", "Dr Amine Démo", "MEDECIN", List.of("MEDECIN"),
                List.of("HOSPITAL-CASA"), "HOSPITAL-CASA", "fake-demo-token");
        assertForbidden(() -> client.findDocument(request, CATEGORY, anotherHospital));
    }

    @Test
    void refusesWrongCategoryExpiredAuthorizationAndUnknownDocument() {
        ExchangeRequest request = authorizedEmergencyRequest();

        assertForbidden(() -> client.findDocument(request, "IMAGERIE", doctor));

        request.setAuthorizationExpiresAt(LocalDateTime.now(ZoneOffset.UTC).minusSeconds(1));
        assertForbidden(() -> client.findDocument(request, CATEGORY, doctor));
        assertThatThrownBy(() -> client.readDocument(request, "not-the-demo-document", doctor))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("autorisation expirée");

        request.setAuthorizationExpiresAt(LocalDateTime.now(ZoneOffset.UTC).plusMinutes(5));
        assertThatThrownBy(() -> client.readDocument(request, "not-the-demo-document", doctor))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("introuvable");
    }

    private ExchangeRequest authorizedEmergencyRequest() {
        ExchangeRequest request = new ExchangeRequest(
                "INS-DEMO-001", "encounter-fhir-demo-501", "INPE-DEMO-001", "HOSPITAL-CASA",
                "HOSPITAL-RABAT", "Motif fictif de prise en charge urgente", CATEGORY,
                ExchangeRequestMode.EMERGENCY);
        request.setStatus(ExchangeRequestStatus.AUTHORIZED);
        request.setAuthorizationExpiresAt(LocalDateTime.now(ZoneOffset.UTC).plusMinutes(5));
        return request;
    }

    private void assertForbidden(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call)
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("403 FORBIDDEN");
    }
}
