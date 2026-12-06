package ma.healthnation.pharmacy.integration;

import ma.healthnation.pharmacy.config.DispensationSettings;
import ma.healthnation.pharmacy.controller.PharmacyActorContextResolver;

import java.util.Map;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.http.MediaType;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;

import static ma.healthnation.pharmacy.dto.DispensationContracts.*;

@Component
public class DispensationClients {
    private final RestClient http;
    private final DispensationSettings settings;

    public DispensationClients(RestClient http, DispensationSettings settings) {
        this.http = http;
        this.settings = settings;
    }

    public Identity identify(Jwt jwt, Map<String, String> criteria) {
        try {
            Identity result = http.post().uri(settings.identityUrl() + "/api/v1/ins/match")
                    .headers(headers -> headers.setBearerAuth(jwt.getTokenValue()))
                    .body(criteria).retrieve().body(Identity.class);
            if (result == null || result.ins() == null || result.ins().isBlank() || result.open() == null
                    || result.open() && (result.organisme() == null || result.organisme().isBlank())) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Réponse identité incomplète");
            }
            return result;
        } catch (RestClientResponseException failure) {
            throw switch (failure.getStatusCode().value()) {
                case 404 -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Patient introuvable");
                case 422 -> new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "Identité à vérifier auprès de G1");
                default -> unavailable();
            };
        } catch (RestClientException failure) {
            throw unavailable();
        }
    }

    public static final String FHIR_PATH = "/fhir/v1/mdp/fhir";
    public static final String IDENTIFIER_SYSTEM = "urn:healthnation:pharmacy:dispensation";
    private static final MediaType FHIR_JSON = MediaType.valueOf("application/fhir+json");

    public DpiPrescription read(Jwt jwt, String office, String ins, String reference) {
        try {
            JsonNode bundle = http.get()
                    .uri(settings.dpiUrl() + FHIR_PATH + "/MedicationRequest?patient={ins}&status=active", ins)
                    .headers(headers -> dpiHeaders(headers, jwt, office)).accept(FHIR_JSON)
                    .retrieve().body(JsonNode.class);
            if (bundle == null || !"Bundle".equals(bundle.path("resourceType").asText())) {
                throw unavailable();
            }
            for (JsonNode entry : bundle.path("entry")) {
                JsonNode resource = entry.path("resource");
                if ("MedicationRequest".equals(resource.path("resourceType").asText())
                        && reference.equals(resource.path("id").asText())
                        && "active".equals(resource.path("status").asText())) {
                    return project(resource, reference);
                }
            }
            for (JsonNode link : bundle.path("link")) {
                if ("next".equals(link.path("relation").asText())) {
                    throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                            "Résultat DPI paginé : prescription non trouvée sur la première page");
                }
            }
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Prescription introuvable pour ce contexte");
        } catch (RestClientResponseException failure) {
            if (failure.getStatusCode().value() == 404) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Prescription introuvable pour ce contexte");
            }
            throw unavailable();
        } catch (RestClientException failure) {
            throw unavailable();
        }
    }

    private void dpiHeaders(org.springframework.http.HttpHeaders headers, Jwt jwt, String office) {
        headers.setBearerAuth(jwt.getTokenValue());
        if (office != null) {
            headers.set(PharmacyActorContextResolver.OFFICE_HEADER, office);
        }
    }

    private DpiPrescription project(JsonNode resource, String reference) {
        JsonNode medication = resource.path("medicationCodeableConcept");
        String label = medication.path("text").asText("");
        String subject = resource.path("subject").path("reference").asText("");
        if (label.isBlank() || !subject.matches("Patient/[A-Za-z0-9.-]{1,64}")) {
            throw unavailable();
        }
        JsonNode dosage = resource.path("dosageInstruction").path(0).path("text");
        JsonNode quantity = resource.path("dispenseRequest").path("quantity");
        JsonNode value = quantity.path("value");
        if (!value.isMissingNode() && (!value.isNumber() || value.decimalValue().signum() <= 0)) {
            throw unavailable();
        }
        String ucumCode = "http://unitsofmeasure.org".equals(quantity.path("system").asText())
                ? quantity.path("code").asText(null) : null;
        var line = new PrescriptionLine(reference, settings.productCode(label), label, dosage.asText(null),
                value.isNumber() ? value.decimalValue() : null, quantity.path("unit").asText(null));
        return new DpiPrescription(new Prescription(reference, java.util.List.of(line)), subject, medication, ucumCode);
    }

    public String dispense(Jwt jwt, String office, String lineId, JsonNode resource) {
        try {
            int status = http.post().uri(settings.dpiUrl() + FHIR_PATH + "/MedicationDispense")
                    .headers(headers -> dpiHeaders(headers, jwt, office))
                    .header("If-None-Exist", "identifier=" + IDENTIFIER_SYSTEM + "%7C" + lineId)
                    .contentType(FHIR_JSON).accept(FHIR_JSON).body(resource)
                    .retrieve().toBodilessEntity().getStatusCode().value();
            return status == 200 || status == 201 ? "ENREGISTREE" : "INCERTAINE";
        } catch (RestClientResponseException failure) {
            return switch (failure.getStatusCode().value()) {
                case 400, 401, 403, 404, 409, 412, 422 -> "REFUSEE";
                default -> "INCERTAINE";
            };
        } catch (RestClientException failure) {
            return "INCERTAINE";
        }
    }

    public String bill(Jwt jwt, String id, Map<String, Object> payload) {
        try {
            BillingResult result = http.post().uri(settings.billingUrl() + "/api/v1/fse/pharmacy")
                    .headers(headers -> headers.setBearerAuth(jwt.getTokenValue()))
                    .header("Idempotency-Key", id).body(payload).retrieve().body(BillingResult.class);
            if (result == null || !id.equals(result.dispensationId())) {
                return "A_REPRENDRE";
            }
            return switch (result.liquidation() == null ? "" : result.liquidation()) {
                case "LIQUIDEE" -> "LIQUIDEE";
                case "REJETEE" -> "REFUSEE";
                default -> "EN_ATTENTE_G1";
            };
        } catch (RestClientResponseException failure) {
            return switch (failure.getStatusCode().value()) {
                case 400, 404, 409, 422 -> "REFUSEE";
                default -> "A_REPRENDRE";
            };
        } catch (RestClientException failure) {
            return "A_REPRENDRE";
        }
    }

    private static ResponseStatusException unavailable() {
        return new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Service partenaire indisponible");
    }

    public record Identity(String ins, @JsonProperty("organisme_amo") String organisme,
                    @JsonProperty("droits_ouverts") Boolean open) {}
    record BillingResult(@JsonProperty("dispensation_id") String dispensationId,
                         @JsonProperty("statut_liquidation") String liquidation) {}
}
