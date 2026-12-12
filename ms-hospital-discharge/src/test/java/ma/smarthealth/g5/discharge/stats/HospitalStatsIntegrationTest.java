package ma.smarthealth.g5.discharge.stats;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import ma.smarthealth.g5.discharge.domain.DischargeStatus;
import ma.smarthealth.g5.discharge.domain.DischargeWorkflow;
import ma.smarthealth.g5.discharge.repository.DischargeWorkflowRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;

@DataJpaTest(properties = "spring.jpa.hibernate.ddl-auto=create-drop")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.ANY)
class HospitalStatsIntegrationTest {
    @Autowired DischargeWorkflowRepository workflows;

    @Test
    void calculatesOnlyAggregateCountsFromPersistedWorkflowRows() throws Exception {
        workflows.saveAndFlush(workflow("ins-a", "enc-a", "HOSP-A", DischargeStatus.WAITING_PUBLICATION,
                "{\"resourceType\":\"Bundle\"}"));
        workflows.saveAndFlush(workflow("ins-b", "enc-b", "HOSP-A", DischargeStatus.WAITING_PUBLICATION, null));
        workflows.saveAndFlush(workflow("ins-c", "enc-c", "HOSP-A", DischargeStatus.PUBLISHED, null));
        workflows.saveAndFlush(workflow("ins-d", "enc-d", "HOSP-B", DischargeStatus.PREPARING, null));
        workflows.saveAndFlush(workflow("ins-e", "enc-e", "HOSP-B", DischargeStatus.WAITING_MEDICAL_VALIDATION, null));
        workflows.saveAndFlush(workflow("ins-f", "enc-f", "HOSP-B", DischargeStatus.WAITING_DEPARTURE, null));
        workflows.saveAndFlush(workflow("ins-g", "enc-g", "HOSP-C", DischargeStatus.CANCELLED, null));

        var response = new HospitalStatsService(workflows, new ObjectMapper()).snapshot();

        assertThat(response.path("source").asText()).isEqualTo("hospitalier");
        assertThat(response.path("genere_le").asText()).isNotBlank();
        assertThat(response.path("elements")).hasSize(2);
        var exits = response.path("elements").get(0);
        assertThat(exits.path("code").asText()).isEqualTo("sorties_medicales");
        assertThat(exits.path("libelle").asText()).isEqualTo("Sorties médicales");
        assertThat(exits.path("donnees").path("categories")).extracting(Object::toString)
                .containsExactly("\"Préparées\"", "\"Finalisées\"", "\"En attente\"");
        assertThat(exits.path("donnees").path("valeurs")).extracting(node -> node.asLong())
                .containsExactly(1L, 1L, 4L);
        var hospitals = response.path("elements").get(1).path("donnees");
        assertThat(hospitals.path("categories")).extracting(node -> node.asText())
                .containsExactly("HOSP-A", "HOSP-B", "HOSP-C");
        assertThat(hospitals.path("valeurs")).extracting(node -> node.asLong())
                .containsExactly(3L, 3L, 1L);
        assertThat(response.toString()).doesNotContain("ins-a", "enc-a", "patientIns", "encounterId");
    }

    private DischargeWorkflow workflow(String ins, String encounter, String hospital,
            DischargeStatus status, String bundle) {
        var workflow = new DischargeWorkflow();
        workflow.setPatientIns(ins);
        workflow.setEncounterId(encounter);
        workflow.setDoctorInpe("DOC-TEST");
        workflow.setHospitalId(hospital);
        workflow.setStatus(status);
        workflow.setFinalBundleJson(bundle);
        return workflow;
    }
}
