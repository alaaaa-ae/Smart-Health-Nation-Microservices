package com.g4.macertsoc.integration.http;

import com.g4.macertsoc.config.MacertProperties;
import com.g4.macertsoc.config.MacertProperties.Client;
import com.g4.macertsoc.config.MacertProperties.M4;
import com.g4.macertsoc.config.MacertProperties.Services;
import com.g4.macertsoc.integration.ClientComptesG1.CompteG1;
import com.g4.macertsoc.integration.ClientJetonSysteme;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.time.Clock;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * Liste des analystes lue chez G1. Bug trouvé en test local avec le vrai G1 : {@code sort=id} était refusé
 * (400 INVALID_SORT), et {@code GET /analystes} échouait toujours. La requête ne porte plus de tri.
 */
class ClientHttpComptesG1Test {

    @Test
    void listeDesAnalystesSansParametreDeTriEtSeulementLesComptesActifs() {
        MacertProperties proprietes = new MacertProperties(
                Duration.ofHours(4), Duration.ofMinutes(30), Duration.ofHours(2), List.of("ms-ia-fraude"),
                new M4(Duration.ofDays(31), Duration.ofSeconds(3)), false,
                new Client("ms-macert-soc", "secret-test"),
                new Services("http://g1.local:8001", "http://s1.local:8009", "http://s2.local:8010", "http://s4.local:8012"));

        ClientJetonSysteme jetons = mock(ClientJetonSysteme.class);
        when(jetons.obtenirJeton("comptes.lecture")).thenReturn("jeton-comptes");

        RestClient.Builder builderG1 = RestClient.builder();
        MockRestServiceServer serveurG1 = MockRestServiceServer.bindTo(builderG1).build();
        // Forme réelle de la réponse de G1 (relevée sur ms-identite-ins)
        serveurG1.expect(requestTo("http://g1.local:8001/api/v1/ins/comptes/analystes-cert?page=0&size=100"))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer jeton-comptes"))
                .andRespond(withSuccess("""
                        {"content": [
                           {"compte": {"id": 3, "nom": "Alaoui", "prenom": "Sara", "roles": ["ANALYSTE_CERT"],
                                       "statut_compte": "ACTIF"}, "matricule_cert": "CERT-1", "equipe_affectation": "TRIAGE"},
                           {"compte": {"id": 4, "nom": "Idrissi", "prenom": "Omar", "roles": ["ANALYSTE_CERT"],
                                       "statut_compte": "SUSPENDU"}, "matricule_cert": "CERT-2", "equipe_affectation": "FORENSIC"}],
                         "page": 0, "size": 100, "total_elements": 2, "total_pages": 1}
                        """, MediaType.APPLICATION_JSON));

        ClientHttpComptesG1 client = new ClientHttpComptesG1(builderG1.build(), proprietes, jetons,
                Clock.systemUTC(), Duration.ofMinutes(5), "comptes.lecture");

        List<CompteG1> analystes = client.listerAnalystes();

        assertThat(analystes).extracting(CompteG1::uid).containsExactly("3");
        assertThat(analystes.getFirst().nomAffiche()).isEqualTo("Sara Alaoui");
        serveurG1.verify();
    }
}
