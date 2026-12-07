package com.g1.msidentiteins.security;

import java.io.Serial;
import java.io.Serializable;

/**
 * How the current browser session authenticated. Kept as a session attribute (Java serialization)
 * until the authorization-code grant is stored, then copied into plain string attributes of that
 * grant. It is not put on the {@code Authentication} object: Spring Authorization Server persists
 * that object as JSON and only allows its own types.
 */
public final class LoginAssurance implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    public static final String SESSION_ATTRIBUTE = "g1.login.assurance";

    public static final String CARD_ACR = "urn:g1:simulated-cnie:challenge-response";
    public static final String CARD_AMR = "cnie_pin";
    public static final String OTP_ACR = "urn:g1:otp-email";
    public static final String OTP_AMR = "otp_email";

    private final String acr;
    private final String amr;
    private final String subDgsn;

    public LoginAssurance(String acr, String amr, String subDgsn) {
        this.acr = acr;
        this.amr = amr;
        this.subDgsn = subDgsn;
    }

    public static LoginAssurance otp() {
        return new LoginAssurance(OTP_ACR, OTP_AMR, null);
    }

    public static LoginAssurance card(String subDgsn) {
        return new LoginAssurance(CARD_ACR, CARD_AMR, subDgsn);
    }

    public String acr() {
        return acr;
    }

    public String amr() {
        return amr;
    }

    public String subDgsn() {
        return subDgsn;
    }
}
