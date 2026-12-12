package ma.smarthealth.g5.discharge.stats;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.List;
import ma.smarthealth.g5.discharge.config.SecurityConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(HospitalStatsController.class)
@AutoConfigureMockMvc
@Import(SecurityConfiguration.class)
class HospitalStatsSecurityTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @MockBean HospitalStatsService stats;
    @MockBean JwtDecoder decoder;

    @Test
    void requiresValidG1JwtAndStatsReadScope() throws Exception {
        when(decoder.decode("valid-scope")).thenReturn(token("valid-scope", "stats.read"));
        when(decoder.decode("no-scope")).thenReturn(token("no-scope", "openid"));
        when(decoder.decode("invalid")).thenThrow(new BadJwtException("invalid token"));
        when(stats.snapshot()).thenReturn((com.fasterxml.jackson.databind.node.ObjectNode) mapper.readTree("""
                {"source":"hospitalier","genere_le":"2026-12-09T10:00:00Z","elements":[]}
                """));

        mvc.perform(get("/api/v1/discharge/stats"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/discharge/stats").header("Authorization", "Bearer invalid"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/discharge/stats").header("Authorization", "Bearer no-scope"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/discharge/stats").header("Authorization", "Bearer valid-scope"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source").value("hospitalier"))
                .andExpect(jsonPath("$.genere_le").exists())
                .andExpect(jsonPath("$.elements").isArray());
    }

    private Jwt token(String value, String scope) {
        Instant now = Instant.now();
        return Jwt.withTokenValue(value).header("alg", "none").subject("hub-client")
                .issuedAt(now).expiresAt(now.plusSeconds(300)).claim("scope", List.of(scope)).build();
    }
}
