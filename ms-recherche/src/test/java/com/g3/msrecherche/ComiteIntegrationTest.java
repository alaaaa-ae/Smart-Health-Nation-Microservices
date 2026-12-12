package com.g3.msrecherche;

import com.g3.msrecherche.dto.comite.DecisionRequest;
import com.g3.msrecherche.entity.DecisionComite;
import com.g3.msrecherche.entity.Projet;
import com.g3.msrecherche.entity.StatutProjet;
import com.g3.msrecherche.entity.TypeDecision;
import com.g3.msrecherche.exception.BusinessException;
import com.g3.msrecherche.repository.DecisionComiteRepository;
import com.g3.msrecherche.repository.ProjetRepository;
import com.g3.msrecherche.service.ComiteService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Test d'intégration de l'espace Comité sur un vrai PostgreSQL (Testcontainers) :
 * migration Flyway, validation du schéma par Hibernate, sécurité, contrôleur, service et JPA.
 * Ignoré automatiquement si Docker n'est pas disponible.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = {
        "eureka.client.enabled=false",
        // le .env racine n'est pas lu : la base vient uniquement du conteneur
        "spring.config.import="
})
@AutoConfigureMockMvc
class ComiteIntegrationTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ProjetRepository projetRepository;

    @Autowired
    private DecisionComiteRepository decisionComiteRepository;

    @Autowired
    private ComiteService comiteService;

    @Autowired
    private org.springframework.jdbc.core.JdbcTemplate jdbc;

    @BeforeEach
    void viderLesTables() {
        decisionComiteRepository.deleteAll();
        projetRepository.deleteAll();
    }

    @Test
    void parcoursCompletListeDetailDecision() throws Exception {
        Long id = creerProjet("Diabète de type 2", StatutProjet.SOUMIS);

        // 1. La demande apparaît dans la liste des demandes à examiner
        mvc.perform(get("/api/v1/recherche/comite/demandes")
                        .param("statut", "SOUMIS", "EN_EVALUATION")
                        .with(membre("membre-1")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(id))
                .andExpect(jsonPath("$[0].statut").value("SOUMIS"));

        // 2. Ouvrir le détail la fait passer à EN_EVALUATION, en base
        mvc.perform(get("/api/v1/recherche/comite/demandes/{id}", id).with(membre("membre-1")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.statut").value("EN_EVALUATION"))
                .andExpect(jsonPath("$.decisions.length()").value(0));
        assertThat(statutEnBase(id)).isEqualTo(StatutProjet.EN_EVALUATION);

        // 3. Refus motivé : décision enregistrée avec le membre du JWT, statut REFUSE
        mvc.perform(patch("/api/v1/recherche/projects/{id}/decision", id)
                        .with(membre("membre-1"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"REFUSE\",\"commentaire\":\"  Périmètre trop large  \"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.decision").value("REFUSE"))
                .andExpect(jsonPath("$.membreComiteId").value("membre-1"))
                .andExpect(jsonPath("$.commentaire").value("Périmètre trop large"));
        assertThat(statutEnBase(id)).isEqualTo(StatutProjet.REFUSE);

        // 4. Le détail montre l'historique
        mvc.perform(get("/api/v1/recherche/comite/demandes/{id}", id).with(membre("membre-1")))
                .andExpect(jsonPath("$.statut").value("REFUSE"))
                .andExpect(jsonPath("$.decisions.length()").value(1))
                .andExpect(jsonPath("$.decisions[0].commentaire").value("Périmètre trop large"));

        // 5. Une seconde décision est refusée : 409
        mvc.perform(patch("/api/v1/recherche/projects/{id}/decision", id)
                        .with(membre("membre-2"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"ACCEPTE\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("BUSINESS_RULE"));
        assertThat(decisionComiteRepository.findByProjetIdOrderByDateDecisionDesc(id)).hasSize(1);
    }

    @Test
    void laListeEstFiltreeEtTrieeParLaBase() throws Exception {
        Long ancien = creerProjet("Projet ancien", StatutProjet.SOUMIS);
        Long recent = creerProjet("Projet récent", StatutProjet.EN_EVALUATION);
        creerProjet("Projet accepté", StatutProjet.ACCEPTE);

        mvc.perform(get("/api/v1/recherche/comite/demandes")
                        .param("statut", "SOUMIS", "EN_EVALUATION")
                        .with(membre("membre-1")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].id").value(ancien))
                .andExpect(jsonPath("$[1].id").value(recent));

        mvc.perform(get("/api/v1/recherche/comite/demandes").with(membre("membre-1")))
                .andExpect(jsonPath("$.length()").value(3));
    }

    @Test
    void deuxDecisionsSimultaneesNEnregistrentQuUneSeuleDecision() throws Exception {
        Long id = creerProjet("Projet disputé", StatutProjet.EN_EVALUATION);
        int membres = 2;
        CountDownLatch depart = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(membres);
        List<Future<String>> resultats = new ArrayList<>();

        try {
            for (int i = 0; i < membres; i++) {
                TypeDecision type = i == 0 ? TypeDecision.ACCEPTE : TypeDecision.REFUSE;
                String membre = "membre-" + i;
                Callable<String> tache = () -> {
                    depart.await();
                    try {
                        comiteService.enregistrerDecision(id, new DecisionRequest(type, "Avis de " + membre), membre);
                        return "OK";
                    } catch (BusinessException e) {
                        return "409";
                    }
                };
                resultats.add(pool.submit(tache));
            }
            depart.countDown(); // les deux membres valident au même instant

            List<String> issues = new ArrayList<>();
            for (Future<String> resultat : resultats) {
                issues.add(resultat.get(30, TimeUnit.SECONDS));
            }

            assertThat(issues).containsExactlyInAnyOrder("OK", "409");
        } finally {
            pool.shutdownNow();
        }

        List<DecisionComite> decisions = decisionComiteRepository.findByProjetIdOrderByDateDecisionDesc(id);
        assertThat(decisions).hasSize(1);
        StatutProjet attendu = decisions.get(0).getTypeDecision() == TypeDecision.ACCEPTE
                ? StatutProjet.ACCEPTE : StatutProjet.REFUSE;
        assertThat(statutEnBase(id)).isEqualTo(attendu);
    }

    @Test
    void leDetailRenvoieLePerimetreStructure() throws Exception {
        Long id = creerProjet("Projet avec périmètre", StatutProjet.EN_EVALUATION);
        mvc.perform(get("/api/v1/recherche/comite/demandes/{id}", id).with(membre("membre-1")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.perimetreStructure").isEmpty());

        jdbc.update("UPDATE recherche.projet SET perimetre_structure = ?::jsonb WHERE id = ?", """
                {"regions":["FES_MEKNES","TANGER_TETOUAN_AL_HOCEIMA"],"periode":{"debut":"2024-01-01","fin":"2024-12-31"},
                 "diagnostics":["http://snomed.info/sct|44054006"],"domaines":["CONDITION"]}
                """, id);

        mvc.perform(get("/api/v1/recherche/comite/demandes/{id}", id).with(membre("membre-1")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.perimetreStructure.regions.length()").value(2))
                .andExpect(jsonPath("$.perimetreStructure.periode.debut").value("2024-01-01"))
                .andExpect(jsonPath("$.perimetreStructure.diagnostics[0]").value("http://snomed.info/sct|44054006"))
                .andExpect(jsonPath("$.perimetreStructure.sexes").isEmpty());
    }

    private Long creerProjet(String titre, StatutProjet statut) {
        Projet projet = new Projet();
        projet.setTitre(titre);
        projet.setDescription("Description de " + titre);
        projet.setPerimetre("Toutes régions · 2020-2025");
        projet.setChercheurId("chercheur-1");
        projet.setStatut(statut);
        return projetRepository.saveAndFlush(projet).getId();
    }

    private StatutProjet statutEnBase(Long id) {
        return projetRepository.findById(id).orElseThrow().getStatut();
    }

    private static RequestPostProcessor membre(String sub) {
        return jwt().jwt(token -> token.subject(sub))
                .authorities(new SimpleGrantedAuthority("ROLE_COMITE_RECHERCHE"));
    }
}
