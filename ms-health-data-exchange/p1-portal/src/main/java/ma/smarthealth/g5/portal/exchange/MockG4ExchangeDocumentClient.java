package ma.smarthealth.g5.portal.exchange;

import java.time.Instant;
import java.util.List;
import ma.smarthealth.g5.portal.security.UserContext;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
@ConditionalOnProperty(name = "app.g4.mode", havingValue = "mock", matchIfMissing = true)
public class MockG4ExchangeDocumentClient implements G4ExchangeDocumentClient {
    @Override
    public List<SharedDocument> findDocument(
            ExchangeRequest request, String documentCategory, UserContext user) {
        requireDemoAuthorization(request, documentCategory, user);
        return List.of(new SharedDocument(
                "mock-document-" + request.id(),
                null,
                documentCategory,
                request.sourceHospitalId(),
                request.encounterId(),
                "Document fictif de démonstration — aucune donnée clinique réelle",
                request.createdAt()));
    }

    @Override
    public SharedDocumentContent readDocument(
            ExchangeRequest request, String documentReference, UserContext user) {
        requireDemoAuthorization(request, request.documentCategory(), user);
        if (!("mock-document-" + request.id()).equals(documentReference)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Document fictif introuvable");
        }
        return new SharedDocumentContent("text/plain; charset=utf-8",
                ("DOCUMENT FICTIF G5 — Aucune donnée médicale réelle.\n"
                        + "Patient INS : " + request.patientIns() + "\n"
                        + "Catégorie autorisée : " + request.documentCategory() + "\n"
                        + "Mode : " + request.requestMode() + "\n")
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    @Override
    public boolean checksAuthorizationOnDocumentRead() {
        return true;
    }

    @Override
    public boolean supportsEmergencyAuthorization() {
        return true;
    }

    private void requireDemoAuthorization(
            ExchangeRequest request, String requestedCategory, UserContext user) {
        if (!"MEDECIN".equals(user.role())
                || !request.requestingDoctorInpe().equals(user.professionalId())
                || !request.targetHospitalId().equals(user.activeHospitalId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Simulation DPI : médecin ou établissement non autorisé");
        }
        if (!request.documentCategory().equals(requestedCategory)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Simulation DPI : catégorie hors périmètre autorisé");
        }
        if (request.status() != ExchangeRequestStatus.AUTHORIZED
                && request.status() != ExchangeRequestStatus.COMPLETED) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Simulation DPI : consentement ou autorisation manquant");
        }
        Instant expiresAt = request.authorizationExpiresAt();
        if (expiresAt == null || !expiresAt.isAfter(Instant.now())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Simulation DPI : autorisation expirée");
        }
    }
}
