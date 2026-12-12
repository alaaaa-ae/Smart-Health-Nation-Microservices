package com.g3.msrecherche.controller;

import com.g3.msrecherche.config.CorsConfig;
import com.g3.msrecherche.config.RechercheProperties;
import com.g3.msrecherche.config.SecurityConfig;
import com.g3.msrecherche.dto.projet.CreerProjetRequest;
import com.g3.msrecherche.dto.projet.PageResponse;
import com.g3.msrecherche.dto.projet.ProjetDetailResponse;
import com.g3.msrecherche.dto.projet.ProjetResumeResponse;
import com.g3.msrecherche.dto.projet.StatistiquesProjetResponse;
import com.g3.msrecherche.dto.perimetre.Region;
import com.g3.msrecherche.entity.StatutProjet;
import com.g3.msrecherche.exception.BusinessException;
import com.g3.msrecherche.exception.GlobalExceptionHandler;
import com.g3.msrecherche.exception.ResourceNotFoundException;
import com.g3.msrecherche.security.CurrentUser;
import com.g3.msrecherche.service.ProjetService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(ProjetController.class)
@Import({SecurityConfig.class, CorsConfig.class, GlobalExceptionHandler.class, CurrentUser.class})
@EnableConfigurationProperties(RechercheProperties.class)
class ProjetControllerTest {

    private static final String URL = "/api/v1/recherche/projects";

    private static final String CORPS_VALIDE = """
            {
              "titre": "Diabète de type 2",
              "description": "Étude des complications",
              "objectif": "Réduire les amputations",
              "perimetre": "Région Rabat, 2020-2025",
              "perimetreStructure": {
                "regions": ["RABAT_SALE_KENITRA"],
                "periode": {"debut": "2020-01-01", "fin": "2025-12-31"},
                "sexes": [],
                "tranchesAge": ["40-44"],
                "diagnostics": ["http://snomed.info/sct|44054006"],
                "mesures": [],
                "medicaments": [],
                "domaines": ["PERSON"]
              }
            }
            """;

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private ProjetService service;

    private static RequestPostProcessor chercheur(String sub) {
        return jwt().jwt(token -> token.subject(sub)).authorities(new SimpleGrantedAuthority("ROLE_CHERCHEUR"));
    }

    private static RequestPostProcessor role(String role) {
        return jwt().jwt(token -> token.subject("user-test"))
                .authorities(new SimpleGrantedAuthority("ROLE_" + role));
    }

    private static ProjetDetailResponse detail(StatutProjet statut) {
        return new ProjetDetailResponse(1L, "Diabète de type 2", "Étude des complications", "Réduire les amputations",
                "Région Rabat, 2020-2025", null, statut,
                Instant.parse("2026-12-01T10:00:00Z"), Instant.parse("2026-12-01T10:00:00Z"), List.of());
    }

    // ---------- POST /projects ----------

