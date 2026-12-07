package com.g1.msidentiteins.dgsn;

/** Stable codes of the simulated DGSN login. Shown to the user, also stored in the audit log. */
public final class DgsnLoginCodes {

    public static final String SUCCESS = "SUCCESS";
    public static final String SIGNATURE_INVALIDE = "SIGNATURE_INVALIDE";
    public static final String CARTE_REVOQUEE = "CARTE_REVOQUEE";
    public static final String AUCUN_COMPTE = "AUCUN_COMPTE";
    public static final String COMPTE_DESACTIVE = "COMPTE_DESACTIVE";
    public static final String DEFI_EXPIRE = "DEFI_EXPIRE";
    public static final String DEFI_DEJA_UTILISE = "DEFI_DEJA_UTILISE";
    public static final String DEFI_INCONNU = "DEFI_INCONNU";
    public static final String CONSENTEMENT_REFUSE = "CONSENTEMENT_REFUSE";
    public static final String ECHEC = "ECHEC";
    public static final String OTP_SUCCESS = "OTP_SUCCESS";
    public static final String OTP_ECHEC = "OTP_ECHEC";

    private DgsnLoginCodes() {
    }
}
