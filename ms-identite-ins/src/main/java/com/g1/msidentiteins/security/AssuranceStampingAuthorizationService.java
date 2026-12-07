package com.g1.msidentiteins.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Copies the login assurance of the browser session onto the authorization-code grant, as plain
 * strings, so {@link AccessTokenCustomizer} can put {@code acr}, {@code amr} and {@code sub_dgsn}
 * on every token of that grant, including refreshes. A later save of the same grant keeps the
 * values already stored.
 */
public class AssuranceStampingAuthorizationService implements OAuth2AuthorizationService {

    private final OAuth2AuthorizationService delegate;

    public AssuranceStampingAuthorizationService(OAuth2AuthorizationService delegate) {
        this.delegate = delegate;
    }

    @Override
    public void save(OAuth2Authorization authorization) {
        delegate.save(stamp(authorization));
    }

    @Override
    public void remove(OAuth2Authorization authorization) {
        delegate.remove(authorization);
    }

    @Override
    public OAuth2Authorization findById(String id) {
        return delegate.findById(id);
    }

    @Override
    public OAuth2Authorization findByToken(String token, OAuth2TokenType tokenType) {
        return delegate.findByToken(token, tokenType);
    }

    private OAuth2Authorization stamp(OAuth2Authorization authorization) {
        if (!AuthorizationGrantType.AUTHORIZATION_CODE.equals(authorization.getAuthorizationGrantType())) {
            return authorization;
        }
        if (!(authorization.getAttribute(TokenClaims.ACR) instanceof String)) {
            LoginAssurance assurance = takeSessionAssurance();
            if (assurance != null) {
                authorization = apply(authorization, assurance.acr(), assurance.amr(), assurance.subDgsn());
            }
        }
        return keepStoredAssurance(authorization);
    }

    /** A second save of the same grant (tokens added) must not drop the assurance written by the first. */
    private OAuth2Authorization keepStoredAssurance(OAuth2Authorization authorization) {
        if (authorization.getAttribute(TokenClaims.ACR) instanceof String || authorization.getId() == null) {
            return authorization;
        }
        OAuth2Authorization stored = delegate.findById(authorization.getId());
        if (stored == null || !(stored.getAttribute(TokenClaims.ACR) instanceof String acr)) {
            return authorization;
        }
        Object amr = stored.getAttribute(TokenClaims.AMR);
        Object sub = stored.getAttribute(TokenClaims.SUB_DGSN);
        return apply(authorization, acr, amr instanceof String text ? text : null, sub instanceof String text ? text : null);
    }

    private static OAuth2Authorization apply(OAuth2Authorization authorization, String acr, String amr, String subDgsn) {
        OAuth2Authorization.Builder builder = OAuth2Authorization.from(authorization)
                .attribute(TokenClaims.ACR, acr);
        if (amr != null && !amr.isBlank()) {
            builder.attribute(TokenClaims.AMR, amr);
        }
        if (subDgsn != null && !subDgsn.isBlank()) {
            builder.attribute(TokenClaims.SUB_DGSN, subDgsn);
        }
        return builder.build();
    }

    private static LoginAssurance takeSessionAssurance() {
        if (!(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes servlet)) {
            return null;
        }
        HttpServletRequest request = servlet.getRequest();
        HttpSession session = request.getSession(false);
        if (session == null) {
            return null;
        }
        Object value = session.getAttribute(LoginAssurance.SESSION_ATTRIBUTE);
        if (!(value instanceof LoginAssurance assurance)) {
            return null;
        }
        session.removeAttribute(LoginAssurance.SESSION_ATTRIBUTE);
        return assurance;
    }
}
