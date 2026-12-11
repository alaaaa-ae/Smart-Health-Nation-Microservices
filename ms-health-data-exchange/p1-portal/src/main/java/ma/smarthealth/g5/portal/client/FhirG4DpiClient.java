package ma.smarthealth.g5.portal.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import ma.smarthealth.g5.portal.patient.ClinicalItem;
import ma.smarthealth.g5.portal.patient.EncounterDetail;
import ma.smarthealth.g5.portal.patient.EncounterSummary;
import ma.smarthealth.g5.portal.patient.PatientClinicalSummary;
import ma.smarthealth.g5.portal.patient.PatientIdentity;
import ma.smarthealth.g5.portal.security.UserContext;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;

/**
 * G4 FHIR R4 integration using the S4 MDP API contract.
 */
@Component
@ConditionalOnProperty(name = "app.g4.mode", havingValue = "fhir")
public class FhirG4DpiClient implements G4DpiFhirClient {
    private final RestClient restClient;

    public FhirG4DpiClient(RestClient g4RestClient, @Value("${app.auth.mode}") String authMode) {
        if (!"oidc".equalsIgnoreCase(authMode)) {
            throw new IllegalStateException("G4 FHIR mode requires G1 OIDC token validation");
        }

        this.restClient = g4RestClient;
    }

    @Override
    public List<PatientIdentity> findPatientsByIns(String ins, UserContext user) {
        JsonNode response;
        try {
            response = get("/Patient?identifier={ins}", user, ins);
        } catch (ResponseStatusException exception) {
            if (exception.getStatusCode() == HttpStatus.NOT_FOUND) {
                return List.of();
            }
            throw exception;
        }
        return resources(response).stream()
                .filter(resource -> "Patient".equals(text(resource, "resourceType")))
                .map(resource -> patient(resource, ins))
                .toList();
    }

    @Override
    public Optional<PatientIdentity> getPatientByIns(String ins, UserContext user) {
        return findPatientsByIns(ins, user).stream().findFirst();
    }

    @Override
    public Optional<String> getConsentEmail(PatientIdentity patient, UserContext user) {
        JsonNode resource = get("/Patient/{patientId}", user, patient.patientReference());
        if (!"Patient".equals(text(resource, "resourceType"))) {
            throw integrationError("G4 did not return a FHIR Patient for contact lookup");
        }
        JsonNode telecom = resource.path("telecom");
        if (!telecom.isArray()) {
            return Optional.empty();
        }
        for (JsonNode contact : telecom) {
            if ("email".equalsIgnoreCase(text(contact, "system"))) {
                String value = text(contact, "value");
                if (value != null && !value.isBlank()) {
                    return Optional.of(value.trim());
                }
            }
        }
        return Optional.empty();
    }

    @Override
    public List<EncounterSummary> getEncountersByIns(String ins, UserContext user) {
        PatientIdentity patient = getPatientByIns(ins, user)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Patient not found"));
        JsonNode response = get("/Encounter?patient={patientId}", user, patient.patientReference());
        return resources(response).stream()
                .filter(resource -> "Encounter".equals(text(resource, "resourceType")))
                .map(this::encounter)
                .toList();
    }

