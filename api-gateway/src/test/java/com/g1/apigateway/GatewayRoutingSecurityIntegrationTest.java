package com.g1.apigateway;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Runs the real gateway (Netty, random port; WebTestClient bound to the live server) against a stub "identity service" that serves a JWKS
 * and records every forwarded request. Verifies JWT validation (signature, exp, iss, aud), public
 * paths, path/header pass-through on the configured routes, and CORS.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        // Redis health disabled: this class is about security/routing and must not depend on Redis.
        properties = {"eureka.client.enabled=false", "management.health.redis.enabled=false"})
class GatewayRoutingSecurityIntegrationTest {

    private static final String ISSUER = "http://localhost:8001";   // default IDENTITY_ISSUER
    private static final String AUDIENCE = "platform-api";          // default JWT_AUDIENCE

    private static final RSAKey SIGNING_KEY = generateKey();
    private static final RSAKey UNTRUSTED_KEY = generateKey();
    private static final AtomicReference<Recorded> LAST_REQUEST = new AtomicReference<>();
    private static final HttpServer IDENTITY_STUB = startIdentityStub();

    @Autowired
    private WebTestClient webTestClient;

    record Recorded(String method, String path, String authorization, String citizenToken,
                    String forwardedHost, String body) {
    }

    @DynamicPropertySource
    static void identityStub(DynamicPropertyRegistry registry) {
        String base = "http://localhost:" + IDENTITY_STUB.getAddress().getPort();
        registry.add("IDENTITY_SERVICE_URI", () -> base);
        // Citizen routes point at the same stub so forwarding is observable.
        registry.add("CITIZEN_SERVICE_URI", () -> base);
        registry.add("spring.security.oauth2.resourceserver.jwt.jwk-set-uri", () -> base + "/oauth2/jwks");
    }

    @AfterAll
    static void stopStub() {
        IDENTITY_STUB.stop(0);
    }

    @BeforeEach
    void reset() {
        LAST_REQUEST.set(null);
    }

    // ------------------------------------------------------------- authentication

    @Test
    void protectedRouteWithoutTokenIsRejectedBeforeReachingBackend() {
        webTestClient.get().uri("/api/v1/ins/ping")
                .exchange()
                .expectStatus().isUnauthorized()
                .expectHeader().doesNotExist(HttpHeaders.LOCATION);

        assertThat(LAST_REQUEST.get()).isNull();
    }

    @Test
    void validTokenIsForwardedUnchangedOnUnmodifiedPath() {
        String token = token(ISSUER, AUDIENCE, Instant.now().plusSeconds(300), SIGNING_KEY);

        webTestClient.get().uri("/api/v1/ins/ping")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .exchange()
                .expectStatus().isOk();

        Recorded forwarded = LAST_REQUEST.get();
        assertThat(forwarded.path()).isEqualTo("/api/v1/ins/ping");
        assertThat(forwarded.authorization()).isEqualTo("Bearer " + token);
    }

    @Test
    void forwardedHostIsSentForTrustedLoopbackCaller() {
        // Lets the identity service build redirects (e.g. /login) for the gateway's public host.
        webTestClient.get().uri("/login").exchange().expectStatus().isOk();

        assertThat(LAST_REQUEST.get().forwardedHost()).startsWith("localhost:");
    }

    @Test
    void tokenWithWrongAudienceIsRejected() {
        assertRejected(token(ISSUER, "some-other-api", Instant.now().plusSeconds(300), SIGNING_KEY));
    }

    @Test
    void tokenWithWrongIssuerIsRejected() {
        assertRejected(token("http://evil.example", AUDIENCE, Instant.now().plusSeconds(300), SIGNING_KEY));
    }

    @Test
    void expiredTokenIsRejected() {
        // Beyond the default 60 s clock skew.
        assertRejected(token(ISSUER, AUDIENCE, Instant.now().minus(Duration.ofMinutes(5)), SIGNING_KEY));
    }

    @Test
    void tokenSignedByUnknownKeyIsRejected() {
        assertRejected(token(ISSUER, AUDIENCE, Instant.now().plusSeconds(300), UNTRUSTED_KEY));
    }

    // ------------------------------------------------------------- public paths

    @Test
    void tokenEndpointIsPublicAndClientCredentialsArePassedThrough() {
        String basic = "Basic " + java.util.Base64.getEncoder()
                .encodeToString("platform-dev-client:dev-secret".getBytes(StandardCharsets.UTF_8));

        webTestClient.post().uri("/oauth2/token")
                .header(HttpHeaders.AUTHORIZATION, basic)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .bodyValue("grant_type=client_credentials")
                .exchange()
                .expectStatus().isOk();

        Recorded forwarded = LAST_REQUEST.get();
        assertThat(forwarded.method()).isEqualTo("POST");
        assertThat(forwarded.path()).isEqualTo("/oauth2/token");
        assertThat(forwarded.authorization()).isEqualTo(basic);
        assertThat(forwarded.body()).isEqualTo("grant_type=client_credentials");
    }

