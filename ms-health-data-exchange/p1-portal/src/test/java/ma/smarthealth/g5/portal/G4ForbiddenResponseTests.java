package ma.smarthealth.g5.portal;

import ma.smarthealth.g5.portal.client.G4DpiFhirClient;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import java.util.List;

@SpringBootTest
@ActiveProfiles("test")
@AutoConfigureMockMvc
class G4ForbiddenResponseTests {
    @Autowired MockMvc mvc;
    @MockitoBean G4DpiFhirClient g4;

    @Test void upstreamForbiddenIsJsonWithoutMisleadingBearerChallenge() throws Exception {
        when(g4.findPatientsByIns(eq("INS-0000000001"), any()))
                .thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "G4 DPI request failed with HTTP 403"));
        mvc.perform(get("/api/v1/patients/search").param("ins", "INS-0000000001")
                .header("X-Active-Hospital-Id", "CHU-RAB-01")
                .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_MEDECIN"))
                        .jwt(j -> j.claim("uid", "2").claim("roles", List.of("MEDECIN"))
                                .claim("etablissements", List.of("CHU-RAB-01")))))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist("WWW-Authenticate"))
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.detail").value("G4 DPI request failed with HTTP 403"));
    }

    @Test void missingAuthenticationStillDenied() throws Exception {
        mvc.perform(get("/api/v1/patients/search").param("ins", "INS-0000000001"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(g4);
    }

    @Test void unsupportedRoleStillDenied() throws Exception {
        mvc.perform(get("/api/v1/patients/search").param("ins", "INS-0000000001")
                .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_PATIENT"))))
                .andExpect(status().isForbidden());
        verifyNoInteractions(g4);
    }
}
