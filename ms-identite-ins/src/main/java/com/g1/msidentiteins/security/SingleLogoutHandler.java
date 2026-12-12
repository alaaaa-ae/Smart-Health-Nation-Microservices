package com.g1.msidentiteins.security;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.server.authorization.oidc.authentication.OidcLogoutAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.oidc.web.authentication.OidcLogoutAuthenticationSuccessHandler;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.security.oauth2.server.authorization.web.authentication.OAuth2ErrorAuthenticationFailureHandler;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * Logout from one frontend = logout from all of them. On a successful {@code /connect/logout}, every
 * browser login (authorization_code grant) of the same user is deleted, whatever the client: the
 * refresh tokens held by the other frontends (selector, admin-ui, recherche-ui, ...) stop working, so
 * a tab left open goes back to the login page at its next refresh instead of keeping the previous
 * user's session. Access tokens already issued stay valid until they expire (short TTLs).
 * Machine clients (client_credentials) are not touched. Then the default behaviour: identity session
 * ended, redirect to the post-logout URI.
 *
 * <p>Also the logout failure handler. Once a user logs out somewhere, the id_tokens the other open tabs
 * hold are no longer valid, and their "Se déconnecter" would end on a 400 page. Instead, when the
 * request names a client and one of that client's registered post-logout URIs, the browser session
 * (if any) is ended and the browser is sent there, like a normal logout. Any other failure (unknown
 * client, unregistered URI) keeps the standard OAuth2 error response, so this is no open redirect.
 */
final class SingleLogoutHandler implements AuthenticationSuccessHandler, AuthenticationFailureHandler {

    private static final Logger log = LoggerFactory.getLogger(SingleLogoutHandler.class);

    private final JdbcTemplate jdbcTemplate;
    private final RegisteredClientRepository registeredClients;
    private final AuthenticationSuccessHandler delegate = new OidcLogoutAuthenticationSuccessHandler();
    private final AuthenticationFailureHandler errorResponse = new OAuth2ErrorAuthenticationFailureHandler();

    SingleLogoutHandler(JdbcTemplate jdbcTemplate, RegisteredClientRepository registeredClients) {
        this.jdbcTemplate = jdbcTemplate;
        this.registeredClients = registeredClients;
    }

    @Override
    public void onAuthenticationSuccess(HttpServletRequest request, HttpServletResponse response,
                                        Authentication authentication) throws IOException, ServletException {
        if (authentication instanceof OidcLogoutAuthenticationToken logout && logout.getIdToken() != null) {
            // The id_token was validated by the logout endpoint (signature, issuer, known authorization);
            // its subject is the principal name the authorizations are stored under.
            revokeBrowserSessions(logout.getIdToken().getSubject());
        }
        delegate.onAuthenticationSuccess(request, response, authentication);
    }

    @Override
    public void onAuthenticationFailure(HttpServletRequest request, HttpServletResponse response,
                                        AuthenticationException exception) throws IOException, ServletException {
        String clientId = request.getParameter("client_id");
        String redirectUri = request.getParameter("post_logout_redirect_uri");
        RegisteredClient client = clientId == null || redirectUri == null ? null : registeredClients.findByClientId(clientId);
        if (client == null || !client.getPostLogoutRedirectUris().contains(redirectUri)) {
            errorResponse.onAuthenticationFailure(request, response, exception);
            return;
        }
        // stale id_token: still log this browser out (and its user everywhere, if the session is still open)
        Authentication current = SecurityContextHolder.getContext().getAuthentication();
        if (current != null && current.isAuthenticated() && !(current instanceof AnonymousAuthenticationToken)) {
            revokeBrowserSessions(current.getName());
        }
        new SecurityContextLogoutHandler().logout(request, response, current);
        UriComponentsBuilder target = UriComponentsBuilder.fromUriString(redirectUri);
        String state = request.getParameter("state");
        if (state != null && !state.isBlank()) {
            target.queryParam("state", state);
        }
        log.info("Logout with an id_token no longer valid (client {}): browser session ended", clientId);
        response.sendRedirect(target.encode().build().toUriString());
    }

    private void revokeBrowserSessions(String principalName) {
        if (principalName == null || principalName.isBlank()) {
            return;
        }
        int removed = jdbcTemplate.update(
                "DELETE FROM oauth2_authorization WHERE principal_name = ? AND authorization_grant_type = ?",
                principalName, AuthorizationGrantType.AUTHORIZATION_CODE.getValue());
        log.info("Logout: {} browser session(s) of the user ended on every client", removed);
    }
}
