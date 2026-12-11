package ma.smarthealth.g5.portal.exchange;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import ma.smarthealth.g5.portal.security.UserContext;
import ma.smarthealth.g5.portal.security.UserContextResolver;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/exchange")
public class ExchangeRequestController {
    private static final Set<String> INLINE_SAFE_MEDIA_TYPES =
            Set.of("application/pdf", "image/jpeg", "image/png", "text/plain");
    private final ExchangeRequestService service;
    private final UserContextResolver contextResolver;
    public ExchangeRequestController(ExchangeRequestService service, UserContextResolver contextResolver) {
        this.service = service;
        this.contextResolver = contextResolver;
    }

    @GetMapping("/options")
    public ExchangeOptions options(
            @AuthenticationPrincipal Jwt jwt,
            @RequestHeader(name = "X-Active-Hospital-Id", required = false) String activeHospitalId) {
        return service.getOptions(contextResolver.resolve(jwt, activeHospitalId, true));
    }

    @PostMapping("/requests")
    public ExchangeRequestResponse create(
            @Valid @RequestBody CreateExchangeRequestRequest body,
            @AuthenticationPrincipal Jwt jwt,
            @RequestHeader(name = "X-Active-Hospital-Id", required = false) String activeHospitalId) {
        return service.create(body, contextResolver.resolve(jwt, activeHospitalId, true));
    }

    @PostMapping("/requests/emergency")
    public ExchangeRequestResponse createEmergency(
            @Valid @RequestBody CreateExchangeRequestRequest body,
            @AuthenticationPrincipal Jwt jwt,
            @RequestHeader(name = "X-Active-Hospital-Id", required = false) String activeHospitalId) {
        return service.createEmergency(body, contextResolver.resolve(jwt, activeHospitalId, true));
    }

    @PostMapping("/requests/{requestId}/consent-email/retry")
    public ExchangeRequestResponse retryConsentEmail(
            @PathVariable Long requestId,
            @AuthenticationPrincipal Jwt jwt,
            @RequestHeader(name = "X-Active-Hospital-Id", required = false) String activeHospitalId) {
        return service.retryConsentEmail(requestId, contextResolver.resolve(jwt, activeHospitalId, true));
    }

    @GetMapping("/requests")
    public List<ExchangeRequestResponse> list(
            @RequestParam(required = false) ExchangeRequestStatus status,
            @RequestParam(required = false) String patientIns,
            @RequestParam(required = false) String sourceHospitalId,
            @RequestParam(required = false) Instant createdFrom,
            @RequestParam(required = false) Instant createdTo,
            @AuthenticationPrincipal Jwt jwt,
            @RequestHeader(name = "X-Active-Hospital-Id", required = false) String activeHospitalId) {
        return service.list(status, patientIns, sourceHospitalId, createdFrom, createdTo,
                contextResolver.resolve(jwt, activeHospitalId, true));
    }

    @GetMapping("/requests/{requestId}")
    public ExchangeRequestResponse get(
            @PathVariable Long requestId,
            @AuthenticationPrincipal Jwt jwt,
            @RequestHeader(name = "X-Active-Hospital-Id", required = false) String activeHospitalId) {
        return service.get(requestId, contextResolver.resolve(jwt, activeHospitalId, true));
    }

    @GetMapping("/requests/{requestId}/events")
    public List<ExchangeRequestEventResponse> events(
            @PathVariable Long requestId,
            @AuthenticationPrincipal Jwt jwt,
            @RequestHeader(name = "X-Active-Hospital-Id", required = false) String activeHospitalId) {
        return service.getEvents(requestId, contextResolver.resolve(jwt, activeHospitalId, true));
    }

    @GetMapping("/requests/{requestId}/documents")
    public List<ExchangeDocumentResponse> documents(
            @PathVariable Long requestId,
            @RequestParam String documentCategory,
            @AuthenticationPrincipal Jwt jwt,
            @RequestHeader(name = "X-Active-Hospital-Id", required = false) String activeHospitalId) {
        return service.getDocuments(
                requestId, documentCategory, contextResolver.resolve(jwt, activeHospitalId, true));
    }

    @GetMapping("/requests/{requestId}/documents/{documentId}/content")
    public ResponseEntity<byte[]> documentContent(
            @PathVariable Long requestId,
            @PathVariable String documentId,
            @RequestParam String documentCategory,
            @AuthenticationPrincipal Jwt jwt,
            @RequestHeader(name = "X-Active-Hospital-Id", required = false) String activeHospitalId) {
        SharedDocumentContent content = service.openDocument(
                requestId, documentId, documentCategory,
                contextResolver.resolve(jwt, activeHospitalId, true));
        MediaType upstreamMediaType;
        try {
            upstreamMediaType = MediaType.parseMediaType(content.mediaType());
        } catch (IllegalArgumentException exception) {
            upstreamMediaType = MediaType.APPLICATION_OCTET_STREAM;
        }
        String mediaTypeName = upstreamMediaType.getType() + "/" + upstreamMediaType.getSubtype();
        MediaType mediaType = INLINE_SAFE_MEDIA_TYPES.contains(mediaTypeName)
                ? upstreamMediaType : MediaType.APPLICATION_OCTET_STREAM;
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment")
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .contentType(mediaType)
                .body(content.content());
    }
}
