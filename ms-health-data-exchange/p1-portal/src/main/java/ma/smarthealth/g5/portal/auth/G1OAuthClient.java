package ma.smarthealth.g5.portal.auth;

import java.net.URI;
import java.time.Duration;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import ma.smarthealth.g5.portal.security.UserContextResolver;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;

/** Same-origin transport for the registered public G1 client. No client secret or local identity. */
@Component
public class G1OAuthClient {
    private static final Pattern OAUTH_ERROR = Pattern.compile(
            "\\\"error\\\"\\s*:\\s*\\\"(invalid_request|invalid_client|invalid_grant|unauthorized_client|unsupported_grant_type|invalid_scope)\\\"");
    private final String mode, clientId, redirectUri, authorizationEndpoint, tokenEndpoint, revocationEndpoint;
    private final RestClient http;
    private final JwtDecoder decoder;
    private final UserContextResolver users;

    public G1OAuthClient(JwtDecoder decoder, UserContextResolver users,
            @Value("${app.auth.mode}") String mode,
            @Value("${app.auth.g1.client-id:}") String clientId,
            @Value("${app.auth.g1.redirect-uri:}") String redirectUri,
            @Value("${app.auth.g1.authorization-endpoint:}") String authorizationEndpoint,
            @Value("${app.auth.g1.token-endpoint:}") String tokenEndpoint,
            @Value("${app.auth.g1.revocation-endpoint:}") String revocationEndpoint) {
        this.decoder = decoder; this.users = users; this.mode = mode; this.clientId = clientId;
        this.redirectUri = redirectUri; this.authorizationEndpoint = authorizationEndpoint;
        this.tokenEndpoint = tokenEndpoint; this.revocationEndpoint = revocationEndpoint;
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(5));
        factory.setReadTimeout(Duration.ofSeconds(15));
        this.http = RestClient.builder().requestFactory(factory).build();
    }

    public boolean enabled() {
        return "oidc".equalsIgnoreCase(mode) && !clientId.isBlank() && !redirectUri.isBlank()
                && validUri(authorizationEndpoint) && validUri(tokenEndpoint) && validUri(revocationEndpoint);
    }

    public TokenResponse exchange(String code, String verifier) {
        var form = form();
        form.add("grant_type", "authorization_code"); form.add("code", code);
        form.add("redirect_uri", redirectUri); form.add("code_verifier", verifier);
        return tokens(form);
    }

    public TokenResponse refresh(String token) {
        var form = form(); form.add("grant_type", "refresh_token"); form.add("refresh_token", token);
        return tokens(form);
    }

    public void revoke(String token) {
        var form = form(); form.add("token", token); form.add("token_type_hint", "refresh_token");
        try {
            http.post().uri(URI.create(revocationEndpoint)).contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form).retrieve().toBodilessEntity();
        } catch (RestClientResponseException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "G1 a refusé la révocation de session");
        } catch (RestClientException ex) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Révocation G1 indisponible");
        }
    }

    private MultiValueMap<String, String> form() {
        if (!enabled()) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                "Le client public OAuth2 G5 doit être enregistré et configuré auprès de G1");
        var form = new LinkedMultiValueMap<String, String>(); form.add("client_id", clientId); return form;
    }

    private TokenResponse tokens(MultiValueMap<String, String> form) {
        try {
            JsonNode json = http.post().uri(URI.create(tokenEndpoint))
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED).body(form).retrieve().body(JsonNode.class);
            String access = text(json, "access_token"), refresh = text(json, "refresh_token"), idToken = text(json, "id_token");
            String type = text(json, "token_type");
            long ttl = json == null ? 0 : json.path("expires_in").asLong(0);
            if (access == null || refresh == null || !"bearer".equalsIgnoreCase(type) || ttl <= 0)
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Réponse OAuth2 G1 incomplète");
            // Signature, issuer, audience, timestamps and G5 claims are checked before use.
            users.resolve(decoder.decode(access), null, false);
            return new TokenResponse(access, type, ttl, refresh, idToken);
        } catch (RestClientResponseException ex) {
            String error = oauthErrorCode(ex.getResponseBodyAsString());
            HttpStatus status = "invalid_grant".equals(error) ? HttpStatus.UNAUTHORIZED : HttpStatus.BAD_GATEWAY;
            throw new ResponseStatusException(status, safeOAuthMessage(error));
        } catch (RestClientException ex) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Le serveur G1 est indisponible");
        } catch (JwtException ex) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Jeton G1 invalide");
        }
    }

    /** Extracts only the standard OAuth error identifier; never forwards/logs G1's response body. */
    static String oauthErrorCode(String responseBody) {
        if (responseBody == null || responseBody.length() > 4096) return "unknown_error";
        Matcher matcher = OAUTH_ERROR.matcher(responseBody);
        return matcher.find() ? matcher.group(1) : "unknown_error";
    }

    private static String safeOAuthMessage(String error) {
        return switch (error) {
            case "invalid_grant" -> "G1 OAuth2 invalid_grant : code expiré/déjà utilisé ou vérification PKCE refusée.";
            case "invalid_client" -> "G1 OAuth2 invalid_client : vérifier l'enregistrement public du client g1-portal.";
            case "invalid_request" -> "G1 OAuth2 invalid_request : G1 a refusé un paramètre de l'échange.";
            case "unauthorized_client", "unsupported_grant_type", "invalid_scope" ->
                    "G1 OAuth2 " + error + " : vérifier les autorisations du client g1-portal.";
            default -> "G1 a refusé la demande OAuth2 (erreur non détaillée).";
        };
    }

    private static String text(JsonNode json, String key) {
        String value = json == null ? null : json.path(key).asString(null);
        return value == null || value.isBlank() ? null : value;
    }

    private static boolean validUri(String value) {
        try {
            URI uri = URI.create(value);
            return java.util.List.of("http", "https").contains(uri.getScheme()) && uri.getHost() != null
                    && uri.getUserInfo() == null && uri.getFragment() == null && uri.getQuery() == null;
        } catch (IllegalArgumentException ex) { return false; }
    }
}
