package ma.smarthealth.g5.discharge;

import java.util.concurrent.*;
import jakarta.servlet.http.Cookie;
import ma.smarthealth.g5.discharge.domain.*;
import ma.smarthealth.g5.discharge.repository.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "discharge.auth.mode=mock") @AutoConfigureMockMvc @ActiveProfiles("local")
@DirtiesContext(classMode=DirtiesContext.ClassMode.AFTER_CLASS)
@TestPropertySource(properties="spring.datasource.url=jdbc:h2:mem:validation_test;MODE=MySQL;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE")
class MedicalValidationEndToEndTest {
    @Autowired MockMvc mvc;
    @Autowired DischargeWorkflowRepository workflows;
    @Autowired DischargeStepRepository steps;
    @Autowired DischargeEventRepository events;
    @Autowired DischargeInvoiceRepository invoices;
    @Autowired ma.smarthealth.g5.discharge.service.DischargeBundlePreparationListener bundleRetry;
    @Autowired com.fasterxml.jackson.databind.ObjectMapper mapper;
    private static final String REPORT="{\"admissionReason\":\"Motif fictif\",\"mainDiagnosis\":\"Diagnostic fictif\",\"clinicalEvolution\":\"Évolution fictive\",\"dischargeCondition\":\"Stable\",\"conclusion\":\"Conclusion fictive\"}";
    private static final String INSTRUCTIONS="{\"generalRecommendations\":\"Consignes fictives\",\"warningSigns\":\"Alerte fictive\",\"complicationAction\":\"Conduite fictive\",\"followUpRequired\":false,\"noFollowUpJustification\":\"Justification fictive\"}";
    private static final Cookie RECEPTION=new Cookie("g5_local_hospital","HOSP-001");
    @Test void concurrentDocumentEditCannotProduceStaleValidation() throws Exception {
        var createEncounter=mvc.perform(post("/api/reception/encounters").cookie(RECEPTION).contentType(MediaType.APPLICATION_JSON)
                .content("{\"patientIns\":\"TEST-INS-001\",\"encounterClass\":\"IMP\",\"doctorInpe\":\"TEST-INPE-001\",\"motif\":\"Séjour fictif\"}"))
                .andExpect(status().isCreated()).andReturn();
        String enc=new com.fasterxml.jackson.databind.ObjectMapper().readTree(createEncounter.getResponse().getContentAsString()).get("encounterId").asText();
        mvc.perform(post("/api/v1/discharge").header("X-Local-Role","MEDECIN").contentType(MediaType.APPLICATION_JSON).content("{\"encounterId\":\""+enc+"\"}")).andExpect(status().isCreated());
        long id=workflows.findByEncounterId(enc).orElseThrow().getId();String base="/api/v1/discharge/"+id;
        mvc.perform(put(base+"/report").header("X-Local-Role","MEDECIN").contentType(MediaType.APPLICATION_JSON).content(REPORT)).andExpect(status().isOk());
        mvc.perform(post(base+"/report/complete").header("X-Local-Role","MEDECIN")).andExpect(status().isOk());
        mvc.perform(post(base+"/prescription/not-applicable").header("X-Local-Role","MEDECIN").contentType(MediaType.APPLICATION_JSON).content("{\"justification\":\"Fictif\"}")).andExpect(status().isOk());
        mvc.perform(put(base+"/instructions").header("X-Local-Role","MEDECIN").contentType(MediaType.APPLICATION_JSON).content(INSTRUCTIONS)).andExpect(status().isOk());
        mvc.perform(post(base+"/instructions/complete").header("X-Local-Role","MEDECIN")).andExpect(status().isOk());
        var pool=Executors.newFixedThreadPool(2);var gate=new CountDownLatch(1);
        try {
            var validate=pool.submit(()->{gate.await();return mvc.perform(post(base+"/validate").header("X-Local-Role","MEDECIN").contentType(MediaType.APPLICATION_JSON).content("{\"confirmed\":true}")).andReturn().getResponse().getStatus();});
            var edit=pool.submit(()->{gate.await();return mvc.perform(put(base+"/report").header("X-Local-Role","MEDECIN").contentType(MediaType.APPLICATION_JSON).content("{\"admissionReason\":\"Changement fictif\"}")).andReturn().getResponse().getStatus();});
            gate.countDown();int validationStatus=validate.get(),editStatus=edit.get();
            assertThat(java.util.List.of(validationStatus,editStatus)).containsExactlyInAnyOrder(200,409);
            var w=workflows.findById(id).orElseThrow();var report=steps.findByDischarge_IdAndStepType(id,DischargeStepType.REPORT).orElseThrow();
            if(validationStatus==200){assertThat(w.getStatus()).isEqualTo(DischargeStatus.WAITING_DEPARTURE);assertThat(report.getStatus()).isEqualTo(DischargeStepStatus.COMPLETED);}
            else {assertThat(w.getStatus()).isEqualTo(DischargeStatus.PREPARING);assertThat(report.getStatus()).isEqualTo(DischargeStepStatus.PENDING);}
        } finally {pool.shutdownNow();}
    }
    @Test void doctorToReceptionUsesSameWorkflowAndLocksDocuments() throws Exception {
        mvc.perform(post("/api/v1/discharge").header("X-Local-Role","MEDECIN").contentType(MediaType.APPLICATION_JSON).content("{\"encounterId\":\"ENC-001\"}")).andExpect(status().isCreated());
        long id=workflows.findByEncounterId("ENC-001").orElseThrow().getId();String base="/api/v1/discharge/"+id;
        mvc.perform(post(base+"/validate").header("X-Local-Role","MEDECIN").contentType(MediaType.APPLICATION_JSON).content("{\"confirmed\":false}")).andExpect(status().isBadRequest());
        mvc.perform(post(base+"/validate").header("X-Local-Role","MEDECIN").contentType(MediaType.APPLICATION_JSON).content("{\"confirmed\":true}")).andExpect(status().isConflict());
        mvc.perform(post(base+"/validate").contentType(MediaType.APPLICATION_JSON).content("{\"confirmed\":true}")).andExpect(status().isForbidden());
        mvc.perform(post(base+"/validate").header("X-Local-Role","MEDECIN").header("X-Active-Hospital","HOSP-002").contentType(MediaType.APPLICATION_JSON).content("{\"confirmed\":true}")).andExpect(status().isForbidden());
        mvc.perform(post("/api/reception/discharges/{id}/invoice",id).cookie(RECEPTION).contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isUnprocessableEntity());
        mvc.perform(post("/api/reception/discharges/{id}/confirm-departure",id).cookie(RECEPTION)).andExpect(status().isUnprocessableEntity());
        mvc.perform(put(base+"/report").header("X-Local-Role","MEDECIN").contentType(MediaType.APPLICATION_JSON).content(REPORT)).andExpect(status().isOk());
        mvc.perform(post(base+"/report/complete").header("X-Local-Role","MEDECIN")).andExpect(status().isOk());
        mvc.perform(post(base+"/prescription/not-applicable").header("X-Local-Role","MEDECIN").contentType(MediaType.APPLICATION_JSON).content("{\"justification\":\"Justification fictive\"}")).andExpect(status().isOk());
        mvc.perform(put(base+"/instructions").header("X-Local-Role","MEDECIN").contentType(MediaType.APPLICATION_JSON).content(INSTRUCTIONS)).andExpect(status().isOk());
        mvc.perform(post(base+"/instructions/complete").header("X-Local-Role","MEDECIN")).andExpect(status().isOk());
        mvc.perform(get(base+"/checklist").header("X-Local-Role","MEDECIN")).andExpect(jsonPath("$.progressPercentage").value(75)).andExpect(jsonPath("$.readyForMedicalDecision").value(true));
        var pool=Executors.newFixedThreadPool(2);var gate=new CountDownLatch(1);
        try {
            Callable<Integer> call=()->{gate.await();return mvc.perform(post(base+"/validate").header("X-Local-Role","MEDECIN").contentType(MediaType.APPLICATION_JSON).content("{\"confirmed\":true,\"observations\":\"Observation fictive\"}")).andReturn().getResponse().getStatus();};
            var a=pool.submit(call);var b=pool.submit(call);gate.countDown();assertThat(java.util.List.of(a.get(),b.get())).containsExactlyInAnyOrder(200,409);
        } finally {pool.shutdownNow();}
        var validated=workflows.findById(id).orElseThrow();assertThat(validated.getStatus()).isEqualTo(DischargeStatus.WAITING_DEPARTURE);assertThat(validated.getMedicalValidatedAt()).isNotNull();
        assertThat(validated.getFinalBundleInputsJson()).contains("capturedAt", "resourceType");
        assertThat(validated.getFinalBundleJson()).isNull();
        assertThat(validated.getDepartureConfirmedAt()).isNull();assertThat(validated.getConfirmedBy()).isNull();assertThat(validated.getInvoiceId()).isNull();
        assertThat(steps.findByDischarge_IdAndStepType(id,DischargeStepType.MEDICAL_DECISION).orElseThrow().getStatus()).isEqualTo(DischargeStepStatus.COMPLETED);
        assertThat(steps.findByDischarge_IdAndStepType(id,DischargeStepType.PRESCRIPTION).orElseThrow().getStatus()).isEqualTo(DischargeStepStatus.NOT_APPLICABLE);
        assertThat(events.findByDischargeIdOrderByCreatedAtDesc(id).stream().filter(e->e.getEventType().equals("MEDICAL_VALIDATED"))).hasSize(1);
        assertThat(events.findByDischargeIdOrderByCreatedAtDesc(id)).allMatch(e->e.getDetails()==null || !e.getDetails().contains("Observation fictive"));
        mvc.perform(get(base+"/checklist").header("X-Local-Role","MEDECIN")).andExpect(jsonPath("$.progressPercentage").value(100));
        mvc.perform(get(base+"/decision").header("X-Local-Role","MEDECIN")).andExpect(status().isOk()).andExpect(jsonPath("$.publishedToG4").value(false));
        mvc.perform(put(base+"/report").header("X-Local-Role","MEDECIN").contentType(MediaType.APPLICATION_JSON).content(REPORT)).andExpect(status().isConflict());
        mvc.perform(put(base+"/instructions").header("X-Local-Role","MEDECIN").contentType(MediaType.APPLICATION_JSON).content(INSTRUCTIONS)).andExpect(status().isConflict());
        mvc.perform(post(base+"/prescription/not-applicable").header("X-Local-Role","MEDECIN").contentType(MediaType.APPLICATION_JSON).content("{\"justification\":\"Justification fictive\"}")).andExpect(status().isConflict());
        mvc.perform(get("/api/reception/discharges/{id}",id).cookie(RECEPTION)).andExpect(status().isOk()).andExpect(jsonPath("$.workflow.id").value(id)).andExpect(jsonPath("$.medicalSteps.length()").value(4));
        mvc.perform(get("/api/reception/discharges/{id}",id)).andExpect(status().isForbidden());
        mvc.perform(post("/api/reception/discharges/{id}/confirm-departure",id).cookie(RECEPTION))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("INVOICE_REQUIRED"));
        long before=invoices.count();
        mvc.perform(post("/api/reception/discharges/{id}/invoice",id).cookie(RECEPTION).contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("GENERATED"));
        mvc.perform(post("/api/reception/discharges/{id}/invoice",id).cookie(RECEPTION).contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isOk());assertThat(invoices.count()).isEqualTo(before+1);
        mvc.perform(get("/api/reception/discharges/{id}/invoice/pdf",id).cookie(RECEPTION)).andExpect(status().isOk()).andExpect(content().contentType(MediaType.APPLICATION_PDF));
        mvc.perform(post(base+"/final-bundle").header("X-Local-Role","MEDECIN")).andExpect(status().isConflict());
        var workflowBeforeDeparture = workflows.findById(id).orElseThrow();
        String capturedInputs = workflowBeforeDeparture.getFinalBundleInputsJson();
        String staleInputs = capturedInputs.replaceFirst("\"capturedAt\":\"[^\"]+\"", "\"capturedAt\":\"2020-01-01T00:00:00Z\"");
        workflowBeforeDeparture.setFinalBundleInputsJson(staleInputs);
        workflows.saveAndFlush(workflowBeforeDeparture);
        mvc.perform(post("/api/reception/discharges/{id}/confirm-departure",id).cookie(RECEPTION)).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("WAITING_PUBLICATION")).andExpect(jsonPath("$.publicationAcknowledged").value(false))
                .andExpect(jsonPath("$.departureConfirmedAt").isNotEmpty()).andExpect(jsonPath("$.confirmedBy").value("REC-LOCAL-001"));
        assertThat(workflows.findById(id).orElseThrow().getFinalBundleJson()).isNull();
        mvc.perform(post(base+"/final-bundle").header("X-Local-Role","MEDECIN"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("G4_SNAPSHOT_STALE"));
        var retryWorkflow = workflows.findById(id).orElseThrow();
        retryWorkflow.setFinalBundleInputsJson(capturedInputs);
        workflows.saveAndFlush(retryWorkflow);
        bundleRetry.retryPending();
        assertThat(workflows.findById(id).orElseThrow().getFinalBundleJson()).isNotBlank();
        var prepared = mvc.perform(post(base+"/final-bundle").header("X-Local-Role","MEDECIN"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PREPARED")).andExpect(jsonPath("$.alreadyPrepared").value(true))
                .andReturn();
        var bundle = mapper.readTree(prepared.getResponse().getContentAsString()).path("bundle");
        assertThat(bundle.path("resourceType").asText()).isEqualTo("Bundle");
        assertThat(bundle.path("entry").findValuesAsText("resourceType")).contains("Composition");
        assertThat(bundle.path("entry").findValuesAsText("resourceType").stream().filter("DocumentReference"::equals).count()).isEqualTo(4);
        assertThat(workflows.findById(id).orElseThrow().getFinalBundleJson()).contains("DEPARTURE_CONFIRMED_G5");
        mvc.perform(post(base+"/final-bundle").header("X-Local-Role","MEDECIN"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.alreadyPrepared").value(true));
        mvc.perform(get(base+"/final-bundle").header("X-Local-Role","MEDECIN"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.bundle.resourceType").value("Bundle"));
        mvc.perform(get(base+"/final-bundle").cookie(RECEPTION)).andExpect(status().isForbidden());
        mvc.perform(get(base+"/context").header("X-Local-Role","MEDECIN")).andExpect(status().isOk()).andExpect(jsonPath("$.encounter.status").value("in-progress"));
        mvc.perform(get(base+"/report").header("X-Local-Role","MEDECIN")).andExpect(status().isOk()).andExpect(jsonPath("$.editable").value(false));
    }
}
