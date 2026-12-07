package com.g1.msidentiteins.security;

import com.g1.msidentiteins.dgsn.DgsnLoginService;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.userdetails.UserDetails;

/**
 * Consent step of the simulated DGSN login. On success the session holds the same kind of
 * authentication as a password or OTP login, so the authorization server issues the same token shape.
 */
public class DgsnAuthenticationProvider implements AuthenticationProvider {

    private final DgsnLoginService dgsn;

    public DgsnAuthenticationProvider(DgsnLoginService dgsn) {
        this.dgsn = dgsn;
    }

    @Override
    public Authentication authenticate(Authentication authentication) {
        String challengeId = (String) authentication.getPrincipal();
        DgsnLoginService.ConsentResult result = dgsn.accept(challengeId);
        if (!result.granted()) {
            throw new DgsnAuthenticationException(result.errorCode());
        }
        UserDetails principal = AccountUserDetailsService.principal(result.account(), null);
        UsernamePasswordAuthenticationToken token = UsernamePasswordAuthenticationToken.authenticated(
                principal, null, principal.getAuthorities());
        token.setDetails(LoginAssurance.card(result.subDgsn()));
        return token;
    }

    @Override
    public boolean supports(Class<?> authentication) {
        return DgsnAuthenticationToken.class.isAssignableFrom(authentication);
    }
}
