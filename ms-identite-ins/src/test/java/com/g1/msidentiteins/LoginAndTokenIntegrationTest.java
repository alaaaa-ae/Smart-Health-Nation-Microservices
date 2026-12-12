package com.g1.msidentiteins;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.g1.msidentiteins.entity.User;
import com.g1.msidentiteins.otp.OtpSender;
import com.g1.msidentiteins.support.TestDatabase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Real login and token issuance on MySQL, as a browser + frontend would do it: the back-office
 * client creates the accounts, then the authorization-code flow with PKCE logs in with
 * CIN + one-time password (authorize, CIN form, code form, code, token), and the token claims are
 * checked (roles, uid, email, etablissements, etablissement_actif). SUPER_ADMIN logs in with
 * e-mail + password. The OTP "sender" of this test records the codes instead of e-mailing them.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"eureka.client.enabled=false", "identity.otp.resend-cooldown=0s"})
@ActiveProfiles("dev")
@Import(LoginAndTokenIntegrationTest.RecordingOtpSender.class)
@EnabledIf(value = "com.g1.msidentiteins.support.TestDatabase#available", disabledReason = TestDatabase.DISABLED_REASON)
class LoginAndTokenIntegrationTest {

    private static final String REDIRECT_URI = "http://localhost:3000/callback";
    private static final String RUN = Long.toString(System.currentTimeMillis(), 36);
    private static final long RUN_NUM = System.currentTimeMillis() % 1_000_000;
    private static final Pattern CSRF = Pattern.compile("name=\"_csrf\" type=\"hidden\" value=\"([^\"]+)\"");

    /** Codes "sent" during the test, by account e-mail. */
    static final Map<String, String> SENT_CODES = new ConcurrentHashMap<>();

    @TestConfiguration
    static class RecordingOtpSender {
        @Bean
        @Primary
        OtpSender recordingOtpSender() {
            return (User account, String code, java.time.Duration validity) -> SENT_CODES.put(account.getEmail(), code);
        }
    }

    private final HttpClient http = HttpClient.newHttpClient();

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private org.springframework.jdbc.core.JdbcTemplate jdbcTemplate;

