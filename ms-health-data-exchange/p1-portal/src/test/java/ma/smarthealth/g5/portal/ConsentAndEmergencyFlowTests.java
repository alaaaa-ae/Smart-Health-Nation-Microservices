package ma.smarthealth.g5.portal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import ma.smarthealth.g5.portal.exchange.ExchangeRequestService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest(properties = {
        "app.exchange.consent.enabled=true",
        "app.exchange.consent.link-hours=24",
        "app.exchange.mock-patient-email=patient.demo@example.test",
        "app.exchange.mail.from=no-reply@smart-health.test",
        "app.exchange.emergency.enabled=true",
        "app.exchange.emergency.authorization-minutes=5"
})
@ActiveProfiles("test")
@AutoConfigureMockMvc
class ConsentAndEmergencyFlowTests {
    private static final Pattern TOKEN_PATTERN = Pattern.compile("#([A-Za-z0-9_-]{43})");

    @Autowired private MockMvc mockMvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ExchangeRequestService exchangeRequestService;
    @MockitoBean private JavaMailSender mailSender;
    private final AtomicReference<SimpleMailMessage> sentMessage = new AtomicReference<>();

    @BeforeEach
    void resetFixtures() {
        jdbc.update("DELETE FROM exchange_request_events");
        jdbc.update("DELETE FROM exchange_requests");
        reset(mailSender);
        sentMessage.set(null);
        when(mailSender.createMimeMessage()).thenReturn(null);
        org.mockito.Mockito.doAnswer(invocation -> {
            sentMessage.set(invocation.getArgument(0));
            return null;
        }).when(mailSender).send(any(SimpleMailMessage.class));
    }

