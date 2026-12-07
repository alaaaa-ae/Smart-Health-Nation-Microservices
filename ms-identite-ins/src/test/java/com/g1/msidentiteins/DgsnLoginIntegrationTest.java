package com.g1.msidentiteins;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.g1.msidentiteins.dgsn.VirtualCard;
import com.g1.msidentiteins.entity.DgsnCitizen;
import com.g1.msidentiteins.entity.DgsnVerificationStatus;
import com.g1.msidentiteins.entity.User;
import com.g1.msidentiteins.otp.OtpSender;
import com.g1.msidentiteins.repository.DgsnCitizenRepository;
import com.g1.msidentiteins.security.LoginAssurance;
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
import org.springframework.jdbc.core.JdbcTemplate;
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
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Browser-level DGSN card login on MySQL: virtual card signature, consent, then the same
 * authorization-code + PKCE token as the CIN + OTP login. The OTP login is checked again so the
 * added assurance claim does not drop the existing account claims.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"eureka.client.enabled=false", "identity.otp.resend-cooldown=0s"})
@ActiveProfiles("dev")
@Import(DgsnLoginIntegrationTest.RecordingOtpSender.class)
@EnabledIf(value = "com.g1.msidentiteins.support.TestDatabase#available", disabledReason = TestDatabase.DISABLED_REASON)
class DgsnLoginIntegrationTest {

    private static final String REDIRECT_URI = "http://localhost:3000/callback";
    private static final String RUN = Long.toString(System.currentTimeMillis(), 36);
    private static final long RUN_NUM = System.currentTimeMillis() % 1_000_000;
    private static final Pattern CSRF = Pattern.compile("name=\"_csrf\" type=\"hidden\" value=\"([^\"]+)\"");
    private static final Pattern CODE = Pattern.compile("[?&]code=([^&]+)");
    private static final Pattern ERROR = Pattern.compile("[?&]error=([^&]+)");

    static final Map<String, String> SENT_CODES = new ConcurrentHashMap<>();

    @TestConfiguration
    static class RecordingOtpSender {
        @Bean
        @Primary
        OtpSender recordingOtpSender() {
            return (User account, String code, java.time.Duration validity) -> SENT_CODES.put(account.getEmail(), code);
        }
    }

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DgsnCitizenRepository citizens;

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
    void doctorSignsTheVirtualCardAndKeepsProfessionClaims() throws Exception {
        String cin = cin(1);
        String email = "dr.dgsn." + RUN + "@example.ma";
        long id = createDoctor(cin, email, "CHU_DGSN_" + RUN);
        VirtualCard.File card = enroll(cin, "246810", DgsnVerificationStatus.VALID, "ALAMI");

        Outcome logged = login(card, "246810");
        JsonNode claims = logged.claims();
        assertThat(claims.path("roles").toString()).isEqualTo("[\"MEDECIN\"]");
        assertThat(claims.path("uid").asText()).isEqualTo(String.valueOf(id));
        assertThat(claims.path("email").asText()).isEqualTo(email);
        assertThat(claims.path("inpe").asText()).isEqualTo(String.format("INPE%09d", id));
        assertThat(claims.path("etablissement_actif").asText()).isEqualTo("CHU_DGSN_" + RUN);
        assertThat(claims.path("acr").asText()).isEqualTo(LoginAssurance.CARD_ACR);
        assertThat(claims.path("amr").toString()).isEqualTo("[\"cnie_pin\"]");
        assertThat(claims.path("sub_dgsn").asText()).isEqualTo(card.subDgsn());
        assertThat(claims.has("cin")).isFalse();
        assertThat(claims.has("cnie")).isFalse();
        assertThat(auditCount(cin, "SUCCESS")).isEqualTo(1);

        HttpResponse<String> refreshed = tokenRequest("platform-dev-client", "dev-secret",
                "grant_type=refresh_token&refresh_token=" + enc(logged.refreshToken()));
        assertThat(refreshed.statusCode()).as(refreshed.body()).isEqualTo(200);
        JsonNode again = claims(objectMapper.readTree(refreshed.body()).path("access_token").asText());
        assertThat(again.path("acr").asText()).isEqualTo(LoginAssurance.CARD_ACR);
        assertThat(again.path("sub_dgsn").asText()).isEqualTo(card.subDgsn());
        assertThat(again.path("roles").toString()).isEqualTo("[\"MEDECIN\"]");
    }

    @Test
    void stolenCardWithAValidSignatureIsRefused() throws Exception {
        String cin = cin(2);
        createDoctor(cin, "stolen." + RUN + "@example.ma");
        VirtualCard.File card = enroll(cin, "564738", DgsnVerificationStatus.STOLEN, "ZIANI");

        Outcome outcome = login(card, "564738");
        assertThat(outcome.error()).isEqualTo("CARTE_REVOQUEE");
        assertThat(outcome.claims()).isNull();
        assertThat(auditCount(cin, "CARTE_REVOQUEE")).isEqualTo(1);
    }