    @Override
    public PatientClinicalSummary getClinicalSummaryByIns(String ins, UserContext user) {
        PatientIdentity resolvedPatient = getPatientByIns(ins, user)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Patient not found"));
        JsonNode response = get("/Patient/{patientId}/$everything", user, resolvedPatient.patientReference());
        JsonNode activeMedicationResponse =
                get("/MedicationRequest?patient={patientId}&status=active", user, resolvedPatient.patientReference());
        List<JsonNode> allResources = resources(response);
        List<JsonNode> activeMedicationRequests = resources(activeMedicationResponse).stream()
                .filter(resource -> "MedicationRequest".equals(text(resource, "resourceType")))
                .toList();
        PatientIdentity patient = allResources.stream()
                .filter(resource -> "Patient".equals(text(resource, "resourceType")))
                .map(resource -> patient(resource, ins))
                .findFirst()
                .orElseThrow(() -> integrationError("FHIR $everything response did not contain Patient"));

        List<EncounterSummary> encounters = allResources.stream()
                .filter(resource -> "Encounter".equals(text(resource, "resourceType")))
                .map(this::encounter)
                .toList();
        EncounterSummary latest = encounters.stream()
                .filter(item -> item.start() != null)
                .max((left, right) -> left.start().compareTo(right.start()))
                .orElse(null);
        EncounterSummary active = encounters.stream()
                .filter(item -> "in-progress".equals(item.status()))
                .max((left, right) -> compareNullable(left.start(), right.start()))
                .orElse(null);

        return new PatientClinicalSummary(
                allResources.stream()
                        .filter(resource -> "AllergyIntolerance".equals(text(resource, "resourceType")))
                        .map(this::allergy)
                        .toList(),
                allResources.stream()
                        .filter(resource -> "Condition".equals(text(resource, "resourceType")))
                        .map(resource -> condition(resource).display())
                        .toList(),
                latest,
                active,
                allResources.stream()
                        .filter(resource -> "Observation".equals(text(resource, "resourceType")))
                        .map(this::observation)
                        .toList(),
                allResources.stream()
                        .filter(resource -> "Procedure".equals(text(resource, "resourceType")))
                        .map(this::procedure)
                        .toList(),
                activeMedicationRequests.stream()
                        .map(this::medicationRequest)
                        .toList(),
                allResources.stream()
                        .filter(resource -> "DiagnosticReport".equals(text(resource, "resourceType")))
                        .map(this::diagnosticReport)
                        .toList(),
                allResources.stream()
                        .filter(resource -> "DocumentReference".equals(text(resource, "resourceType")))
                        .map(this::documentReference)
                        .toList());
    }

    @Override
    public Optional<EncounterDetail> getEncounter(
            String encounterId, String patientIns, String patientReference, UserContext user) {
        JsonNode response = get("/Patient/{patientId}/$everything", user, patientReference);
        List<JsonNode> allResources = resources(response);
        PatientIdentity patient = allResources.stream()
                .filter(resource -> "Patient".equals(text(resource, "resourceType")))
                .map(resource -> patient(resource, patientIns))
                .findFirst()
                .orElseThrow(() -> integrationError("FHIR $everything response did not contain Patient"));
        if (!patient.patientReference().equals(patientReference)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Patient reference does not match the INS resolved by G4");
        }

        JsonNode encounterResource = allResources.stream()
                .filter(resource -> "Encounter".equals(text(resource, "resourceType")))
                .filter(resource -> encounterId.equals(text(resource, "id")))
                .findFirst()
                .orElse(null);
        if (encounterResource == null) {
            return Optional.empty();
        }
        String encounterReference = "Encounter/" + encounterId;
        return Optional.of(new EncounterDetail(
                encounter(encounterResource),
                matchingEncounterItems(allResources, "Observation", encounterReference, this::observation),
                allResources.stream()
                        .filter(resource -> "Condition".equals(text(resource, "resourceType")))
                        .map(this::condition)
                        .toList(),
                matchingEncounterItems(allResources, "Procedure", encounterReference, this::procedure),
                matchingEncounterItems(allResources, "MedicationRequest", encounterReference, this::medicationRequest),
                List.of(),
                matchingEncounterItems(allResources, "DocumentReference",
                        encounterReference, this::documentReference)));
    }

    @Override
    public JsonNode getEverythingBundle(String patientReference, UserContext user) {
        return get("/Patient/{patientId}/$everything", user, patientReference);
    }

