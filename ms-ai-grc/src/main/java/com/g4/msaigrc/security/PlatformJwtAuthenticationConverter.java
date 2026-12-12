package com.g4.msaigrc.security;

import com.g4.msaigrc.config.IntegrationClientProperties;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/** Maps the validated IAM roles array to ROLE_* authorities; actor identity remains the JWT uid claim. */
public class PlatformJwtAuthenticationConverter implements Converter<Jwt, AbstractAuthenticationToken> {
    private final JwtGrantedAuthoritiesConverter scopes = new JwtGrantedAuthoritiesConverter();
    private final IntegrationClientProperties integrationClients;

    public PlatformJwtAuthenticationConverter() {
        this(new IntegrationClientProperties());
    }

    public PlatformJwtAuthenticationConverter(IntegrationClientProperties integrationClients) {
        this.integrationClients = integrationClients;
    }

    @Override
    public AbstractAuthenticationToken convert(Jwt jwt) {
        String uid = jwt.getClaimAsString("uid");
        boolean hasNoUid = uid == null || uid.isBlank();
        Object rolesClaim = jwt.getClaims().get(PlatformRoles.ROLES_CLAIM);
        boolean hasRoles = rolesClaim instanceof Collection<?> roles && !roles.isEmpty();
        boolean rolelessClientToken = hasNoUid && jwt.hasClaim("scope") && !hasRoles;
        boolean trustedServiceToken = integrationClients.trustsSubject(jwt.getSubject());
        if (hasNoUid && !rolelessClientToken && !trustedServiceToken) {
            throw new OAuth2AuthenticationException(new OAuth2Error("invalid_token", "Required uid claim is missing.", null));
        }

        List<GrantedAuthority> authorities = new ArrayList<>(scopes.convert(jwt));
        Object claim = rolesClaim;
        if (claim instanceof Collection<?> rawRoles) {
            List<String> roleNames = rawRoles.stream()
                    .filter(String.class::isInstance)
                    .map(String.class::cast)
                    .toList();
            PlatformRoles.parseAll(roleNames)
                    .forEach(role -> authorities.add(new SimpleGrantedAuthority(PlatformRoles.AUTHORITY_PREFIX + role.name())));
        }
        return new JwtAuthenticationToken(jwt, authorities,
                uid == null || uid.isBlank() ? jwt.getSubject() : uid);
    }
}
