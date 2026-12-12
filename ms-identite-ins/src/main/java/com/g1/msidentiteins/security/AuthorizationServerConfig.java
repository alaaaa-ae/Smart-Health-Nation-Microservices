package com.g1.msidentiteins.security;

import com.g1.msidentiteins.config.IdentityProperties;
import com.g1.msidentiteins.repository.UserRepository;
import com.g1.msidentiteins.service.compte.AffectationEtablissementService;
import com.g1.msidentiteins.service.compte.InpeService;
import com.g1.msidentiteins.service.compte.PatientInsService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.ServletServerHttpResponse;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.http.converter.OAuth2ErrorHttpMessageConverter;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.oauth2.server.authorization.JdbcOAuth2AuthorizationConsentService;
import org.springframework.security.oauth2.server.authorization.JdbcOAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationConsentService;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.client.JdbcRegisteredClientRepository;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.security.oauth2.server.authorization.config.annotation.web.configurers.OAuth2AuthorizationServerConfigurer;
import org.springframework.security.oauth2.server.authorization.settings.AuthorizationServerSettings;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.SecurityContext;
import org.springframework.security.oauth2.core.OAuth2Token;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.oauth2.server.authorization.token.DelegatingOAuth2TokenGenerator;
import org.springframework.security.oauth2.server.authorization.token.JwtEncodingContext;
import org.springframework.security.oauth2.server.authorization.token.JwtGenerator;
import org.springframework.security.oauth2.server.authorization.token.OAuth2AccessTokenGenerator;
import org.springframework.security.oauth2.server.authorization.token.OAuth2TokenGenerator;
import org.springframework.security.oauth2.server.authorization.token.OAuth2TokenCustomizer;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.LoginUrlAuthenticationEntryPoint;
import org.springframework.security.web.util.matcher.MediaTypeRequestMatcher;

/**
 * Filter chain 1 (highest priority): Spring Authorization Server endpoints with OIDC enabled
 * ({@code /oauth2/*}, {@code /.well-known/*}, {@code /userinfo}, {@code /connect/*}),
 * plus JDBC-backed OAuth2 persistence.
 */