    private JsonNode get(String path, UserContext user, Object... uriVariables) {
        if (user.accessToken() == null || user.accessToken().isBlank()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,
                    "A user access token is required to call the G4 DPI");
        }
        try {
            return restClient.get()
                    .uri(path, uriVariables)
                    .headers(headers -> headers.setBearerAuth(user.accessToken()))
                    .retrieve()
                    .body(JsonNode.class);
        } catch (RestClientResponseException exception) {
            HttpStatus status = switch (exception.getStatusCode().value()) {
                case 401 -> HttpStatus.UNAUTHORIZED;
                case 403 -> HttpStatus.FORBIDDEN;
                case 404 -> HttpStatus.NOT_FOUND;
                case 413 -> HttpStatus.PAYLOAD_TOO_LARGE;
                case 415 -> HttpStatus.UNSUPPORTED_MEDIA_TYPE;
                case 429 -> HttpStatus.TOO_MANY_REQUESTS;
                case 500, 502, 503, 504 -> HttpStatus.SERVICE_UNAVAILABLE;
                default -> HttpStatus.BAD_GATEWAY;
            };
            throw new ResponseStatusException(status,
                    "G4 DPI request failed with HTTP " + exception.getStatusCode().value());
        } catch (ResourceAccessException exception) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "G4 DPI is unavailable", exception);
        }
    }

    private PatientIdentity patient(JsonNode resource, String requestedIns) {
        String ins = null;
        JsonNode identifiers = resource.path("identifier");
        if (identifiers.isArray()) {
            for (JsonNode identifier : identifiers) {
                String value = text(identifier, "value");
                if (value != null && value.equalsIgnoreCase(requestedIns)) {
                    ins = value;
                    break;
                }
            }
        }
        if (ins == null) {
            throw integrationError("G4 Patient response did not contain the requested INS");
        }
        JsonNode name = resource.path("name").isArray() && !resource.path("name").isEmpty()
                ? resource.path("name").get(0) : null;
        String given = name == null ? null : name.path("given").isArray() && !name.path("given").isEmpty()
                ? name.path("given").get(0).asString() : null;
        return new PatientIdentity(
                requiredText(resource, "id", "G4 Patient.id"),
                ins,
                given,
                name == null ? null : text(name, "family"),
                text(resource, "birthDate"),
                text(resource, "gender"),
                null);
    }

    private EncounterSummary encounter(JsonNode resource) {
        String reason = firstText(resource.path("reasonCode"), "text");
        String practitioner = firstText(resource.path("participant").path("individual"), "display");
        String organization = referenceId(resource.path("serviceProvider").path("reference"));
        JsonNode period = resource.path("period");
        JsonNode encounterClass = resource.path("class");
        String type = firstText(resource.path("type"), "text");
        if (type == null) {
            type = switch (text(encounterClass, "code") == null ? "" : text(encounterClass, "code")) {
                case "IMP" -> "Hospitalisation";
                case "AMB" -> "Consultation";
                case "EMER" -> "Urgence";
                default -> "Rencontre";
            };
        }
        return new EncounterSummary(
                requiredText(resource, "id", "G4 Encounter.id"),
                text(resource, "status"),
                type,
                text(period, "start"),
                text(period, "end"),
                organization,
                practitioner,
                reason);
    }

    private ClinicalItem observation(JsonNode resource) {
        JsonNode quantity = resource.path("valueQuantity");
        return item(resource, "Observation",
                firstText(resource.path("code"), "text", "display"),
                text(resource, "effectiveDateTime"),
                text(resource, "status"),
                text(quantity, "value"),
                text(quantity, "unit"),
                referenceId(resource.path("encounter").path("reference")));
    }

    private ClinicalItem condition(JsonNode resource) {
        return item(resource, "Condition",
                firstText(resource.path("code"), "text", "display"),
                text(resource, "onsetDateTime"),
                firstText(resource.path("clinicalStatus"), "code"),
                null, null, null);
    }

    private ClinicalItem medicationRequest(JsonNode resource) {
        String medication = firstText(resource.path("medicationCodeableConcept"), "text", "display");
        if (medication == null) {
            medication = firstText(resource.path("medicationReference"), "display");
        }

        String dosage = firstText(resource.path("dosageInstruction"), "text");
        return item(resource, "MedicationRequest",
                dosage == null ? medication : medication + " — " + dosage,
                text(resource, "authoredOn"),
                text(resource, "status"),
                null, null,
                referenceId(resource.path("encounter").path("reference")));
    }

    private ClinicalItem procedure(JsonNode resource) {
        return item(resource, "Procedure",
                firstText(resource.path("code"), "text", "display"),
                text(resource, "performedDateTime"),
                text(resource, "status"),
                null, null,
                referenceId(resource.path("encounter").path("reference")));
    }

    private ClinicalItem diagnosticReport(JsonNode resource) {
        return item(resource, "DiagnosticReport",
                firstText(resource.path("code"), "text", "display"),
                text(resource, "effectiveDateTime"),
                text(resource, "status"), null, null,
                referenceId(resource.path("encounter").path("reference")));
    }

    private ClinicalItem documentReference(JsonNode resource) {
        String display = firstText(resource.path("type"), "text", "display");
        if (display == null) {
            display = text(resource, "description");
        }
        return item(resource, "DocumentReference", display,
                text(resource, "date"), text(resource, "status"),
                null, null, firstReference(resource.path("context").path("encounter")));
    }

    private String firstReference(JsonNode references) {
        if (references.isArray() && !references.isEmpty()) {
            return referenceId(references.get(0).path("reference"));
        }
        return referenceId(references.path("reference"));
    }

    private ClinicalItem item(
            JsonNode resource, String type, String display, String effectiveAt,
            String status, String value, String unit, String reference) {
        return new ClinicalItem(
                requiredText(resource, "id", "FHIR " + type + ".id"),
                type, display, effectiveAt, status, value, unit, reference);
    }

    private String allergy(JsonNode resource) {
        String code = firstText(resource.path("code"), "text", "display");
        String criticality = text(resource, "criticality");
        return criticality == null ? code : code + " (criticité : " + criticality + ")";
    }

    private List<ClinicalItem> matchingEncounterItems(
            List<JsonNode> resources, String resourceType, String encounterReference,
            java.util.function.Function<JsonNode, ClinicalItem> mapper) {
        return resources.stream()
                .filter(resource -> resourceType.equals(text(resource, "resourceType")))
                .filter(resource -> encounterReference.equals(
                        text(resource.path("encounter"), "reference")))
                .map(mapper)
                .toList();
    }

    private List<JsonNode> resources(JsonNode root) {
        if (root == null || root.isNull()) {
            throw integrationError("G4 returned an empty FHIR response");
        }
        List<JsonNode> result = new ArrayList<>();
        if ("Bundle".equals(text(root, "resourceType"))) {
            JsonNode entries = root.path("entry");
            if (!entries.isArray()) {
                return List.of();
            }
            for (JsonNode entry : entries) {
                JsonNode resource = entry.path("resource");
                if (!resource.isMissingNode() && !resource.isNull()) {
                    result.add(resource);
                }
            }
            return result;
        }
        result.add(root);
        return result;
    }

    private String firstText(JsonNode array, String... fields) {
        if (!array.isArray()) {
            String direct = text(array, fields);
            if (direct != null) {
                return direct;
            }
            JsonNode coding = array.path("coding");
            if (coding.isArray()) {
                for (JsonNode item : coding) {
                    String value = text(item, fields);
                    if (value != null && !value.isBlank()) {
                        return value;
                    }
                }
            }
            return null;
        }
        for (JsonNode item : array) {
            String value = text(item, fields);
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return null;
    }

    private String text(JsonNode node, String... fields) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return null;
        }
        for (String field : fields) {
            JsonNode value = node.path(field);
            if (!value.isMissingNode() && !value.isNull() && value.isValueNode()) {
                return value.asString();
            }
        }
        return null;
    }

    private String requiredText(JsonNode node, String field, String description) {
        String value = text(node, field);
        if (value == null || value.isBlank()) {
            throw integrationError(description + " is missing from the G4 response");
        }
        return value;
    }

    private String referenceId(JsonNode referenceNode) {
        String reference = referenceNode == null || referenceNode.isMissingNode()
                ? null : referenceNode.asString(null);
        if (reference == null || reference.isBlank()) {
            return null;
        }
        int separator = reference.lastIndexOf('/');
        return separator >= 0 ? reference.substring(separator + 1) : reference;
    }

    private int compareNullable(String left, String right) {
        if (left == null) return right == null ? 0 : -1;
        if (right == null) return 1;
        return left.compareTo(right);
    }

    private ResponseStatusException integrationError(String detail) {
        return new ResponseStatusException(HttpStatus.BAD_GATEWAY, detail);
    }
}
