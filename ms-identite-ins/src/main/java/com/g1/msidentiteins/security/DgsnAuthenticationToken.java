package com.g1.msidentiteins.security;

import org.springframework.security.authentication.AbstractAuthenticationToken;

import java.util.List;

/** Consent form submitted for a challenge whose signature was already accepted. */
public class DgsnAuthenticationToken extends AbstractAuthenticationToken {

    private final String challengeId;

    public DgsnAuthenticationToken(String challengeId) {
        super(List.of());
        this.challengeId = challengeId;
        setAuthenticated(false);
    }

    @Override
    public Object getCredentials() {
        return "";
    }

    @Override
    public Object getPrincipal() {
        return challengeId;
    }
}
