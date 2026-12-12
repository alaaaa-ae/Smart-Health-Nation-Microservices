package ma.smarthealth.g5.portal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.util.List;
import ma.smarthealth.g5.portal.client.FhirG4DpiClient;
import ma.smarthealth.g5.portal.security.UserContext;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class FhirG4DpiClientTests {
    private static final String PATIENT = """
            {
              "resourceType":"Patient",
              "id":"pat-001",
              "identifier":[{"use":"official","value":"INS-0000000001"}],
              "name":[{"family":"Alaoui","given":["Salma"]}],
              "gender":"female",
              "birthDate":"1990-05-14"
            }
            """;

    @Test
    void fetchesPatientByInsAndForwardsTheUsersBearerToken() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        FhirG4DpiClient client = new FhirG4DpiClient(
                builder.baseUrl("http://g4.test/fhir/v1/mdp").build(), "oidc");
        server.expect(requestTo("http://g4.test/fhir/v1/mdp/Patient?identifier=INS-0000000001"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("Authorization", "Bearer g1-user-token"))
                .andRespond(withSuccess(PATIENT, MediaType.parseMediaType("application/fhir+json")));

        var result = client.getPatientByIns("INS-0000000001", user());

        assertTrue(result.isPresent());
        assertEquals("pat-001", result.orElseThrow().patientReference());
        assertEquals("INS-0000000001", result.orElseThrow().patientIns());
        assertEquals("Salma", result.orElseThrow().givenName());
        assertEquals("Alaoui", result.orElseThrow().familyName());
        server.verify();
    }

    @Test
    void fetchesConsentEmailFromAuthorizedFhirPatientAndForwardsTheDoctorsToken() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://g4.test/fhir/v1/mdp");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        FhirG4DpiClient client = new FhirG4DpiClient(builder.build(), "oidc");
        server.expect(requestTo("http://g4.test/fhir/v1/mdp/Patient/pat-001"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("Authorization", "Bearer g1-user-token"))
                .andRespond(withSuccess("""
                        {"resourceType":"Patient","id":"pat-001","telecom":[
                          {"system":"phone","value":"+212600000000"},
                          {"system":"email","value":"patient@example.test"}]}
                        """, MediaType.parseMediaType("application/fhir+json")));

        var email = client.getConsentEmail(
                new ma.smarthealth.g5.portal.patient.PatientIdentity(
                        "pat-001", "INS-0000000001", "Salma", "Alaoui", null, null, null), user());

        assertEquals("patient@example.test", email.orElseThrow());
        server.verify();
    }

    @Test
    void hasNoConsentAddressWhenG4PatientHasNoEmailTelecom() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://g4.test/fhir/v1/mdp");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        FhirG4DpiClient client = new FhirG4DpiClient(builder.build(), "oidc");
        server.expect(requestTo("http://g4.test/fhir/v1/mdp/Patient/pat-001"))
                .andExpect(header("Authorization", "Bearer g1-user-token"))
                .andRespond(withSuccess("""
                        {"resourceType":"Patient","id":"pat-001","telecom":[
                          {"system":"phone","value":"+212600000000"}]}
                        """, MediaType.parseMediaType("application/fhir+json")));

        var email = client.getConsentEmail(
                new ma.smarthealth.g5.portal.patient.PatientIdentity(
                        "pat-001", "INS-0000000001", "Salma", "Alaoui", null, null, null), user());

        assertTrue(email.isEmpty());
        server.verify();
    }

    @Test
    void returnsTheUnprojectedEverythingBundleAndForwardsTheG1Token() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://g4.test/fhir/v1/mdp");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        FhirG4DpiClient client = new FhirG4DpiClient(builder.build(), "oidc");
        server.expect(requestTo("http://g4.test/fhir/v1/mdp/Patient/pat-001/$everything"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("Authorization", "Bearer g1-user-token"))
                .andRespond(withSuccess(everythingBundle(), MediaType.parseMediaType("application/fhir+json")));

        var bundle = client.getEverythingBundle("pat-001", user());

        assertEquals("Bundle", bundle.path("resourceType").asString());
        assertEquals("collection", bundle.path("type").asString());
        assertTrue(bundle.path("entry").size() >= 6);
        assertTrue(bundle.toString().contains("med-1"));
        server.verify();
    }

    @Test
    void mapsTheDocumentedEverythingBundleResources() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        FhirG4DpiClient client = new FhirG4DpiClient(
                builder.baseUrl("http://g4.test/fhir/v1/mdp").build(), "oidc");
        server.expect(requestTo("http://g4.test/fhir/v1/mdp/Patient?identifier=INS-0000000001"))
                .andRespond(withSuccess(PATIENT, MediaType.parseMediaType("application/fhir+json")));
        server.expect(requestTo("http://g4.test/fhir/v1/mdp/Patient/pat-001/$everything"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(everythingBundle(), MediaType.parseMediaType("application/fhir+json")));
        server.expect(requestTo(
                        "http://g4.test/fhir/v1/mdp/MedicationRequest?patient=pat-001&status=active"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("""
                        {"resourceType":"Bundle","type":"searchset","entry":[
                          {"resource":{"resourceType":"MedicationRequest","id":"med-active",
                            "status":"active","medicationCodeableConcept":{"text":"Amlodipine 5 mg"},
                            "authoredOn":"2026-11-20"}}
                        ]}
                        """, MediaType.parseMediaType("application/fhir+json")));

        var summary = client.getClinicalSummaryByIns("INS-0000000001", user());

        assertEquals("cons-042", summary.lastEncounter().encounterId());
        assertEquals("CHU-TET-01", summary.lastEncounter().hospitalId());
        assertEquals("Hypertension artérielle", summary.chronicConditions().get(0));
        assertEquals("Pénicilline (criticité : high)", summary.allergies().get(0));
        assertEquals("Heart rate", summary.observations().get(0).display());
        assertEquals("72", summary.observations().get(0).value());
        assertEquals("Amlodipine 5 mg", summary.medicationRequests().get(0).display());
        assertEquals("active", summary.medicationRequests().get(0).status());
        assertEquals("Suture de plaie superficielle", summary.procedures().get(0).display());
        server.verify();
    }

    private UserContext user() {
        return new UserContext("42", "INPE-1", "Doctor", "MEDECIN", List.of("MEDECIN"),
                List.of("CHU-TET-01"), "CHU-TET-01", "g1-user-token");
    }

    private String everythingBundle() {
        return """
                {
                  "resourceType":"Bundle",
                  "type":"collection",
                  "entry":[
                    {"resource":%s},
                    {"resource":{"resourceType":"Condition","id":"cond-1","code":{"text":"Hypertension artérielle"},"clinicalStatus":{"coding":[{"code":"active"}]}}},
                    {"resource":{"resourceType":"AllergyIntolerance","id":"all-1","code":{"text":"Pénicilline"},"criticality":"high"}},
                    {"resource":{"resourceType":"Encounter","id":"cons-042","status":"finished","class":{"code":"AMB"},"subject":{"reference":"Patient/pat-001"},"period":{"start":"2026-11-20T09:00:00+01:00","end":"2026-11-20T09:25:00+01:00"},"reasonCode":[{"text":"Contrôle"}],"serviceProvider":{"reference":"Organization/CHU-TET-01"}}},
                    {"resource":{"resourceType":"Observation","id":"obs-1","status":"final","code":{"coding":[{"display":"Heart rate"}]},"subject":{"reference":"Patient/pat-001"},"encounter":{"reference":"Encounter/cons-042"},"effectiveDateTime":"2026-11-20T09:05:00+01:00","valueQuantity":{"value":72,"unit":"/min"}}},
                    {"resource":{"resourceType":"Procedure","id":"proc-1","status":"completed","code":{"text":"Suture de plaie superficielle"},"encounter":{"reference":"Encounter/cons-042"},"performedDateTime":"2026-11-20T09:15:00+01:00"}},
                    {"resource":{"resourceType":"MedicationRequest","id":"med-1","status":"active","medicationCodeableConcept":{"text":"Amlodipine 5 mg, comprimé"},"encounter":{"reference":"Encounter/cons-042"},"authoredOn":"2026-11-20T09:20:00+01:00"}}
                  ]
                }
                """.formatted(PATIENT.strip());
    }
}
