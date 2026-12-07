package com.g1.msidentiteins.security;

import com.g1.msidentiteins.entity.Role;
import com.g1.msidentiteins.entity.StatutCompte;
import com.g1.msidentiteins.entity.User;
import com.g1.msidentiteins.repository.UserRepository;
import com.g1.msidentiteins.service.compte.AccountRoles;
import com.g1.msidentiteins.service.compte.AffectationEtablissementService;
import com.g1.msidentiteins.service.compte.InpeService;
import com.g1.msidentiteins.service.compte.PatientInsService;
import com.g1.msidentiteins.web.dto.compte.AffectationResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.security.oauth2.server.authorization.token.JwtEncodingContext;
import org.springframework.security.oauth2.server.authorization.token.OAuth2TokenCustomizer;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Customizes JWT access tokens before they are signed.
 * <ul>
 *     <li>{@code aud}: the platform audience (validated by the gateway and every service);</li>
 *     <li>for users (not {@code client_credentials} tokens, whose subject is a client):
 *     <ul>
 *         <li>{@code roles}: the user's platform role(s), from the {@code ROLE_*} authorities;</li>
 *         <li>{@code uid}, {@code email}: the account id and e-mail from {@code users};</li>
 *         <li>{@code inpe}: MEDECIN / PHARMACIEN accounts only, their seeded INPE;</li>
 *         <li>{@code ins}: PATIENT accounts only, the current INS of their MPI identity
 *         ({@link PatientInsService}: follows merges). No other personal data in the token;</li>
 *         <li>{@code etablissements}: for MEDECIN / DECLARANT_HOPITAL / RECEPTIONNISTE, the authorised
 *         établissements (ACTIVE affectations);</li>
 *         <li>{@code etablissement_actif}: the établissement requested with
 *         {@code etablissement_id} on {@code /oauth2/authorize}, or the only authorised one.</li>
 *     </ul></li>
 * </ul>
 * Checked again on every token issued (refresh included): an account that is no longer ACTIF, or a
 * requested établissement that is no longer authorised, stops token issuance with a standard OAuth2
 * error ({@code invalid_grant} / {@code invalid_request}).
 */
public class AccessTokenCustomizer implements OAuth2TokenCustomizer<JwtEncodingContext> {

    private final String audience;
    private final UserRepository users;
    private final AffectationEtablissementService affectations;
    private final InpeService inpe;
    private final PatientInsService patientIns;

    public AccessTokenCustomizer(String audience, UserRepository users, AffectationEtablissementService affectations,
                                 InpeService inpe, PatientInsService patientIns) {
        this.audience = audience;
        this.users = users;
        this.affectations = affectations;
        this.inpe = inpe;
        this.patientIns = patientIns;
    }

    @Override
    public void customize(JwtEncodingContext context) {
        if (!OAuth2TokenType.ACCESS_TOKEN.equals(context.getTokenType())) {
            return;
        }
        // ArrayList, not List.of/Stream.toList: those immutable lists are not on Spring Authorization
        // Server's Jackson allowlist, so a later refresh cannot read the stored token.
        context.getClaims().audience(new ArrayList<>(List.of(audience)));

        if (AuthorizationGrantType.CLIENT_CREDENTIALS.equals(context.getAuthorizationGrantType())) {
            return;
        }
        Authentication principal = context.getPrincipal();
        Optional<User> account = account(principal);
        // Current roles of the account (so a refresh reflects added/removed roles); principal's otherwise.
        List<String> roles = new ArrayList<>(account.map(a -> a.rolesInOrder().stream().map(Role::name).toList())
                .orElseGet(() -> userRoles(principal)));
        if (!roles.isEmpty()) {
            context.getClaims().claim(TokenClaims.ROLES, roles);
        }
        account.ifPresent(a -> addAccountClaims(context, a));
        addAssuranceClaims(context);
    }

