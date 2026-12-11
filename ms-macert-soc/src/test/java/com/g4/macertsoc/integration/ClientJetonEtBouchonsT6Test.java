package com.g4.macertsoc.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.g4.macertsoc.config.MacertProperties;
import com.g4.macertsoc.config.MacertProperties.Client;
import com.g4.macertsoc.config.MacertProperties.M4;
import com.g4.macertsoc.config.MacertProperties.Services;
import com.g4.macertsoc.erreur.ApiException;
import com.g4.macertsoc.erreur.CodeErreur;
import com.g4.macertsoc.incident.ClasseRisqueIa;
import com.g4.macertsoc.incident.Gravite;
import com.g4.macertsoc.integration.ClientCertificationS2.DemandeM2;
import com.g4.macertsoc.integration.http.ClientHttpAuditS4;
import com.g4.macertsoc.integration.http.ClientHttpCertificationS2;
import com.g4.macertsoc.integration.http.ClientHttpRegistreIaS1;
import com.g4.macertsoc.persistance.AccesM4;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** T6 : client {@code client_credentials} (réutilisation jusqu'à 30 s avant expiration) et clients HTTP S1, S2, S4. */
class ClientJetonEtBouchonsT6Test {

    private static final Instant T0 = Instant.parse("2026-12-03T10:00:00Z");

    private AtomicReference<Instant> maintenant;
    private Clock horloge;
    private MacertProperties proprietes;
    private RestClient.Builder builderJeton;
    private MockRestServiceServer serveurG1;
    private ClientJetonSysteme clientJeton;

    @BeforeEach
    void preparer() {
        maintenant = new AtomicReference<>(T0);
        horloge = new Clock() {
            @Override
            public ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return maintenant.get();
            }
        };

        proprietes = new MacertProperties(
                Duration.ofHours(4),
                Duration.ofMinutes(30),
                Duration.ofHours(2),
                List.of("ms-ia-fraude"),
                new M4(Duration.ofDays(31), Duration.ofSeconds(3)),
                false,
                new Client("ms-macert-soc", "secret-test"),
                new Services("http://g1.local:8001", "http://s1.local:8009", "http://s2.local:8010", "http://s4.local:8012"));

        ObjectMapper mapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .setPropertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

        builderJeton = RestClient.builder()
                .messageConverters(c -> {
                    c.removeIf(MappingJackson2HttpMessageConverter.class::isInstance);
                    c.add(new MappingJackson2HttpMessageConverter(mapper));
                });
        serveurG1 = MockRestServiceServer.bindTo(builderJeton).build();
        clientJeton = new ClientJetonSysteme(builderJeton.build(), proprietes, horloge);
    }

    @Test
    void jetonReutiliseJusquATrenteSecondesAvantExpirationPuisRenouvele() {
        String basicAttendu = "Basic " + Base64.getEncoder()
                .encodeToString("ms-macert-soc:secret-test".getBytes(StandardCharsets.UTF_8));

        serveurG1.expect(requestTo("http://g1.local:8001/oauth2/token"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header(HttpHeaders.AUTHORIZATION, basicAttendu))
                .andExpect(content().string(containsString("grant_type=client_credentials")))
                .andRespond(withSuccess(
                        "{\"access_token\":\"jeton-1\",\"token_type\":\"Bearer\",\"expires_in\":300}",
                        MediaType.APPLICATION_JSON));

        serveurG1.expect(requestTo("http://g1.local:8001/oauth2/token"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess(
                        "{\"access_token\":\"jeton-2\",\"token_type\":\"Bearer\",\"expires_in\":300}",
                        MediaType.APPLICATION_JSON));

        assertThat(clientJeton.obtenirJeton()).isEqualTo("jeton-1");

        // T0 + 269 s (31 s avant expiration) : le même jeton est réutilisé sans appel réseau
        maintenant.set(T0.plusSeconds(269));
        assertThat(clientJeton.obtenirJeton()).isEqualTo("jeton-1");

        // T0 + 270 s (exactement 30 s avant expiration) : renouvellement obligatoire
        maintenant.set(T0.plusSeconds(270));
        assertThat(clientJeton.obtenirJeton()).isEqualTo("jeton-2");

        serveurG1.verify();
    }

    @Test
    void scopesDistinctsEtErreurSiSecretAbsent() {
        serveurG1.expect(requestTo("http://g1.local:8001/oauth2/token"))
                .andExpect(content().string(containsString("scope=comptes.lecture")))
                .andRespond(withSuccess(
                        "{\"access_token\":\"jeton-comptes\",\"token_type\":\"Bearer\",\"expires_in\":300}",
                        MediaType.APPLICATION_JSON));

        assertThat(clientJeton.obtenirJeton("comptes.lecture")).isEqualTo("jeton-comptes");
        serveurG1.verify();

        MacertProperties sansSecret = new MacertProperties(
                proprietes.delaiQualification(), proprietes.delaiQualificationCritique(),
                proprietes.regroupementFenetre(), proprietes.sourcesAutorisees(),
                proprietes.m4(), false, new Client("ms-macert-soc", ""), proprietes.services());
        ClientJetonSysteme sansCle = new ClientJetonSysteme(builderJeton.build(), sansSecret, horloge);
        assertThatThrownBy(sansCle::obtenirJeton)
                .isInstanceOf(JetonSystemeIndisponibleException.class);
    }

    @Test
    void clientS1NonBloquantEtClientS2EtClientS4Fhir() {
        serveurG1.expect(requestTo("http://g1.local:8001/oauth2/token"))
                .andRespond(withSuccess(
                        "{\"access_token\":\"jeton-sys\",\"token_type\":\"Bearer\",\"expires_in\":300}",
                        MediaType.APPLICATION_JSON));

        // S1 : réponse valide puis 503 non bloquante
        RestClient.Builder builderAval = builderJeton.clone();
        MockRestServiceServer serveurAval = MockRestServiceServer.bindTo(builderAval).build();
        serveurAval.expect(requestTo("http://s1.local:8009/api/v1/ai-grc/ai-systems/RADIOSCAN"))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer jeton-sys"))
                .andRespond(withSuccess(
                        "{\"ia_id\":\"RADIOSCAN\",\"nom\":\"RadioScan\",\"version\":\"2.1\",\"classe_risque\":\"ELEVE\",\"statut_registre\":\"PUBLIEE\"}",
                        MediaType.APPLICATION_JSON));
        serveurAval.expect(requestTo("http://s1.local:8009/api/v1/ai-grc/ai-systems/INCONNUE"))
                .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));

        ClientRegistreIaS1 clientS1 = creerClientS1(builderAval.build());
        assertThat(clientS1.lireIa("RADIOSCAN")).get()
                .extracting(ClientRegistreIaS1.InfoIaS1::classeRisque)
                .isEqualTo(ClasseRisqueIa.ELEVE);
        assertThat(clientS1.lireIa("INCONNUE")).isEmpty();

        // S2 : envoi M2 avec Idempotency-Key
        RestClient.Builder builderS2 = builderJeton.clone();
        MockRestServiceServer serveurS2 = MockRestServiceServer.bindTo(builderS2).build();
        serveurS2.expect(requestTo("http://s2.local:8010/api/v1/certification/incidents"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer jeton-sys"))
                .andExpect(header("Idempotency-Key", "INC-2026-0590"))
                .andRespond(withStatus(HttpStatus.ACCEPTED)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"reference_s2\":\"DOS-CERT-2026-077\"}"));

        ClientCertificationS2 clientS2 = creerClientS2(builderS2.build());
        var accuse = clientS2.envoyerIncident(new DemandeM2(
                "INC-2026-0590", "RADIOSCAN", "CERT-IA-2026-014",
                ClasseRisqueIa.ELEVE, Gravite.GRAVE, "CHU_TETOUAN", T0, "3 tumeurs non détectées"));
        assertThat(accuse.referenceS2()).isEqualTo("DOS-CERT-2026-077");

        // S4 : pagination FHIR Bundle + conversion en AccesM4
        RestClient.Builder builderS4 = builderJeton.clone();
        MockRestServiceServer serveurS4 = MockRestServiceServer.bindTo(builderS4).build();
        serveurS4.expect(requestTo("http://s4.local:8012/fhir/v1/mdp/AuditEvent?agent=1042&date=ge2026-12-03T00%3A00%3A00Z&date=le2026-12-03T10%3A00%3A00Z&_count=100"))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer jeton-sys"))
                .andRespond(withSuccess("""
                        {
                          "resourceType": "Bundle",
                          "type": "searchset",
                          "link": [{"relation": "next", "url": "http://s4.local:8012/fhir/v1/mdp/AuditEvent?page=2&date=ge2026-12-03T00%3A00%3A00%2B01%3A00"}],
                          "entry": [{
                            "resource": {
                              "recorded": "2026-12-03T03:12:44Z",
                              "action": "R",
                              "agent": [{"network": {"address": "185.xx.xx.12"}}],
                              "entity": [{"what": {"reference": "Patient/REF-1"}}],
                              "source": {"site": "CHU_TETOUAN"}
                            }
                          }]
                        }
                        """, MediaType.APPLICATION_JSON));
        serveurS4.expect(requestTo("http://s4.local:8012/fhir/v1/mdp/AuditEvent?page=2&date=ge2026-12-03T00%3A00%3A00%2B01%3A00"))
                .andRespond(withSuccess("""
                        {
                          "resourceType": "Bundle",
                          "type": "searchset",
                          "entry": [{
                            "resource": {
                              "recorded": "2026-12-03T03:13:00Z",
                              "action": "U",
                              "agent": [{"network": {"address": "185.xx.xx.12"}}],
                              "entity": [{"what": {"reference": "Patient/REF-2"}}],
                              "source": {"site": "CHU_FES"}
                            }
                          }]
                        }
                        """, MediaType.APPLICATION_JSON));

        ClientAuditS4 clientS4 = creerClientS4(builderS4.build());
        List<AccesM4> acces = clientS4.rechercherAcces(
                "1042", Instant.parse("2026-12-03T00:00:00Z"), Instant.parse("2026-12-03T10:00:00Z"));
        assertThat(acces).hasSize(2);
        assertThat(acces.get(0).dossierRef()).isEqualTo("Patient/REF-1");
        assertThat(acces.get(1).etablissementId()).isEqualTo("CHU_FES");

        // S4 indisponible après 3 tentatives -> 504 AUDIT_INDISPONIBLE
        RestClient.Builder builderS4Ko = builderJeton.clone();
        MockRestServiceServer serveurS4Ko = MockRestServiceServer.bindTo(builderS4Ko).build();
        for (int i = 0; i < 3; i++) {
            serveurS4Ko.expect(requestTo(containsString("AuditEvent")))
                    .andRespond(withStatus(HttpStatus.GATEWAY_TIMEOUT));
        }
        ClientAuditS4 clientS4Ko = creerClientS4(builderS4Ko.build());
        assertThatThrownBy(() -> clientS4Ko.rechercherAcces("1042", T0, T0.plusSeconds(60)))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getCode())
                .isEqualTo(CodeErreur.AUDIT_INDISPONIBLE);

        serveurG1.verify();
        serveurAval.verify();
        serveurS2.verify();
        serveurS4.verify();
        serveurS4Ko.verify();
    }

    /**
     * Bug trouvé par S4 : le lien {@code next} (déjà encodé) était ré-encodé ({@code %3A} → {@code %253A}), et un
     * identifiant de compte avec un espace l'était dès la première page. Chaque valeur doit partir encodée une seule fois.
     */
    @Test
    void clientS4EncodeUneSeuleFoisLaPremierePageEtLeLienNext() {
        serveurG1.expect(requestTo("http://g1.local:8001/oauth2/token"))
                .andRespond(withSuccess(
                        "{\"access_token\":\"jeton-sys\",\"token_type\":\"Bearer\",\"expires_in\":300}",
                        MediaType.APPLICATION_JSON));

        RestClient.Builder builderS4 = builderJeton.clone();
        MockRestServiceServer serveurS4 = MockRestServiceServer.bindTo(builderS4).build();
        String page1 = "http://s4.local:8012/fhir/v1/mdp/AuditEvent?agent=compte%20test%2B1"
                + "&date=ge2026-12-03T00%3A00%3A00Z&date=le2026-12-03T10%3A00%3A00Z&_count=100";
        // Lien next tel que S4 le renvoie : dates avec décalage, déjà encodées (%3A, %2B), compte avec espace (%20)
        String page2 = "http://s4.local:8012/fhir/v1/mdp/AuditEvent?_count=100&_page=2&agent=compte%20test%2B1"
                + "&date=ge2026-12-03T01%3A00%3A00%2B01%3A00&date=le2026-12-03T11%3A00%3A00%2B01%3A00";
        serveurS4.expect(requestTo(page1))
                .andRespond(withSuccess("""
                        {"resourceType": "Bundle", "link": [{"relation": "next", "url": "%s"}],
                         "entry": [{"resource": {"recorded": "2026-12-03T03:12:44Z", "action": "R"}}]}
                        """.formatted(page2), MediaType.APPLICATION_JSON));
        serveurS4.expect(requestTo(page2))
                .andRespond(withSuccess("""
                        {"resourceType": "Bundle",
                         "entry": [{"resource": {"recorded": "2026-12-03T03:13:00Z", "action": "R"}}]}
                        """, MediaType.APPLICATION_JSON));

        List<AccesM4> acces = creerClientS4(builderS4.build()).rechercherAcces(
                "compte test+1", Instant.parse("2026-12-03T00:00:00Z"), Instant.parse("2026-12-03T10:00:00Z"));

        assertThat(acces).hasSize(2);
        serveurS4.verify();
    }

    private ClientRegistreIaS1 creerClientS1(RestClient rest) {
        return new ClientHttpRegistreIaS1(rest, proprietes, clientJeton) {
        };
    }

    private ClientCertificationS2 creerClientS2(RestClient rest) {
        return new ClientHttpCertificationS2(rest, proprietes, clientJeton) {
        };
    }

    private ClientAuditS4 creerClientS4(RestClient rest) {
        return new ClientHttpAuditS4(rest, proprietes, clientJeton) {
        };
    }
}