    @Test
    void recognizedCitizenWithoutAnAccountIsRefused() throws Exception {
        String cin = cin(3);
        VirtualCard.File card = enroll(cin, "135790", DgsnVerificationStatus.VALID, "BENALI");

        Outcome outcome = login(card, "135790");
        assertThat(outcome.error()).isEqualTo("AUCUN_COMPTE");
        assertThat(auditCount(cin, "AUCUN_COMPTE")).isEqualTo(1);
    }

    @Test
    void deactivatedAccountIsRefused() throws Exception {
        String cin = cin(4);
        long id = createDoctor(cin, "off." + RUN + "@example.ma");
        assertThat(api("DELETE", "/api/v1/ins/comptes/medecins/" + id, null).statusCode()).isEqualTo(204);
        VirtualCard.File card = enroll(cin, "102938", DgsnVerificationStatus.VALID, "TAZI");

        assertThat(login(card, "102938").error()).isEqualTo("COMPTE_DESACTIVE");
    }

    @Test
    void unknownCnieBadSignatureReplayAndExpiryAreRefused() throws Exception {
        Browser browser = openAuthorize();
        HttpResponse<String> page = get(browser, "/login/dgsn");
        HttpResponse<String> missing = post(browser, "/login/dgsn/challenge",
                "cnie=" + enc("ZZ000111") + "&_csrf=" + enc(csrf(page)));
        assertThat(missing.statusCode()).isEqualTo(404);
        assertThat(objectMapper.readTree(missing.body()).path("code").asText()).isEqualTo("CNIE_INCONNUE");

        String cin = cin(5);
        createDoctor(cin, "replay." + RUN + "@example.ma");
        VirtualCard.File card = enroll(cin, "246810", DgsnVerificationStatus.VALID, "ALAMI");
        Started started = start(browser, card);
        HttpResponse<String> bad = post(browser, "/login/dgsn/proof",
                "challenge_id=" + enc(started.challengeId()) + "&signature=" + enc(Base64.getEncoder().encodeToString(new byte[64]))
                        + "&_csrf=" + enc(started.csrf()));
        assertThat(errorOf(bad)).isEqualTo("SIGNATURE_INVALIDE");

        Browser again = openAuthorize();
        Started second = start(again, card);
        String signature = signature(card, "246810", second.payload());
        HttpResponse<String> firstProof = post(again, "/login/dgsn/proof",
                "challenge_id=" + enc(second.challengeId()) + "&signature=" + enc(signature) + "&_csrf=" + enc(second.csrf()));
        assertThat(location(firstProof)).contains("/login/dgsn/consent");
        HttpResponse<String> replay = post(again, "/login/dgsn/proof",
                "challenge_id=" + enc(second.challengeId()) + "&signature=" + enc(signature) + "&_csrf=" + enc(second.csrf()));
        assertThat(errorOf(replay)).isEqualTo("DEFI_DEJA_UTILISE");

        Browser expired = openAuthorize();
        Started third = start(expired, card);
        jdbc.update("update dgsn_auth_challenge set expires_at = ? where id = ?",
                Timestamp.from(Instant.parse("2000-01-01T00:00:00Z")), third.challengeId());
        HttpResponse<String> late = post(expired, "/login/dgsn/proof",
                "challenge_id=" + enc(third.challengeId()) + "&signature=" + enc(signature(card, "246810", third.payload()))
                        + "&_csrf=" + enc(third.csrf()));
        assertThat(errorOf(late)).isEqualTo("DEFI_EXPIRE");
    }

    @Test
    void emailOneTimePasswordStillLogsInWithAWeakerAssurance() throws Exception {
        String cin = cin(6);
        String email = "otp.dgsn." + RUN + "@example.ma";
        long id = createDoctor(cin, email);
        SENT_CODES.remove(email);

        Browser browser = openAuthorize();
        HttpResponse<String> login = get(browser, "/login");
        assertThat(login.body()).contains("Mon Identité Numérique");
        HttpResponse<String> sent = post(browser, "/login/otp/send", "cin=" + enc(cin) + "&_csrf=" + enc(csrf(login)));
        assertThat(location(sent)).endsWith("/login/otp");
        HttpResponse<String> codePage = get(browser, "/login/otp");
        HttpResponse<String> loggedIn = post(browser, "/login/otp",
                "code=" + SENT_CODES.get(email) + "&_csrf=" + enc(csrf(codePage)));
        HttpResponse<String> token = exchange(followToCallback(browser, loggedIn));
        assertThat(token.statusCode()).as(token.body()).isEqualTo(200);
        JsonNode claims = claims(objectMapper.readTree(token.body()).path("access_token").asText());

        assertThat(claims.path("roles").toString()).isEqualTo("[\"MEDECIN\"]");
        assertThat(claims.path("uid").asText()).isEqualTo(String.valueOf(id));
        assertThat(claims.path("inpe").asText()).isEqualTo(String.format("INPE%09d", id));
        assertThat(claims.path("acr").asText()).isEqualTo(LoginAssurance.OTP_ACR);
        assertThat(claims.path("amr").toString()).isEqualTo("[\"otp_email\"]");
        assertThat(claims.has("sub_dgsn")).isFalse();
        HttpResponse<String> journal = get(browser, "/login/dgsn/journal");
        assertThat(journal.statusCode()).isEqualTo(200);
        assertThat(journal.body()).contains("Code e-mail").contains("Succès");
        assertThat(journal.body()).doesNotContain("niveau élevé");
    }

