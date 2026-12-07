package com.g1.msidentiteins.security;

import com.g1.msidentiteins.otp.OtpService;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.userdetails.UserDetails;

/**
 * Checks a CIN + one-time password ({@link OtpService#verify}). On success the session holds the same
 * kind of authentication as a password login (a {@link UsernamePasswordAuthenticationToken} around
 * Spring's {@code User}, username = e-mail, one {@code ROLE_*} per role), which Spring Session and
 * Spring Authorization Server already know how to store; the token claims are therefore identical.
 */
public class OtpAuthenticationProvider implements AuthenticationProvider {

    private final OtpService otp;

    public OtpAuthenticationProvider(OtpService otp) {
        this.otp = otp;
    }

    @Override
    public Authentication authenticate(Authentication authentication) {
        OtpAuthenticationToken attempt = (OtpAuthenticationToken) authentication;
        return otp.verify((String) attempt.getPrincipal(), (String) attempt.getCredentials())
                .map(account -> {
                    UserDetails principal = AccountUserDetailsService.principal(account, null);
                    UsernamePasswordAuthenticationToken token = UsernamePasswordAuthenticationToken.authenticated(
                            principal, null, principal.getAuthorities());
                    token.setDetails(LoginAssurance.otp());
                    return token;
                })
                .orElseThrow(() -> new BadCredentialsException("Code invalide ou expiré"));
    }

    @Override
    public boolean supports(Class<?> authentication) {
        return OtpAuthenticationToken.class.isAssignableFrom(authentication);
    }
}