    /** {@code acr} / {@code amr} / {@code sub_dgsn} copied onto the authorization at login. */
    private static void addAssuranceClaims(JwtEncodingContext context) {
        OAuth2Authorization authorization = context.getAuthorization();
        if (authorization == null) {
            return;
        }
        Object acr = authorization.getAttribute(TokenClaims.ACR);
        if (acr instanceof String value && !value.isBlank()) {
            context.getClaims().claim(TokenClaims.ACR, value);
        }
        Object amr = authorization.getAttribute(TokenClaims.AMR);
        if (amr instanceof String value && !value.isBlank()) {
            context.getClaims().claim(TokenClaims.AMR, new ArrayList<>(List.of(value)));
        }
        Object subDgsn = authorization.getAttribute(TokenClaims.SUB_DGSN);
        if (subDgsn instanceof String value && !value.isBlank()) {
            context.getClaims().claim(TokenClaims.SUB_DGSN, value);
        }
    }

    private void addAccountClaims(JwtEncodingContext context, User account) {
        if (account.getStatutCompte() != StatutCompte.ACTIF) {
            throw oauth2Error(OAuth2ErrorCodes.INVALID_GRANT, "Compte désactivé.");
        }
        context.getClaims().claim(TokenClaims.UID, String.valueOf(account.getId()));
        context.getClaims().claim(TokenClaims.EMAIL, account.getEmail());
        inpe.of(account).ifPresent(value -> context.getClaims().claim(TokenClaims.INPE, value));
        patientIns.of(account).ifPresent(value -> context.getClaims().claim(TokenClaims.INS, value));

        boolean hasAffectationRole = account.getRoles().stream()
                .anyMatch(role -> AccountRoles.affectationPolicy(role) != AccountRoles.AffectationPolicy.FORBIDDEN);
        if (!hasAffectationRole) {
            return;
        }
        List<String> etablissements = new ArrayList<>(affectations.listEtablissementsAutorises(account.getId()).stream()
                .map(AffectationResponse::etablissementId)
                .toList());
        context.getClaims().claim(TokenClaims.ETABLISSEMENTS, etablissements);

        String requested = requestedEtablissement(context.getAuthorization());
        if (requested != null) {
            if (!etablissements.contains(requested)) {
                throw oauth2Error(OAuth2ErrorCodes.INVALID_REQUEST,
                        "Établissement non autorisé pour ce compte : " + requested);
            }
            context.getClaims().claim(TokenClaims.ETABLISSEMENT_ACTIF, requested);
        } else if (etablissements.size() == 1) {
            context.getClaims().claim(TokenClaims.ETABLISSEMENT_ACTIF, etablissements.get(0));
        }
    }

    private Optional<User> account(Authentication principal) {
        if (principal == null || principal.getName() == null) {
            return Optional.empty();
        }
        return users.findByEmailIgnoreCase(principal.getName());
    }

    /** {@code etablissement_id} sent on {@code /oauth2/authorize}; kept with the authorization, so also seen on refresh. */
    static String requestedEtablissement(OAuth2Authorization authorization) {
        if (authorization == null) {
            return null;
        }
        OAuth2AuthorizationRequest request = authorization.getAttribute(OAuth2AuthorizationRequest.class.getName());
        if (request == null) {
            return null;
        }
        Object value = request.getAdditionalParameters().get(TokenClaims.ETABLISSEMENT_PARAMETER);
        return value instanceof String text && !text.isBlank() ? text.trim() : null;
    }

    private static OAuth2AuthenticationException oauth2Error(String code, String description) {
        return new OAuth2AuthenticationException(new OAuth2Error(code, description, null));
    }

    private static List<String> userRoles(Authentication principal) {
        if (principal == null) {
            return List.of();
        }
        return PlatformRoles.parseAll(principal.getAuthorities().stream()
                        .map(GrantedAuthority::getAuthority)
                        .filter(authority -> authority.startsWith(PlatformRoles.AUTHORITY_PREFIX))
                        .toList())
                .stream()
                .map(Role::name)
                .toList();
    }
}