    // ------------------------------------------------------------------ card login

    private Outcome login(VirtualCard.File card, String pin) throws Exception {
        Browser browser = openAuthorize();
        Started started = start(browser, card);
        String signature = signature(card, pin, started.payload());
        HttpResponse<String> proof = post(browser, "/login/dgsn/proof",
                "challenge_id=" + enc(started.challengeId()) + "&signature=" + enc(signature) + "&_csrf=" + enc(started.csrf()));
        if (location(proof).contains("error=")) {
            assertJournal(browser, "Refusé", "CNIE + PIN");
            return Outcome.failed(errorOf(proof));
        }
        assertThat(location(proof)).contains("/login/dgsn/consent");
        HttpResponse<String> consent = get(browser, "/login/dgsn/consent");
        assertThat(consent.statusCode()).isEqualTo(200);
        assertThat(consent.body()).contains("Partager mon identité");
        HttpResponse<String> accepted = post(browser, "/login/dgsn/consent",
                "challenge_id=" + enc(started.challengeId()) + "&_csrf=" + enc(csrf(consent)));
        if (location(accepted).contains("error=")) {
            return Outcome.failed(errorOf(accepted));
        }
        Issued issued = followToCallback(browser, accepted);
        HttpResponse<String> token = exchange(issued);
        assertThat(token.statusCode()).as(token.body()).isEqualTo(200);
        JsonNode body = objectMapper.readTree(token.body());
        assertJournal(browser, "Succès", "Carte simulée");
        HttpClient stranger = HttpClient.newBuilder()
                .cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build();
        HttpResponse<String> hidden = stranger.send(htmlGet(url("/login/dgsn/journal")), HttpResponse.BodyHandlers.ofString());
        assertThat(hidden.body()).doesNotContain(card.cnie());
        return Outcome.tokens(claims(body.path("access_token").asText()), body.path("refresh_token").asText());
    }

    private void assertJournal(Browser browser, String result, String level) throws Exception {
        HttpResponse<String> journal = get(browser, "/login/dgsn/journal");
        assertThat(journal.statusCode()).as(journal.body()).isEqualTo(200);
        assertThat(journal.body()).contains(result).contains(level).contains("Simulation");
        assertThat(journal.body()).doesNotContain("niveau élevé");
    }

    private Started start(Browser browser, VirtualCard.File card) throws Exception {
        HttpResponse<String> page = get(browser, "/login/dgsn");
        assertThat(page.statusCode()).isEqualTo(200);
        assertThat(page.body()).contains("Simulation").contains("Journal de mes tentatives");
        HttpResponse<String> challenge = post(browser, "/login/dgsn/challenge",
                "cnie=" + enc(card.cnie()) + "&_csrf=" + enc(csrf(page)));
        assertThat(challenge.statusCode()).as(challenge.body()).isEqualTo(200);
        JsonNode body = objectMapper.readTree(challenge.body());
        return new Started(body.path("challenge_id").asText(), body.path("payload").asText(), csrf(page));
    }

    private static String signature(VirtualCard.File card, String pin, String payload) throws Exception {
        byte[] key = VirtualCard.open(card, pin).orElseThrow();
        return Base64.getEncoder().encodeToString(VirtualCard.sign(key, payload.getBytes(StandardCharsets.UTF_8)));
    }

    private VirtualCard.File enroll(String cnie, String pin, DgsnVerificationStatus status, String nom) throws Exception {
        VirtualCard.File card = VirtualCard.issue(cnie, pin);
        DgsnCitizen citizen = citizens.findById(cnie).orElseGet(DgsnCitizen::new);
        citizen.setCnie(cnie);
        citizen.setStatus(status);
        citizen.setNom(nom);
        citizen.setPrenom("Test");
        citizen.setDateNaissance(LocalDate.of(1990, 1, 2));
        citizen.setSexe("F");
        citizen.setLieuNaissance("Meknes");
        citizen.setPublicKeySpki(card.publicKeySpki());
        citizen.setSubDgsn(card.subDgsn());
        citizens.save(citizen);
        return card;
    }