    @Test
    void patientExplicitlyAcceptsSingleUseLinkAndGetsOnlyRequestedMockDocument() throws Exception {
        String doctorToken = login("doctor-demo");
        MvcResult request = createNormal(doctorToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.emailDeliveryStatus").value("SENT"))
                .andReturn();
        String id = JsonPath.read(request.getResponse().getContentAsString(), "$.requestId").toString();
        verify(mailSender).send(any(SimpleMailMessage.class));
        SimpleMailMessage mail = sentMessage.get();
        assertNotNull(mail);
        assertEquals("patient.demo@example.test", mail.getTo()[0]);
        assertTrue(mail.getText().contains("http://localhost:8013/consent/index.html#"));
        String consentToken = extractToken(mail.getText());

        mockMvc.perform(get("/api/v1/public/consent/" + consentToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.documentCategory").value("COMPTE_RENDU"));
        mockMvc.perform(post("/api/v1/public/consent/" + consentToken + "/decision")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"accepted\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("AUTHORIZED"));
        mockMvc.perform(post("/api/v1/public/consent/" + consentToken + "/decision")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"accepted\":true}"))
                .andExpect(status().isNotFound());

        mockMvc.perform(get("/api/v1/exchange/requests/" + id + "/documents")
                        .param("documentCategory", "COMPTE_RENDU")
                        .header("Authorization", "Bearer " + doctorToken)
                        .header("X-Active-Hospital-Id", "HOSPITAL-RABAT"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].category").value("COMPTE_RENDU"));
        mockMvc.perform(get("/api/v1/exchange/requests/" + id + "/documents")
                        .param("documentCategory", "IMAGERIE")
                        .header("Authorization", "Bearer " + doctorToken)
                        .header("X-Active-Hospital-Id", "HOSPITAL-RABAT"))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/exchange/requests/" + id + "/events")
                        .header("Authorization", "Bearer " + doctorToken)
                        .header("X-Active-Hospital-Id", "HOSPITAL-RABAT"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.eventType == 'PATIENT_CONSENT_ACCEPTED')]" ).isNotEmpty())
                .andExpect(jsonPath("$[?(@.eventType == 'DOCUMENT_CATALOGUE_ACCESSED')]" ).isNotEmpty());
    }

    @Test
    void refusalAndExpiredConsentLinkNeverGrantDocumentAccess() throws Exception {
        String doctorToken = login("doctor-demo");
        MvcResult refusedRequest = createNormal(doctorToken).andExpect(status().isOk()).andReturn();
        String refusedId = JsonPath.read(refusedRequest.getResponse().getContentAsString(), "$.requestId").toString();
        String refusedLink = extractToken(sentMessage.get().getText());
        mockMvc.perform(post("/api/v1/public/consent/" + refusedLink + "/decision")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"accepted\":false}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("REJECTED"));
        mockMvc.perform(get("/api/v1/exchange/requests/" + refusedId + "/documents")
                        .param("documentCategory", "COMPTE_RENDU")
                        .header("Authorization", "Bearer " + doctorToken)
                        .header("X-Active-Hospital-Id", "HOSPITAL-RABAT"))
                .andExpect(status().isForbidden());

        MvcResult expiredRequest = createNormal(doctorToken).andExpect(status().isOk()).andReturn();
        String expiredId = JsonPath.read(expiredRequest.getResponse().getContentAsString(), "$.requestId").toString();
        String expiredLink = extractToken(sentMessage.get().getText());
        jdbc.update("UPDATE exchange_requests SET consent_expires_at = ? WHERE id = ?",
                java.sql.Timestamp.valueOf("2000-01-01 00:00:00"), Long.valueOf(expiredId));
        mockMvc.perform(get("/api/v1/public/consent/" + expiredLink)).andExpect(status().isGone());
        mockMvc.perform(get("/api/v1/exchange/requests/" + expiredId + "/documents")
                        .param("documentCategory", "COMPTE_RENDU")
                        .header("Authorization", "Bearer " + doctorToken)
                        .header("X-Active-Hospital-Id", "HOSPITAL-RABAT"))
                .andExpect(status().isForbidden());
    }

    @Test
    void smtpFailureLeavesNoUsableConsentToken() throws Exception {
        doThrow(new MailSendException("test SMTP offline"))
                .when(mailSender).send(any(SimpleMailMessage.class));
        MvcResult request = createNormal(login("doctor-demo"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.emailDeliveryStatus").value("SEND_FAILED"))
                .andReturn();
        String id = JsonPath.read(request.getResponse().getContentAsString(), "$.requestId").toString();
        assertNull(jdbc.queryForObject(
                "SELECT consent_token_hash FROM exchange_requests WHERE id = ?", String.class, Long.valueOf(id)));
        mockMvc.perform(get("/api/v1/exchange/requests/" + id + "/events")
                        .header("Authorization", "Bearer " + login("doctor-demo"))
                        .header("X-Active-Hospital-Id", "HOSPITAL-RABAT"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.eventType == 'CONSENT_EMAIL_FAILED')]" ).isNotEmpty());
    }

    @Test
    void lapsedAuthorizationNoLongerBlocksANewRequestWhichNeedsFreshConsent() throws Exception {
        String doctorToken = login("doctor-demo");
        String firstId = JsonPath.read(createNormal(doctorToken).andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString(), "$.requestId").toString();
        mockMvc.perform(post("/api/v1/public/consent/" + extractToken(sentMessage.get().getText()) + "/decision")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"accepted\":true}"))
                .andExpect(jsonPath("$.status").value("AUTHORIZED"));
        createNormal(doctorToken).andExpect(status().isConflict());

        jdbc.update("UPDATE exchange_requests SET authorization_expires_at = ? WHERE id = ?",
                java.sql.Timestamp.valueOf("2000-01-01 00:00:00"), Long.valueOf(firstId));
        sentMessage.set(null);
        createNormal(doctorToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.emailDeliveryStatus").value("SENT"));
        assertNotNull(sentMessage.get());
        assertEquals("EXPIRED", jdbc.queryForObject(
                "SELECT status FROM exchange_requests WHERE id = ?", String.class, Long.valueOf(firstId)));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM exchange_request_events WHERE request_id = ? "
                + "AND event_type = 'AUTHORIZATION_EXPIRED'", Integer.class, Long.valueOf(firstId)));
    }

    @Test
    void emergencyRequiresActiveFictionalEncounterAndExpiresWithAudit() throws Exception {
        String doctorToken = login("doctor-demo");
        mockMvc.perform(post("/api/v1/exchange/requests/emergency")
                        .header("Authorization", "Bearer " + doctorToken)
                        .header("X-Active-Hospital-Id", "HOSPITAL-RABAT")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"patientIns":"INS-DEMO-001","patientReference":"patient-fhir-demo-1001",
                                 "encounterId":"encounter-fhir-demo-501","sourceHospitalId":"HOSPITAL-CASA",
                                 "documentCategory":"COMPTE_RENDU","reason":"Urgence fictive de test clinique"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("AUTHORIZED"))
                .andExpect(jsonPath("$.requestMode").value("EMERGENCY"));
        Long id = jdbc.queryForObject("SELECT id FROM exchange_requests", Long.class);
        verify(mailSender, org.mockito.Mockito.never()).send(any(SimpleMailMessage.class));
        jdbc.update("UPDATE exchange_requests SET authorization_expires_at = ? WHERE id = ?",
                java.sql.Timestamp.valueOf("2000-01-01 00:00:00"), id);
        exchangeRequestService.expirePendingRequests();
        mockMvc.perform(get("/api/v1/exchange/requests/" + id + "/events")
                        .header("Authorization", "Bearer " + doctorToken)
                        .header("X-Active-Hospital-Id", "HOSPITAL-RABAT"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.eventType == 'EMERGENCY_ACCESS_GRANTED')]" ).isNotEmpty())
                .andExpect(jsonPath("$[?(@.eventType == 'EMERGENCY_ACCESS_EXPIRED')]" ).isNotEmpty());
    }

    private org.springframework.test.web.servlet.ResultActions createNormal(String doctorToken) throws Exception {
        return mockMvc.perform(post("/api/v1/exchange/requests")
                .header("Authorization", "Bearer " + doctorToken)
                .header("X-Active-Hospital-Id", "HOSPITAL-RABAT")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"patientIns":"INS-DEMO-001","patientReference":"patient-fhir-demo-1001",
                         "encounterId":"encounter-fhir-demo-501","sourceHospitalId":"HOSPITAL-CASA",
                         "documentCategory":"COMPTE_RENDU","reason":"Partage fictif pour continuité de soins"}
                        """));
    }

    private String extractToken(String text) {
        Matcher matcher = TOKEN_PATTERN.matcher(text);
        assertTrue(matcher.find(), "Le message SMTP doit contenir un lien à usage unique");
        return matcher.group(1);
    }

    private String login(String demoUserId) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/mock-login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"demoUserId\":\"" + demoUserId + "\"}"))
                .andExpect(status().isOk()).andReturn();
        return JsonPath.read(result.getResponse().getContentAsString(), "$.accessToken");
    }
}
