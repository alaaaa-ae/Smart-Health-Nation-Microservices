package com.g3.msrecherche.security;

import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Convertit un JWT validé (signature, exp, iss, aud) en authentification Spring :
 * autorités SCOPE_* + ROLE_&lt;nom&gt; pour chaque rôle connu du claim "roles".
 * L'identité provient uniquement du jeton, jamais d'en-têtes fournis par l'appelant.
 */
public class PlatformJwtAuthenticationConverter implements Converter<Jwt, AbstractAuthenticationToken> {

    public static final String ROLES_CLAIM = "roles";
    public static final String UID_CLAIM = "uid";
    private static final String ROLE_PREFIX = "ROLE_";

    private final JwtGrantedAuthoritiesConverter scopes = new JwtGrantedAuthoritiesConverter();

    @Override
    public AbstractAuthenticationToken convert(Jwt jwt) {
        List<GrantedAuthority> authorities = new ArrayList<>(scopes.convert(jwt));
        List<String> roles = jwt.getClaimAsStringList(ROLES_CLAIM);
        if (roles != null) {
            for (String raw : roles) {
                String name = raw.trim().toUpperCase(Locale.ROOT);
                if (name.startsWith(ROLE_PREFIX)) {
                    name = name.substring(ROLE_PREFIX.length());
                }
                if (isKnown(name)) {
                    authorities.add(new SimpleGrantedAuthority(ROLE_PREFIX + name));
                }
            }
        }
        String principal = jwt.getClaimAsString(UID_CLAIM);
        if (principal == null || principal.isBlank()) {
            principal = jwt.getSubject();
        }
        return new JwtAuthenticationToken(jwt, authorities, principal);
    }

    private static boolean isKnown(String name) {
        try {
            PlatformRole.valueOf(name);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