    private int auditCount(String cnie, String result) {
        Integer count = jdbc.queryForObject(
                "select count(*) from dgsn_auth_audit where cnie = ? and result = ?", Integer.class, cnie, result);
        return count == null ? 0 : count;
    }

    private static String cin(int n) {
        return "DG" + String.format("%06d", (RUN_NUM + n * 7919L) % 1_000_000);
    }

    private long createDoctor(String cin, String email, String... etablissements) throws Exception {
        StringBuilder affectations = new StringBuilder();
        String[] sites = etablissements.length == 0 ? new String[]{"CHU_" + cin} : etablissements;
        for (String etablissement : sites) {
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
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url(path)))
                .header("Authorization", "Bearer " + backofficeToken)
                .header("Accept", "application/json");
        if (json != null) {
            builder.header("Content-Type", "application/json").method(method, HttpRequest.BodyPublishers.ofString(json));
        } else {
            builder.method(method, HttpRequest.BodyPublishers.noBody());
        }
        return http(builder);
    }

    // ------------------------------------------------------------------ browser + token

    private Browser openAuthorize() throws Exception {
        HttpClient client = HttpClient.newBuilder()
                .cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        String verifier = randomVerifier();
        String authorize = url("/oauth2/authorize?response_type=code&client_id=platform-dev-client&scope=openid"
                + "&redirect_uri=" + enc(REDIRECT_URI) + "&state=st-" + RUN
                + "&code_challenge=" + challenge(verifier) + "&code_challenge_method=S256");
        HttpResponse<String> toLogin = client.send(htmlGet(authorize), HttpResponse.BodyHandlers.ofString());
        assertThat(toLogin.statusCode()).isEqualTo(302);
        assertThat(location(toLogin)).endsWith("/login");
        return new Browser(client, verifier);
    }

    private HttpResponse<String> get(Browser browser, String path) throws Exception {
        return browser.client.send(htmlGet(url(path)), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> post(HttpClient client, String path, String form) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create(url(path)))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form))
                .build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> post(Browser browser, String path, String form) throws Exception {
        return post(browser.client, path, form);
    }

    private Issued followToCallback(Browser browser, HttpResponse<String> loggedIn) throws Exception {
        assertThat(loggedIn.statusCode()).isEqualTo(302);
        HttpResponse<String> toClient = browser.client.send(
                htmlGet(URI.create(url("/")).resolve(location(loggedIn)).toString()), HttpResponse.BodyHandlers.ofString());
        assertThat(toClient.statusCode()).as(toClient.body()).isEqualTo(302);
        String callback = location(toClient);
        assertThat(callback).startsWith(REDIRECT_URI);
        Matcher code = CODE.matcher(callback);
        assertThat(code.find()).isTrue();
        return new Issued(code.group(1), browser.verifier);
    }

    private HttpResponse<String> exchange(Issued issued) throws Exception {
        return tokenRequest("platform-dev-client", "dev-secret", "grant_type=authorization_code&code=" + issued.code
                + "&redirect_uri=" + enc(REDIRECT_URI) + "&code_verifier=" + issued.verifier);
    }

    private HttpResponse<String> tokenRequest(String clientId, String secret, String form) throws Exception {
        String basic = Base64.getEncoder().encodeToString((clientId + ":" + secret).getBytes(StandardCharsets.UTF_8));
        return http(HttpRequest.newBuilder(URI.create(url("/oauth2/token")))
                .header("Authorization", "Basic " + basic)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form)));
    }

    private HttpResponse<String> http(HttpRequest.Builder builder) throws Exception {
        return HttpClient.newHttpClient().send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode claims(String jwt) throws Exception {
        return objectMapper.readTree(Base64.getUrlDecoder().decode(jwt.split("\\.")[1]));
    }

    private static String errorOf(HttpResponse<?> response) {
        Matcher error = ERROR.matcher(location(response));
        assertThat(error.find()).as(location(response)).isTrue();
        return java.net.URLDecoder.decode(error.group(1), StandardCharsets.UTF_8);
    }

    private static String csrf(HttpResponse<String> page) {
        Matcher csrf = CSRF.matcher(page.body());
        assertThat(csrf.find()).as(page.body()).isTrue();
        return csrf.group(1);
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

    private record Browser(HttpClient client, String verifier) {
    }

    private record Started(String challengeId, String payload, String csrf) {
    }

    private record Issued(String code, String verifier) {
    }

    private record Outcome(JsonNode claims, String refreshToken, String error) {
        static Outcome tokens(JsonNode claims, String refreshToken) {
            return new Outcome(claims, refreshToken, null);
        }

        static Outcome failed(String error) {
            return new Outcome(null, null, error);
        }
    }
}
