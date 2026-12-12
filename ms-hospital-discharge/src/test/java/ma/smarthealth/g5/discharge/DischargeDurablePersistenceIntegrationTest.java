package ma.smarthealth.g5.discharge;

import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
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
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("local")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:durable_persistence_test;MODE=MySQL;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE")
class DischargeDurablePersistenceIntegrationTest {
    @Autowired EntityManager entityManager;
    @Autowired DischargeWorkflowRepository workflows;
    @Autowired DischargeStepRepository steps;
    @Autowired DischargeInvoiceRepository invoices;
    @Autowired ReportDraftStore drafts;

    @Test
    @Transactional
    void workflowDocumentsDecisionAndInvoiceReloadFromDatabase() {
        DischargeWorkflow workflow = new DischargeWorkflow();
        workflow.setPatientIns("PERSIST-INS");
        workflow.setEncounterId("PERSIST-ENC");
        workflow.setDoctorInpe("PERSIST-DOC");
        workflow.setHospitalId("PERSIST-HOSP");
        workflow.setStatus(DischargeStatus.WAITING_DEPARTURE);
        workflow.setMedicalValidatedAt(Instant.parse("2026-01-02T03:04:05Z"));
        workflow = workflows.saveAndFlush(workflow);
        long id = workflow.getId();

        for (DischargeStepType type : DischargeStepType.values()) {
            DischargeStep step = new DischargeStep();
            step.setDischarge(workflow);
            step.setStepType(type);
            steps.save(step);
        }
        steps.flush();

        drafts.put(id, new ReportDraftStore.Draft(
                new DischargeReportRequest("Motif", "Diagnostic", null, null, null, null, "Evolution", "Stable", "Conclusion"),
                Instant.parse("2026-01-02T03:05:00Z"), "DOCTOR-1"));
        drafts.putPrescription(id, new ReportDraftStore.PrescriptionDraft(
                new PrescriptionDraftRequest(true, List.of(), "Prendre selon prescription", null),
                Instant.parse("2026-01-02T03:06:00Z"), "DOCTOR-1"));
        drafts.putInstructions(id, new ReportDraftStore.InstructionsDraft(
                new InstructionsDraftRequest("Repos", null, null, null, null, "Fievre", "Consulter", false,
                        null, null, null, null, null, null, "Pas de suivi"),
                Instant.parse("2026-01-02T03:07:00Z"), "DOCTOR-1"));
        drafts.putDecisionDraft(id, new ReportDraftStore.MedicalDecisionDraft("Decision enregistree", "DOCTOR-1",
                Instant.parse("2026-01-02T03:08:00Z")));
        drafts.putDecision(id, new ReportDraftStore.MedicalDecision("Sortie validee", "DOCTOR-1",
                Instant.parse("2026-01-02T03:09:00Z")));

        DischargeInvoice invoice = new DischargeInvoice();
        invoice.setInvoiceNumber("INV-PERSIST-1");
        invoice.setDischargeId(id);
        invoice.setPatientIns("PERSIST-INS");
        invoice.setEncounterId("PERSIST-ENC");
        invoice.setHospitalId("PERSIST-HOSP");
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
        invoices.saveAndFlush(invoice);

        entityManager.flush();
        entityManager.clear();

        DischargeWorkflow reloaded = workflows.findById(id).orElseThrow();
        assertThat(reloaded.getStatus()).isEqualTo(DischargeStatus.WAITING_DEPARTURE);
        assertThat(reloaded.getMedicalValidatedAt()).isEqualTo(Instant.parse("2026-01-02T03:04:05Z"));
        assertThat(drafts.find(id).orElseThrow().content().mainDiagnosis()).isEqualTo("Diagnostic");
        assertThat(drafts.findPrescription(id).orElseThrow().updatedBy()).isEqualTo("DOCTOR-1");
        assertThat(drafts.findInstructions(id).orElseThrow().content().generalRecommendations()).isEqualTo("Repos");
        assertThat(drafts.findDecisionDraft(id).orElseThrow().observations()).isEqualTo("Decision enregistree");
        assertThat(drafts.findDecision(id).orElseThrow().actorId()).isEqualTo("DOCTOR-1");
        DischargeInvoice reloadedInvoice = invoices.findByDischargeId(id).orElseThrow();
        assertThat(reloadedInvoice.getTotalAmount()).isEqualByComparingTo("125.50");
        assertThat(reloadedInvoice.getIssuedBy()).isEqualTo("RECEPTION-1");
        assertThat(reloadedInvoice.getLines()).singleElement()
                .extracting(DischargeInvoiceLine::getLineTotal).isEqualTo(new BigDecimal("125.50"));
    }
}
