package com.g1.apigateway.security;

import com.g1.apigateway.config.CorsProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.oauth2.server.resource.web.access.server.BearerTokenServerAccessDeniedHandler;
import org.springframework.security.oauth2.server.resource.web.server.BearerTokenServerAuthenticationEntryPoint;
import org.springframework.security.web.server.authorization.ServerAccessDeniedHandler;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.header.ReferrerPolicyServerHttpHeadersWriter.ReferrerPolicy;
import org.springframework.security.web.server.ServerAuthenticationEntryPoint;
import org.springframework.security.web.server.context.NoOpServerSecurityContextRepository;
import org.springframework.security.web.server.savedrequest.NoOpServerRequestCache;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.reactive.CorsConfigurationSource;
import org.springframework.web.cors.reactive.UrlBasedCorsConfigurationSource;

import java.util.Collection;

/**
 * Edge security: stateless OAuth2 resource server validating JWTs issued by ms-identite-ins.
 * <p>
 * Signature, {@code exp}/{@code nbf}, {@code iss} and {@code aud} are validated by the
 * auto-configured reactive JWT decoder ({@code spring.security.oauth2.resourceserver.jwt.*}).
 * The gateway never issues tokens and never rewrites or adds identity headers.
 */
@Configuration
@EnableWebFluxSecurity
public class SecurityConfig {

    /** Paths reachable without a token: OAuth2/OIDC flows, login/logout pages and probes. */
    static final String[] PUBLIC_PATHS = {
            "/oauth2/**",
            "/.well-known/**",
            "/login",
            "/login/**",       // CIN + one-time-password steps (/login/otp, /login/otp/send)
            "/logout",
            "/connect/logout", // OIDC logout of the frontends (ends the identity session)
            "/actuator/health",
            "/actuator/health/**",
            "/actuator/info"
    };

    /**
     * G2 citizen portal: account-free reads of the public catalog (pharmacies, medications,
     * alerts, zones) and of the caller's own subscriptions/notifications. Ownership of the
     * latter is enforced by ms-citizen-multilingual through the X-Citizen-Token header.
     */
    static final String[] PUBLIC_CITIZEN_GET_PATHS = {
            "/api/v1/citizen/pharmacies",
            "/api/v1/citizen/medications",
            "/api/v1/citizen/alerts",
            "/api/v1/citizen/zones",
            "/api/v1/citizen/subscriptions",
            "/api/v1/citizen/notifications"
    };

    /** G2 citizen portal: chat, subscription creation and the account-free
     * unsubscribe journey (code request then confirmation) work without an account. */
    static final String[] PUBLIC_CITIZEN_POST_PATHS = {
            "/api/v1/citizen/assistant/chat",
            "/api/v1/citizen/subscriptions",
            "/api/v1/citizen/subscriptions/unsubscribe",
            "/api/v1/citizen/subscriptions/unsubscribe/confirm"
    };

    /**
     * S2 ms-certification-dm-ia: public registry of certified AI medical devices, readable without an
     * account (ms-certification-dm-ia also permits /public/** itself). GET only.
     */
    static final String PUBLIC_CERTIFICATION_GET_PATH = "/api/v1/certification/public/**";

    /** KPI endpoints polled by the supervision collector (entrepot-omop, scope stats.read), see StatsAccess. */
    static final String[] STATS_PATHS = {
            "/api/v1/identite/stats",
            "/api/v1/amo/stats",
            "/api/v1/fraude/stats",
            "/api/v1/certification/stats"
    };

