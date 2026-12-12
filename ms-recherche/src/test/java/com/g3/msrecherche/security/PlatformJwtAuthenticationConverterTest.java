package com.g3.msrecherche.security;

import org.junit.jupiter.api.Test;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PlatformJwtAuthenticationConverterTest {

    private final PlatformJwtAuthenticationConverter converter = new PlatformJwtAuthenticationConverter();

    @Test
    void mapsKnownRolesAndIgnoresUnknownOnes() {
        Jwt jwt = Jwt.withTokenValue("token")
                .header("alg", "RS256")
                .subject("user-42")
                .claim("roles", List.of("COMITE_RECHERCHE", "role_chercheur", "INCONNU"))
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(60))
                .build();

        var authentication = converter.convert(jwt);

        assertThat(authentication.getName()).isEqualTo("user-42");
        assertThat(authentication.getAuthorities()).extracting(GrantedAuthority::getAuthority)
                .contains("ROLE_COMITE_RECHERCHE", "ROLE_CHERCHEUR")
                .doesNotContain("ROLE_INCONNU");
    }

    @Test
    void prefersUidClaimOverSubjectWhenPresent() {
        Jwt jwt = Jwt.withTokenValue("token")
                .header("alg", "RS256")
                .subject("chercheur@example.ma")
                .claim("uid", "42")
                .claim("roles", List.of("CHERCHEUR"))
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(60))
                .build();

        var authentication = converter.convert(jwt);

        assertThat(authentication.getName()).isEqualTo("42");
    }
}
