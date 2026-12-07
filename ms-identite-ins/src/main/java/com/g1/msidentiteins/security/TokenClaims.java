package com.g1.msidentiteins.security;

/**
 * Names of the custom claims in access tokens issued to users (and of the related authorization
 * request parameter). The platform-wide contract for every service reading these tokens.
 */
public final class TokenClaims {

    /** Account id ({@code users.id}) as a string: the "identifiant unique" other services link to. */
    public static final String UID = "uid";
    /** Account e-mail (login identifier). */
    public static final String EMAIL = "email";
    /** Seeded INPE (identifiant national du professionnel de santé): MEDECIN / PHARMACIEN accounts only. */
    public static final String INPE = "inpe";
    /** INS of the patient's MPI identity (current INS, merges followed): PATIENT accounts only. */
    public static final String INS = PlatformRoles.INS_CLAIM;
    /** Roles: see {@link PlatformRoles#ROLES_CLAIM}. */
    public static final String ROLES = PlatformRoles.ROLES_CLAIM;
    /** Établissements the user may act for (MEDECIN, DECLARANT_HOPITAL, RECEPTIONNISTE only). */
    public static final String ETABLISSEMENTS = "etablissements";
    /** The établissement selected for this session; permissions are checked against it. */
    public static final String ETABLISSEMENT_ACTIF = "etablissement_actif";
    /**
     * How the citizen was authenticated for this authorization ({@code urn:g1:simulated-cnie:…} or
     * {@code urn:g1:otp-email}). Absent for the super-admin password login and for machine clients.
     */
    public static final String ACR = "acr";
    /** One authentication method, stored as a single value and emitted in the token as a list. */
    public static final String AMR = "amr";
    /** Opaque DGSN subject. Present only after the simulated card login. The CIN itself is never a claim. */
    public static final String SUB_DGSN = "sub_dgsn";

    /**
     * Optional parameter of the {@code /oauth2/authorize} request selecting {@link #ETABLISSEMENT_ACTIF}
     * (e.g. {@code &etablissement_id=CHU_RABAT}). Must be one of the user's authorised établissements.
     */
    public static final String ETABLISSEMENT_PARAMETER = "etablissement_id";

    private TokenClaims() {
    }
}
