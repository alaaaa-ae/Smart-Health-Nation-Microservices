package ma.smarthealth.g5.portal.exchange;

import java.nio.charset.StandardCharsets;
import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import ma.smarthealth.g5.portal.security.UserContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.util.UriUtils;
import tools.jackson.databind.JsonNode;

@Component
@ConditionalOnProperty(name = "app.g4.mode", havingValue = "fhir")
public class FhirG4ExchangeDocumentClient implements G4ExchangeDocumentClient {
    private final RestClient restClient;
    private final boolean emergencySupported;

    public FhirG4ExchangeDocumentClient(RestClient g4RestClient) {
        this(g4RestClient, false);
    }

    @Autowired
    public FhirG4ExchangeDocumentClient(
            RestClient g4RestClient,
            @Value("${app.g4.emergency-supported:false}") boolean emergencySupported) {
        this.restClient = g4RestClient;
        this.emergencySupported = emergencySupported;
    }

    @Override
    public List<SharedDocument> findDocument(
            ExchangeRequest request, String documentCategory, UserContext user) {
        requireAccessToken(user);
        String type = g4DocumentType(documentCategory);
        JsonNode response = get("/DocumentReference?patient={patientId}&type={type}",
                request.patientIns(), type, user);
        JsonNode encountersResponse = get("/Encounter?patient={patientId}",
                request.patientIns(), user);
        List<JsonNode> encounters = resources(encountersResponse).stream()
                .filter(resource -> "Encounter".equals(text(resource, "resourceType")))
                .toList();

        return resources(response).stream()
                .filter(resource -> "DocumentReference".equals(text(resource, "resourceType")))
                .map(resource -> toSharedDocument(resource, encounters, request, documentCategory))
                .flatMap(java.util.Optional::stream)
                .toList();
    }