    private String backofficeToken;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        TestDatabase.register(registry);
    }

    @BeforeEach
    void backofficeClient() throws Exception {
        HttpResponse<String> response = tokenRequest("platform-backoffice", "backoffice-secret",
                "grant_type=client_credentials&scope=comptes.gestion");
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        backofficeToken = objectMapper.readTree(response.body()).path("access_token").asText();
    }

    @Test
    void backofficeTokenCarriesTheManagementScopeAndNoUserClaims() throws Exception {
        JsonNode claims = claims(backofficeToken);
        assertThat(claims.path("scope").toString()).contains("comptes.gestion");
        assertThat(claims.has("uid")).isFalse();
        assertThat(claims.has("roles")).isFalse();
        assertThat(api("GET", "/api/v1/ins/comptes/medecins", null).statusCode()).isEqualTo(200);
    }

    @Test
    void otherGroupsServiceClientsGetTokensWithTheirScopeOnly() throws Exception {
        HttpResponse<String> stats = tokenRequest("entrepot-omop", "entrepot-secret", "grant_type=client_credentials&scope=stats.read");
        assertThat(stats.statusCode()).as(stats.body()).isEqualTo(200);
        JsonNode claims = claims(objectMapper.readTree(stats.body()).path("access_token").asText());
        assertThat(claims.path("scope").toString()).isEqualTo("[\"stats.read\"]");
        assertThat(claims.path("sub").asText()).isEqualTo("entrepot-omop");
        assertThat(claims.path("aud").toString()).contains("platform-api");
        assertThat(claims.has("roles")).isFalse();

        HttpResponse<String> ingest = tokenRequest("dpi-ingest", "dpi-ingest-secret", "grant_type=client_credentials&scope=entrepot.ingest");
        assertThat(ingest.statusCode()).as(ingest.body()).isEqualTo(200);

        // a scope the client was not given is refused, and none of them may manage accounts
        assertThat(tokenRequest("entrepot-omop", "entrepot-secret", "grant_type=client_credentials&scope=entrepot.ingest")
                .statusCode()).isEqualTo(400);
        assertThat(tokenRequest("dpi-ingest", "dpi-ingest-secret", "grant_type=client_credentials&scope=comptes.gestion")
                .statusCode()).isEqualTo(400);
        assertThat(tokenRequest("entrepot-omop", "wrong-secret", "grant_type=client_credentials").statusCode()).isEqualTo(401);

        // alert source without scope: the receiver (S3) identifies it by sub
        HttpResponse<String> alerts = tokenRequest("ms-mdp-clinique", "mdp-clinique-secret", "grant_type=client_credentials");
        assertThat(alerts.statusCode()).as(alerts.body()).isEqualTo(200);
        JsonNode alertClaims = claims(objectMapper.readTree(alerts.body()).path("access_token").asText());
        assertThat(alertClaims.path("sub").asText()).isEqualTo("ms-mdp-clinique");
        assertThat(alertClaims.path("aud").toString()).contains("platform-api");
        assertThat(alertClaims.has("roles")).isFalse();
    }

    @Test
    void publicFrontendClientLogsInWithPkceAndRefreshesWithoutSecret() throws Exception {
        String sentinel = "http://localhost:5173/auth/callback";
        String email = "admin.pharma." + RUN + "@example.ma";
        String cin = cin(7);
        HttpResponse<String> created = api("POST", "/api/v1/ins/comptes/admins-pharmacie", """
                {"nom": "Sentinel", "prenom": "Admin", "cin": "%s", "email": "%s"}
                """.formatted(cin, email));
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);

        var sentinelLogin = openLoginPage("pharmacy-sentinel", sentinel, null);
        PkceCode code = authorize(sentinelLogin, cin, email, true);
        assertThat(code).isNotNull();
        // what the React app sends: client_id + code_verifier in the body, no secret, no Basic header
        HttpResponse<String> token = http.send(HttpRequest.newBuilder(URI.create(url("/oauth2/token")))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString("grant_type=authorization_code&client_id=pharmacy-sentinel&code="
                        + code.code() + "&redirect_uri=" + enc(sentinel) + "&code_verifier=" + code.verifier()))
                .build(), HttpResponse.BodyHandlers.ofString());
        assertThat(token.statusCode()).as(token.body()).isEqualTo(200);
        JsonNode body = objectMapper.readTree(token.body());
        String refreshToken = body.path("refresh_token").asText();
        assertThat(refreshToken).as("public clients get a refresh token").isNotBlank();
        JsonNode claims = claims(body.path("access_token").asText());
        assertThat(claims.path("roles").toString()).isEqualTo("[\"ADMIN_PHARMACIE\"]");
        assertThat(claims.path("aud").toString()).contains("platform-api");

        // refresh in the browser: client_id only, no secret; the refresh token is rotated
        HttpResponse<String> refreshed = publicForm("/oauth2/token",
                "grant_type=refresh_token&client_id=pharmacy-sentinel&refresh_token=" + enc(refreshToken));
        assertThat(refreshed.statusCode()).as(refreshed.body()).isEqualTo(200);
        JsonNode renewed = objectMapper.readTree(refreshed.body());
        String nextRefreshToken = renewed.path("refresh_token").asText();
        assertThat(nextRefreshToken).isNotBlank().isNotEqualTo(refreshToken);
        assertThat(claims(renewed.path("access_token").asText()).path("roles").toString())
                .isEqualTo("[\"ADMIN_PHARMACIE\"]");
        assertThat(publicForm("/oauth2/token", "grant_type=refresh_token&client_id=pharmacy-sentinel&refresh_token="
                + enc(refreshToken)).statusCode()).as("a rotated refresh token works once").isEqualTo(400);
        assertThat(publicForm("/oauth2/token", "grant_type=refresh_token&client_id=platform-dev-client&refresh_token="
                + enc(nextRefreshToken)).statusCode()).as("confidential client without its secret").isEqualTo(401);

        // logout: the app revokes its refresh token, which then stops working
        assertThat(publicForm("/oauth2/revoke", "client_id=pharmacy-sentinel&token_type_hint=refresh_token&token="
                + enc(nextRefreshToken)).statusCode()).isEqualTo(200);
        assertThat(publicForm("/oauth2/token", "grant_type=refresh_token&client_id=pharmacy-sentinel&refresh_token="
                + enc(nextRefreshToken)).statusCode()).isEqualTo(400);
        // then the OIDC logout (latest id_token) ends the identity session and returns to Sentinel's home page
        HttpClient sameBrowser = sentinelLogin.getKey().client();
        HttpResponse<String> logout = sameBrowser.send(htmlGet(url("/connect/logout?id_token_hint="
                + enc(renewed.path("id_token").asText()) + "&client_id=pharmacy-sentinel&post_logout_redirect_uri="
                + enc("http://localhost:5173/"))), HttpResponse.BodyHandlers.ofString());
        assertThat(logout.statusCode()).as(logout.body()).isEqualTo(302);
        assertThat(location(logout)).isEqualTo("http://localhost:5173/");
        HttpResponse<String> again = sameBrowser.send(htmlGet(url("/oauth2/authorize?response_type=code"
                + "&client_id=pharmacy-sentinel&scope=openid&redirect_uri=" + enc(sentinel) + "&state=s&code_challenge="
                + challenge(randomVerifier()) + "&code_challenge_method=S256")), HttpResponse.BodyHandlers.ofString());
        assertThat(location(again)).as("CIN / code asked again").endsWith("/login");

        // an unregistered return URL is refused before any login page
        HttpClient browser = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
        HttpResponse<String> wrong = browser.send(htmlGet(url("/oauth2/authorize?response_type=code&client_id=pharmacy-sentinel"
                + "&scope=openid&redirect_uri=" + enc("http://evil.example/cb") + "&code_challenge=" + challenge(randomVerifier())
                + "&code_challenge_method=S256")), HttpResponse.BodyHandlers.ofString());
        assertThat(wrong.statusCode()).isEqualTo(400);
        // without PKCE the public client gets nothing
        HttpResponse<String> noPkce = browser.send(htmlGet(url("/oauth2/authorize?response_type=code&client_id=pharmacy-sentinel"
                + "&scope=openid&redirect_uri=" + enc(sentinel))), HttpResponse.BodyHandlers.ofString());
        assertThat(location(noPkce)).as(noPkce.body()).startsWith(sentinel).contains("error=");
    }

    /**
     * S3 (ms-macert-soc) reads professional accounts with the read-only scope comptes.lecture: GET only,
     * never create / update / deactivate, never patient or super-admin accounts. S2's client has no scope.
     */
    @Test
    void macertSocServiceClientCanOnlyReadProfessionalAccounts() throws Exception {
        HttpResponse<String> issued = tokenRequest("ms-macert-soc", "macert-soc-secret",
                "grant_type=client_credentials&scope=comptes.lecture");
        assertThat(issued.statusCode()).as(issued.body()).isEqualTo(200);
        String read = objectMapper.readTree(issued.body()).path("access_token").asText();
        JsonNode claims = claims(read);
        assertThat(claims.path("scope").toString()).isEqualTo("[\"comptes.lecture\"]");
        assertThat(claims.path("sub").asText()).isEqualTo("ms-macert-soc");
        assertThat(claims.has("roles")).isFalse();
        assertThat(tokenRequest("ms-macert-soc", "macert-soc-secret", "grant_type=client_credentials&scope=comptes.gestion")
                .statusCode()).as("the management scope is not given to S3").isEqualTo(400);

        // accounts to read: a CERT analyst (role table), a researcher (plain account), a doctor (affectations)
        HttpResponse<String> analyst = api("POST", "/api/v1/ins/comptes/analystes-cert", """
                {"compte": {"nom": "Cert", "prenom": "Analyste", "cin": "%s", "email": "cert.%s@example.ma"},
                 "matricule_cert": "CERT-%s", "equipe_affectation": "TRIAGE"}
                """.formatted(cin(9), RUN, RUN));
        assertThat(analyst.statusCode()).as(analyst.body()).isEqualTo(201);
        long analystId = objectMapper.readTree(analyst.body()).path("compte").path("id").asLong();
        HttpResponse<String> researcher = api("POST", "/api/v1/ins/comptes/chercheurs", """
                {"nom": "Lecture", "prenom": "Seule", "cin": "%s", "email": "lecture.%s@example.ma"}
                """.formatted(cin(10), RUN));
        assertThat(researcher.statusCode()).as(researcher.body()).isEqualTo(201);
        long researcherId = objectMapper.readTree(researcher.body()).path("id").asLong();
        long doctorId = createDoctor(cin(11), "lecture.medecin." + RUN + "@example.ma", "CHU-RAB-01");

        // reads: allowed on every professional account endpoint
        for (String path : List.of("/api/v1/ins/comptes/analystes-cert", "/api/v1/ins/comptes/analystes-cert/" + analystId,
                "/api/v1/ins/comptes/chercheurs", "/api/v1/ins/comptes/chercheurs/" + researcherId,
                "/api/v1/ins/comptes/medecins/" + doctorId, "/api/v1/ins/comptes/medecins/" + doctorId + "/affectations",
                "/api/v1/ins/comptes/medecins/" + doctorId + "/etablissements-autorises",
                "/api/v1/ins/comptes/declarants-hopital")) {
            HttpResponse<String> response = apiAs(read, "GET", path, null);
            assertThat(response.statusCode()).as(path + " " + response.body()).isEqualTo(200);
        }
        assertThat(apiAs(read, "GET", "/api/v1/ins/comptes/analystes-cert/" + analystId, null).body()).contains("CERT-" + RUN);

        // writes: refused on every kind of endpoint
        assertThat(apiAs(read, "POST", "/api/v1/ins/comptes/chercheurs", """
                {"nom": "X", "prenom": "Y", "cin": "%s", "email": "x.%s@example.ma"}
                """.formatted(cin(12), RUN)).statusCode()).isEqualTo(403);
        assertThat(apiAs(read, "PATCH", "/api/v1/ins/comptes/chercheurs/" + researcherId, "{\"nom\": \"Pirate\"}")
                .statusCode()).isEqualTo(403);
        assertThat(apiAs(read, "DELETE", "/api/v1/ins/comptes/chercheurs/" + researcherId, null).statusCode()).isEqualTo(403);
        assertThat(apiAs(read, "DELETE", "/api/v1/ins/comptes/analystes-cert/" + analystId, null).statusCode()).isEqualTo(403);
        assertThat(apiAs(read, "PUT", "/api/v1/ins/comptes/analystes-cert/" + analystId + "/equipe",
                "{\"equipe_affectation\": \"FORENSIC\"}").statusCode()).isEqualTo(403);
        assertThat(apiAs(read, "POST", "/api/v1/ins/comptes/medecins/" + doctorId + "/affectations",
                "{\"etablissement_id\": \"X\", \"service_affectation\": \"Y\"}").statusCode()).isEqualTo(403);
        // patient and super-admin accounts: not readable with this scope
        assertThat(apiAs(read, "GET", "/api/v1/ins/comptes/patients", null).statusCode()).isEqualTo(403);
        assertThat(apiAs(read, "GET", "/api/v1/ins/comptes/super-admins", null).statusCode()).isEqualTo(403);
        // nothing was changed
        assertThat(api("GET", "/api/v1/ins/comptes/chercheurs/" + researcherId, null).body()).contains("Lecture");

        // S2 -> S3: no scope, identified by sub; it cannot read accounts
        HttpResponse<String> s2 = tokenRequest("ms-certification-dm-ia", "certification-dm-ia-secret", "grant_type=client_credentials");
        assertThat(s2.statusCode()).as(s2.body()).isEqualTo(200);
        String s2Token = objectMapper.readTree(s2.body()).path("access_token").asText();
        assertThat(claims(s2Token).path("sub").asText()).isEqualTo("ms-certification-dm-ia");
        assertThat(apiAs(s2Token, "GET", "/api/v1/ins/comptes/chercheurs", null).statusCode()).isEqualTo(403);

        // S3's alert sources: no scope, sub = the exact service name S3 expects, no access to accounts
        Map<String, String> alertSources = Map.of("ms-identite-ins", "identite-ins-secret", "ms-ia-fraude", "ia-fraude-secret",
                "ms-citizen-multilingual", "citizen-multilingual-secret",
                "ms-health-data-exchange", "health-data-exchange-secret");
        for (Map.Entry<String, String> source : alertSources.entrySet()) {
            HttpResponse<String> alert = tokenRequest(source.getKey(), source.getValue(), "grant_type=client_credentials");
            assertThat(alert.statusCode()).as(source.getKey() + " " + alert.body()).isEqualTo(200);
            String alertToken = objectMapper.readTree(alert.body()).path("access_token").asText();
            JsonNode alertClaims = claims(alertToken);
            assertThat(alertClaims.path("sub").asText()).isEqualTo(source.getKey());
            assertThat(alertClaims.path("aud").toString()).contains("platform-api");
            assertThat(alertClaims.has("scope")).as(source.getKey() + " has no scope").isFalse();
            assertThat(apiAs(alertToken, "GET", "/api/v1/ins/comptes/chercheurs", null).statusCode()).isEqualTo(403);
            assertThat(tokenRequest(source.getKey(), source.getValue(), "grant_type=client_credentials&scope=comptes.lecture")
                    .statusCode()).isEqualTo(400);
        }
    }

    /**
     * G2 ms-pharmacy-sentinel: still identified by its sub for S3's alerts, and now reads accounts
     * (comptes.lecture), creates brand-new PHARMACIEN accounts (comptes.pharmaciens.creation) and, with
     * comptes.pharmaciens.association, adds the PHARMACIEN role to an existing account. Nothing else.
     */
    @Test
    void pharmacySentinelServiceClientReadsAccountsAndCreatesOnlyNewPharmacists() throws Exception {
        // without a scope parameter the token has no scope (what S3's alerts use, unchanged)
        HttpResponse<String> plain = tokenRequest("ms-pharmacy-sentinel", "pharmacy-sentinel-service-secret",
                "grant_type=client_credentials");
        assertThat(plain.statusCode()).as(plain.body()).isEqualTo(200);
        String plainToken = objectMapper.readTree(plain.body()).path("access_token").asText();
        assertThat(claims(plainToken).has("scope")).isFalse();
        assertThat(apiAs(plainToken, "GET", "/api/v1/ins/comptes/pharmaciens", null).statusCode()).isEqualTo(403);

        HttpResponse<String> issued = tokenRequest("ms-pharmacy-sentinel", "pharmacy-sentinel-service-secret",
                "grant_type=client_credentials&scope=comptes.lecture%20comptes.pharmaciens.creation");
        assertThat(issued.statusCode()).as(issued.body()).isEqualTo(200);
        String sentinel = objectMapper.readTree(issued.body()).path("access_token").asText();
        JsonNode sentinelClaims = claims(sentinel);
        assertThat(sentinelClaims.path("sub").asText()).as("S3 still recognises it").isEqualTo("ms-pharmacy-sentinel");
        assertThat(sentinelClaims.path("scope").toString()).contains("comptes.lecture", "comptes.pharmaciens.creation");
        assertThat(tokenRequest("ms-pharmacy-sentinel", "pharmacy-sentinel-service-secret",
                "grant_type=client_credentials&scope=comptes.gestion").statusCode()).as("never the full scope").isEqualTo(400);

        // read: the directory works
        assertThat(apiAs(sentinel, "GET", "/api/v1/ins/comptes/pharmaciens?size=1", null).statusCode()).isEqualTo(200);

        // CIN check before creating: free (any spelling), bad or missing CIN refused, scope needed
        String cin = cin(14);
        String email = "sentinel.pharma." + RUN + "@example.ma";
        String check = "/api/v1/ins/comptes/pharmaciens/verification-cin?cin=";
        HttpResponse<String> free = apiAs(sentinel, "GET", check + cin.toLowerCase(), null);
        assertThat(free.statusCode()).as(free.body()).isEqualTo(200);
        assertThat(free.body()).isEqualTo("{\"exists\":false}");
        assertThat(apiAs(sentinel, "GET", check + "12-not-a-cin", null).statusCode()).isEqualTo(400);
        assertThat(apiAs(sentinel, "GET", "/api/v1/ins/comptes/pharmaciens/verification-cin", null).statusCode()).isEqualTo(400);
        assertThat(apiAs(plainToken, "GET", check + cin, null).statusCode()).isEqualTo(403);

        // create a new pharmacist (officine registration)
        String newPharmacist = """
                {"nom": "Officine", "prenom": "Pharma", "cin": "%s", "email": "%s", "telephone": "+212612345678"}
                """;
        HttpResponse<String> created = apiAs(sentinel, "POST", "/api/v1/ins/comptes/pharmaciens", newPharmacist.formatted(cin, email));
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        JsonNode pharmacist = objectMapper.readTree(created.body());
        long pharmacistId = pharmacist.path("compte").path("id").asLong();
        assertThat(pharmacist.path("compte").path("roles").toString()).isEqualTo("[\"PHARMACIEN\"]");
        assertThat(pharmacist.path("inpe").asText()).isNotBlank();
        assertThat(objectMapper.readTree(apiAs(sentinel, "GET", "/api/v1/ins/comptes/pharmaciens/" + pharmacistId, null).body())
                .path("compte").path("cin").asText()).as("read back by id, to link the officine").isEqualTo(cin);
        JsonNode found = objectMapper.readTree(apiAs(sentinel, "GET", check + cin, null).body());
        assertThat(found.path("exists").asBoolean()).isTrue();
        assertThat(found.path("pharmacien").path("id").asLong()).isEqualTo(pharmacistId);
        assertThat(found.path("pharmacien").path("statut").asText()).isEqualTo("ACTIF");
        assertThat(found.path("pharmacien").path("inpe").asText()).isEqualTo(pharmacist.path("inpe").asText());

        // an existing CIN is refused, even with its own e-mail: no role added to someone else's account
        String doctorCin = cin(15);
        String doctorEmail = "sentinel.doctor." + RUN + "@example.ma";
        long doctorId = createDoctor(doctorCin, doctorEmail, "CHU-RAB-01");
        assertThat(apiAs(sentinel, "GET", check + doctorCin, null).body()).as("another role: no details")
                .isEqualTo("{\"exists\":true}");
        String patientCin = cin(18);
        String patientIns = "INS-LT-" + RUN.toUpperCase() + "-SEN";
        insertIdentity(patientIns, patientCin.toLowerCase(), "QUALIFIEE", null);
        assertThat(api("POST", "/api/v1/ins/comptes/patients", """
                {"ins": "%s", "email": "sentinel.patient.%s@example.ma"}
                """.formatted(patientIns, RUN)).statusCode()).isEqualTo(201);
        assertThat(apiAs(sentinel, "GET", check + patientCin, null).body()).as("a patient: no details")
                .isEqualTo("{\"exists\":true}");
        HttpResponse<String> existing = apiAs(sentinel, "POST", "/api/v1/ins/comptes/pharmaciens",
                newPharmacist.formatted(doctorCin, doctorEmail));
        assertThat(existing.statusCode()).as(existing.body()).isEqualTo(409);
        assertThat(objectMapper.readTree(existing.body()).path("code").asText()).isEqualTo("CIN_DEJA_UTILISE");
        assertThat(objectMapper.readTree(api("GET", "/api/v1/ins/comptes/medecins/" + doctorId, null).body())
                .path("compte").path("roles").toString()).isEqualTo("[\"MEDECIN\"]");
        assertThat(apiAs(sentinel, "POST", "/api/v1/ins/comptes/pharmaciens", newPharmacist.formatted(cin, email))
                .statusCode()).as("same pharmacist twice").isEqualTo(409);

        // nothing else: no update, no deactivation, no other role, no patients
        assertThat(apiAs(sentinel, "PATCH", "/api/v1/ins/comptes/pharmaciens/" + pharmacistId,
                "{\"telephone\": \"+212600000001\"}").statusCode()).isEqualTo(403);
        assertThat(apiAs(sentinel, "DELETE", "/api/v1/ins/comptes/pharmaciens/" + pharmacistId, null).statusCode()).isEqualTo(403);
        assertThat(apiAs(sentinel, "POST", "/api/v1/ins/comptes/chercheurs", newPharmacist.formatted(cin(16), "x." + RUN + "@example.ma"))
                .statusCode()).isEqualTo(403);
        assertThat(apiAs(sentinel, "GET", "/api/v1/ins/comptes/patients", null).statusCode()).isEqualTo(403);

        // with comptes.pharmaciens.association: the role is added to an existing account, under G1's rules
        HttpResponse<String> associationToken = tokenRequest("ms-pharmacy-sentinel", "pharmacy-sentinel-service-secret",
                "grant_type=client_credentials&scope=comptes.lecture%20comptes.pharmaciens.creation%20comptes.pharmaciens.association");
        assertThat(associationToken.statusCode()).as(associationToken.body()).isEqualTo(200);
        String associating = objectMapper.readTree(associationToken.body()).path("access_token").asText();
        HttpResponse<String> otherEmail = apiAs(associating, "POST", "/api/v1/ins/comptes/pharmaciens",
                newPharmacist.formatted(doctorCin, "someone.else." + RUN + "@example.ma"));
        assertThat(otherEmail.statusCode()).as(otherEmail.body()).isEqualTo(409);
        assertThat(objectMapper.readTree(otherEmail.body()).path("code").asText()).isEqualTo("EMAIL_DIFFERENT_POUR_CE_CIN");
        HttpResponse<String> associated = apiAs(associating, "POST", "/api/v1/ins/comptes/pharmaciens",
                newPharmacist.formatted(doctorCin, doctorEmail));
        assertThat(associated.statusCode()).as(associated.body()).isEqualTo(201);
        JsonNode doctorPharmacist = objectMapper.readTree(associated.body());
        assertThat(doctorPharmacist.path("compte").path("id").asLong()).as("same account").isEqualTo(doctorId);
        assertThat(doctorPharmacist.path("compte").path("roles").toString()).isEqualTo("[\"MEDECIN\",\"PHARMACIEN\"]");
        assertThat(doctorPharmacist.path("inpe").asText()).isEqualTo("INPE%09d".formatted(doctorId));
        assertThat(objectMapper.readTree(apiAs(sentinel, "GET", check + doctorCin, null).body())
                .path("pharmacien").path("id").asLong()).as("now a pharmacist: described").isEqualTo(doctorId);
        HttpResponse<String> twice = apiAs(associating, "POST", "/api/v1/ins/comptes/pharmaciens",
                newPharmacist.formatted(doctorCin, doctorEmail));
        assertThat(twice.statusCode()).isEqualTo(409);
        assertThat(objectMapper.readTree(twice.body()).path("code").asText()).isEqualTo("ROLE_DEJA_ATTRIBUE");
        String inactiveCin = cin(19);
        String inactiveEmail = "sentinel.inactive." + RUN + "@example.ma";
        long inactiveId = createDoctor(inactiveCin, inactiveEmail, "CHU-RAB-01");
        assertThat(api("DELETE", "/api/v1/ins/comptes/medecins/" + inactiveId, null).statusCode()).isEqualTo(204);
        HttpResponse<String> inactive = apiAs(associating, "POST", "/api/v1/ins/comptes/pharmaciens",
                newPharmacist.formatted(inactiveCin, inactiveEmail));
        assertThat(inactive.statusCode()).as(inactive.body()).isEqualTo(422);
        assertThat(objectMapper.readTree(inactive.body()).path("code").asText()).isEqualTo("COMPTE_INACTIF");
        // still nothing else with the association scope
        assertThat(apiAs(associating, "POST", "/api/v1/ins/comptes/chercheurs", newPharmacist.formatted(doctorCin, doctorEmail))
                .statusCode()).isEqualTo(403);
        assertThat(apiAs(associating, "PATCH", "/api/v1/ins/comptes/pharmaciens/" + doctorId,
                "{\"telephone\": \"+212600000002\"}").statusCode()).isEqualTo(403);
        assertThat(apiAs(associating, "DELETE", "/api/v1/ins/comptes/medecins/" + doctorId, null).statusCode()).isEqualTo(403);

        // an account manager keeps the usual rule: the PHARMACIEN role is added to the patient's account
        HttpResponse<String> byManager = api("POST", "/api/v1/ins/comptes/pharmaciens",
                newPharmacist.formatted(patientCin, "sentinel.patient." + RUN + "@example.ma"));
        assertThat(byManager.statusCode()).as(byManager.body()).isEqualTo(201);
        assertThat(objectMapper.readTree(byManager.body()).path("compte").path("roles").toString()).contains("PATIENT", "PHARMACIEN");
    }

    /** S3's frontend (G4): public client macert-soc, PKCE login on its own return URL (dev: port 5176). */
    @Test
    void macertSocFrontendLogsInWithPkce() throws Exception {
        String front = "http://localhost:5176/auth/callback";
        String email = "macert.front." + RUN + "@example.ma";
        String cin = cin(13);
        HttpResponse<String> created = api("POST", "/api/v1/ins/comptes/analystes-cert", """
                {"compte": {"nom": "Front", "prenom": "Cert", "cin": "%s", "email": "%s"},
                 "matricule_cert": "CERT-F-%s", "equipe_affectation": "TRIAGE"}
                """.formatted(cin, email, RUN));
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);

        PkceCode code = authorize(openLoginPage("macert-soc", front, null), cin, email, true);
        assertThat(code).isNotNull();
        HttpResponse<String> token = publicForm("/oauth2/token", "grant_type=authorization_code&client_id=macert-soc&code="
                + code.code() + "&redirect_uri=" + enc(front) + "&code_verifier=" + code.verifier());
        assertThat(token.statusCode()).as(token.body()).isEqualTo(200);
        JsonNode body = objectMapper.readTree(token.body());
        assertThat(claims(body.path("access_token").asText()).path("roles").toString()).isEqualTo("[\"ANALYSTE_CERT\"]");
        HttpResponse<String> refreshed = publicForm("/oauth2/token",
                "grant_type=refresh_token&client_id=macert-soc&refresh_token=" + enc(body.path("refresh_token").asText()));
        assertThat(refreshed.statusCode()).as(refreshed.body()).isEqualTo(200);

        HttpClient browser = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
        HttpResponse<String> noPkce = browser.send(htmlGet(url("/oauth2/authorize?response_type=code&client_id=macert-soc"
                + "&scope=openid&redirect_uri=" + enc(front))), HttpResponse.BodyHandlers.ofString());
        assertThat(location(noPkce)).as(noPkce.body()).startsWith(front).contains("error=");
    }

    /** G4's patient portal (ms-mdp-clinique): public client mdp-portal; a patient gets roles PATIENT + ins. */
    @Test
    void mdpPortalLetsAPatientLogInWithPkce() throws Exception {
        String portal = "http://localhost:5174/auth/callback";
        String cin = cin(17);
        String email = "mdp.patient." + RUN + "@example.ma";
        String ins = "INS-LT-" + RUN.toUpperCase() + "-MDP";
        insertIdentity(ins, cin.toLowerCase(), "QUALIFIEE", null);
        assertThat(api("POST", "/api/v1/ins/comptes/patients", """
                {"ins": "%s", "email": "%s"}
                """.formatted(ins, email)).statusCode()).isEqualTo(201);

        var start = openLoginPage("mdp-portal", portal, null);
        PkceCode code = authorize(start, cin, email, true);
        assertThat(code).isNotNull();
        HttpResponse<String> token = publicForm("/oauth2/token", "grant_type=authorization_code&client_id=mdp-portal&code="
                + code.code() + "&redirect_uri=" + enc(portal) + "&code_verifier=" + code.verifier());
        assertThat(token.statusCode()).as(token.body()).isEqualTo(200);
        JsonNode body = objectMapper.readTree(token.body());
        JsonNode claims = claims(body.path("access_token").asText());
        assertThat(claims.path("roles").toString()).isEqualTo("[\"PATIENT\"]");
        assertThat(claims.path("ins").asText()).isEqualTo(ins);
        HttpResponse<String> refreshed = publicForm("/oauth2/token",
                "grant_type=refresh_token&client_id=mdp-portal&refresh_token=" + enc(body.path("refresh_token").asText()));
        assertThat(refreshed.statusCode()).as(refreshed.body()).isEqualTo(200);

        // logout (latest id_token) returns to the portal's home page and ends the session
        HttpClient sameBrowser = start.getKey().client();
        HttpResponse<String> logout = sameBrowser.send(htmlGet(url("/connect/logout?id_token_hint="
                + enc(objectMapper.readTree(refreshed.body()).path("id_token").asText())
                + "&client_id=mdp-portal&post_logout_redirect_uri=" + enc("http://localhost:5174/"))), HttpResponse.BodyHandlers.ofString());
        assertThat(logout.statusCode()).as(logout.body()).isEqualTo(302);
        assertThat(location(logout)).isEqualTo("http://localhost:5174/");

        // the scopes the portal asks for ("openid profile") are accepted; without PKCE nothing is issued
        HttpClient browser = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
        HttpResponse<String> withProfile = browser.send(htmlGet(url("/oauth2/authorize?response_type=code&client_id=mdp-portal"
                + "&scope=openid%20profile&redirect_uri=" + enc(portal) + "&state=s&code_challenge=" + challenge(randomVerifier())
                + "&code_challenge_method=S256")), HttpResponse.BodyHandlers.ofString());
        assertThat(location(withProfile)).as(withProfile.body()).endsWith("/login");
        HttpResponse<String> noPkce = browser.send(htmlGet(url("/oauth2/authorize?response_type=code&client_id=mdp-portal"
                + "&scope=openid&redirect_uri=" + enc(portal))), HttpResponse.BodyHandlers.ofString());
        assertThat(location(noPkce)).as(noPkce.body()).startsWith(portal).contains("error=");
    }

    /** G3's recherche-ui (Chercheur / Comité spaces): public client recherche-ui, dev port 5177. */
    @Test
    void rechercheUiLetsAResearcherLogInWithPkce() throws Exception {
        String front = "http://localhost:5177/auth/callback";
        String cin = cin(20);
        String email = "recherche.ui." + RUN + "@example.ma";
        for (String path : new String[] {"chercheurs", "membres-comite-recherche"}) {
            assertThat(api("POST", "/api/v1/ins/comptes/" + path, """
                    {"nom": "Recherche", "prenom": "Test", "cin": "%s", "email": "%s"}
                    """.formatted(cin, email)).statusCode()).isEqualTo(201);
        }
        var start = openLoginPage("recherche-ui", front, null);
        PkceCode code = authorize(start, cin, email, true);
        assertThat(code).isNotNull();
        HttpResponse<String> token = publicForm("/oauth2/token", "grant_type=authorization_code&client_id=recherche-ui&code="
                + code.code() + "&redirect_uri=" + enc(front) + "&code_verifier=" + code.verifier());
        assertThat(token.statusCode()).as(token.body()).isEqualTo(200);
        JsonNode body = objectMapper.readTree(token.body());
        assertThat(claims(body.path("access_token").asText()).path("roles").toString())
                .contains("CHERCHEUR", "COMITE_RECHERCHE");
        HttpResponse<String> refreshed = publicForm("/oauth2/token",
                "grant_type=refresh_token&client_id=recherche-ui&refresh_token=" + enc(body.path("refresh_token").asText()));
        assertThat(refreshed.statusCode()).as(refreshed.body()).isEqualTo(200);
        HttpResponse<String> logout = start.getKey().client().send(htmlGet(url("/connect/logout?id_token_hint="
                + enc(objectMapper.readTree(refreshed.body()).path("id_token").asText())
                + "&client_id=recherche-ui&post_logout_redirect_uri=" + enc("http://localhost:5177/"))), HttpResponse.BodyHandlers.ofString());
        assertThat(logout.statusCode()).as(logout.body()).isEqualTo(302);
        assertThat(location(logout)).isEqualTo("http://localhost:5177/");
    }

    /** G1 admin-ui (account management): public client g1-admin, super admin e-mail + password, dev port 5178. */
    @Test
    void g1AdminLetsTheSuperAdminManageAccounts() throws Exception {
        String front = "http://localhost:5178/auth/callback";
        var start = openLoginPage("g1-admin", front, null);
        PkceCode code = passwordLogin(start, "superadmin@smart-health.local", "superadmin-dev-secret");
        assertThat(code).isNotNull();
        HttpResponse<String> token = publicForm("/oauth2/token", "grant_type=authorization_code&client_id=g1-admin&code="
                + code.code() + "&redirect_uri=" + enc(front) + "&code_verifier=" + code.verifier());
        assertThat(token.statusCode()).as(token.body()).isEqualTo(200);
        JsonNode body = objectMapper.readTree(token.body());
        String access = body.path("access_token").asText();
        assertThat(claims(access).path("roles").toString()).isEqualTo("[\"SUPER_ADMIN\"]");
        assertThat(body.path("expires_in").asLong()).as("short access token").isLessThanOrEqualTo(600);
        assertThat(bearer("GET", "/api/v1/ins/comptes/super-admins", access).statusCode()).as("account API").isEqualTo(200);
        assertThat(bearer("GET", "/api/v1/ins/comptes/medecins?size=1", access).statusCode()).isEqualTo(200);
        HttpResponse<String> refreshed = publicForm("/oauth2/token",
                "grant_type=refresh_token&client_id=g1-admin&refresh_token=" + enc(body.path("refresh_token").asText()));
        assertThat(refreshed.statusCode()).as(refreshed.body()).isEqualTo(200);
        String adminRefresh = objectMapper.readTree(refreshed.body()).path("refresh_token").asText();

        // the same user is also logged in on another frontend (other browser tab / client)
        String dashboard = "http://localhost:5175/auth/callback";
        var other = openLoginPage("supervision-dashboard", dashboard, null);
        PkceCode otherCode = passwordLogin(other, "superadmin@smart-health.local", "superadmin-dev-secret");
        HttpResponse<String> otherToken = publicForm("/oauth2/token", "grant_type=authorization_code&client_id=supervision-dashboard&code="
                + otherCode.code() + "&redirect_uri=" + enc(dashboard) + "&code_verifier=" + otherCode.verifier());
        assertThat(otherToken.statusCode()).as(otherToken.body()).isEqualTo(200);
        String otherRefresh = objectMapper.readTree(otherToken.body()).path("refresh_token").asText();

        HttpResponse<String> logout = start.getKey().client().send(htmlGet(url("/connect/logout?id_token_hint="
                + enc(objectMapper.readTree(refreshed.body()).path("id_token").asText())
                + "&client_id=g1-admin&post_logout_redirect_uri=" + enc("http://localhost:5178/"))), HttpResponse.BodyHandlers.ofString());
        assertThat(logout.statusCode()).as(logout.body()).isEqualTo(302);
        assertThat(location(logout)).isEqualTo("http://localhost:5178/");

        // single logout: the user's sessions end on every client, not only the one that logged out
        assertThat(publicForm("/oauth2/token", "grant_type=refresh_token&client_id=g1-admin&refresh_token=" + enc(adminRefresh))
                .statusCode()).as("own refresh token after logout").isEqualTo(400);
        assertThat(publicForm("/oauth2/token", "grant_type=refresh_token&client_id=supervision-dashboard&refresh_token="
                + enc(otherRefresh)).statusCode()).as("other frontend's refresh token after logout").isEqualTo(400);
        // the other tab's "Se déconnecter" now holds a stale id_token: still a clean logout to its registered page
        String staleIdToken = objectMapper.readTree(otherToken.body()).path("id_token").asText();
        HttpResponse<String> staleLogout = other.getKey().client().send(htmlGet(url("/connect/logout?id_token_hint="
                + enc(staleIdToken) + "&client_id=supervision-dashboard&post_logout_redirect_uri=" + enc("http://localhost:5175/")
                + "&state=st")), HttpResponse.BodyHandlers.ofString());
        assertThat(staleLogout.statusCode()).as(staleLogout.body()).isEqualTo(302);
        assertThat(location(staleLogout)).isEqualTo("http://localhost:5175/?state=st");
        // ... but never to a page that client did not register
        HttpResponse<String> staleElsewhere = other.getKey().client().send(htmlGet(url("/connect/logout?id_token_hint="
                + enc(staleIdToken) + "&client_id=supervision-dashboard&post_logout_redirect_uri=" + enc("http://evil.example/"))),
                HttpResponse.BodyHandlers.ofString());
        assertThat(staleElsewhere.statusCode()).isEqualTo(400);
        // machine clients are not affected
        assertThat(api("GET", "/api/v1/ins/comptes/medecins?size=1", null).statusCode()).isEqualTo(200);
    }

    /** The G1 frontends' public client: space-selector-ui logs in on its own return URL (dev: port 5174). */
    @Test
    void g1PortalPublicClientLogsInAndRefreshesOnItsOwnClientOnly() throws Exception {
        String selector = "http://localhost:5174/auth/callback";
        String email = "chercheur." + RUN + "@example.ma";
        String cin = cin(8);
        HttpResponse<String> created = api("POST", "/api/v1/ins/comptes/chercheurs", """
                {"nom": "Portail", "prenom": "Chercheur", "cin": "%s", "email": "%s"}
                """.formatted(cin, email));
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);

        Map.Entry<Browser, String> start = openLoginPage("g1-portal", selector, null);
        PkceCode code = authorize(start, cin, email, true);
        assertThat(code).isNotNull();
        HttpResponse<String> token = publicForm("/oauth2/token", "grant_type=authorization_code&client_id=g1-portal&code="
                + code.code() + "&redirect_uri=" + enc(selector) + "&code_verifier=" + code.verifier());
        assertThat(token.statusCode()).as(token.body()).isEqualTo(200);
        JsonNode body = objectMapper.readTree(token.body());
        assertThat(claims(body.path("access_token").asText()).path("roles").toString()).isEqualTo("[\"CHERCHEUR\"]");
        String refreshToken = body.path("refresh_token").asText();
        assertThat(refreshToken).isNotBlank();
        String idToken = body.path("id_token").asText();
        assertThat(idToken).as("scope openid gives an id_token (used as id_token_hint on logout)").isNotBlank();

        // single sign-on: another G1 portal starting its own login in the same browser gets a code at once
        HttpClient sameBrowser = start.getKey().client();
        String portal = "http://localhost:5173/auth/callback";
        String portalAuthorize = url("/oauth2/authorize?response_type=code&client_id=g1-portal&scope=openid&redirect_uri="
                + enc(portal) + "&state=sso&code_challenge=" + challenge(randomVerifier()) + "&code_challenge_method=S256");
        HttpResponse<String> sso = sameBrowser.send(htmlGet(portalAuthorize), HttpResponse.BodyHandlers.ofString());
        assertThat(sso.statusCode()).isEqualTo(302);
        assertThat(location(sso)).as("no CIN / code asked again").startsWith(portal).contains("code=");

        // the refresh token belongs to g1-portal: another public client cannot use it
        assertThat(publicForm("/oauth2/token", "grant_type=refresh_token&client_id=pharmacy-sentinel&refresh_token="
                + enc(refreshToken)).statusCode()).isEqualTo(400);
        HttpResponse<String> refreshed = publicForm("/oauth2/token",
                "grant_type=refresh_token&client_id=g1-portal&refresh_token=" + enc(refreshToken));
        assertThat(refreshed.statusCode()).as(refreshed.body()).isEqualTo(200);
        assertThat(objectMapper.readTree(refreshed.body()).path("refresh_token").asText()).isNotBlank().isNotEqualTo(refreshToken);

        // OIDC logout ends the identity session and returns to the registered page; the next login asks again
        String latestIdToken = objectMapper.readTree(refreshed.body()).path("id_token").asText(); // a refresh replaces it
        HttpResponse<String> logout = sameBrowser.send(htmlGet(url("/connect/logout?id_token_hint=" + enc(latestIdToken)
                + "&client_id=g1-portal&post_logout_redirect_uri=" + enc("http://localhost:5174/"))),
                HttpResponse.BodyHandlers.ofString());
        assertThat(logout.statusCode()).as(logout.body()).isEqualTo(302);
        assertThat(location(logout)).isEqualTo("http://localhost:5174/");
        HttpResponse<String> afterLogout = sameBrowser.send(htmlGet(portalAuthorize), HttpResponse.BodyHandlers.ofString());
        assertThat(afterLogout.statusCode()).isEqualTo(302);
        assertThat(location(afterLogout)).endsWith("/login");
        // single logout: the session's refresh token is revoked too (a tab left open must log in again)
        String rotated = objectMapper.readTree(refreshed.body()).path("refresh_token").asText();
        assertThat(publicForm("/oauth2/token", "grant_type=refresh_token&client_id=g1-portal&refresh_token=" + enc(rotated))
                .statusCode()).isEqualTo(400);
        // an unregistered post-logout page is refused
        HttpResponse<String> badLogout = sameBrowser.send(htmlGet(url("/connect/logout?id_token_hint=" + enc(idToken)
                + "&post_logout_redirect_uri=" + enc("http://evil.example/"))), HttpResponse.BodyHandlers.ofString());
        assertThat(badLogout.statusCode()).isEqualTo(400);

        // Sentinel's return URL is not one of g1-portal's
        HttpClient browser = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
        HttpResponse<String> wrong = browser.send(htmlGet(url("/oauth2/authorize?response_type=code&client_id=g1-portal"
                + "&scope=openid&redirect_uri=" + enc("http://localhost:5173/sentinel/callback") + "&code_challenge="
                + challenge(randomVerifier()) + "&code_challenge_method=S256")), HttpResponse.BodyHandlers.ofString());
        assertThat(wrong.statusCode()).isEqualTo(400);
    }

    @Test
    void doctorLogsInWithCinAndOneTimePasswordAndGetsAccountClaims() throws Exception {
        String email = "dr.login." + RUN + "@example.ma";
        String cin = cin(1);
        long id = createDoctor(cin, email, "CHU-RAB-01", "CHU-FES-01");

        PkceCode code = authorize(cin.toLowerCase(), email, true, "CHU-FES-01");
        assertThat(code).as("login should succeed").isNotNull();
        HttpResponse<String> token = exchange(code);
        assertThat(token.statusCode()).as(token.body()).isEqualTo(200);

        JsonNode claims = claims(objectMapper.readTree(token.body()).path("access_token").asText());
        assertThat(claims.path("roles").toString()).isEqualTo("[\"MEDECIN\"]");
        assertThat(claims.path("uid").asText()).isEqualTo(String.valueOf(id));
        assertThat(claims.path("sub").asText()).isEqualTo(email);
        assertThat(claims.path("email").asText()).isEqualTo(email);
        assertThat(claims.path("inpe").asText()).as("seeded INPE next to uid / email / roles")
                .isEqualTo(String.format("INPE%09d", id));
        assertThat(claims.path("etablissements").toString()).contains("CHU-RAB-01", "CHU-FES-01");
        assertThat(claims.path("etablissement_actif").asText()).isEqualTo("CHU-FES-01");
        assertThat(claims.path("aud").toString()).contains("platform-api");
    }

    @Test
    void personWithSeveralRolesGetsThemAllInTheToken() throws Exception {
        String email = "multi." + RUN + "@example.ma";
        String cin = cin(2);
        long id = createDoctor(cin, email, "HOP-RAB-02");
        HttpResponse<String> added = api("POST", "/api/v1/ins/comptes/pharmaciens", """
                {"nom": "Ignored", "prenom": "Ignored", "cin": "%s", "email": "%s"}
                """.formatted(cin, email));
        assertThat(added.statusCode()).as(added.body()).isEqualTo(201);
        JsonNode account = objectMapper.readTree(added.body());
        assertThat(account.path("compte").path("id").asLong()).as("same account, not a second one").isEqualTo(id);
        assertThat(account.path("compte").path("roles").toString()).isEqualTo("[\"MEDECIN\",\"PHARMACIEN\"]");
        assertThat(account.path("inpe").asText()).isEqualTo(String.format("INPE%09d", id));

        JsonNode claims = claims(objectMapper.readTree(exchange(authorize(cin, email, true, null)).body())
                .path("access_token").asText());
        assertThat(claims.path("roles").toString()).isEqualTo("[\"MEDECIN\",\"PHARMACIEN\"]");
        assertThat(claims.path("uid").asText()).isEqualTo(String.valueOf(id));
        assertThat(claims.path("etablissements").toString()).isEqualTo("[\"HOP-RAB-02\"]");
        assertThat(claims.path("inpe").asText()).isEqualTo(String.format("INPE%09d", id));

        // removing one role keeps the account and the other role; a refresh reflects it at once
        HttpResponse<String> beforeRemoval = exchange(authorize(cin, email, true, null));
        String refreshToken = objectMapper.readTree(beforeRemoval.body()).path("refresh_token").asText();
        assertThat(refreshToken).as("confidential client gets a refresh token").isNotBlank();
        assertThat(api("DELETE", "/api/v1/ins/comptes/pharmaciens/" + id, null).statusCode()).isEqualTo(204);
        HttpResponse<String> refreshed = tokenRequest("platform-dev-client", "dev-secret",
                "grant_type=refresh_token&refresh_token=" + enc(refreshToken));
        assertThat(refreshed.statusCode()).as(refreshed.body()).isEqualTo(200);
        assertThat(claims(objectMapper.readTree(refreshed.body()).path("access_token").asText()).path("roles").toString())
                .isEqualTo("[\"MEDECIN\"]");
        claims = claims(objectMapper.readTree(exchange(authorize(cin, email, true, null)).body())
                .path("access_token").asText());
        assertThat(claims.path("roles").toString()).isEqualTo("[\"MEDECIN\"]");
    }

    @Test
    void requestingAnUnauthorisedEtablissementIsRefusedAtTokenIssuance() throws Exception {
        String email = "dr.etab." + RUN + "@example.ma";
        String cin = cin(3);
        createDoctor(cin, email, "HOP-TNG-01");

        HttpResponse<String> token = exchange(authorize(cin, email, true, "HOP-TNG-03"));

        assertThat(token.statusCode()).isEqualTo(400);
        assertThat(objectMapper.readTree(token.body()).path("error").asText()).isEqualTo("invalid_request");
    }

    @Test
    void wrongCodeUnknownCinPasswordFormAndDeactivatedAccountCannotLogIn() throws Exception {
        String email = "dr.off." + RUN + "@example.ma";
        String cin = cin(4);
        long id = createDoctor(cin, email, "HOP-TNG-02");

        assertThat(authorize(cin, email, false, null)).as("wrong code").isNull();
        assertThat(authorize(String.format("ZZ%06d", RUN_NUM), "nobody@example.ma", true, null)).as("unknown CIN").isNull();
        assertThat(passwordLogin(email, "anything")).as("non-admins have no password login").isNull();

        assertThat(api("DELETE", "/api/v1/ins/comptes/medecins/" + id, null).statusCode()).isEqualTo(204);
        SENT_CODES.remove(email);
        assertThat(authorize(cin, email, true, null)).as("deactivated").isNull();
        assertThat(SENT_CODES).as("no code sent to a deactivated account").doesNotContainKey(email);
    }

    @Test
    void superAdminLogsInWithEmailAndPassword() throws Exception {
        PkceCode code = passwordLogin("superadmin@smart-health.local", "superadmin-dev-secret");
        assertThat(code).isNotNull();

        JsonNode claims = claims(objectMapper.readTree(exchange(code).body()).path("access_token").asText());
        assertThat(claims.path("roles").toString()).isEqualTo("[\"SUPER_ADMIN\"]");
        assertThat(claims.has("etablissements")).isFalse();
        assertThat(claims.has("inpe")).as("only MEDECIN / PHARMACIEN have an INPE").isFalse();

        assertThat(passwordLogin("superadmin@smart-health.local", "wrong-password")).isNull();
    }

    /** The super admin's supervision screen: public client, e-mail + password login, PKCE, rotated refresh token. */
    @Test
    void supervisionDashboardPublicClientLetsTheSuperAdminLogIn() throws Exception {
        String dashboard = "http://localhost:5175/auth/callback";
        var start = openLoginPage("supervision-dashboard", dashboard, null);
        PkceCode code = passwordLogin(start, "superadmin@smart-health.local", "superadmin-dev-secret");
        assertThat(code).isNotNull();
        HttpResponse<String> token = publicForm("/oauth2/token", "grant_type=authorization_code&client_id=supervision-dashboard"
                + "&code=" + code.code() + "&redirect_uri=" + enc(dashboard) + "&code_verifier=" + code.verifier());
        assertThat(token.statusCode()).as(token.body()).isEqualTo(200);
        JsonNode body = objectMapper.readTree(token.body());
        assertThat(claims(body.path("access_token").asText()).path("roles").toString()).isEqualTo("[\"SUPER_ADMIN\"]");
        String refreshToken = body.path("refresh_token").asText();
        assertThat(refreshToken).isNotBlank();

        assertThat(publicForm("/oauth2/token", "grant_type=refresh_token&client_id=g1-portal&refresh_token="
                + enc(refreshToken)).statusCode()).as("another client cannot use it").isEqualTo(400);
        HttpResponse<String> refreshed = publicForm("/oauth2/token",
                "grant_type=refresh_token&client_id=supervision-dashboard&refresh_token=" + enc(refreshToken));
        assertThat(refreshed.statusCode()).as(refreshed.body()).isEqualTo(200);
        assertThat(objectMapper.readTree(refreshed.body()).path("refresh_token").asText()).isNotBlank().isNotEqualTo(refreshToken);

        // logout returns to the dashboard's home page and ends the session: the next login asks again.
        // A refresh issues a new id_token; the one from before is no longer valid, but a logout carrying it
        // (client and registered page given) still ends the session and returns home, as with the latest.
        HttpClient sameBrowser = start.getKey().client();
        String latestIdToken = objectMapper.readTree(refreshed.body()).path("id_token").asText();
        assertThat(latestIdToken).isNotBlank().isNotEqualTo(body.path("id_token").asText());
        HttpResponse<String> logout = sameBrowser.send(htmlGet(url("/connect/logout?id_token_hint="
                + enc(body.path("id_token").asText()) + "&client_id=supervision-dashboard&post_logout_redirect_uri="
                + enc("http://localhost:5175/"))), HttpResponse.BodyHandlers.ofString());
        assertThat(logout.statusCode()).as("the id_token from before the refresh: " + logout.body()).isEqualTo(302);
        assertThat(location(logout)).isEqualTo("http://localhost:5175/");
        assertThat(publicForm("/oauth2/token", "grant_type=refresh_token&client_id=supervision-dashboard&refresh_token="
                + enc(objectMapper.readTree(refreshed.body()).path("refresh_token").asText())).statusCode())
                .as("session's refresh token revoked").isEqualTo(400);
        HttpResponse<String> again = sameBrowser.send(htmlGet(url("/oauth2/authorize?response_type=code"
                + "&client_id=supervision-dashboard&scope=openid&redirect_uri=" + enc(dashboard) + "&state=s&code_challenge="
                + challenge(randomVerifier()) + "&code_challenge_method=S256")), HttpResponse.BodyHandlers.ofString());
        assertThat(location(again)).endsWith("/login");

        // without PKCE nothing is issued
        HttpClient browser = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
        HttpResponse<String> noPkce = browser.send(htmlGet(url("/oauth2/authorize?response_type=code"
                + "&client_id=supervision-dashboard&scope=openid&redirect_uri=" + enc(dashboard))), HttpResponse.BodyHandlers.ofString());
        assertThat(location(noPkce)).as(noPkce.body()).startsWith(dashboard).contains("error=");
    }

    @Test
    void patientLogsInWithCinAndGetsTheInsClaimWhichFollowsMerges() throws Exception {
        String cin = cin(5);
        String email = "patient." + RUN + "@example.ma";
        String ins = "INS-LT-" + RUN.toUpperCase() + "-P1";
        insertIdentity(ins, cin.toLowerCase(), "QUALIFIEE", null);

        HttpResponse<String> created = api("POST", "/api/v1/ins/comptes/patients", """
                {"ins": "%s", "email": "%s", "telephone": "+212611111111"}
                """.formatted(ins, email));
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        JsonNode account = objectMapper.readTree(created.body());
        long id = account.path("compte").path("id").asLong();
        assertThat(account.path("ins").asText()).isEqualTo(ins);
        assertThat(account.path("compte").path("cin").asText()).as("CIN = the identity's CNIE").isEqualTo(cin);
        assertThat(account.path("compte").path("nom").asText()).isEqualTo("Patient");
        assertThat(api("POST", "/api/v1/ins/comptes/patients", """
                {"ins": "%s", "email": "other.%s"}
                """.formatted(ins, email)).statusCode()).as("one account per identity").isEqualTo(409);

        String accessToken = objectMapper.readTree(exchange(authorize(cin, email, true, null)).body())
                .path("access_token").asText();
        JsonNode claims = claims(accessToken);
        assertThat(claims.path("roles").toString()).isEqualTo("[\"PATIENT\"]");
        assertThat(claims.path("ins").asText()).isEqualTo(ins);
        assertThat(claims.path("uid").asText()).isEqualTo(String.valueOf(id));
        assertThat(claims.path("email").asText()).isEqualTo(email);
        assertThat(claims.has("inpe")).isFalse();
        assertThat(claims.has("etablissements")).isFalse();

        // the real token opens the patient's own card and consent, not account management
        assertThat(bearer("GET", "/api/v1/ins/" + ins, accessToken).statusCode()).isEqualTo(200);
        assertThat(bearer("GET", "/api/v1/ins/" + ins + "/consent", accessToken).statusCode()).isEqualTo(200);
        assertThat(bearer("GET", "/api/v1/ins/comptes/patients", accessToken).statusCode()).isEqualTo(403);

        // the identity is merged into another one: the next token carries the surviving INS
        String survivor = "INS-LT-" + RUN.toUpperCase() + "-P2";
        insertIdentity(survivor, cin, "QUALIFIEE", null);
        jdbcTemplate.update("UPDATE patient SET statut = 'FUSIONNEE', merged_into_ins = ? WHERE ins = ?", survivor, ins);
        claims = claims(objectMapper.readTree(exchange(authorize(cin, email, true, null)).body()).path("access_token").asText());
        assertThat(claims.path("ins").asText()).isEqualTo(survivor);
        assertThat(objectMapper.readTree(api("GET", "/api/v1/ins/comptes/patients/" + id, null).body())
                .path("ins").asText()).isEqualTo(survivor);
    }

    @Test
    void doctorWhoIsAlsoAPatientGetsBothInpeAndIns() throws Exception {
        String cin = cin(6);
        String email = "dr.patient." + RUN + "@example.ma";
        long id = createDoctor(cin, email, "HOP-RAB-03");
        String ins = "INS-LT-" + RUN.toUpperCase() + "-P3";
        insertIdentity(ins, cin, "VALIDEE", null);

        HttpResponse<String> added = api("POST", "/api/v1/ins/comptes/patients", """
                {"ins": "%s", "email": "%s"}
                """.formatted(ins, email));
        assertThat(added.statusCode()).as(added.body()).isEqualTo(201);
        assertThat(objectMapper.readTree(added.body()).path("compte").path("id").asLong()).as("same account").isEqualTo(id);

        JsonNode claims = claims(objectMapper.readTree(exchange(authorize(cin, email, true, null)).body())
                .path("access_token").asText());
        assertThat(claims.path("roles").toString()).isEqualTo("[\"PATIENT\",\"MEDECIN\"]");
        assertThat(claims.path("inpe").asText()).isEqualTo(String.format("INPE%09d", id));
        assertThat(claims.path("ins").asText()).isEqualTo(ins);
    }

    /** A form POST as a browser app sends it: no Authorization header. */
    private HttpResponse<String> publicForm(String path, String form) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create(url(path)))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form))
                .build(), HttpResponse.BodyHandlers.ofString());
    }

    private void insertIdentity(String ins, String cnie, String statut, String mergedInto) {
        jdbcTemplate.update("INSERT INTO patient (ins, cnie, nom, prenom, date_naissance, sexe, statut, merged_into_ins, "
                        + "organisme_amo, droits_ouverts, statut_ald) VALUES (?, ?, 'Patient', 'Test', '1900-01-01', 'F', ?, ?, 'CNSS', true, false)",
                ins, cnie, statut, mergedInto);
    }

    private HttpResponse<String> bearer(String method, String path, String accessToken) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create(url(path)))
                .header("Authorization", "Bearer " + accessToken)
                .header("Accept", "application/json")
                .method(method, HttpRequest.BodyPublishers.noBody())
                .build(), HttpResponse.BodyHandlers.ofString());
    }

    // ------------------------------------------------------------------ helpers: accounts

    private static String cin(int n) {
        return "LT" + String.format("%06d", (RUN_NUM + n * 7919L) % 1_000_000);
    }

    private long createDoctor(String cin, String email, String... etablissements) throws Exception {
        StringBuilder affectations = new StringBuilder();
        for (String etablissement : etablissements) {
            if (!affectations.isEmpty()) {
                affectations.append(',');
            }
            affectations.append("{\"etablissement_id\": \"").append(etablissement)
                    .append("\", \"service_affectation\": \"Cardiologie\"}");
        }
        HttpResponse<String> created = api("POST", "/api/v1/ins/comptes/medecins", """
                {"compte": {"nom": "Login", "prenom": "Test", "cin": "%s", "email": "%s"},
                 "specialite": "Cardiologie", "affectations": [%s]}
                """.formatted(cin, email, affectations));
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        return objectMapper.readTree(created.body()).path("compte").path("id").asLong();
    }

    private HttpResponse<String> api(String method, String path, String json) throws Exception {
        return apiAs(backofficeToken, method, path, json);
    }

    private HttpResponse<String> apiAs(String token, String method, String path, String json) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url(path)))
                .header("Authorization", "Bearer " + token)
                .header("Accept", "application/json");
        if (json != null) {
            builder.header("Content-Type", "application/json").method(method, HttpRequest.BodyPublishers.ofString(json));
        } else {
            builder.method(method, HttpRequest.BodyPublishers.noBody());
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    // ------------------------------------------------------------------ helpers: OAuth2 authorization-code + PKCE

    record PkceCode(String code, String verifier) {
    }

    private record Browser(HttpClient client, String verifier, String redirectUri) {
    }

    /** Starts the flow and lands on the login page; returns the browser and the CSRF token of the page. */
    private Map.Entry<Browser, String> openLoginPage(String etablissement) throws Exception {
        return openLoginPage("platform-dev-client", REDIRECT_URI, etablissement);
    }

    private Map.Entry<Browser, String> openLoginPage(String clientId, String redirectUri, String etablissement) throws Exception {
        HttpClient client = HttpClient.newBuilder()
                .cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        String verifier = randomVerifier();
        String authorize = url("/oauth2/authorize?response_type=code&client_id=" + clientId + "&scope=openid"
                + "&redirect_uri=" + enc(redirectUri) + "&state=st-" + RUN
                + "&code_challenge=" + challenge(verifier) + "&code_challenge_method=S256"
                + (etablissement != null ? "&etablissement_id=" + enc(etablissement) : ""));

        HttpResponse<String> toLogin = client.send(htmlGet(authorize), HttpResponse.BodyHandlers.ofString());
        assertThat(toLogin.statusCode()).isEqualTo(302);
        assertThat(location(toLogin)).endsWith("/login");

        HttpResponse<String> loginPage = client.send(htmlGet(url("/login")), HttpResponse.BodyHandlers.ofString());
        assertThat(loginPage.statusCode()).isEqualTo(200);
        assertThat(loginPage.body()).contains("CIN");
        return Map.entry(new Browser(client, verifier, redirectUri), csrf(loginPage));
    }

    /** CIN + one-time password; returns the authorization code, or null if the login is refused. */
    private PkceCode authorize(String cin, String email, boolean rightCode, String etablissement) throws Exception {
        return authorize(openLoginPage(etablissement), cin, email, rightCode);
    }

    private PkceCode authorize(Map.Entry<Browser, String> start, String cin, String email, boolean rightCode) throws Exception {
        Browser browser = start.getKey();

        SENT_CODES.remove(email);
        HttpResponse<String> sent = post(browser, "/login/otp/send", "cin=" + enc(cin) + "&_csrf=" + enc(start.getValue()));
        assertThat(sent.statusCode()).isEqualTo(302);
        assertThat(location(sent)).as("same answer whether or not the CIN exists").endsWith("/login/otp");

        HttpResponse<String> codePage = browser.client().send(htmlGet(url("/login/otp")), HttpResponse.BodyHandlers.ofString());
        assertThat(codePage.statusCode()).isEqualTo(200);
        String code = SENT_CODES.get(email);
        if (code == null) {
            code = "000000";
        }
        if (!rightCode) {
            code = code.equals("000000") ? "111111" : "000000";
        }
        HttpResponse<String> loggedIn = post(browser, "/login/otp", "code=" + code + "&_csrf=" + enc(csrf(codePage)));
        assertThat(loggedIn.statusCode()).isEqualTo(302);
        if (location(loggedIn).contains("error")) {
            return null;
        }
        return followToCallback(browser, loggedIn);
    }

    /** E-mail + password (SUPER_ADMIN only); returns the authorization code, or null if refused. */
    private PkceCode passwordLogin(String email, String password) throws Exception {
        return passwordLogin(openLoginPage(null), email, password);
    }

    private PkceCode passwordLogin(Map.Entry<Browser, String> start, String email, String password) throws Exception {
        HttpResponse<String> loggedIn = post(start.getKey(), "/login",
                "username=" + enc(email) + "&password=" + enc(password) + "&_csrf=" + enc(start.getValue()));
        assertThat(loggedIn.statusCode()).isEqualTo(302);
        if (location(loggedIn).contains("error")) {
            return null;
        }
        return followToCallback(start.getKey(), loggedIn);
    }

    private PkceCode followToCallback(Browser browser, HttpResponse<String> loggedIn) throws Exception {
        HttpResponse<String> toClient = browser.client().send(
                htmlGet(URI.create(url("/")).resolve(location(loggedIn)).toString()), HttpResponse.BodyHandlers.ofString());
        assertThat(toClient.statusCode()).as(toClient.body()).isEqualTo(302);
        String callback = location(toClient);
        assertThat(callback).startsWith(browser.redirectUri()).contains("state=st-" + RUN);
        Matcher code = Pattern.compile("[?&]code=([^&]+)").matcher(callback);
        assertThat(code.find()).isTrue();
        return new PkceCode(code.group(1), browser.verifier());
    }

    private HttpResponse<String> post(Browser browser, String path, String form) throws Exception {
        return browser.client().send(HttpRequest.newBuilder(URI.create(url(path)))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form))
                .build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String csrf(HttpResponse<String> page) {
        Matcher csrf = CSRF.matcher(page.body());
        assertThat(csrf.find()).as("CSRF token on the page").isTrue();
        return csrf.group(1);
    }

    private HttpResponse<String> exchange(PkceCode code) throws Exception {
        return tokenRequest("platform-dev-client", "dev-secret", "grant_type=authorization_code&code=" + code.code()
                + "&redirect_uri=" + enc(REDIRECT_URI) + "&code_verifier=" + code.verifier());
    }

    private HttpResponse<String> tokenRequest(String clientId, String secret, String form) throws Exception {
        String basic = Base64.getEncoder().encodeToString((clientId + ":" + secret).getBytes(StandardCharsets.UTF_8));
        return http.send(HttpRequest.newBuilder(URI.create(url("/oauth2/token")))
                .header("Authorization", "Basic " + basic)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form))
                .build(), HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode claims(String jwt) throws Exception {
        return objectMapper.readTree(Base64.getUrlDecoder().decode(jwt.split("\\.")[1]));
    }

    private static HttpRequest htmlGet(String url) {
        return HttpRequest.newBuilder(URI.create(url)).header("Accept", "text/html").GET().build();
    }

    private static String location(HttpResponse<?> response) {
        return response.headers().firstValue("Location").orElse("");
    }

    private static String randomVerifier() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String challenge(String verifier) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII));
        return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
    }

    private static String enc(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private String url(String path) {
        return "http://localhost:" + port + path;
    }
}
