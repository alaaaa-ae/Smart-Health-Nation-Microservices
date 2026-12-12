package ma.smarthealth.g5.discharge.client;

import com.fasterxml.jackson.databind.JsonNode;
import ma.smarthealth.g5.discharge.config.DischargeProperties;
import ma.smarthealth.g5.discharge.dto.CreateEncounterRequest;
import ma.smarthealth.g5.discharge.dto.EncounterSummaryDto;
import ma.smarthealth.g5.discharge.dto.PatientSummaryDto;
import ma.smarthealth.g5.discharge.exception.ApiException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.context.annotation.Profile;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Provisional HTTP adapter. Existing patient/list routes are assumptions, not confirmed G4 contracts.
 * Activated when discharge.g4.use-local-adapter=false.
 */
@Deprecated // Superseded by FhirG4DpiReadClient; deliberately not registered as a bean.
public class HttpG4DpiClient implements G4DpiClient {

    private static final Logger log = LoggerFactory.getLogger(HttpG4DpiClient.class);
    private static final String SOURCE = "G4_FHIR_API";

    private final RestClient restClient;

    public HttpG4DpiClient(DischargeProperties properties) {
        var requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(properties.getG4().getConnectTimeoutMs());
        requestFactory.setReadTimeout(properties.getG4().getReadTimeoutMs());
        this.restClient = RestClient.builder()
            .baseUrl(properties.getG4().getBaseUrl())
            .requestFactory(requestFactory)
            .requestInterceptor((request, body, execution) -> {
                var authentication = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
                if (!(authentication instanceof org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken token)
                        || !token.isAuthenticated())
                    throw new org.springframework.security.authentication.InsufficientAuthenticationException("G1 user token required");
                request.getHeaders().setBearerAuth(token.getToken().getTokenValue());
                return execution.execute(request, body);
            })
            .build();
    }

    @Override
    public Optional<PatientSummaryDto> findPatientByIns(String ins) {
        try {
            JsonNode node = restClient.get()
                .uri("/fhir/Patient/{ins}", ins)
                .retrieve()
                .body(JsonNode.class);
            if (node == null) {
                return Optional.empty();
            }
            String nom = node.path("name").path(0).path("family").asText("");
            String prenom = node.path("name").path(0).path("given").path(0).asText("");
            String gender = node.path("gender").asText("");
            String birthDate = node.path("birthDate").asText("");
            return Optional.of(new PatientSummaryDto(
                ins, nom, prenom, gender, birthDate, SOURCE
            ));
        } catch (HttpClientErrorException.NotFound ex) {
            return Optional.empty();
        } catch (HttpClientErrorException.Unauthorized | HttpClientErrorException.Forbidden ex) {
            throw new ApiException(HttpStatus.FORBIDDEN, "G4_ACCESS_DENIED", "Accès au DPI refusé.");
        } catch (Exception ex) {
            log.warn("G4 patient lookup failed");
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "G4_UNAVAILABLE", "Service DPI G4 indisponible.");
        }
    }

    @Override
    public List<EncounterSummaryDto> findEncountersByPatientIns(String ins) {
        try {
            JsonNode bundle = restClient.get()
                .uri("/fhir/Encounter?patient={ins}", ins)
                .retrieve()
                .body(JsonNode.class);
            if (bundle == null || !bundle.has("entry")) {
                return List.of();
            }
            List<EncounterSummaryDto> result = new ArrayList<>();
            for (JsonNode entry : bundle.path("entry")) {
                JsonNode res = entry.path("resource");
                if ("Encounter".equals(res.path("resourceType").asText())) {
                    result.add(parseEncounter(res, ins));
                }
            }
            return result;
        } catch (HttpClientErrorException.Unauthorized | HttpClientErrorException.Forbidden ex) {
            throw new ApiException(HttpStatus.FORBIDDEN, "G4_ACCESS_DENIED", "Accès au DPI refusé.");
        } catch (Exception ex) {
            log.warn("G4 encounter list failed");
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "G4_UNAVAILABLE", "Service DPI G4 indisponible.");
        }
    }

    @Override
    public Optional<EncounterSummaryDto> findEncounterById(String encounterId) {
        // Legacy placeholder: this empty result is not evidence that an encounter does not exist.
        return Optional.empty();
    }

    @Override
    public EncounterSummaryDto createEncounter(CreateEncounterRequest request, String hospitalId) {
        throw new ApiException(
            HttpStatus.NOT_IMPLEMENTED,
            "G4_CREATE_ENCOUNTER_NOT_CONFIRMED",
            "Endpoint de création d'Encounter G4 non encore confirmé."
        );
    }

    @Override
    public boolean closeEncounter(String encounterId) {
        // G4 write/close endpoint is not yet confirmed in G4 documentation.
        // Discharge publication completion is tracked by the Kafka outbox, independently of G4 write APIs.
        log.info("G4 Encounter closure endpoint not yet configured; keeping synchronization pending.");
        return false;
    }

    private EncounterSummaryDto parseEncounter(JsonNode res, String ins) {
        String id = res.path("id").asText();
        String status = res.path("status").asText("unknown");
        String cls = res.path("class").path("code").asText("IMP");
        String motif = res.path("reasonCode").path(0).path("text").asText("");
        Instant start = parseInstant(res.path("period").path("start").asText(null));
        Instant end = parseInstant(res.path("period").path("end").asText(null));
        String serviceProvider = res.path("serviceProvider").path("reference").asText("").replace("Organization/", "");
        return new EncounterSummaryDto(
            id, ins, cls, status, motif, start, end,
            null, null, serviceProvider, serviceProvider, List.of(), SOURCE
        );
    }

    private Instant parseInstant(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Instant.parse(value);
        } catch (Exception ignored) {
            return null;
        }
    }
}
