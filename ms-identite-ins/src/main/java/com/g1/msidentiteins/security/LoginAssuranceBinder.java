package com.g1.msidentiteins.security;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.Authentication;

/** Moves a {@link LoginAssurance} off the authentication and onto the HTTP session. */
final class LoginAssuranceBinder {

    private LoginAssuranceBinder() {
    }

    static void holdForToken(HttpServletRequest request, Authentication authentication) {
        if (authentication instanceof AbstractAuthenticationToken token
                && token.getDetails() instanceof LoginAssurance assurance) {
            request.getSession().setAttribute(LoginAssurance.SESSION_ATTRIBUTE, assurance);
            token.setDetails(null);
        }
    }
}