    @Bean
    SecurityWebFilterChain securityWebFilterChain(ServerHttpSecurity http, CorsProperties corsProperties) {
        // 401 + WWW-Authenticate: Bearer, never a redirect (API behaviour); 403 + WWW-Authenticate for
        // insufficient permissions. Both complete without a body; UniformErrorBodyWebFilter then adds
        // the platform's JSON error body, keeping these headers.
        ServerAuthenticationEntryPoint entryPoint = new BearerTokenServerAuthenticationEntryPoint();
        ServerAccessDeniedHandler accessDeniedHandler = new BearerTokenServerAccessDeniedHandler();

        return http
                // Stateless bearer-token edge: no CSRF, no sessions, no login/basic/logout handling here.
                .csrf(ServerHttpSecurity.CsrfSpec::disable)
                .httpBasic(ServerHttpSecurity.HttpBasicSpec::disable)
                .formLogin(ServerHttpSecurity.FormLoginSpec::disable)
                .logout(ServerHttpSecurity.LogoutSpec::disable)
                // The identity login pages (CIN form, code form) are served through here. Spring's WebFlux default
                // "Referrer-Policy: no-referrer" makes browsers send "Origin: null" on those form POSTs, which the
                // CORS check below rejects (403). "same-origin" keeps the real origin on same-origin requests and
                // still sends nothing to other sites.
                .headers(headers -> headers.referrerPolicy(referrer -> referrer.policy(ReferrerPolicy.SAME_ORIGIN)))
                .requestCache(cache -> cache.requestCache(NoOpServerRequestCache.getInstance()))
                .securityContextRepository(NoOpServerSecurityContextRepository.getInstance())
                // CORS (incl. preflight) is answered here, before authentication, from platform.cors.*.
                .cors(cors -> cors.configurationSource(corsConfigurationSource(corsProperties)))
                .authorizeExchange(exchanges -> exchanges
                        .pathMatchers(PUBLIC_PATHS).permitAll()
                        // G2 citizen portal: enumerate each method+path pair instead of opening
                        // the whole /api/v1/citizen/** prefix. Internal dispatch endpoints
                        // (/channels/**) and any unlisted method stay authenticated.
                        .pathMatchers(HttpMethod.GET, PUBLIC_CITIZEN_GET_PATHS).permitAll()
                        .pathMatchers(HttpMethod.POST, PUBLIC_CITIZEN_POST_PATHS).permitAll()
                        .pathMatchers(HttpMethod.DELETE, "/api/v1/citizen/subscriptions/*").permitAll()
                        .pathMatchers(HttpMethod.GET, PUBLIC_CERTIFICATION_GET_PATH).permitAll()
                        .pathMatchers("/api/v1/fraud/cases", "/api/v1/fraud/cases/**",
                                "/api/v1/fraude/cases", "/api/v1/fraude/cases/**")
                        .access((authentication, context) -> authentication
                                .map(token -> new AuthorizationDecision(amoAgent(token)))
                                .defaultIfEmpty(new AuthorizationDecision(false)))
                        .pathMatchers(STATS_PATHS)
                        .access((authentication, context) -> authentication
                                .map(token -> new AuthorizationDecision(StatsAccess.allows(token)))
                                .defaultIfEmpty(new AuthorizationDecision(false)))
                        .anyExchange().authenticated())
                .oauth2ResourceServer(oauth2 -> oauth2
                        .jwt(Customizer.withDefaults())
                        .authenticationEntryPoint(entryPoint)
                        .accessDeniedHandler(accessDeniedHandler))
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint(entryPoint)
                        .accessDeniedHandler(accessDeniedHandler))
                .build();
    }

    private static boolean amoAgent(org.springframework.security.core.Authentication token) {
        if (!(token instanceof JwtAuthenticationToken jwt) || !token.isAuthenticated()) {
            return false;
        }
        var claims = jwt.getToken().getClaims();
        return claims.get("uid") instanceof String uid && !uid.isBlank()
                && claims.get("roles") instanceof Collection<?> roles
                && (roles.contains("AGENT_AMO") || roles.contains("ROLE_AGENT_AMO"));
    }

    static CorsConfigurationSource corsConfigurationSource(CorsProperties properties) {
        CorsConfiguration cors = new CorsConfiguration();
        cors.setAllowedOrigins(properties.allowedOrigins());
        cors.setAllowedMethods(properties.allowedMethods());
        cors.setAllowedHeaders(properties.allowedHeaders());
        cors.setAllowCredentials(properties.allowCredentials());
        cors.setMaxAge(properties.maxAge());

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", cors);
        return source;
    }
}