    @Test
    void wellKnownAndLoginPagesArePublic() {
        webTestClient.get().uri("/.well-known/openid-configuration").exchange().expectStatus().isOk();
        assertThat(LAST_REQUEST.get().path()).isEqualTo("/.well-known/openid-configuration");

        webTestClient.get().uri("/login").exchange().expectStatus().isOk();
        assertThat(LAST_REQUEST.get().path()).isEqualTo("/login");

        // CIN + one-time-password steps
        webTestClient.get().uri("/login/otp").exchange().expectStatus().isOk();
        assertThat(LAST_REQUEST.get().path()).isEqualTo("/login/otp");
        webTestClient.post().uri("/login/otp/send").bodyValue("cin=AB123456").exchange().expectStatus().isOk();
        assertThat(LAST_REQUEST.get().method()).isEqualTo("POST");
        assertThat(LAST_REQUEST.get().path()).isEqualTo("/login/otp/send");
    }

    @Test
    void actuatorHealthAndInfoArePublic() {
        webTestClient.get().uri("/actuator/health").exchange().expectStatus().isOk();
        webTestClient.get().uri("/actuator/info").exchange().expectStatus().isOk();
    }

    // ------------------------------------------------------------- G2 citizen portal

    @Test
    void citizenCatalogReadsArePublicAndForwardedWithoutToken() {
        for (String path : List.of(
                "/api/v1/citizen/zones",
                "/api/v1/citizen/alerts?language=fr",
                "/api/v1/citizen/pharmacies?province_code=TET",
                "/api/v1/citizen/medications?query=para")) {
            webTestClient.get().uri(path).exchange().expectStatus().isOk();

            Recorded forwarded = LAST_REQUEST.get();
            assertThat(forwarded.method()).isEqualTo("GET");
            assertThat(forwarded.path()).isEqualTo(path.replaceAll("\\?.*$", ""));
            assertThat(forwarded.authorization()).isNull();
        }
    }

    @Test
    void citizenChatAndSubscriptionCreationArePublicWithoutToken() {
        webTestClient.post().uri("/api/v1/citizen/assistant/chat")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"message\":\"Bonjour\",\"language\":\"fr\",\"history\":[]}")
                .exchange().expectStatus().isOk();
        Recorded chat = LAST_REQUEST.get();
        assertThat(chat.path()).isEqualTo("/api/v1/citizen/assistant/chat");
        assertThat(chat.authorization()).isNull();

