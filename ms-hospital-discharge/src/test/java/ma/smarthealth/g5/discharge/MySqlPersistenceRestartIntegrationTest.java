package ma.smarthealth.g5.discharge;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import ma.smarthealth.g5.discharge.domain.DischargeInvoice;
import ma.smarthealth.g5.discharge.domain.DischargeInvoiceLine;
import ma.smarthealth.g5.discharge.domain.DischargeStatus;
import ma.smarthealth.g5.discharge.domain.DischargeStep;
import ma.smarthealth.g5.discharge.domain.DischargeStepType;
import ma.smarthealth.g5.discharge.domain.DischargeWorkflow;
import ma.smarthealth.g5.discharge.dto.request.DischargeReportRequest;
import ma.smarthealth.g5.discharge.instructions.InstructionsDraftRequest;
import ma.smarthealth.g5.discharge.prescription.PrescriptionDraftRequest;
import ma.smarthealth.g5.discharge.report.ReportDraftStore;
import ma.smarthealth.g5.discharge.repository.DischargeInvoiceRepository;
import ma.smarthealth.g5.discharge.repository.DischargeStepRepository;
import ma.smarthealth.g5.discharge.repository.DischargeWorkflowRepository;
import ma.smarthealth.g5.discharge.repository.FinalBundleOutboxRepository;
import ma.smarthealth.g5.discharge.domain.FinalBundleOutbox;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Opt-in test: set G5_MYSQL_TEST_URL, G5_MYSQL_TEST_USER and G5_MYSQL_TEST_PASSWORD. */
class MySqlPersistenceRestartIntegrationTest {
    @Test
    void recordsSurviveACompleteApplicationContextRestart() {
        String url = System.getenv("G5_MYSQL_TEST_URL");
        String username = System.getenv("G5_MYSQL_TEST_USER");
        String password = System.getenv("G5_MYSQL_TEST_PASSWORD");
        assumeTrue(url != null && url.startsWith("jdbc:mysql:") && username != null && password != null,
                "Requires an isolated MySQL database configured through G5_MYSQL_TEST_* variables");

        String suffix = UUID.randomUUID().toString().replace("-", "");
        String encounter = "RESTART-" + suffix;
        String invoiceNumber = "INV-" + suffix;
        long workflowId;

        try (ConfigurableApplicationContext first = start(url, username, password)) {
            DischargeWorkflowRepository workflows = first.getBean(DischargeWorkflowRepository.class);
            DischargeWorkflow workflow = new DischargeWorkflow();
            workflow.setPatientIns("RESTART-INS");
            workflow.setEncounterId(encounter);
            workflow.setDoctorInpe("RESTART-DOC");
            workflow.setHospitalId("RESTART-HOSP");
            workflow.setStatus(DischargeStatus.WAITING_PUBLICATION);
            workflow.setMedicalValidatedAt(Instant.parse("2026-01-02T03:04:05Z"));
            workflow.setFinalBundleInputsJson("{\"capturedAt\":\"2026-01-02T03:04:06Z\",\"source\":{\"resourceType\":\"Bundle\"}}");
            workflow.setFinalBundleJson("{\"resourceType\":\"Bundle\",\"id\":\"prepared-test\"}");
            workflowId = workflows.saveAndFlush(workflow).getId();
            first.getBean(FinalBundleOutboxRepository.class).saveAndFlush(new FinalBundleOutbox(
                    "g5-discharge-" + workflowId + "-finalized-v1", workflowId,
                    "g5.discharge.finalized", "{\"eventId\":\"g5-discharge-" + workflowId
                    + "-finalized-v1\",\"bundle\":{\"resourceType\":\"Bundle\"}}"));

            DischargeStepRepository steps = first.getBean(DischargeStepRepository.class);
            for (DischargeStepType type : DischargeStepType.values()) {
                DischargeStep step = new DischargeStep();
                step.setDischarge(workflow);
                step.setStepType(type);
                steps.save(step);
            }
            steps.flush();

            ReportDraftStore drafts = first.getBean(ReportDraftStore.class);
            drafts.put(workflowId, new ReportDraftStore.Draft(
                    new DischargeReportRequest("Motif", "Diagnostic", null, null, null, null, "Evolution", "Stable", "Conclusion"),
                    Instant.parse("2026-01-02T03:05:00Z"), "DOCTOR-1"));
            drafts.putPrescription(workflowId, new ReportDraftStore.PrescriptionDraft(
                    new PrescriptionDraftRequest(true, List.of(), "Prendre selon prescription", null),
                    Instant.parse("2026-01-02T03:06:00Z"), "DOCTOR-1"));
            drafts.putInstructions(workflowId, new ReportDraftStore.InstructionsDraft(
                    new InstructionsDraftRequest("Repos", null, null, null, null, "Fievre", "Consulter", false,
                            null, null, null, null, null, null, "Pas de suivi"),
                    Instant.parse("2026-01-02T03:07:00Z"), "DOCTOR-1"));
            drafts.putDecisionDraft(workflowId, new ReportDraftStore.MedicalDecisionDraft("Decision enregistree", "DOCTOR-1",
                    Instant.parse("2026-01-02T03:08:00Z")));
            drafts.putDecision(workflowId, new ReportDraftStore.MedicalDecision("Sortie validee", "DOCTOR-1",
                    Instant.parse("2026-01-02T03:09:00Z")));

            DischargeInvoice invoice = new DischargeInvoice();
            invoice.setInvoiceNumber(invoiceNumber);
            invoice.setDischargeId(workflowId);
            invoice.setPatientIns("RESTART-INS");
            invoice.setEncounterId(encounter);
            invoice.setHospitalId("RESTART-HOSP");
            invoice.setTotalAmount(new BigDecimal("125.50"));
            invoice.setIssuedBy("RECEPTION-1");
            DischargeInvoiceLine line = new DischargeInvoiceLine();
            line.setItemCode("CARE");
            line.setLabel("Frais de sejour");
            line.setCategory("HOSPITALIZATION");
            line.setQuantity(1);
            line.setUnitPrice(new BigDecimal("125.50"));
            line.setLineTotal(new BigDecimal("125.50"));
            invoice.addLine(line);
            first.getBean(DischargeInvoiceRepository.class).saveAndFlush(invoice);
        }

        // A new Spring context re-runs Hibernate ddl-auto=validate against the persisted MySQL schema.
        try (ConfigurableApplicationContext restarted = start(url, username, password)) {
            DischargeWorkflow reloaded = restarted.getBean(DischargeWorkflowRepository.class)
                    .findById(workflowId).orElseThrow();
            assertThat(reloaded.getStatus()).isEqualTo(DischargeStatus.WAITING_PUBLICATION);
            assertThat(reloaded.getMedicalValidatedAt()).isEqualTo(Instant.parse("2026-01-02T03:04:05Z"));
            assertThat(reloaded.getFinalBundleInputsJson()).contains("capturedAt", "2026-01-02T03:04:06Z");
            assertThat(reloaded.getFinalBundleJson()).contains("prepared-test");
            var pendingEvent = restarted.getBean(FinalBundleOutboxRepository.class)
                    .findAll().stream().filter(e -> e.getDischargeId().equals(workflowId)).findFirst().orElseThrow();
            assertThat(pendingEvent.getEventId()).isEqualTo("g5-discharge-" + workflowId + "-finalized-v1");
            assertThat(pendingEvent.getTopic()).isEqualTo("g5.discharge.finalized");
            assertThat(pendingEvent.getPublishedAt()).isNull();
            ReportDraftStore drafts = restarted.getBean(ReportDraftStore.class);
            assertThat(drafts.find(workflowId).orElseThrow().content().mainDiagnosis()).isEqualTo("Diagnostic");
            assertThat(drafts.findPrescription(workflowId).orElseThrow().updatedBy()).isEqualTo("DOCTOR-1");
            assertThat(drafts.findInstructions(workflowId).orElseThrow().content().generalRecommendations()).isEqualTo("Repos");
            assertThat(drafts.findDecisionDraft(workflowId).orElseThrow().observations()).isEqualTo("Decision enregistree");
            assertThat(drafts.findDecision(workflowId).orElseThrow().actorId()).isEqualTo("DOCTOR-1");
            DischargeInvoice persistedInvoice = restarted.getBean(DischargeInvoiceRepository.class)
                    .findByDischargeId(workflowId).orElseThrow();
            assertThat(persistedInvoice.getInvoiceNumber()).isEqualTo(invoiceNumber);
            assertThat(persistedInvoice.getTotalAmount()).isEqualByComparingTo("125.50");
            assertThat(persistedInvoice.getLines()).singleElement()
                    .extracting(DischargeInvoiceLine::getLineTotal).isEqualTo(new BigDecimal("125.50"));
        }
    }

    private ConfigurableApplicationContext start(String url, String username, String password) {
        return new SpringApplicationBuilder(HospitalDischargeApplication.class)
                .profiles("mysql")
                .web(WebApplicationType.SERVLET)
                .run("--spring.datasource.url=" + url,
                        "--spring.datasource.username=" + username,
                        "--spring.datasource.password=" + password,
                        "--server.port=0",
                        "--spring.jpa.hibernate.ddl-auto=validate",
                        "--spring.sql.init.mode=never",
                        "--eureka.client.enabled=false",
                        "--discharge.scribe.enabled=false",
                        "--logging.level.root=WARN");
    }
}