    @Override
    public SharedDocumentContent readDocument(
            ExchangeRequest request, String storageKey, UserContext user) {
        requireAccessToken(user);
        String[] segments = validatedStorageKeySegments(storageKey);
        try {
            ResponseEntity<byte[]> response = restClient.get()
                    .uri(builder -> builder.pathSegment("files").pathSegment(segments).build())
                    .headers(headers -> headers.setBearerAuth(user.accessToken()))
                    .retrieve()
                    .toEntity(byte[].class);
            byte[] content = response.getBody();
            if (content == null) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                        "G4 returned an empty document");
            }
            String mediaType = response.getHeaders().getContentType() == null
                    ? "application/octet-stream"
                    : response.getHeaders().getContentType().toString();
            return new SharedDocumentContent(mediaType, content);
        } catch (RestClientResponseException exception) {
            throw mapG4Error(exception);
        } catch (ResourceAccessException exception) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "G4 DPI is unavailable", exception);
        }
    }

    @Override
    public boolean checksAuthorizationOnDocumentRead() {
        return true;
    }

    @Override
    public boolean supportsEmergencyAuthorization() {
        return emergencySupported;
    }

    private java.util.Optional<SharedDocument> toSharedDocument(
            JsonNode resource, List<JsonNode> encounters, ExchangeRequest request, String documentCategory) {
        String encounterId = firstReferenceId(resource.path("context").path("encounter"));
        if (encounterId == null || (request.encounterId() != null
                && !request.encounterId().equals(encounterId))) {
            return java.util.Optional.empty();
        }
        JsonNode encounter = encounters.stream()
                .filter(item -> encounterId.equals(text(item, "id")))
                .findFirst()
                .orElse(null);
        String sourceHospital = encounter == null
                ? null : referenceId(encounter.path("serviceProvider").path("reference"));
        if (!request.sourceHospitalId().equals(sourceHospital)) {
            return java.util.Optional.empty();
        }
        String documentId = text(resource, "id");
        String storageKey = storageKey(resource);
        if (documentId == null || storageKey == null) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                    "G4 DocumentReference is missing its id or file reference");
        }
        String description = text(resource, "description");
        if (description == null || description.isBlank()) {
            description = attachmentTitle(resource);
        }
        return java.util.Optional.of(new SharedDocument(
                documentId,
                storageKey,
                documentCategory,
                sourceHospital,
                encounterId,
                description == null ? "Document médical" : description,
                parseInstant(text(resource, "date"))));
    }

    private JsonNode get(String path, Object first, UserContext user) {
        return get(path, new Object[]{first}, user);
    }

    private JsonNode get(String path, Object first, Object second, UserContext user) {
        return get(path, new Object[]{first, second}, user);
    }

    private JsonNode get(String path, Object[] uriVariables, UserContext user) {
        requireAccessToken(user);
        try {
            return restClient.get()
                    .uri(path, uriVariables)
                    .headers(headers -> headers.setBearerAuth(user.accessToken()))
                    .retrieve()
                    .body(JsonNode.class);
        } catch (RestClientResponseException exception) {
            throw mapG4Error(exception);
        } catch (ResourceAccessException exception) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "G4 DPI is unavailable", exception);
        }
    }

    private String[] validatedStorageKeySegments(String storageKey) {
        if (storageKey == null || storageKey.isBlank() || storageKey.startsWith("/")
                || storageKey.contains("\\") || storageKey.contains("\0")) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "G4 returned an invalid storage key");
        }
        String[] segments = storageKey.split("/", -1);
        if (java.util.Arrays.stream(segments).anyMatch(segment ->
                segment.isBlank() || ".".equals(segment) || "..".equals(segment))) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "G4 returned an invalid storage key");
        }
        return segments;
    }

    private String storageKey(JsonNode resource) {
        JsonNode contents = resource.path("content");
        if (!contents.isArray()) {
            return null;
        }
        for (JsonNode content : contents) {
            String url = text(content.path("attachment"), "url");
            if (url == null || url.isBlank()) {
                continue;
            }
            String path;
            try {
                path = URI.create(url).getRawPath();
            } catch (IllegalArgumentException exception) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                        "G4 DocumentReference contains an invalid attachment URL");
            }
            if (path == null) {
                continue;
            }
            int marker = path.indexOf("/fhir/v1/mdp/files/");
            if (marker >= 0) {
                String key = UriUtils.decode(
                        path.substring(marker + "/fhir/v1/mdp/files/".length()), StandardCharsets.UTF_8);
                if (!key.startsWith("http://") && !key.startsWith("https://")) {
                    return key;
                }
            }
        }
        return null;
    }

    private String attachmentTitle(JsonNode resource) {
        JsonNode contents = resource.path("content");
        if (!contents.isArray() || contents.isEmpty()) {
            return null;
        }
        return text(contents.get(0).path("attachment"), "title");
    }

    private String g4DocumentType(String category) {
        return switch (category) {
            case "RESULTAT_BIOLOGIE", "lab_report" -> "lab_report";
            case "IMAGERIE", "imaging" -> "imaging";
            case "PRESCRIPTION", "ordonnance_pdf" -> "ordonnance_pdf";
            case "COMPTE_RENDU", "compte_rendu_pdf" -> "compte_rendu_pdf";
            case "other" -> "other";
            default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Unsupported G4 document category");
        };
    }

    private List<JsonNode> resources(JsonNode root) {
        if (root == null || root.isNull()) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "G4 returned an empty FHIR response");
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
        } else {
            result.add(root);
        }
        return result;
    }

    private String firstReferenceId(JsonNode references) {
        if (references.isArray() && !references.isEmpty()) {
            return referenceId(references.get(0).path("reference"));
        }
        return referenceId(references.path("reference"));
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

    private Instant parseInstant(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return OffsetDateTime.parse(value).toInstant();
        } catch (java.time.format.DateTimeParseException exception) {
            try {
                return LocalDate.parse(value).atStartOfDay(java.time.ZoneOffset.UTC).toInstant();
            } catch (java.time.format.DateTimeParseException dateException) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                        "G4 returned an invalid DocumentReference date", dateException);
            }
        }
    }

    private String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isMissingNode() || value.isNull() || !value.isValueNode() ? null : value.asString();
    }

    private ResponseStatusException mapG4Error(RestClientResponseException exception) {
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
        return new ResponseStatusException(status,
                "G4 document request failed with HTTP " + exception.getStatusCode().value());
    }

    private void requireAccessToken(UserContext user) {
        if (user.accessToken() == null || user.accessToken().isBlank()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,
                    "A user access token is required to call the G4 DPI");
        }
    }
}
