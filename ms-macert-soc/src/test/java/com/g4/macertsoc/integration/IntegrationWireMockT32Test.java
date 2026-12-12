package com.g4.macertsoc.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.g4.macertsoc.erreur.ApiException;
import com.g4.macertsoc.erreur.CodeErreur;
import com.g4.macertsoc.incident.ClasseRisqueIa;
import com.g4.macertsoc.incident.Gravite;
import com.g4.macertsoc.integration.ClientCertificationS2.DemandeM2;
import com.g4.macertsoc.m2.ServiceM2;
import com.g4.macertsoc.metier.BaseTestMetier;
import com.g4.macertsoc.persistance.AccesM4;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.absent;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * T32 · Les vrais clients HTTP de S3 (bouchons désactivés) face à G1, S1, S2 et S4 simulés par WireMock
 * sur un vrai port : jeton système, délais d'attente, 401, 404, pannes ; puis les cas obligatoires du §17.3.
 */
class IntegrationWireMockT32Test extends BaseTestMetier {

    static final WireMockServer distant = new WireMockServer(wireMockConfig().dynamicPort());

    static {
        distant.start();
    }

    @DynamicPropertySource
    static void services(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", () -> "jdbc:h2:mem:wiremock;MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
        r.add("macert.stubs-enabled", () -> "false");
        r.add("macert.client.secret", () -> "secret-de-test");
        r.add("macert.m4.timeout", () -> "1s");
        r.add("macert.services.identity-base-url", distant::baseUrl);
        r.add("macert.services.s1-base-url", distant::baseUrl);
        r.add("macert.services.s2-base-url", distant::baseUrl);
        r.add("macert.services.s4-base-url", distant::baseUrl);
    }

    @AfterAll
    static void arreter() {
        distant.stop();
    }

    @Autowired
    ClientJetonSysteme jetons;
    @Autowired
    ClientRegistreIaS1 s1;
    @Autowired
    ClientCertificationS2 s2;
    @Autowired
    ClientAuditS4 s4;
    @Autowired
    ClientComptesG1 g1;
    @Autowired
    ServiceM2 m2;

    @BeforeEach
    void reinitialiser() {
        distant.resetAll();
        jetons.invaliderCache();
        jetonG1("jeton-1");
    }

    private static void jetonG1(String valeur) {
        distant.stubFor(post("/oauth2/token").willReturn(okJson(
                "{\"access_token\":\"" + valeur + "\",\"token_type\":\"Bearer\",\"expires_in\":300}")));
    }

    private static long dureeMs(Runnable r) {
        long debut = System.nanoTime();
        r.run();
        return Duration.ofNanos(System.nanoTime() - debut).toMillis();
    }

    /* ================================================================== G1 · jeton system (client_credentials) */

    @Nested
    class JetonSysteme {

        @Test
        void identifiantsEnBasicEtJetonReutilise() {
            distant.stubFor(get(urlPathMatching("/api/v1/ai-grc/ai-systems/.*")).willReturn(okJson("{\"ia_id\":\"IA-1\"}")));
            s1.lireIa("IA-1");
            s1.lireIa("IA-1");

            distant.verify(1, postRequestedFor(urlPathEqualTo("/oauth2/token"))
                    .withHeader("Authorization", equalTo("Basic " + java.util.Base64.getEncoder()
                            .encodeToString("ms-macert-soc:secret-de-test".getBytes())))
                    .withRequestBody(containing("grant_type=client_credentials")));
            distant.verify(2, getRequestedFor(urlPathEqualTo("/api/v1/ai-grc/ai-systems/IA-1"))
                    .withHeader("Authorization", equalTo("Bearer jeton-1")));
        }

        @Test
        void refusOuPanneDeG1() {
            distant.stubFor(post("/oauth2/token").willReturn(aResponse().withStatus(401)));
            assertThatThrownBy(() -> jetons.obtenirJeton()).isInstanceOf(JetonSystemeIndisponibleException.class)
                    .hasMessageContaining("401");

            distant.stubFor(post("/oauth2/token").willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER)));
            assertThatThrownBy(() -> jetons.obtenirJeton()).isInstanceOf(JetonSystemeIndisponibleException.class);