@Configuration(proxyBeanMethods = false)
public class AuthorizationServerConfig {

    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE)
    SecurityFilterChain authorizationServerSecurityFilterChain(HttpSecurity http, JWKSource<SecurityContext> jwkSource,
                                                               OAuth2TokenCustomizer<JwtEncodingContext> accessTokenCustomizer,
                                                               RegisteredClientRepository registeredClients,
                                                               AuthorizationServerSettings settings,
                                                               JdbcTemplate jdbcTemplate) throws Exception {
        OAuth2AuthorizationServerConfigurer authorizationServer = OAuth2AuthorizationServerConfigurer.authorizationServer();

        http
                .securityMatcher(authorizationServer.getEndpointsMatcher())
                .with(authorizationServer, server -> server
                        // logout from one frontend ends the user's sessions on all of them, see SingleLogoutHandler
                        .oidc(oidc -> oidc.logoutEndpoint(logout -> {
                            SingleLogoutHandler singleLogout = new SingleLogoutHandler(jdbcTemplate, registeredClients);
                            logout.logoutResponseHandler(singleLogout).errorResponseHandler(singleLogout);
                        }))
                        // refresh tokens for public clients too (browser frontends), see RotatingRefreshTokenGenerator
                        .tokenGenerator(tokenGenerator(jwkSource, accessTokenCustomizer))
                        // public clients (client_id only) on refresh_token and revocation requests
                        .clientAuthentication(clientAuthentication -> clientAuthentication
                                .authenticationConverter(new PublicClientRefreshAuthentication.Converter())
                                .authenticationProvider(new PublicClientRefreshAuthentication.Provider(registeredClients))))
                .authorizeHttpRequests(authorize -> authorize.anyRequest().authenticated())
                .exceptionHandling(exceptions -> exceptions
                        // Token, revocation and introspection requests with no identifiable client (e.g. a
                        // public client without code_verifier, or a refresh without client_id): OAuth2
                        // 401 invalid_client. Registered first: "Accept: */*" (curl, fetch) also matches
                        // TEXT_HTML below and would otherwise be redirected to the login page.
                        .defaultAuthenticationEntryPointFor(invalidClientEntryPoint(), clientEndpoints(settings))
                        // Unauthenticated browser requests (e.g. /oauth2/authorize) go to the login page.
                        .defaultAuthenticationEntryPointFor(
                                new LoginUrlAuthenticationEntryPoint("/login"),
                                new MediaTypeRequestMatcher(MediaType.TEXT_HTML)))
                // Bearer tokens for the OIDC UserInfo / client registration endpoints.
                .oauth2ResourceServer(resourceServer -> resourceServer.jwt(Customizer.withDefaults()));

        return http.build();
    }

    /** The endpoints a client authenticates to (never a browser page). */
    static RequestMatcher clientEndpoints(AuthorizationServerSettings settings) {
        PathPatternRequestMatcher.Builder paths = PathPatternRequestMatcher.withDefaults();
        return new OrRequestMatcher(
                paths.matcher(settings.getTokenEndpoint()),
                paths.matcher(settings.getTokenRevocationEndpoint()),
                paths.matcher(settings.getTokenIntrospectionEndpoint()));
    }

    /** 401 with the standard OAuth2 error body {@code {"error":"invalid_client",...}} (RFC 6749 section 5.2). */
    static AuthenticationEntryPoint invalidClientEntryPoint() {
        OAuth2ErrorHttpMessageConverter converter = new OAuth2ErrorHttpMessageConverter();
        OAuth2Error error = new OAuth2Error(OAuth2ErrorCodes.INVALID_CLIENT,
                "Client authentication failed: missing or unknown client.", null);
        return (request, response, exception) -> {
            ServletServerHttpResponse httpResponse = new ServletServerHttpResponse(response);
            httpResponse.setStatusCode(HttpStatus.UNAUTHORIZED);
            converter.write(error, null, httpResponse);
        };
    }

    /**
     * The default token generators (signed JWT access tokens with {@link AccessTokenCustomizer}, opaque
     * access tokens), with {@link RotatingRefreshTokenGenerator} instead of the default refresh-token
     * generator, which never issues one to a public client.
     */
    static OAuth2TokenGenerator<OAuth2Token> tokenGenerator(JWKSource<SecurityContext> jwkSource,
                                                           OAuth2TokenCustomizer<JwtEncodingContext> accessTokenCustomizer) {
        JwtGenerator jwtGenerator = new JwtGenerator(new NimbusJwtEncoder(jwkSource));
        jwtGenerator.setJwtCustomizer(accessTokenCustomizer);
        return new DelegatingOAuth2TokenGenerator(jwtGenerator, new OAuth2AccessTokenGenerator(),
                new RotatingRefreshTokenGenerator());
    }

    @Bean
    AuthorizationServerSettings authorizationServerSettings(IdentityProperties properties) {
        // Explicit issuer: identical whether the server is reached directly or via the gateway.
        return AuthorizationServerSettings.builder().issuer(properties.issuer()).build();
    }

    @Bean
    RegisteredClientRepository registeredClientRepository(JdbcTemplate jdbcTemplate) {
        return new JdbcRegisteredClientRepository(jdbcTemplate);
    }

    @Bean
    OAuth2AuthorizationService authorizationService(JdbcTemplate jdbcTemplate,
                                                    RegisteredClientRepository registeredClientRepository) {
        return new JdbcOAuth2AuthorizationService(jdbcTemplate, registeredClientRepository);
    }

    @Bean
    OAuth2AuthorizationConsentService authorizationConsentService(JdbcTemplate jdbcTemplate,
                                                                  RegisteredClientRepository registeredClientRepository) {
        return new JdbcOAuth2AuthorizationConsentService(jdbcTemplate, registeredClientRepository);
    }

    @Bean
    OAuth2TokenCustomizer<JwtEncodingContext> accessTokenCustomizer(IdentityProperties properties, UserRepository users,
                                                                    AffectationEtablissementService affectations,
                                                                    InpeService inpe, PatientInsService patientIns) {
        return new AccessTokenCustomizer(properties.audience(), users, affectations, inpe, patientIns);
    }
}
