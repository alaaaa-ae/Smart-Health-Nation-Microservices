package ma.smarthealth.g5.discharge;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;
import jakarta.servlet.http.Cookie;
import ma.smarthealth.g5.discharge.domain.DischargeStepType;
import ma.smarthealth.g5.discharge.report.ScribeReportClient;
import ma.smarthealth.g5.discharge.report.ScribeReportLink;
import ma.smarthealth.g5.discharge.service.DischargeFinalBundleService;
import ma.smarthealth.g5.discharge.repository.DischargeEventRepository;
import ma.smarthealth.g5.discharge.repository.DischargeStepRepository;
import ma.smarthealth.g5.discharge.repository.DischargeWorkflowRepository;
import ma.smarthealth.g5.discharge.repository.FinalBundleOutboxRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Exercises the G5 handoff boundary with an explicit validated-Scribe response; G1/G4/Scribe are not live here. */
@SpringBootTest(properties = "discharge.auth.mode=mock")
@AutoConfigureMockMvc
@ActiveProfiles("local")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:scribe_discharge_handoff;MODE=MySQL;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE")
class ScribeDischargeHandoffIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired DischargeWorkflowRepository workflows;
    @Autowired DischargeStepRepository steps;
    @Autowired DischargeEventRepository events;
    @Autowired FinalBundleOutboxRepository finalBundleOutbox;
    @Autowired DischargeFinalBundleService finalBundles;
    @Autowired ObjectMapper mapper;
    @MockBean ScribeReportClient scribe;

    @Test
    void consultationReportIsLinkedOnceAndRemainsReadOnlyThroughDischarge() throws Exception {
        String jobId = "123e4567-e89b-12d3-a456-426614174000";
        Instant validatedAt = Instant.parse("2026-12-01T10:15:30Z");
        var content = JsonNodeFactory.instance.objectNode()
                .put("motif", "Consultation content preserved")
                .put("observations", "Clinical details preserved")
                .put("plan", "Follow-up preserved");
        var report = new ScribeReportClient.Report(jobId, "TEST-INS-001", "ENC-001", "TEST-INPE-001", validatedAt, content);
        when(scribe.read(any(), eq("TEST-INS-001"), eq("ENC-001"), eq("TEST-INPE-001"), eq("HOSP-001")))
                .thenAnswer(invocation -> jobId.equals(invocation.getArgument(0)) || invocation.getArgument(0) == null
                        ? Optional.of(report) : Optional.empty());

        mvc.perform(post("/api/v1/discharge").header("X-Local-Role", "MEDECIN")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"encounterId\":\"ENC-001\"}"))
                .andExpect(status().isCreated());

        var workflow = workflows.findByEncounterId("ENC-001").orElseThrow();
        long id = workflow.getId();
        var reportStep = steps.findByDischarge_IdAndStepType(id, DischargeStepType.REPORT).orElseThrow();
        assertThat(reportStep.getCompletedBy()).isEqualTo("TEST-INPE-001");
        assertThat(reportStep.getCompletedAt()).isEqualTo(validatedAt);
        assertThat(events.findAllByDischarge_IdAndEventTypeOrderByCreatedAtDescIdDesc(
                id, ScribeReportLink.EVENT, org.springframework.data.domain.PageRequest.of(0, 10)))
                .singleElement().extracting(event -> event.getDetails()).isEqualTo(jobId);

        String reportUrl = "/api/v1/discharge/" + id + "/report";
        mvc.perform(get(reportUrl).header("X-Local-Role", "MEDECIN"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.completed").value(true))
                .andExpect(jsonPath("$.editable").value(false))
                .andExpect(jsonPath("$.scribeReport.jobId").value(jobId))
                .andExpect(jsonPath("$.scribeReport.validatedBy").value("TEST-INPE-001"))
                .andExpect(jsonPath("$.scribeReport.draft.observations").value("Clinical details preserved"));
        mvc.perform(put(reportUrl).header("X-Local-Role", "MEDECIN").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"admissionReason\":\"replacement\"}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SCRIBE_REPORT_IMMUTABLE"));

        assertThat(events.findAllByDischarge_IdAndEventTypeOrderByCreatedAtDescIdDesc(
                id, ScribeReportLink.EVENT, org.springframework.data.domain.PageRequest.of(0, 10))).hasSize(1);
        verify(scribe, times(1)).read(isNull(), eq("TEST-INS-001"), eq("ENC-001"), eq("TEST-INPE-001"), eq("HOSP-001"));
        verify(scribe, atLeastOnce()).read(eq(jobId), eq("TEST-INS-001"), eq("ENC-001"), eq("TEST-INPE-001"), eq("HOSP-001"));

        String base = "/api/v1/discharge/" + id;
        mvc.perform(post(base + "/prescription/not-applicable").header("X-Local-Role", "MEDECIN")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"justification\":\"No prescription required\"}"))
                .andExpect(status().isOk());
        mvc.perform(put(base + "/instructions").header("X-Local-Role", "MEDECIN")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"generalRecommendations\":\"Follow the care plan\",\"warningSigns\":\"Seek care for fever\",\"complicationAction\":\"Contact the clinic\",\"followUpRequired\":false,\"noFollowUpJustification\":\"No follow-up required\"}"))
                .andExpect(status().isOk());
        mvc.perform(post(base + "/instructions/complete").header("X-Local-Role", "MEDECIN")).andExpect(status().isOk());
        mvc.perform(post(base + "/validate").header("X-Local-Role", "MEDECIN")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"confirmed\":true}"))
                .andExpect(status().isOk());

        Cookie receptionist = new Cookie("g5_local_hospital", "HOSP-001");
        mvc.perform(post("/api/reception/discharges/{id}/invoice", id).cookie(receptionist)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk());
        mvc.perform(post("/api/reception/discharges/{id}/confirm-departure", id).cookie(receptionist))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("WAITING_PUBLICATION"));
        // Preparation is automatic after the receptionist's committed departure; no doctor retry is required.
        var persisted = workflows.findById(id).orElseThrow().getFinalBundleJson();
        assertThat(persisted).isNotBlank();
        var outboxEvent = finalBundleOutbox.findAll().stream()
                .filter(item -> item.getDischargeId().equals(id)).findFirst().orElseThrow();
        assertThat(java.util.UUID.fromString(outboxEvent.getEventId()).version()).isEqualTo(4);
        assertThat(outboxEvent.getTopic()).isEqualTo("g5.discharge.finalized");
        assertThat(outboxEvent.getPayloadJson()).contains("g5.discharge.final-bundle.finalized", "\"resourceType\":\"Bundle\"");
        assertThat(outboxEvent.getPublishedAt()).isNull();
        finalBundles.backfillFinalizedBundleOutbox();
        assertThat(finalBundleOutbox.findAll()).hasSize(1);
        assertThat(finalBundleOutbox.findAll().get(0).getEventId()).isEqualTo(outboxEvent.getEventId());
        assertThat(mapper.readTree(outboxEvent.getPayloadJson()).path("eventId").asText())
                .isEqualTo(outboxEvent.getEventId());
        var prepared = mapper.readTree(persisted);
        var scribeReference = java.util.stream.StreamSupport.stream(prepared.path("entry").spliterator(), false)
                .map(entry -> entry.path("resource"))
                .filter(resource -> "DocumentReference".equals(resource.path("resourceType").asText()))
                .filter(resource -> "Compte rendu médical validé".equals(resource.path("type").path("text").asText()))
                .findFirst().orElseThrow();
        String preservedContent = new String(Base64.getDecoder().decode(
                scribeReference.path("content").get(0).path("attachment").path("data").asText()),
                java.nio.charset.StandardCharsets.UTF_8);
        assertThat(preservedContent).contains("Clinical details preserved", jobId, "TEST-INPE-001", validatedAt.toString());
        assertThat(scribeReference.path("date").asText()).isEqualTo(validatedAt.toString());
        assertThat(scribeReference.path("author").get(0).path("reference").asText()).isEqualTo("Practitioner/TEST-INPE-001");
        assertThat(workflows.findById(id).orElseThrow().getStatus().name()).isEqualTo("WAITING_PUBLICATION");
        // Repeated preparation is idempotent and returns the already persisted snapshot.
        mvc.perform(post(base + "/final-bundle").header("X-Local-Role", "MEDECIN"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.alreadyPrepared").value(true));
        assertThat(workflows.findById(id).orElseThrow().getFinalBundleJson()).isEqualTo(persisted);
    }
}
