package com.g3.msrecherche.config;

import com.g3.msrecherche.security.PlatformJwtAuthenticationConverter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.web.SecurityFilterChain;

import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;

/**
 * API sans état protégée par les JWT du groupe INS.
 * En profil dev, accepte des tokens HS256 signés avec DEV_JWT_SECRET
 * pour développer sans que le service INS tourne.
 */
@Configuration(proxyBeanMethods = false)
@EnableMethodSecurity
public class SecurityConfig {

    private static final String DEFAULT_DEV_SECRET = "dev-secret-32-chars-minimum-pad!!";

    private final Environment env;

    public SecurityConfig(Environment env) {
        this.env = env;
    }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
                .authorizeHttpRequests(authorize -> authorize
                        .requestMatchers("/actuator/health/**", "/actuator/info").permitAll()
                        .requestMatchers("/docs", "/docs/**", "/swagger-ui/**", "/v3/api-docs/**").permitAll()
                        // Interface recherche-ui embarquée : le bundle statique est public,
                        // les appels /api/** restent protégés par le JWT.
                        .requestMatchers("/", "/index.html", "/favicon.ico", "/favicon.png", "/favicon.svg", "/assets/**").permitAll()
                        .requestMatchers("/auth/callback", "/chercheur", "/chercheur/**", "/comite", "/comite/**").permitAll()
                        // La 404 doit rester une 404 : sans cette règle, toute requête anonyme
                        // introuvable (ex: /favicon.ico) est re-dispatchée vers /error et devient un 401.
                        .requestMatchers("/error").permitAll()
                        .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                        .anyRequest().authenticated())
                .oauth2ResourceServer(resourceServer -> resourceServer
                        .jwt(jwt -> jwt
                                .decoder(jwtDecoder())
                                .jwtAuthenticationConverter(new PlatformJwtAuthenticationConverter())))
                .cors(Customizer.withDefaults())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .csrf(AbstractHttpConfigurer::disable);
        return http.build();
    }

    @Bean
    JwtDecoder jwtDecoder() {
        boolean isDev = Arrays.asList(env.getActiveProfiles()).contains("dev");

        if (isDev) {
            // Profil dev : HS256 symétrique, pas besoin du service INS
            String secret = env.getProperty("DEV_JWT_SECRET", DEFAULT_DEV_SECRET);
            byte[] keyBytes = secret.getBytes(StandardCharsets.UTF_8);
            SecretKeySpec key = new SecretKeySpec(keyBytes, "HmacSHA256");
            return NimbusJwtDecoder.withSecretKey(key).build();
        }

        // Production : RS256 via JWKS du service INS (appel paresseux : ne bloque pas le démarrage)
        String jwkSetUri = env.getProperty(
                "spring.security.oauth2.resourceserver.jwt.jwk-set-uri",
                env.getProperty("IDENTITY_JWK_SET_URI", "http://localhost:8001/oauth2/jwks"));
        String issuerUri = env.getProperty(
                "spring.security.oauth2.resourceserver.jwt.issuer-uri",
                env.getProperty("IDENTITY_ISSUER", "http://localhost:8001"));
        String audience = env.getProperty(
                "spring.security.oauth2.resourceserver.jwt.audiences",
                env.getProperty("JWT_AUDIENCE", "platform-api"));

        NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(jwkSetUri).build();
        List<OAuth2TokenValidator<Jwt>> validators = new ArrayList<>();
        validators.add(JwtValidators.createDefaultWithIssuer(issuerUri));
        if (audience != null && !audience.isBlank()) {
            validators.add(new JwtClaimValidator<Collection<String>>(
                    JwtClaimNames.AUD, aud -> aud != null && aud.contains(audience)));
        }
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(validators));
        return decoder;
    }
}