    @Test
    void leChercheurDeposeUnProjetAuStatutSoumis() throws Exception {
        when(service.creerProjet(any(), eq("chercheur-1"))).thenReturn(detail(StatutProjet.SOUMIS));

        mvc.perform(post(URL).with(chercheur("chercheur-1"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(CORPS_VALIDE))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(1))
                .andExpect(jsonPath("$.statut").value("SOUMIS"));

        ArgumentCaptor<CreerProjetRequest> captor = ArgumentCaptor.forClass(CreerProjetRequest.class);
        verify(service).creerProjet(captor.capture(), eq("chercheur-1"));
        assertThat(captor.getValue().titre()).isEqualTo("Diabète de type 2");
        assertThat(captor.getValue().perimetreStructure().regions()).containsExactly(Region.RABAT_SALE_KENITRA);
    }

    @Test
    void unStatutEnvoyeParLeClientEstIgnore() throws Exception {
        when(service.creerProjet(any(), eq("chercheur-1"))).thenReturn(detail(StatutProjet.SOUMIS));

        // le corps contient un "statut" que le DTO n'expose pas : il est ignoré, le serveur impose SOUMIS
        mvc.perform(post(URL).with(chercheur("chercheur-1"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"titre\":\"T\",\"description\":\"D\",\"statut\":\"ACCEPTE\","
                                + "\"perimetreStructure\":{\"regions\":[\"FES_MEKNES\"],"
                                + "\"periode\":{\"debut\":\"2020-01-01\",\"fin\":\"2021-01-01\"},"
                                + "\"domaines\":[\"PERSON\"]}}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.statut").value("SOUMIS"));
    }

    @Test
    void unPerimetreInvalideDonne400() throws Exception {
        // aucune région : @NotEmpty du périmètre structurel échoue
        mvc.perform(post(URL).with(chercheur("chercheur-1"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"titre\":\"T\",\"description\":\"D\","
                                + "\"perimetreStructure\":{\"regions\":[],"
                                + "\"periode\":{\"debut\":\"2020-01-01\",\"fin\":\"2021-01-01\"},"
                                + "\"domaines\":[\"PERSON\"]}}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION"));

        verifyNoInteractions(service);
    }

    @Test
    void unTitreVideDonne400() throws Exception {
        mvc.perform(post(URL).with(chercheur("chercheur-1"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"titre\":\"  \",\"description\":\"D\","
                                + "\"perimetreStructure\":{\"regions\":[\"FES_MEKNES\"],"
                                + "\"periode\":{\"debut\":\"2020-01-01\",\"fin\":\"2021-01-01\"},"
                                + "\"domaines\":[\"PERSON\"]}}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION"));

        verifyNoInteractions(service);
    }

    // ---------- GET /projects ----------

    @Test
    void leChercheurListeSesProjetsAvecFiltreEtPagination() throws Exception {
        when(service.listerMesProjets("chercheur-1", StatutProjet.SOUMIS, 2, 5))
                .thenReturn(new PageResponse<>(List.of(new ProjetResumeResponse(
                        3L, "Asthme", StatutProjet.SOUMIS, Instant.parse("2026-12-02T10:00:00Z"))), 2, 5, 7, 2));

        mvc.perform(get(URL).with(chercheur("chercheur-1"))
                        .param("statut", "SOUMIS").param("page", "2").param("taille", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(2))
                .andExpect(jsonPath("$.total").value(7))
                .andExpect(jsonPath("$.contenu[0].id").value(3))
                .andExpect(jsonPath("$.contenu[0].statut").value("SOUMIS"));

        verify(service).listerMesProjets("chercheur-1", StatutProjet.SOUMIS, 2, 5);
    }

    @Test
    void unStatutInconnuDansLeFiltreDonne400() throws Exception {
        mvc.perform(get(URL).with(chercheur("chercheur-1")).param("statut", "INCONNU"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION"));

        verifyNoInteractions(service);
    }

    // ---------- GET /projects/stats ----------

    @Test
    void lAccueilDonneLesCompteursParStatut() throws Exception {
        when(service.statistiques("chercheur-1")).thenReturn(new StatistiquesProjetResponse(
                Map.of(StatutProjet.SOUMIS, 2L, StatutProjet.ACCEPTE, 1L), List.of()));

        mvc.perform(get(URL + "/stats").with(chercheur("chercheur-1")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.parStatut.SOUMIS").value(2))
                .andExpect(jsonPath("$.parStatut.ACCEPTE").value(1));
    }

    // ---------- GET /projects/{id} ----------

    @Test
    void leDetailDunAutreChercheurDonne404() throws Exception {
        when(service.getProjet(5L, "chercheur-1"))
                .thenThrow(new ResourceNotFoundException("Projet 5 introuvable"));

        mvc.perform(get(URL + "/5").with(chercheur("chercheur-1")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    void leChercheurConsulteLeDetailDeSonProjet() throws Exception {
        when(service.getProjet(5L, "chercheur-1")).thenReturn(detail(StatutProjet.EN_EVALUATION));

        mvc.perform(get(URL + "/5").with(chercheur("chercheur-1")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(1))
                .andExpect(jsonPath("$.statut").value("EN_EVALUATION"));
    }

    // ---------- PUT /projects/{id} ----------

    @Test
    void uneModificationHorsStatutSoumisDonne409() throws Exception {
        when(service.modifierProjet(eq(5L), any(), eq("chercheur-1")))
                .thenThrow(new BusinessException("Le périmètre du projet 5 n'est plus modifiable (statut ACCEPTE)"));

        mvc.perform(put(URL + "/5").with(chercheur("chercheur-1"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(CORPS_VALIDE))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("BUSINESS_RULE"));
    }

    // ---------- sécurité ----------

    @Test
    void unRoleNonChercheurEstRefuse() throws Exception {
        mvc.perform(get(URL).with(role("COMITE_RECHERCHE")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        verifyNoInteractions(service);
    }

    @Test
    void sansJetonLaRequeteEstRefusee() throws Exception {
        mvc.perform(get(URL)).andExpect(status().isUnauthorized());

        verifyNoInteractions(service);
    }
}
