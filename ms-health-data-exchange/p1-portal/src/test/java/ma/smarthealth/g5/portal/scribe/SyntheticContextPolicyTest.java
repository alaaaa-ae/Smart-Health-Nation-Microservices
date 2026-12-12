package ma.smarthealth.g5.portal.scribe;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import static org.assertj.core.api.Assertions.assertThat;

class SyntheticContextPolicyTest {
    final String source = "http://host.docker.internal:8012/fhir/v1/mdp";
    ScribeContextController.Consultation fixture() {
        return new ScribeContextController.Consultation("INS-0000000001", "cons-043", "Salma Alaoui",
                "2026-12-09T22:43:48.654Z", "INPE000000002", "CHU-RAB-01", null, "Pénicilline", false, null);
    }
    SyntheticContextPolicy policy(String url, String mode, String... profiles) {
        var env = new MockEnvironment(); env.setActiveProfiles(profiles);
        return new SyntheticContextPolicy(env, mode, url);
    }
    @Test void exactLocalDemoEncounterIsAllowed() {
        assertThat(policy(source, "fhir", "local").permits(fixture())).isTrue();
    }
    @Test void otherStaysOfTheDemoPatientAreAllowed() {
        var c = fixture();
        assertThat(policy(source, "fhir", "local").permits(new ScribeContextController.Consultation(c.patientIns(),"cons-046",c.patientName(),c.consultationDate(),c.doctorInpe(),c.establishment(),c.motif(),c.allergies(),false,c.medicalService()))).isTrue();
        assertThat(policy(source, "fhir", "local").permits(new ScribeContextController.Consultation(c.patientIns(),null,c.patientName(),c.consultationDate(),c.doctorInpe(),c.establishment(),c.motif(),c.allergies(),false,c.medicalService()))).isFalse();
        assertThat(policy(source, "fhir", "local").permits(new ScribeContextController.Consultation(c.patientIns(),"cons-046/../x",c.patientName(),c.consultationDate(),c.doctorInpe(),c.establishment(),c.motif(),c.allergies(),false,c.medicalService()))).isFalse();
    }
    @Test void otherPatientsEncountersDoctorsAndHospitalsAreDenied() {
        var c = fixture();
        assertThat(policy(source,"fhir","local").permits(new ScribeContextController.Consultation("INS-OTHER",c.encounterId(),c.patientName(),c.consultationDate(),c.doctorInpe(),c.establishment(),c.motif(),c.allergies(),false,c.medicalService()))).isFalse();
        assertThat(policy(source,"fhir","local").permits(new ScribeContextController.Consultation(c.patientIns(),"cons-other",c.patientName(),c.consultationDate(),c.doctorInpe(),c.establishment(),c.motif(),c.allergies(),false,c.medicalService()))).isFalse();
        assertThat(policy(source,"fhir","local").permits(new ScribeContextController.Consultation(c.patientIns(),c.encounterId(),"Autre",c.consultationDate(),c.doctorInpe(),c.establishment(),c.motif(),c.allergies(),false,c.medicalService()))).isFalse();
        assertThat(policy(source,"fhir","local").permits(new ScribeContextController.Consultation(c.patientIns(),c.encounterId(),c.patientName(),c.consultationDate(),"INPE000000001",c.establishment(),c.motif(),c.allergies(),false,c.medicalService()))).isFalse();
        assertThat(policy(source,"fhir","local").permits(new ScribeContextController.Consultation(c.patientIns(),c.encounterId(),c.patientName(),c.consultationDate(),c.doctorInpe(),"HOSPITAL-RABAT",c.motif(),c.allergies(),false,c.medicalService()))).isFalse();
    }
    @Test void remoteG4MockModeAndProductionAreDenied() {
        var c = fixture();
        assertThat(policy("https://g4.example.org:8012/fhir/v1/mdp","fhir","local").permits(c)).isFalse();
        assertThat(policy("https://g4.example.org/fhir/v1/mdp","fhir","local").permits(c)).isFalse();
        assertThat(policy(source,"mock","local").permits(c)).isTrue();
        assertThat(policy(source,"fhir","production").permits(c)).isFalse();
        assertThat(policy(source,"fhir","local","production").permits(c)).isFalse();
    }
}
