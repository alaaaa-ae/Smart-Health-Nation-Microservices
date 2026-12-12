package ma.smarthealth.g5.discharge.report;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import ma.smarthealth.g5.discharge.exception.ApiException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.client.*;

/** Reads immutable validated reports with the authenticated doctor's G1 token. */
@Component
public class ScribeReportClient {
    @com.fasterxml.jackson.annotation.JsonIgnoreProperties(ignoreUnknown=true)
    public record Report(String jobId, String patientIns, String encounterId,
                         String validatedBy, Instant validatedAt, JsonNode draft) {
        @Override public String toString() { return "ScribeReport[content redacted]"; }
    }
    private final RestClient client;
    private final boolean enabled;
    public ScribeReportClient(@Value("${discharge.scribe.base-url:http://localhost:8015}") String url,
                             @Value("${discharge.scribe.enabled:true}") boolean enabled) {
        this.enabled=enabled;
        var factory=new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(5)); factory.setReadTimeout(Duration.ofSeconds(20));
        client=RestClient.builder().baseUrl(url).requestFactory(factory).build();
    }
    public Optional<Report> read(String jobId,String patient,String encounter,String doctor,String hospital) {
        if(!enabled && jobId==null) return Optional.empty();
        var auth=SecurityContextHolder.getContext().getAuthentication();
        if(!(auth instanceof JwtAuthenticationToken jwt) || !auth.isAuthenticated())
            throw new ApiException(HttpStatus.UNAUTHORIZED,"SCRIBE_AUTH_REQUIRED","Un jeton G1 est requis pour le rapport Scribe.");
        try {
            var request=client.get();
            var response=(jobId==null
                ? request.uri(b->b.path("/api/v1/scribe/jobs/handoff").queryParam("patientIns",patient).queryParam("encounterId",encounter).build())
                : request.uri("/api/v1/scribe/jobs/{id}/handoff",jobId))
                .headers(h->{h.setBearerAuth(jwt.getToken().getTokenValue());h.set("X-Patient-Ins",patient);h.set("X-Active-Hospital-Id",hospital);})
                .retrieve().body(Report.class);
            if(response==null || response.jobId()==null || !response.jobId().matches("[a-fA-F0-9-]{36}")
                || !patient.equals(response.patientIns()) || !encounter.equals(response.encounterId())
                || !doctor.equals(response.validatedBy()) || response.validatedAt()==null
                || response.draft()==null || !response.draft().isObject()
                || (jobId!=null&&!jobId.equals(response.jobId()))) throw unavailable();
            return Optional.of(response);
        } catch(HttpClientErrorException.NotFound ex) {
            // A missing route (old Scribe deployment) is not a missing validated report.
            if(jobId==null && ex.getResponseBodyAsString().contains("Aucun rapport valide pour ce patient et ce sejour")) return Optional.empty();
            throw unavailable();
        } catch(HttpClientErrorException.Unauthorized | HttpClientErrorException.Forbidden ex) {
            throw new ApiException(HttpStatus.FORBIDDEN,"SCRIBE_ACCESS_DENIED","Acces au rapport Scribe refuse.");
        } catch(RestClientException ex) { throw unavailable(); }
    }
    private ApiException unavailable() { return new ApiException(HttpStatus.SERVICE_UNAVAILABLE,"SCRIBE_UNAVAILABLE","Rapport Scribe indisponible. Reessayez sans recreer le rapport."); }
}
