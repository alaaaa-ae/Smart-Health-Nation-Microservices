package com.g1.msidentiteins.security;

import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;

/**
 * Enables {@code @PreAuthorize} for the account-management API. The URL rules of the filter
 * chains are unchanged ({@code /api/**} still requires a valid token); method security adds the
 * "who may manage accounts" check on top. Additive: no existing endpoint uses method security.
 */
@Configuration(proxyBeanMethods = false)
@EnableMethodSecurity
public class MethodSecurityConfig {

    /** OAuth2 scope a token must carry to manage accounts (create, read, update, deactivate). */
    public static final String ACCOUNT_MANAGEMENT_SCOPE = "comptes.gestion";

    /** Expression used on the account controllers: a machine client with the scope, or a SUPER_ADMIN user. */
    public static final String CAN_MANAGE_ACCOUNTS =
            "hasAuthority('SCOPE_" + ACCOUNT_MANAGEMENT_SCOPE + "') or hasRole('SUPER_ADMIN')";

    /**
     * Read-only OAuth2 scope for other services (e.g. S3 ms-macert-soc): GET on the professional
     * account endpoints only. Never create, update or deactivate; never patient or super-admin accounts.
     */
    public static final String ACCOUNT_READ_SCOPE = "comptes.lecture";

    /** Expression used on the GET endpoints of the professional accounts: account managers, or the read scope. */
    public static final String CAN_READ_ACCOUNTS = CAN_MANAGE_ACCOUNTS + " or hasAuthority('SCOPE_" + ACCOUNT_READ_SCOPE + "')";

    /**
     * Narrow OAuth2 scope for G2 ms-pharmacy-sentinel: create PHARMACIEN accounts, and only brand-new
     * ones (a CIN that already has an account is refused: no role added to an existing account). No
     * read, update or deactivation through this scope.
     */
    public static final String PHARMACIST_CREATION_SCOPE = "comptes.pharmaciens.creation";

    /**
     * Separate scope for G2 ms-pharmacy-sentinel: on POST /pharmaciens, also add the PHARMACIEN role to
     * the existing account of a CIN, under the usual rules (same e-mail, ACTIF, not SUPER_ADMIN, role
     * not already held). Nothing else: no other role, no update, no deactivation. Kept apart from
     * {@link #PHARMACIST_CREATION_SCOPE} so this stronger right can be withdrawn on its own.
     */
    public static final String PHARMACIST_ASSOCIATION_SCOPE = "comptes.pharmaciens.association";

    /** Expression used on POST /pharmaciens: account managers, or one of the two pharmacist scopes. */
    public static final String CAN_CREATE_PHARMACISTS = CAN_MANAGE_ACCOUNTS
            + " or hasAuthority('SCOPE_" + PHARMACIST_CREATION_SCOPE + "')"
            + " or hasAuthority('SCOPE_" + PHARMACIST_ASSOCIATION_SCOPE + "')";

    /** Expression used on the patient account endpoints: account managers, plus receptionists (hospital desk). */
    public static final String CAN_MANAGE_PATIENT_ACCOUNTS = CAN_MANAGE_ACCOUNTS + " or hasRole('RECEPTIONNISTE')";

    /** Expression used on the super-admin account endpoints: SUPER_ADMIN users only, never a client scope. */
    public static final String IS_SUPER_ADMIN = "hasRole('SUPER_ADMIN')";
}
