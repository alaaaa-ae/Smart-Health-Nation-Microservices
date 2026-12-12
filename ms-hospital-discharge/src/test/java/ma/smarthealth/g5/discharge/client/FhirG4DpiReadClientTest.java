package ma.smarthealth.g5.discharge.client;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import ma.smarthealth.g5.discharge.config.DischargeProperties;
import ma.smarthealth.g5.discharge.domain.DischargeWorkflow;
import ma.smarthealth.g5.discharge.repository.DischargeWorkflowRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FhirG4DpiReadClientTest {
    @AfterEach void clearSecurityContext() { SecurityContextHolder.clearContext(); }

    @Test void verifiesEncounterPractitionerReferenceAgainstSignedG1InpeWithoutIdentifierSystem() throws Exception {
        var repo = mock(DischargeWorkflowRepository.class);
        var workflow = new DischargeWorkflow();
        workflow.setPatientIns("INS-0000000001");
        workflow.setEncounterId("cons-043");
        workflow.setDoctorInpe("INPE000000002");
        workflow.setHospitalId("CHU-RAB-01");
        when(repo.findByEncounterId("cons-043")).thenReturn(Optional.of(workflow));

        var jwt = Jwt.withTokenValue("test-token").header("alg", "none").subject("amine.demo@example.com")
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60))
                .claim("uid", "2").claim("inpe", "INPE000000002")
                .claim("roles", List.of("MEDECIN"))
                .claim("etablissement_actif", "CHU-RAB-01")
                .claim("etablissements", List.of("CHU-RAB-01")).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, List.of()));

        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/fhir/v1/mdp/Patient", exchange -> {
            String response = exchange.getRequestURI().getRawPath().endsWith("/$everything") ? """
                    {"resourceType":"Bundle","type":"collection","entry":[
                      {"resource":{"resourceType":"Patient","id":"pat-001","identifier":[{"value":"INS-0000000001"}]}},
                      {"resource":{"resourceType":"Encounter","id":"cons-043","status":"in-progress",
                        "class":{"code":"IMP"},"subject":{"reference":"Patient/pat-001"},
                        "participant":[{"individual":{"reference":"Practitioner/INPE000000002","nom":"Demo","prenom":"Amine"}}],
                        "period":{"start":"2026-12-09T22:43:48Z"},
                        "serviceProvider":{"reference":"Organization/CHU-RAB-01"}}}]}
                    """ : """
                    {"resourceType":"Bundle","type":"searchset","entry":[{"resource":{
                      "resourceType":"Patient","id":"pat-001","identifier":[{"value":"INS-0000000001"}]}}]}
                    """;
            byte[] body = response.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/fhir+json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            var properties = new DischargeProperties();
            properties.getG4().setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/fhir/v1/mdp");
            var client = new FhirG4DpiReadClient(properties, repo, "g1", RestClient.builder());
            var result = client.findEncounterById("cons-043").orElseThrow();
            assertThat(result.doctorInpe()).isEqualTo("INPE000000002");
            assertThat(result.hospitalId()).isEqualTo("CHU-RAB-01");
        } finally {
            server.stop(0);
        }
    }
}
