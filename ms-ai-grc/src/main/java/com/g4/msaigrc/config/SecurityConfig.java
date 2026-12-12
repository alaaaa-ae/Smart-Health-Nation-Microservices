package com.g4.msaigrc.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.g4.msaigrc.security.PlatformJwtAuthenticationConverter;
import com.g4.msaigrc.web.ErrorCodes;
import com.g4.msaigrc.web.ErrorResponse;
import com.g4.msaigrc.web.ErrorResponseFactory;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.server.resource.web.BearerTokenAuthenticationEntryPoint;
import org.springframework.security.oauth2.server.resource.web.access.BearerTokenAccessDeniedHandler;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;

import java.io.IOException;

@Configuration(proxyBeanMethods = false)
public class SecurityConfig {

    @Bean
    @Order(1)
    SecurityFilterChain publicProbeSecurityFilterChain(HttpSecurity http) throws Exception {
        http
                .securityMatcher("/actuator/health", "/actuator/health/**", "/actuator/info")
                .authorizeHttpRequests(authorize -> authorize.anyRequest().permitAll())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .csrf(AbstractHttpConfigurer::disable);
        return http.build();
    }

    @Bean
    @Order(2)
    SecurityFilterChain apiSecurityFilterChain(HttpSecurity http, ObjectMapper objectMapper,
                                               ObjectProvider<IntegrationClientProperties> integrationClientProvider) throws Exception {
        IntegrationClientProperties integrationClients = integrationClientProvider
                .getIfAvailable(IntegrationClientProperties::new);
        http
                .securityMatcher("/api/**")
                .authorizeHttpRequests(authorize -> authorize
                        .requestMatchers(HttpMethod.POST, "/api/v1/ai-grc/ai-systems")
                        .hasRole("CHERCHEUR")
                        .requestMatchers(HttpMethod.PATCH, "/api/v1/ai-grc/ai-systems/*")
                        .hasRole("CHERCHEUR")
                        .requestMatchers(HttpMethod.POST, "/api/v1/ai-grc/ai-systems/*/resubmit")
                        .hasRole("CHERCHEUR")
                        .requestMatchers(HttpMethod.GET, "/api/v1/ai-grc/ai-systems")
                        .hasRole("CHERCHEUR")
                        .requestMatchers("/api/v1/ai-grc/ai-systems/queue")
                        .hasRole("AGENT_AGENCE")
                        .requestMatchers(HttpMethod.GET, "/api/v1/ai-grc/ai-systems/registered")
                        .access((authentication, context) -> new org.springframework.security.authorization.AuthorizationDecision(
                                isTrustedIntegrationClient(authentication.get(), integrationClients)))
                        .requestMatchers(HttpMethod.GET, "/api/v1/ai-grc/ai-systems/*")
                        .access((authentication, context) -> new org.springframework.security.authorization.AuthorizationDecision(
                                hasRole(authentication.get(), "CHERCHEUR") || hasRole(authentication.get(), "AGENT_AGENCE")
                                        || isTrustedIntegrationClient(authentication.get(), integrationClients)))
                        .requestMatchers("/api/v1/ai-grc/registry/stats")
                        .hasRole("AGENT_AGENCE")
                        .requestMatchers(HttpMethod.GET, "/api/v1/ai-grc/stats")
                        .hasAuthority("SCOPE_stats.read")
                        .requestMatchers(HttpMethod.POST, "/api/v1/ai-grc/ai-systems/*/claim",
                                "/api/v1/ai-grc/ai-systems/*/risk-classification/validate",
                                "/api/v1/ai-grc/ai-systems/*/impact-analyses")
                        .hasRole("AGENT_AGENCE")
                        .requestMatchers(HttpMethod.PATCH, "/api/v1/ai-grc/ai-systems/*/impact-analyses/*")
                        .hasRole("AGENT_AGENCE")
                        .requestMatchers(HttpMethod.PATCH, "/api/v1/ai-grc/ai-systems/*/requirements/*")
                        .hasRole("AGENT_AGENCE")
                        .requestMatchers(HttpMethod.POST, "/api/v1/ai-grc/ai-systems/*/reject",
                                "/api/v1/ai-grc/ai-systems/*/publish")
                        .hasRole("AGENT_AGENCE")
                        .anyRequest().hasAnyRole("CHERCHEUR", "AGENT_AGENCE"))
                .oauth2ResourceServer(resourceServer -> resourceServer
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(new PlatformJwtAuthenticationConverter(integrationClients)))
                        .authenticationEntryPoint(jsonAuthenticationEntryPoint(objectMapper))
                        .accessDeniedHandler(jsonAccessDeniedHandler(objectMapper)))
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint(jsonAuthenticationEntryPoint(objectMapper))
                        .accessDeniedHandler(jsonAccessDeniedHandler(objectMapper)))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .csrf(AbstractHttpConfigurer::disable);
        return http.build();
    }

    private static boolean hasRole(org.springframework.security.core.Authentication authentication, String role) {
        return authentication != null && authentication.getAuthorities().stream()
                .anyMatch(authority -> authority.getAuthority().equals("ROLE_" + role));
    }

    private static boolean isTrustedIntegrationClient(
            org.springframework.security.core.Authentication authentication,
            IntegrationClientProperties integrationClients) {
        return authentication instanceof JwtAuthenticationToken jwtAuthentication
                && integrationClients.trustsSubject(jwtAuthentication.getToken().getSubject());
    }

    @Bean
    @Order(3)
    SecurityFilterChain denyUnmatchedRoutes(HttpSecurity http) throws Exception {
        http
                .authorizeHttpRequests(authorize -> authorize.anyRequest().denyAll())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .csrf(AbstractHttpConfigurer::disable);
        return http.build();
    }

    private static AuthenticationEntryPoint jsonAuthenticationEntryPoint(ObjectMapper objectMapper) {
        BearerTokenAuthenticationEntryPoint bearer = new BearerTokenAuthenticationEntryPoint();
        return (request, response, exception) -> {
            bearer.commence(request, response, exception);
            writeJson(response, objectMapper, ErrorResponseFactory.create(HttpStatus.UNAUTHORIZED,
                    ErrorCodes.UNAUTHENTICATED, "Authentification requise (jeton Bearer valide).", request));
        };
    }

    private static AccessDeniedHandler jsonAccessDeniedHandler(ObjectMapper objectMapper) {
        BearerTokenAccessDeniedHandler bearer = new BearerTokenAccessDeniedHandler();
        return (request, response, exception) -> {
            bearer.handle(request, response, exception);
            writeJson(response, objectMapper, ErrorResponseFactory.create(HttpStatus.FORBIDDEN,
                    ErrorCodes.FORBIDDEN, "Accès refusé pour ce rôle.", request));
        };
    }

    private static void writeJson(HttpServletResponse response, ObjectMapper objectMapper,
                                  ErrorResponse body) throws IOException {
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        objectMapper.writeValue(response.getWriter(), body);
    }
}
