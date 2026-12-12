package ma.healthnation.pharmacy.integration;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class G1PharmacistDirectoryTest {
    @Test
    void usesAuthorizedMachineTokenAndMapsActiveAccount() {
        var builder = RestClient.builder();
        var server = MockRestServiceServer.bindTo(builder).build();
        var directory = new G1PharmacistDirectory(builder.build(), "http://g1.test", "client-test", "secret-test");
        server.expect(requestTo("http://g1.test/oauth2/token"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().string("grant_type=client_credentials&scope=comptes.lecture+comptes.pharmaciens.creation+comptes.pharmaciens.association"))
                .andRespond(withSuccess("""
                        {"access_token":"fixture-token"}
                        """, MediaType.APPLICATION_JSON));
        server.expect(requestTo("http://g1.test/api/v1/ins/comptes/pharmaciens/42"))
                .andExpect(header("Authorization", "Bearer fixture-token"))
                .andRespond(withSuccess("""
                        {"compte":{"id":42,"prenom":"Nadia","nom":"Test","statut_compte":"ACTIF","cin":"fixture"},
                         "inpe":"INPE42"}
                        """, MediaType.APPLICATION_JSON));
        assertEquals(new G1PharmacistDirectory.Pharmacist("42", "Nadia", "Test", "INPE42"),
                directory.findActive(42));
        server.verify();
    }
}
