package ma.smarthealth.g5.portal;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest(properties = "app.exchange.authorization.mock-decision=AUTHORIZED")
@ActiveProfiles("test")
@AutoConfigureMockMvc
class AuthorizedExchangeRequestTests {
    @Autowired private MockMvc mockMvc;
    @Autowired private JdbcTemplate jdbc;

    @BeforeEach
    void clearExchangeRows() {
        jdbc.update("DELETE FROM exchange_request_events");
        jdbc.update("DELETE FROM exchange_requests");
    }

    @Test
    void authorizedMockRequestCanReadOnlyItsFictionalDocumentAndCompletesTheAuditTrail() throws Exception {
        String token = login();
        MvcResult created = mockMvc.perform(post("/api/v1/exchange/requests")
                        .header("Authorization", "Bearer " + token)
                        .header("X-Active-Hospital-Id", "HOSPITAL-RABAT")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"patientIns":"INS-DEMO-001","patientReference":"patient-fhir-demo-1001",
                                 "sourceHospitalId":"HOSPITAL-CASA","documentCategory":"COMPTE_RENDU",
                                 "reason":"Continuité des soins entre établissements"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("AUTHORIZED"))
                .andReturn();
        String requestId = String.valueOf(JsonPath.<Object>read(created.getResponse().getContentAsString(), "$.requestId"));

        MvcResult documents = mockMvc.perform(get("/api/v1/exchange/requests/" + requestId + "/documents")
                        .param("documentCategory", "COMPTE_RENDU")
                        .header("Authorization", "Bearer " + token)
                        .header("X-Active-Hospital-Id", "HOSPITAL-RABAT"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].category").value("COMPTE_RENDU"))
                .andReturn();
        String contentUrl = JsonPath.read(
                documents.getResponse().getContentAsString(), "$[0].contentUrl");

        MvcResult content = mockMvc.perform(get(contentUrl)
                        .header("Authorization", "Bearer " + token)
                        .header("X-Active-Hospital-Id", "HOSPITAL-RABAT"))
                .andExpect(status().isOk())
                .andReturn();
        assertTrue(content.getResponse().getContentAsString().contains("Aucune donnée médicale réelle"));

        mockMvc.perform(get("/api/v1/exchange/requests/" + requestId)
                        .header("Authorization", "Bearer " + token)
                        .header("X-Active-Hospital-Id", "HOSPITAL-RABAT"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"));
        mockMvc.perform(get("/api/v1/exchange/requests/" + requestId + "/events")
                        .header("Authorization", "Bearer " + token)
                        .header("X-Active-Hospital-Id", "HOSPITAL-RABAT"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[2].eventType").value("DOCUMENT_REFERENCE_AVAILABLE"))
                .andExpect(jsonPath("$[3].eventType").value("DOCUMENT_CATALOGUE_ACCESSED"))
                .andExpect(jsonPath("$[4].eventType").value("DOCUMENT_READ"))
                .andExpect(jsonPath("$[5].eventType").value("DOCUMENT_ACCESSED"));
    }

    private String login() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/mock-login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"demoUserId\":\"doctor-demo\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return JsonPath.read(result.getResponse().getContentAsString(), "$.accessToken");
    }
}
