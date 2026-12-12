package ma.healthnation.pharmacy.integration;

import ma.healthnation.pharmacy.config.DispensationSettings;

import java.math.BigDecimal;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class DispensationClientsTest {
    private static final String DPI = "http://dpi.example";
    private static final String PATH = DPI + "/fhir/v1/mdp/fhir";
    private static final MediaType FHIR = MediaType.valueOf("application/fhir+json");
    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final DispensationClients clients = new DispensationClients(builder.build(),
            new DispensationSettings(null, DPI, null, Map.of(), Map.of(), Map.of("Demo 5 mg", "CIP-TEST")));
    private final Jwt jwt = Jwt.withTokenValue("fixture").header("alg", "RS256").subject("42").build();

    @Test
    void readsAnActiveMedicationRequestAndProjectsTheSelectedLine() {
        server.expect(requestTo(PATH + "/MedicationRequest?patient=INS-TEST&status=active"))
                .andExpect(method(HttpMethod.GET)).andExpect(header("Authorization", "Bearer fixture"))
                .andRespond(withSuccess("""
                        {"resourceType":"Bundle","type":"searchset","entry":[{"resource":{
                          "resourceType":"MedicationRequest","id":"pres-108","status":"active",
                          "subject":{"reference":"Patient/pat-001"},
                          "medicationCodeableConcept":{"text":"Demo 5 mg"},
                          "dosageInstruction":[{"text":"Once daily"}],
                          "dispenseRequest":{"quantity":{"value":2,"unit":"box","system":"http://unitsofmeasure.org","code":"{box}"}}
                        }}]}
                        """, FHIR));

        var result = clients.read(jwt, null, "INS-TEST", "pres-108");

        assertEquals("Patient/pat-001", result.subject());
        assertEquals("CIP-TEST", result.view().lines().getFirst().medicationCode());
        assertEquals(new BigDecimal("2"), result.view().lines().getFirst().prescribedQuantity());
        assertEquals("{box}", result.quantityCode());
        server.verify();
    }

    @Test
    void identifiesByCnieWithG1() {
        var identityClient = new DispensationClients(builder.build(),
                new DispensationSettings("http://g1.example", DPI, null, Map.of(), Map.of(), Map.of()));
        server.expect(requestTo("http://g1.example/api/v1/ins/match")).andExpect(method(HttpMethod.POST))
                .andExpect(content().json("{\"cnie\":\"DEMO1\"}"))
                .andRespond(withSuccess("{\"ins\":\"INS-TEST\",\"droits_ouverts\":false}", MediaType.APPLICATION_JSON));
        assertFalse(identityClient.identify(jwt, Map.of("cnie", "DEMO1")).open());
        server.verify();
    }
}