            distant.stubFor(post("/oauth2/token").willReturn(okJson("{\"token_type\":\"Bearer\"}")));
            assertThatThrownBy(() -> jetons.obtenirJeton()).isInstanceOf(JetonSystemeIndisponibleException.class);
        }

        @Test
        void delaiDAttenteDeG1() {
            distant.stubFor(post("/oauth2/token").willReturn(okJson("{\"access_token\":\"x\"}").withFixedDelay(3_500)));
            long ms = dureeMs(() -> assertThatThrownBy(() -> jetons.obtenirJeton())
                    .isInstanceOf(JetonSystemeIndisponibleException.class));
            assertThat(ms).as("lecture abandonnée après 3 s").isLessThan(4_500);
        }
    }

    /* ================================================================== S1 · registre IA, non bloquant (§10.4) */

    @Nested
    class RegistreS1 {

        /** Réponse réelle de ms-ai-grc (AiSystemLookupResponse, camelCase, LOW/MEDIUM/HIGH). */
        @Test
        void lectureNominaleFormeDeS1() {
            String id = "3f2b6c1e-8a4d-4b7e-9c11-0a1b2c3d4e5f";
            distant.stubFor(get("/api/v1/ai-grc/ai-systems/" + id).willReturn(okJson("""
                    {"aiId":"%s","name":"RadioScan","version":"2.1","organization":"Éditeur","publicSector":true,
                     "riskClass":"HIGH","status":"REGISTERED","certificationRequired":true,"ownerUid":"4410"}""".formatted(id))));
            var info = s1.lireIa(id).orElseThrow();
            assertThat(info.iaId()).isEqualTo(id);
            assertThat(info.nom()).isEqualTo("RadioScan");
            assertThat(info.classeRisque()).isEqualTo(ClasseRisqueIa.ELEVE);
            assertThat(info.statutRegistre()).isEqualTo("REGISTERED");
        }

        @Test
        void classesDeS1EtFormeSnakeCaseAcceptees() {
            distant.stubFor(get("/api/v1/ai-grc/ai-systems/A").willReturn(okJson("{\"aiId\":\"A\",\"riskClass\":\"LOW\"}")));
            distant.stubFor(get("/api/v1/ai-grc/ai-systems/B").willReturn(okJson("{\"aiId\":\"B\",\"riskClass\":\"MEDIUM\"}")));
            distant.stubFor(get("/api/v1/ai-grc/ai-systems/C").willReturn(okJson("{\"aiId\":\"C\",\"riskClass\":null}")));
            distant.stubFor(get("/api/v1/ai-grc/ai-systems/D").willReturn(okJson("""
                    {"ia_id":"D","nom":"Radio","classe_risque":"ELEVE","statut_registre":"PUBLIEE"}""")));
            assertThat(s1.lireIa("A").orElseThrow().classeRisque()).isEqualTo(ClasseRisqueIa.FAIBLE);
            assertThat(s1.lireIa("B").orElseThrow().classeRisque()).isEqualTo(ClasseRisqueIa.MOYEN);
            assertThat(s1.lireIa("C").orElseThrow().classeRisque()).as("classe pas encore validée par S1").isNull();
            assertThat(s1.lireIa("D").orElseThrow().classeRisque()).isEqualTo(ClasseRisqueIa.ELEVE);
        }

        @Test
        void quatreCentQuatreQuatreCentUnPanneEtDelaiNeBloquentPas() {
            distant.stubFor(get("/api/v1/ai-grc/ai-systems/INCONNUE").willReturn(aResponse().withStatus(404)));
            distant.stubFor(get("/api/v1/ai-grc/ai-systems/REFUS").willReturn(aResponse().withStatus(401)));
            distant.stubFor(get("/api/v1/ai-grc/ai-systems/PANNE").willReturn(aResponse().withStatus(500)));
            distant.stubFor(get("/api/v1/ai-grc/ai-systems/COUPURE").willReturn(aResponse().withFault(Fault.EMPTY_RESPONSE)));
            distant.stubFor(get("/api/v1/ai-grc/ai-systems/LENTE").willReturn(okJson("{}").withFixedDelay(3_000)));

            assertThat(s1.lireIa("INCONNUE")).isEmpty();
            assertThat(s1.lireIa("REFUS")).isEmpty();
            assertThat(s1.lireIa("PANNE")).isEmpty();
            assertThat(s1.lireIa("COUPURE")).isEmpty();
            long ms = dureeMs(() -> assertThat(s1.lireIa("LENTE")).isEmpty());
            assertThat(ms).as("S1 abandonné après 2 s").isLessThan(2_900);
        }
    }

    /* ================================================================== S2 · notification M2 (§10.2) */

    @Nested
    class CertificationS2 {

        private final DemandeM2 demande = new DemandeM2("INC-2026-0001", "IA-1", "CERT-1", ClasseRisqueIa.ELEVE,
                Gravite.GRAVE, "CHU_TETOUAN", Instant.parse("2026-12-01T10:00:00Z"), "Résumé");

        @Test
        void envoiNominalAvecIdempotenceEtCorpsSnakeCase() {
            distant.stubFor(post("/api/v1/certification/incidents").willReturn(aResponse().withStatus(202)
                    .withHeader("Content-Type", "application/json").withBody("{\"reference_s2\":\"DOS-CERT-2026-081\"}")));
            assertThat(s2.envoyerIncident(demande).referenceS2()).isEqualTo("DOS-CERT-2026-081");
            distant.verify(postRequestedFor(urlPathEqualTo("/api/v1/certification/incidents"))
                    .withHeader("Idempotency-Key", equalTo("INC-2026-0001"))
                    .withHeader("Authorization", equalTo("Bearer jeton-1"))
                    .withRequestBody(matchingJsonPath("$.incident_id", equalTo("INC-2026-0001")))
                    .withRequestBody(matchingJsonPath("$.classe_risque", equalTo("ELEVE"))));
        }

        @Test
        void quatreCentUnRenouvelleLeJetonUneFois() {
            distant.stubFor(post("/api/v1/certification/incidents").inScenario("401").whenScenarioStateIs(Scenario.STARTED)
                    .willReturn(aResponse().withStatus(401)).willSetStateTo("jeton-renouvele"));
            distant.stubFor(post("/api/v1/certification/incidents").inScenario("401").whenScenarioStateIs("jeton-renouvele")
                    .willReturn(okJson("{\"reference_s2\":\"DOS-CERT-2026-082\"}")));
            assertThat(s2.envoyerIncident(demande).referenceS2()).isEqualTo("DOS-CERT-2026-082");
            distant.verify(2, postRequestedFor(urlPathEqualTo("/oauth2/token")));
        }

        @Test
        void refusPanneDelaiEtReponseInvalide() {
            for (var reponse : List.of(aResponse().withStatus(500), aResponse().withStatus(404),
                    aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER), okJson("{}"),
                    okJson("{\"reference_s2\":\"x\"}").withFixedDelay(3_000))) {
                distant.stubFor(post("/api/v1/certification/incidents").willReturn(reponse));
                assertThatThrownBy(() -> s2.envoyerIncident(demande)).isInstanceOf(ApiException.class)
                        .extracting(e -> ((ApiException) e).getCode()).isEqualTo(CodeErreur.S2_INDISPONIBLE);
            }
            distant.stubFor(post("/api/v1/certification/incidents").willReturn(aResponse().withStatus(401)));
            assertThatThrownBy(() -> s2.envoyerIncident(demande)).isInstanceOf(ApiException.class);
        }
    }

    /* ================================================================== S4 · enquête M4 FHIR (§10.3) */

    @Nested
    class AuditS4 {

        private final Instant fin = Instant.parse("2026-12-01T00:00:00Z");
        private final Instant debut = fin.minus(Duration.ofDays(5));

        private static String bundle(String suivant, int nombre) {
            StringBuilder entrees = new StringBuilder();
            for (int k = 0; k < nombre; k++) {
                entrees.append(k == 0 ? "" : ",").append("""
                        {"resource":{"resourceType":"AuditEvent","recorded":"2026-11-28T08:0%d:00Z","action":"R",
                         "agent":[{"network":{"address":"10.0.0.%d"}}],"entity":[{"what":{"reference":"Patient/%d"}}],
                         "source":{"site":"CHU_TETOUAN"}}}""".formatted(k, k, k));
            }
            String lien = suivant == null ? "[]" : "[{\"relation\":\"next\",\"url\":\"" + suivant + "\"}]";
            return "{\"resourceType\":\"Bundle\",\"link\":" + lien + ",\"entry\":[" + entrees + "]}";
        }

        @Test
        void paginationSuivieEtConversion() {
            distant.stubFor(get(urlPathEqualTo("/fhir/v1/mdp/AuditEvent")).withQueryParam("agent", equalTo("1042"))
                    .willReturn(okJson(bundle(distant.baseUrl() + "/fhir/v1/mdp/AuditEvent/page2", 3))));
            distant.stubFor(get("/fhir/v1/mdp/AuditEvent/page2").willReturn(okJson(bundle(null, 2))));

            List<AccesM4> acces = s4.rechercherAcces("1042", debut, fin);

            assertThat(acces).hasSize(5);
            assertThat(acces.getFirst().dossierRef()).isEqualTo("Patient/0");
            distant.verify(getRequestedFor(urlPathEqualTo("/fhir/v1/mdp/AuditEvent"))
                    .withQueryParam("_count", equalTo("100")).withHeader("Authorization", equalTo("Bearer jeton-1")));
        }

        /** Forme réelle de ms-mdp-clinique : lien next relatif, page suivante par _page. */
        @Test
        void lienSuivantRelatifDeS4() {
            distant.stubFor(get(urlPathEqualTo("/fhir/v1/mdp/AuditEvent")).withQueryParam("agent", equalTo("1042"))
                    .withQueryParam("_count", equalTo("100"))
                    .willReturn(okJson(bundle("/fhir/v1/mdp/AuditEvent?_count=100&_page=1&agent=1042", 3))));
            distant.stubFor(get(urlPathEqualTo("/fhir/v1/mdp/AuditEvent")).withQueryParam("_page", equalTo("1"))
                    .willReturn(okJson(bundle(null, 2))));

            assertThat(s4.rechercherAcces("1042", debut, fin)).hasSize(5);
            distant.verify(getRequestedFor(urlPathEqualTo("/fhir/v1/mdp/AuditEvent")).withQueryParam("_page", equalTo("1")));
        }

        /** Non-régression : un lien next déjà encodé (%3A, %2B) ne doit pas être ré-encodé (%253A, %252B). */
        @Test
        void lienSuivantDejaEncodeNestPasDoubleEncode() {
            String suivantEncode = "/fhir/v1/mdp/AuditEvent?_count=100&_page=1&agent=1042"
                    + "&date=ge2026-11-28T08%3A00%3A00%2B01%3A00&date=le2026-12-03T08%3A00%3A00Z";
            distant.stubFor(get(urlPathEqualTo("/fhir/v1/mdp/AuditEvent"))
                    .withQueryParam("agent", equalTo("1042"))
                    .withQueryParam("_page", absent())
                    .willReturn(okJson(bundle(suivantEncode, 3))));
            distant.stubFor(get(urlEqualTo(suivantEncode))
                    .willReturn(okJson(bundle(null, 2))));

            assertThat(s4.rechercherAcces("1042", debut, fin)).hasSize(5);
            distant.verify(getRequestedFor(urlEqualTo(suivantEncode)));
        }

        @Test
        void erreursPassageresReessayees() {
            distant.stubFor(get(urlPathEqualTo("/fhir/v1/mdp/AuditEvent")).inScenario("s4").whenScenarioStateIs(Scenario.STARTED)
                    .willReturn(aResponse().withStatus(503)).willSetStateTo("401"));
            distant.stubFor(get(urlPathEqualTo("/fhir/v1/mdp/AuditEvent")).inScenario("s4").whenScenarioStateIs("401")
                    .willReturn(aResponse().withStatus(401)).willSetStateTo("ok"));
            distant.stubFor(get(urlPathEqualTo("/fhir/v1/mdp/AuditEvent")).inScenario("s4").whenScenarioStateIs("ok")
                    .willReturn(okJson(bundle(null, 1))));
            assertThat(s4.rechercherAcces("1042", debut, fin)).hasSize(1);
            distant.verify(2, postRequestedFor(urlPathEqualTo("/oauth2/token")));
        }

        @Test
        void delaiDepasseDonne504EtErreurDefinitiveDonne502() {
            distant.stubFor(get(urlPathEqualTo("/fhir/v1/mdp/AuditEvent")).willReturn(okJson(bundle(null, 1)).withFixedDelay(2_000)));
            assertThatThrownBy(() -> s4.rechercherAcces("1042", debut, fin)).isInstanceOf(ApiException.class)
                    .extracting(e -> ((ApiException) e).getCode()).isEqualTo(CodeErreur.AUDIT_INDISPONIBLE);

            distant.stubFor(get(urlPathEqualTo("/fhir/v1/mdp/AuditEvent")).willReturn(aResponse().withStatus(404)));
            assertThatThrownBy(() -> s4.rechercherAcces("1042", debut, fin)).isInstanceOf(ApiException.class)
                    .extracting(e -> ((ApiException) e).getCode()).isEqualTo(CodeErreur.AUDIT_ERREUR);

            distant.stubFor(get(urlPathEqualTo("/fhir/v1/mdp/AuditEvent")).willReturn(okJson("{\"resourceType\":\"OperationOutcome\"}")));
            assertThatThrownBy(() -> s4.rechercherAcces("1042", debut, fin)).isInstanceOf(ApiException.class)
                    .extracting(e -> ((ApiException) e).getCode()).isEqualTo(CodeErreur.AUDIT_ERREUR);
        }
    }

    /* ================================================================== G1 · comptes (D23) */

    @Nested
    class ComptesG1 {

        /** Réponse de G1 (AnalysteCertResponse, DeclarantHopitalResponse…) : le compte est imbriqué. */
        private static String compte(String id, String prenom, String nom, String role) {
            return """
                    {"compte":{"id":%s,"nom":"%s","prenom":"%s","cin":"AB1","email":"x@y.ma","roles":["%s"],
                    "statut_compte":"ACTIF"},"matricule_cert":"M-1"}""".formatted(id, nom, prenom, role);
        }

        @Test
        void analysteLuSurLaRouteDeSonRoleEt404() {
            distant.stubFor(get("/api/v1/ins/comptes/analystes-cert/2215").willReturn(okJson(compte("2215", "Sara", "Alami", "ANALYSTE_CERT"))));
            distant.stubFor(get("/api/v1/ins/comptes/analystes-cert/9999").willReturn(aResponse().withStatus(404)));

            var compte = g1.lireCompte("2215", "ANALYSTE_CERT").orElseThrow();
            assertThat(compte.uid()).isEqualTo("2215");
            assertThat(compte.nomAffiche()).isEqualTo("Sara Alami");
            assertThat(compte.aLeRole("ANALYSTE_CERT")).isTrue();
            assertThat(g1.lireCompte("9999", "ANALYSTE_CERT")).isEmpty();
            assertThat(g1.lireCompte("pas-un-id", "ANALYSTE_CERT")).as("uid non numérique : aucun appel").isEmpty();
            distant.verify(postRequestedFor(urlPathEqualTo("/oauth2/token")).withRequestBody(containing("scope=comptes.lecture")));
            distant.verify(0, getRequestedFor(urlPathMatching(".*/pas-un-id")));
        }

        @Test
        void referentChercheSurLesRoutesDeG1JusquAuPremierTrouve() {
            distant.stubFor(get(urlPathMatching("/api/v1/ins/comptes/[a-z-]+/3120")).willReturn(aResponse().withStatus(404)));
            distant.stubFor(get("/api/v1/ins/comptes/admins-pharmacie/3120").willReturn(okJson(compte("3120", "Leila", "Tazi", "ADMIN_PHARMACIE"))));

            var compte = g1.lireCompte("3120").orElseThrow();
            assertThat(compte.aLeRole("ADMIN_PHARMACIE")).isTrue();
            distant.verify(getRequestedFor(urlPathEqualTo("/api/v1/ins/comptes/analystes-cert/3120")));
            distant.verify(0, getRequestedFor(urlPathEqualTo("/api/v1/ins/comptes/pharmaciens/3120")));

            distant.stubFor(get(urlPathMatching("/api/v1/ins/comptes/[a-z-]+/4000")).willReturn(aResponse().withStatus(404)));
            assertThat(g1.lireCompte("4000")).isEmpty();
            distant.verify(12, getRequestedFor(urlPathMatching("/api/v1/ins/comptes/[a-z-]+/4000")));
        }

        @Test
        void listeDesAnalystesSurToutesLesPagesSansLesInactifs() {
            distant.stubFor(get(urlPathEqualTo("/api/v1/ins/comptes/analystes-cert")).withQueryParam("page", equalTo("0"))
                    .willReturn(okJson("""
                            {"content":[%s,{"compte":{"id":2218,"nom":"Off","prenom":"A","roles":["ANALYSTE_CERT"],"statut_compte":"INACTIF"}}],
                             "page":0,"size":100,"total_elements":3,"total_pages":2}""".formatted(compte("2210", "Salma", "Benali", "ANALYSTE_CERT")))));
            distant.stubFor(get(urlPathEqualTo("/api/v1/ins/comptes/analystes-cert")).withQueryParam("page", equalTo("1"))
                    .willReturn(okJson("""
                            {"content":[%s],"page":1,"size":100,"total_elements":3,"total_pages":2}""".formatted(compte("2215", "Sara", "Alami", "ANALYSTE_CERT")))));

            assertThat(g1.listerAnalystes()).extracting(c -> c.uid()).containsExactly("2210", "2215");
        }

        @Test
        void panneApresUneNouvelleTentativeDonne502() {
            distant.stubFor(get("/api/v1/ins/comptes/analystes-cert/2215").willReturn(aResponse().withStatus(500)));
            assertThatThrownBy(() -> g1.lireCompte("2215", "ANALYSTE_CERT")).isInstanceOf(ApiException.class)
                    .extracting(e -> ((ApiException) e).getCode()).isEqualTo(CodeErreur.IDENTITE_INDISPONIBLE);
            distant.verify(2, getRequestedFor(urlPathEqualTo("/api/v1/ins/comptes/analystes-cert/2215")));
        }
    }

    /* ================================================================== bout en bout, à travers l'API */

    @Nested
    class BoutEnBout {

        @Test
        void m2AcquitteParS2PuisEnAttenteSiS2EstArrete() throws Exception {
            distant.stubFor(get(urlPathMatching("/api/v1/ai-grc/ai-systems/.*")).willReturn(okJson("{\"classe_risque\":\"ELEVE\"}")));
            distant.stubFor(post("/api/v1/certification/incidents").willReturn(okJson("{\"reference_s2\":\"DOS-CERT-2026-090\"}")));
            String numero = declarer("INCIDENT_IA", "GRAVE", "IA-RADIO-01");
            qualifier(numero, "INCIDENT_IA", "GRAVE", "IA-RADIO-01");
            m2.envoyerEnAttente();
            JsonNode etat = lire("/incidents/" + numero + "/notifications-m2", "analyste").corps();
            assertThat(etat.get("statut").asText()).isEqualTo("ACQUITTE");
            assertThat(etat.get("reference_s2").asText()).isEqualTo("DOS-CERT-2026-090");

            distant.stubFor(post("/api/v1/certification/incidents").willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER)));
            String autre = declarer("INCIDENT_IA", "CRITIQUE", "IA-RADIO-01");
            qualifier(autre, "INCIDENT_IA", "CRITIQUE", "IA-RADIO-01");
            m2.envoyerEnAttente();
            JsonNode enAttente = lire("/incidents/" + autre + "/notifications-m2", "analyste").corps();
            assertThat(enAttente.get("statut").asText()).isEqualTo("EN_ATTENTE");
            assertThat(enAttente.get("tentatives").asInt()).isEqualTo(1);
            assertThat(statutDe(autre)).as("la qualification n'est pas annulée").isEqualTo("QUALIFIE");
        }

        @Test
        void enqueteM4SurS4Lent() throws Exception {
            distant.stubFor(get(urlPathEqualTo("/fhir/v1/mdp/AuditEvent")).willReturn(okJson("{}").withFixedDelay(2_000)));
            String numero = declarer("COMPTE_COMPROMIS", "GRAVE", null);
            qualifier(numero, "COMPTE_COMPROMIS", "GRAVE", null);
            Instant fin = horloge.instant();
            Reponse r = poster("/incidents/" + numero + "/audits", "analyste", Map.of("compte_uid", "1042",
                    "debut", fin.minus(Duration.ofDays(2)).toString(), "fin", fin.toString(), "motif", "Soupçon"));
            assertThat(r.statut()).isEqualTo(504);
            assertThat(r.code()).isEqualTo("AUDIT_INDISPONIBLE");
            assertThat(statutDe(numero)).isEqualTo("QUALIFIE");
        }

        @Test
        void assignationVerifieeChezG1() throws Exception {
            String numero = declarer("HAMECONNAGE", "MOYEN", null);
            distant.stubFor(get("/api/v1/ins/comptes/analystes-cert/7777").willReturn(aResponse().withStatus(404)));
            assertThat(poster("/incidents/" + numero + "/assignation", "analyste", Map.of("analyste_uid", "7777")).statut())
                    .isEqualTo(400);
            distant.stubFor(get("/api/v1/ins/comptes/analystes-cert/7777").willReturn(aResponse().withFixedDelay(3_500)));
            Reponse panne = poster("/incidents/" + numero + "/assignation", "analyste", Map.of("analyste_uid", "7777"));
            assertThat(panne.statut()).isEqualTo(502);
            assertThat(panne.code()).isEqualTo("IDENTITE_INDISPONIBLE");
        }
    }

    /* ================================================================== §17.3 · cas obligatoires (côté S3) */

    @Nested
    class CasObligatoires17_3 {

        private Map<String, Object> alerte() {
            Map<String, Object> a = new HashMap<>();
            a.put("source", "ms-ia-fraude");
            a.put("type", "COMPTE_COMPROMIS");
            a.put("gravite_estimee", "GRAVE");
            a.put("date_detection", horloge.instant().minusSeconds(60).toString());
            a.put("compte_uid", String.valueOf(50_000 + (int) (Math.random() * 40_000)));
            a.put("etablissement_id", "CHU_TETOUAN");
            a.put("cible", "FSE");
            a.put("description", "Rafale de FSE");
            a.put("references", List.of());
            return a;
        }

        @Test
        void accepte202EtMemeReponseAuRejeu() throws Exception {
            String cle = UUID.randomUUID().toString();
            String corps = json.writeValueAsString(alerte());
            var premiere = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                    .post(API + "/evenements").header("Authorization", "Bearer source").header("Idempotency-Key", cle)
                    .contentType("application/json").content(corps)).andReturn().getResponse();
            var rejeu = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                    .post(API + "/evenements").header("Authorization", "Bearer source").header("Idempotency-Key", cle)
                    .contentType("application/json").content(corps)).andReturn().getResponse();
            assertThat(premiere.getStatus()).isEqualTo(202);
            assertThat(rejeu.getStatus()).isEqualTo(202);
            assertThat(rejeu.getContentAsString()).isEqualTo(premiere.getContentAsString());
        }

        @Test
        void champManquant400() throws Exception {
            Map<String, Object> a = alerte();
            a.remove("type");
            Reponse r = poster("/evenements", "source", a);
            assertThat(r.statut()).isEqualTo(400);
            assertThat(r.code()).isEqualTo("VALIDATION_ERROR");
        }

        @Test
        void typeNonAutorisePourLaSource403() throws Exception {
            Map<String, Object> a = alerte();
            a.put("type", "EXPORT_ANORMAL");
            assertThat(poster("/evenements", "source", a).statut()).isEqualTo(403);
        }

        @Test
        void s3NAppelleAucunServiceExternePourRecevoirUneAlerte() throws Exception {
            assertThat(poster("/evenements", "source", alerte()).statut()).isEqualTo(202);
            assertThat(distant.getAllServeEvents()).as("la porte commune ne dépend ni de G1, ni de S1, S2, S4").isEmpty();
        }
    }
}
