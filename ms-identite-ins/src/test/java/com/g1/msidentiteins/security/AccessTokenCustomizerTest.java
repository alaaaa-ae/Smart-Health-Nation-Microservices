package com.g1.msidentiteins.security;

import com.g1.msidentiteins.entity.Role;
import com.g1.msidentiteins.entity.StatutAffectation;
import com.g1.msidentiteins.entity.StatutCompte;
import com.g1.msidentiteins.entity.User;
import com.g1.msidentiteins.repository.UserRepository;
import com.g1.msidentiteins.service.compte.AffectationEtablissementService;
import com.g1.msidentiteins.web.dto.compte.AffectationResponse;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.oidc.endpoint.OidcParameterNames;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.token.JwtEncodingContext;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AccessTokenCustomizerTest {

    private final UserRepository users = mock(UserRepository.class);
    private final AffectationEtablissementService affectations = mock(AffectationEtablissementService.class);
    private final com.g1.msidentiteins.service.compte.InpeService inpe =
            mock(com.g1.msidentiteins.service.compte.InpeService.class);
    private final com.g1.msidentiteins.service.compte.PatientInsService patientIns =
            mock(com.g1.msidentiteins.service.compte.PatientInsService.class);
    private final AccessTokenCustomizer customizer =
            new AccessTokenCustomizer("platform-api", users, affectations, inpe, patientIns);

    // ------------------------------------------------------------------ audience / token types

    @Test
    void accessTokenAudienceIsReplacedByPlatformAudience() {
        JwtClaimsSet.Builder claims = JwtClaimsSet.builder().subject("client").audience(List.of("client"));
        customizer.customize(context(OAuth2TokenType.ACCESS_TOKEN, claims, null, null, null));

        JwtClaimsSet built = claims.build();
        assertThat(built.getAudience()).containsExactly("platform-api");
        assertThat(built.getClaims()).doesNotContainKeys("roles", "uid", "authorities");
    }

    @Test
    void idTokenIsLeftUntouched() {
        JwtClaimsSet.Builder claims = JwtClaimsSet.builder().subject("user").audience(List.of("client"));
        customizer.customize(context(new OAuth2TokenType(OidcParameterNames.ID_TOKEN), claims, null, null, null));

        assertThat(claims.build().getAudience()).containsExactly("client");
    }

    @Test
    void clientCredentialsTokenNeverGetsUserClaims() {
        JwtClaimsSet.Builder claims = JwtClaimsSet.builder().subject("platform-dev-client");
        Authentication client = UsernamePasswordAuthenticationToken.authenticated("platform-dev-client", null,
                List.of(new SimpleGrantedAuthority("ROLE_MEDECIN")));

        customizer.customize(context(OAuth2TokenType.ACCESS_TOKEN, claims, AuthorizationGrantType.CLIENT_CREDENTIALS, client, null));

        assertThat(claims.build().getClaims()).doesNotContainKeys("roles", "uid", "etablissements");
        verifyNoInteractions(users, affectations);
    }

    // ------------------------------------------------------------------ user claims

    @Test
    void userTokenGetsRolesUidAndEmailButNoEtablissementsForRolesWithoutAffectations() {
        when(users.findByEmailIgnoreCase("chercheur@example.ma")).thenReturn(Optional.of(account(7, Role.CHERCHEUR, StatutCompte.ACTIF)));

        JwtClaimsSet claims = customizeFor(user("chercheur@example.ma", "ROLE_CHERCHEUR", "ROLE_NOT_A_PLATFORM_ROLE"), null);

        assertThat(claims.getClaimAsStringList("roles")).containsExactly("CHERCHEUR");
        assertThat(claims.getClaimAsString("uid")).isEqualTo("7");
        assertThat(claims.getClaimAsString("email")).isEqualTo("chercheur@example.ma");
        assertThat(claims.getClaims()).doesNotContainKeys("etablissements", "etablissement_actif");
        verifyNoInteractions(affectations);
    }

    @Test
    void doctorGetsAuthorisedEtablissementsAndTheRequestedActiveOne() {
        doctorWith("CHU_RABAT", "CHU_CASA");

        JwtClaimsSet claims = customizeFor(user("dr@example.ma", "ROLE_MEDECIN"), "CHU_CASA");

        assertThat(claims.getClaimAsStringList("etablissements")).containsExactly("CHU_RABAT", "CHU_CASA");
        assertThat(claims.getClaimAsString("etablissement_actif")).isEqualTo("CHU_CASA");
    }

    @Test
    void singleAuthorisedEtablissementIsSelectedAutomatically() {
        doctorWith("CHU_RABAT");

        JwtClaimsSet claims = customizeFor(user("dr@example.ma", "ROLE_MEDECIN"), null);

        assertThat(claims.getClaimAsString("etablissement_actif")).isEqualTo("CHU_RABAT");
    }

    @Test
    void severalEtablissementsAndNoChoiceMeansNoActiveEtablissement() {
        doctorWith("CHU_RABAT", "CHU_CASA");

        JwtClaimsSet claims = customizeFor(user("dr@example.ma", "ROLE_MEDECIN"), null);

        assertThat(claims.getClaimAsStringList("etablissements")).hasSize(2);
        assertThat(claims.getClaims()).doesNotContainKey("etablissement_actif");
    }

    @Test
    void requestingAnEtablissementThatIsNotAuthorisedFailsWithInvalidRequest() {
        doctorWith("CHU_RABAT");

        assertThatThrownBy(() -> customizeFor(user("dr@example.ma", "ROLE_MEDECIN"), "CHU_FES"))
                .isInstanceOfSatisfying(OAuth2AuthenticationException.class,
                        ex -> assertThat(ex.getError().getErrorCode()).isEqualTo("invalid_request"));
    }

    @Test
    void loginAssuranceOnTheAuthorizationIsCopiedOntoTheAccessToken() {
        when(users.findByEmailIgnoreCase("dr@example.ma")).thenReturn(Optional.of(account(3, Role.MEDECIN, StatutCompte.ACTIF)));
        OAuth2Authorization authorization = OAuth2Authorization.from(authorization(null))
                .attribute(TokenClaims.ACR, LoginAssurance.CARD_ACR)
                .attribute(TokenClaims.AMR, LoginAssurance.CARD_AMR)
                .attribute(TokenClaims.SUB_DGSN, "dgsn:abc")
                .build();
        JwtClaimsSet.Builder claims = JwtClaimsSet.builder().subject("dr@example.ma");
        customizer.customize(context(OAuth2TokenType.ACCESS_TOKEN, claims, AuthorizationGrantType.AUTHORIZATION_CODE,
                user("dr@example.ma", "ROLE_MEDECIN"), authorization));

        JwtClaimsSet built = claims.build();
        assertThat(built.getClaimAsString(TokenClaims.ACR)).isEqualTo(LoginAssurance.CARD_ACR);
        assertThat(built.getClaimAsStringList(TokenClaims.AMR)).containsExactly(LoginAssurance.CARD_AMR);
        assertThat(built.getClaimAsString(TokenClaims.SUB_DGSN)).isEqualTo("dgsn:abc");
        assertThat(built.getClaims()).doesNotContainKeys("cin", "cnie");
    }

    @Test
    void inactiveAccountGetsNoTokenEvenWithAValidSessionOrRefreshToken() {
        when(users.findByEmailIgnoreCase("old@example.ma")).thenReturn(Optional.of(account(9, Role.MEDECIN, StatutCompte.INACTIF)));

        assertThatThrownBy(() -> customizeFor(user("old@example.ma", "ROLE_MEDECIN"), null))
                .isInstanceOfSatisfying(OAuth2AuthenticationException.class,
                        ex -> assertThat(ex.getError().getErrorCode()).isEqualTo("invalid_grant"));
    }

    // ------------------------------------------------------------------ helpers

    private void doctorWith(String... etablissements) {
        when(users.findByEmailIgnoreCase("dr@example.ma")).thenReturn(Optional.of(account(3, Role.MEDECIN, StatutCompte.ACTIF)));
        when(affectations.listEtablissementsAutorises(3L)).thenReturn(java.util.Arrays.stream(etablissements)
                .map(id -> new AffectationResponse(1L, id, "Cardiologie", StatutAffectation.ACTIVE))
                .toList());
    }

    private JwtClaimsSet customizeFor(Authentication user, String requestedEtablissement) {
        JwtClaimsSet.Builder claims = JwtClaimsSet.builder().subject(user.getName());
        customizer.customize(context(OAuth2TokenType.ACCESS_TOKEN, claims, AuthorizationGrantType.AUTHORIZATION_CODE, user,
                authorization(requestedEtablissement)));
        return claims.build();
    }

    private static OAuth2Authorization authorization(String requestedEtablissement) {
        RegisteredClient client = RegisteredClient.withId("1").clientId("platform-dev-client")
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUri("http://localhost:3000/callback").build();
        OAuth2AuthorizationRequest request = OAuth2AuthorizationRequest.authorizationCode()
                .authorizationUri("http://localhost:8001/oauth2/authorize")
                .clientId("platform-dev-client")
                .additionalParameters(requestedEtablissement == null ? Map.of()
                        : Map.of(TokenClaims.ETABLISSEMENT_PARAMETER, requestedEtablissement))
                .build();
        return OAuth2Authorization.withRegisteredClient(client)
                .principalName("dr@example.ma")
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .attribute(OAuth2AuthorizationRequest.class.getName(), request)
                .build();
    }

    @Test
    void personWithSeveralRolesGetsAllCurrentRolesAndTheEtablissementsOfItsAffectationRoles() {
        User account = account(9, Role.PHARMACIEN, StatutCompte.ACTIF);
        account.setEmail("multi@example.ma");
        account.addRole(Role.MEDECIN);
        when(users.findByEmailIgnoreCase("multi@example.ma")).thenReturn(Optional.of(account));
        when(affectations.listEtablissementsAutorises(9L)).thenReturn(List.of(
                new com.g1.msidentiteins.web.dto.compte.AffectationResponse(1L, "CHU_RABAT", "Cardiologie",
                        com.g1.msidentiteins.entity.StatutAffectation.ACTIVE)));

        when(inpe.of(account)).thenReturn(Optional.of("INPE000000009"));

        // the session principal is stale (logged in before MEDECIN was added): the account decides
        JwtClaimsSet claims = customizeFor(user("multi@example.ma", "ROLE_PHARMACIEN"), null);
        assertThat(claims.getClaimAsString("inpe")).isEqualTo("INPE000000009");

        assertThat(claims.getClaimAsStringList("roles")).containsExactly("MEDECIN", "PHARMACIEN");
        assertThat(claims.getClaimAsStringList("etablissements")).containsExactly("CHU_RABAT");
        assertThat(claims.getClaimAsString("etablissement_actif")).isEqualTo("CHU_RABAT");
    }

    @Test
    void patientAccountGetsTheInsClaimAndNoProfessionalClaims() {
        User account = account(12, Role.PATIENT, StatutCompte.ACTIF);
        account.setEmail("patient@example.ma");
        when(users.findByEmailIgnoreCase("patient@example.ma")).thenReturn(Optional.of(account));
        when(patientIns.of(account)).thenReturn(Optional.of("INS-MA-2026-00000012"));

        JwtClaimsSet claims = customizeFor(user("patient@example.ma", "ROLE_PATIENT"), null);

        assertThat(claims.getClaimAsStringList("roles")).containsExactly("PATIENT");
        assertThat(claims.getClaimAsString("ins")).isEqualTo("INS-MA-2026-00000012");
        assertThat(claims.getClaimAsString("uid")).isEqualTo("12");
        assertThat(claims.getClaims()).doesNotContainKeys("inpe", "etablissements", "etablissement_actif");
    }

    private static Authentication user(String email, String... authorities) {
        return UsernamePasswordAuthenticationToken.authenticated(email, null,
                java.util.Arrays.stream(authorities).map(SimpleGrantedAuthority::new).toList());
    }

    private static User account(long id, Role role, StatutCompte statut) {
        User user = new User();
        user.setId(id);
        user.setEmail(role == Role.CHERCHEUR ? "chercheur@example.ma" : statut == StatutCompte.ACTIF ? "dr@example.ma" : "old@example.ma");
        user.addRole(role);
        user.setStatutCompte(statut);
        return user;
    }

    private static JwtEncodingContext context(OAuth2TokenType type, JwtClaimsSet.Builder claims, AuthorizationGrantType grant,
                                              Authentication principal, OAuth2Authorization authorization) {
        JwtEncodingContext.Builder builder = JwtEncodingContext.with(JwsHeader.with(SignatureAlgorithm.RS256), claims)
                .tokenType(type);
        if (grant != null) {
            builder.authorizationGrantType(grant);
        }
        if (principal != null) {
            builder.principal(principal);
        }
        if (authorization != null) {
            builder.authorization(authorization);
        }
        return builder.build();
    }
}