        String citizenToken = "browser-" + UUID.randomUUID();
        webTestClient.post().uri("/api/v1/citizen/subscriptions")
                .header("X-Citizen-Token", citizenToken)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"language\":\"fr\",\"province_code\":\"TET\","
                        + "\"channel\":\"email\",\"destination\":\"visitor@example.org\"}")
                .exchange().expectStatus().isOk();
        Recorded subscription = LAST_REQUEST.get();
        assertThat(subscription.path()).isEqualTo("/api/v1/citizen/subscriptions");
        assertThat(subscription.authorization()).isNull();
        assertThat(subscription.citizenToken()).isEqualTo(citizenToken);
    }

    @Test
    void citizenUnsubscribeJourneyIsPublicWithoutToken() {
        webTestClient.post().uri("/api/v1/citizen/subscriptions/unsubscribe")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"province_code\":\"TET\",\"channel\":\"email\","
                        + "\"destination\":\"visitor@example.org\"}")
                .exchange().expectStatus().isOk();
        Recorded requested = LAST_REQUEST.get();
        assertThat(requested.method()).isEqualTo("POST");
        assertThat(requested.path()).isEqualTo("/api/v1/citizen/subscriptions/unsubscribe");
        assertThat(requested.authorization()).isNull();

        webTestClient.post().uri("/api/v1/citizen/subscriptions/unsubscribe/confirm")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"request_id\":\"" + UUID.randomUUID() + "\",\"code\":\"123456\"}")
                .exchange().expectStatus().isOk();
        Recorded confirmed = LAST_REQUEST.get();
        assertThat(confirmed.method()).isEqualTo("POST");
        assertThat(confirmed.path()).isEqualTo("/api/v1/citizen/subscriptions/unsubscribe/confirm");
        assertThat(confirmed.authorization()).isNull();
    }

    @Test
    void citizenSubscriptionManagementKeepsTheCitizenToken() {        String citizenToken = "browser-" + UUID.randomUUID();

        webTestClient.get().uri("/api/v1/citizen/subscriptions")
                .header("X-Citizen-Token", citizenToken)
                .exchange().expectStatus().isOk();
        assertThat(LAST_REQUEST.get().citizenToken()).isEqualTo(citizenToken);

        webTestClient.delete().uri("/api/v1/citizen/subscriptions/" + UUID.randomUUID())
                .header("X-Citizen-Token", citizenToken)
                .exchange().expectStatus().isOk();
        assertThat(LAST_REQUEST.get().method()).isEqualTo("DELETE");
        assertThat(LAST_REQUEST.get().citizenToken()).isEqualTo(citizenToken);
    }

    @Test
    void citizenInternalDispatchStillRequiresAToken() {
        webTestClient.post().uri("/api/v1/citizen/channels/notifications")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"title\":\"Alerte\",\"message\":\"test\"}")
                .exchange().expectStatus().isUnauthorized();
        assertThat(LAST_REQUEST.get()).isNull();

        webTestClient.post().uri("/api/v1/citizen/channels/sms")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"destination\":\"+212600000000\",\"message\":\"test\"}")
                .exchange().expectStatus().isUnauthorized();
        assertThat(LAST_REQUEST.get()).isNull();
    }

    @Test
    void unlistedCitizenMethodsAndPathsStayProtected() {
        // Only GET is listed for the catalog paths.
        webTestClient.put().uri("/api/v1/citizen/zones").exchange().expectStatus().isUnauthorized();
        assertThat(LAST_REQUEST.get()).isNull();

        webTestClient.post().uri("/api/v1/citizen/pharmacies").exchange().expectStatus().isUnauthorized();
        assertThat(LAST_REQUEST.get()).isNull();

        // Not part of the portal surface.
        webTestClient.get().uri("/api/v1/citizen/assistant/sources")
                .exchange().expectStatus().isUnauthorized();
        assertThat(LAST_REQUEST.get()).isNull();
    }

    // ------------------------------------------------------------- CORS

    @Test
    void corsPreflightFromAllowedOriginSucceeds() {
        webTestClient.options().uri("/api/v1/ins/ping")
                .header(HttpHeaders.ORIGIN, "http://localhost:3000")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "Authorization")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "http://localhost:3000");

        assertThat(LAST_REQUEST.get()).isNull();
    }

    @Test
    void corsPreflightForTheTokenEndpointFromAViteFrontendSucceeds() {
        // a public client (React/Vite) exchanges its login code in the browser
        webTestClient.options().uri("/oauth2/token")
                .header(HttpHeaders.ORIGIN, "http://localhost:5173")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "Content-Type")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "http://localhost:5173");
    }

    @Test
    void corsPreflightFromUnknownOriginIsRejected() {
        webTestClient.options().uri("/api/v1/ins/ping")
                .header(HttpHeaders.ORIGIN, "http://evil.example")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET")
                .exchange()
                .expectStatus().isForbidden();
    }

    // ------------------------------------------------------------- helpers

    private void assertRejected(String token) {
        webTestClient.get().uri("/api/v1/ins/ping")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .exchange()
                .expectStatus().isUnauthorized();
        assertThat(LAST_REQUEST.get()).isNull();
    }

    private static String token(String issuer, String audience, Instant expiresAt, RSAKey key) {
        try {
            Instant issuedAt = expiresAt.minus(Duration.ofMinutes(15));
            JWTClaimsSet claims = new JWTClaimsSet.Builder()
                    .issuer(issuer)
                    .subject("platform-dev-client")
                    .audience(List.of(audience))
                    .issueTime(Date.from(issuedAt))
                    .notBeforeTime(Date.from(issuedAt))
                    .expirationTime(Date.from(expiresAt))
                    .jwtID(UUID.randomUUID().toString())
                    .build();
            SignedJWT jwt = new SignedJWT(
                    new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).type(JOSEObjectType.JWT).build(),
                    claims);
            jwt.sign(new RSASSASigner(key));
            return jwt.serialize();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static RSAKey generateKey() {
        try {
            return new RSAKeyGenerator(2048).keyID(UUID.randomUUID().toString()).generate();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static HttpServer startIdentityStub() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.createContext("/oauth2/jwks", exchange ->
                    respond(exchange, new JWKSet(SIGNING_KEY.toPublicJWK()).toString()));
            server.createContext("/", exchange -> {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                LAST_REQUEST.set(new Recorded(
                        exchange.getRequestMethod(),
                        exchange.getRequestURI().getPath(),
                        exchange.getRequestHeaders().getFirst("Authorization"),
                        exchange.getRequestHeaders().getFirst("X-Citizen-Token"),
                        exchange.getRequestHeaders().getFirst("X-Forwarded-Host"),
                        body));
                respond(exchange, "{\"stub\":true}");
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void respond(HttpExchange exchange, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
