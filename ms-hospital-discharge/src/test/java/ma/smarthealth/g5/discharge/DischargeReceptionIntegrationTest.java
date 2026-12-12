package ma.smarthealth.g5.discharge;

import ma.smarthealth.g5.discharge.domain.DischargeStatus;
import ma.smarthealth.g5.discharge.domain.DischargeWorkflow;
import ma.smarthealth.g5.discharge.repository.DischargeInvoiceRepository;
import ma.smarthealth.g5.discharge.repository.DischargeWorkflowRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "discharge.auth.mode=mock")
@AutoConfigureMockMvc
@ActiveProfiles("local")
class DischargeReceptionIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private DischargeWorkflowRepository workflowRepository;

    @Autowired
    private DischargeInvoiceRepository invoiceRepository;

    @Test
    void shouldFindPatientAndCreateEncounterInLocalMode() throws Exception {
        mockMvc.perform(get("/api/reception/patients/TEST-INS-001"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.ins").value("TEST-INS-001"))
            .andExpect(jsonPath("$.nom").value("Alaoui"));

        mockMvc.perform(get("/api/reception/patients/TEST-INS-UNKNOWN"))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("PATIENT_ACCESS_UNCONFIRMED"));

        // A known patient with no stay in the active hospital receives the same response.
        mockMvc.perform(get("/api/reception/patients/TEST-INS-003")
                .header("X-Active-Hospital", "HOSP-001"))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("PATIENT_ACCESS_UNCONFIRMED"));

        mockMvc.perform(post("/api/reception/encounters")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "patientIns": "TEST-INS-001",
                      "encounterClass": "AMB",
                      "doctorInpe": "TEST-INPE-001",
                      "motif": "Consultation cardiologie"
                    }
                    """))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.encounterClass").value("AMB"))
            .andExpect(jsonPath("$.status").value("in-progress"));
    }

    @Test
    void shouldGenerateInvoiceIdempotentlyAndConfirmDeparture() throws Exception {
        DischargeWorkflow waiting = workflowRepository
            .findByHospitalIdAndStatusOrderByUpdatedAtDesc("CHU-TET-01", DischargeStatus.WAITING_DEPARTURE)
            .stream()
            .filter(w -> "ENC-DEMO-002".equals(w.getEncounterId()))
            .findFirst()
            .orElseThrow();

        // First invoice generation
        mockMvc.perform(post("/api/reception/discharges/{id}/invoice", waiting.getId())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("GENERATED"))
            .andExpect(jsonPath("$.currency").value("MAD"));

        long countAfterFirst = invoiceRepository.count();

        // Second call must return the same invoice without duplicating
        mockMvc.perform(post("/api/reception/discharges/{id}/invoice", waiting.getId())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("GENERATED"));

        assertThat(invoiceRepository.count()).isEqualTo(countAfterFirst);

        // PDF generation endpoint must return application/pdf
        mockMvc.perform(get("/api/reception/discharges/{id}/invoice/pdf", waiting.getId()))
            .andExpect(status().isOk())
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content().contentType(MediaType.APPLICATION_PDF));

        // Confirm departure
        mockMvc.perform(post("/api/reception/discharges/{id}/confirm-departure", waiting.getId()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("WAITING_PUBLICATION"))
            .andExpect(jsonPath("$.publicationAcknowledged").value(false))
            .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("ne confirme aucun enregistrement dans le DPI G4")))
            .andExpect(jsonPath("$.departureConfirmedAt").isNotEmpty())
            .andExpect(jsonPath("$.confirmedBy").value("REC-LOCAL-001"));

        // Retrying returns the original G5 confirmation without creating a second event or calling G4.
        mockMvc.perform(post("/api/reception/discharges/{id}/confirm-departure", waiting.getId()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("WAITING_PUBLICATION"))
            .andExpect(jsonPath("$.publicationAcknowledged").value(false));
    }

    @Test
    void shouldRejectPreparingWorkflowForBillingAndEnforceHospitalIsolation() throws Exception {
        DischargeWorkflow preparing = workflowRepository
            .findByHospitalIdAndStatusOrderByUpdatedAtDesc("CHU-TET-01", DischargeStatus.PREPARING)
            .stream()
            .findFirst()
            .orElseThrow();

        mockMvc.perform(post("/api/reception/discharges/{id}/invoice", preparing.getId())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
            .andExpect(status().isUnprocessableEntity())
            .andExpect(jsonPath("$.code").value("WORKFLOW_NOT_READY_FOR_BILLING"));

        mockMvc.perform(get("/api/reception/discharges/{id}", preparing.getId())
                .header("X-User-Uid", "REC-OTHER-01")
                .header("X-User-Roles", "RECEPTIONNISTE")
                .header("X-Active-Hospital", "CHU-CASA-01"))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("HOSPITAL_FORBIDDEN"));
    }
}
