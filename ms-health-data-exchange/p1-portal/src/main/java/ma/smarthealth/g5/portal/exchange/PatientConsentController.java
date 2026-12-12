package ma.smarthealth.g5.portal.exchange;

import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/public/consent")
public class PatientConsentController {
    private final ExchangeRequestService service;

    public PatientConsentController(ExchangeRequestService service) {
        this.service = service;
    }

    @GetMapping("/{token}")
    public ResponseEntity<ConsentDetails> details(@PathVariable String token) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header("Referrer-Policy", "no-referrer")
                .body(service.consentDetails(token));
    }

    @PostMapping("/{token}/decision")
    public ResponseEntity<ConsentDecisionResponse> decide(
            @PathVariable String token,
            @Valid @RequestBody ConsentDecisionRequest body) {
        ExchangeRequestStatus status = service.decideConsent(token, body.accepted());
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header("Referrer-Policy", "no-referrer")
                .body(new ConsentDecisionResponse(status));
    }

    public record ConsentDecisionResponse(ExchangeRequestStatus status) {
    }
}
