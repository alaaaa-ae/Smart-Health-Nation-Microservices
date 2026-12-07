package com.g1.msidentiteins.security;

import org.springframework.security.core.AuthenticationException;

/** A refused simulated-DGSN consent. {@link #code()} is a {@code DgsnLoginCodes} value. */
public class DgsnAuthenticationException extends AuthenticationException {

    private final String code;

    public DgsnAuthenticationException(String code) {
        super(code);
        this.code = code;
    }

    public String code() {
        return code;
    }
}
