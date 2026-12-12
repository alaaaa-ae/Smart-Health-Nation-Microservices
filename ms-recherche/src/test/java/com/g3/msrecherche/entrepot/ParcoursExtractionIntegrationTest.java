package com.g3.msrecherche.entrepot;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Parcours complet sur deux vrais PostgreSQL (recherche_db + entrepôt initialisé avec les scripts de
 * ms-entrepot-omop), à travers l'API HTTP et la sécurité :
 * périmètre → statistiques (comité) → extraction refusée tant que le projet n'est pas accepté → décision du comité
 * → extraction JSON et CSV par le chercheur → historique. Limite d'extraction réduite à 1 ligne pour tester la
 * troncature.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = {
        "eureka.client.enabled=false",
        "spring.config.import=",
        "recherche.entrepot.limite-lignes=1"
})
@AutoConfigureMockMvc
class ParcoursExtractionIntegrationTest {

    private static final String DIABETE = "http://snomed.info/sct|44054006";
    private static final String HBA1C = "http://loinc.org|4548-4";
    private static final String API = "/api/v1/recherche";

    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> RECHERCHE = new PostgreSQLContainer<>("postgres:16");

    @Container
    static final PostgreSQLContainer<?> ENTREPOT = EntrepotOmopTestContainer.creer();

    @DynamicPropertySource
    static void entrepot(DynamicPropertyRegistry registry) {
        EntrepotOmopTestContainer.enregistrer(registry, ENTREPOT);
    }

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    /**
     * Fès : 2 diabétiques en 2024 (dont une femme) ; Rabat : 1 diabétique avec HbA1c ; Tanger : hors périmètre.
     * person_id est le même dans toutes les régions : chaque patient a ici un identifiant différent.
     */
    @BeforeAll
    static void donneesEntrepot() {
        JdbcTemplate admin = new JdbcTemplate(new DriverManagerDataSource(
                ENTREPOT.getJdbcUrl(), ENTREPOT.getUsername(), ENTREPOT.getPassword()));
        patient(admin, "region_fes", 1, 8532, "40-44", "2024-03-01");
        patient(admin, "region_fes", 2, 8507, "45-49", "2024-06-01");
        patient(admin, "region_rabat", 3, 8507, "45-49", "2024-09-01");
        patient(admin, "region_tanger", 4, 8532, "40-44", "2024-09-01");
        admin.update("INSERT INTO region_rabat.measurement (person_id, measurement_source_value, measurement_datetime, "
                + "value_as_number, unit_source_value) VALUES (3, ?, '2024-09-01T10:00:00Z', 7.2, '%')", HBA1C);
    }

    private static void patient(JdbcTemplate admin, String region, long id, int sexe, String tranche, String jour) {
        admin.update("INSERT INTO " + region + ".person (person_id, person_source_value, gender_concept_id, tranche_age)"
                + " VALUES (?, ?, ?, ?)", id, region + "-P" + id, sexe, tranche);
        admin.update("INSERT INTO " + region + ".condition_occurrence (person_id, condition_source_value, "
                + "condition_start_datetime) VALUES (?, ?, ?::date + time '10:00' AT TIME ZONE 'UTC')", id, DIABETE, jour);
    }

    private Long projetSoumis(String chercheurId) {
        return jdbc.queryForObject("""
                INSERT INTO recherche.projet (titre, description, perimetre, perimetre_structure, chercheur_id, statut)
                VALUES ('Diabète de type 2', 'Étude des complications', 'Fès et Rabat, 2024', ?::jsonb, ?, 'SOUMIS')
                RETURNING id
                """, Long.class, """
                {"regions":["FES_MEKNES","RABAT_SALE_KENITRA"],"periode":{"debut":"2024-01-01","fin":"2024-12-31"},
                 "diagnostics":["%s"],"mesures":["%s"],"domaines":["PERSON","MEASUREMENT"]}
                """.formatted(DIABETE, HBA1C), chercheurId);
    }

    private static RequestPostProcessor utilisateur(String sub, String role) {
        return jwt().jwt(token -> token.subject(sub)).authorities(new SimpleGrantedAuthority("ROLE_" + role));
    }

    private static RequestPostProcessor chercheur() {
        return utilisateur("chercheur-1", "CHERCHEUR");
    }

    private static RequestPostProcessor comite() {
        return utilisateur("membre-1", "COMITE_RECHERCHE");
    }

    private org.springframework.test.web.servlet.ResultActions extraire(Long id, String domaine, String format,
                                                                         RequestPostProcessor qui) throws Exception {
        return mvc.perform(post(API + "/projects/{id}/extractions", id).param("format", format)
                .contentType(MediaType.APPLICATION_JSON).content("{\"domaine\":\"" + domaine + "\"}").with(qui));
    }

    @Test
    void parcoursCompletDuPerimetreALExtraction() throws Exception {
        Long id = projetSoumis("chercheur-1");

        // 1. Le comité voit le périmètre et les effectifs de la cohorte (Tanger exclu)
        mvc.perform(get(API + "/comite/demandes/{id}", id).with(comite()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.perimetreStructure.domaines.length()").value(2));
        mvc.perform(get(API + "/projects/{id}/cohort/stats", id).with(comite()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(3))
                .andExpect(jsonPath("$.parRegion[0].valeur").value("FES_MEKNES"))
                .andExpect(jsonPath("$.parRegion[0].effectif").value(2))
                .andExpect(jsonPath("$.parRegion[1].valeur").value("RABAT_SALE_KENITRA"))
                .andExpect(jsonPath("$.parRegion[1].effectif").value(1));

        // 2. Avant la décision, le chercheur ne peut pas extraire
        extraire(id, "PERSON", "JSON", chercheur())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(containsString("n'est pas accepté")));

        // 3. Le comité accepte le projet
        mvc.perform(patch(API + "/projects/{id}/decision", id).with(comite())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"decision\":\"ACCEPTE\"}"))
                .andExpect(status().isOk());

        // 4. Extraction JSON : limite d'une ligne → tronquée
        extraire(id, "PERSON", "JSON", chercheur())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.colonnes[0]").value("region"))
                .andExpect(jsonPath("$.lignes.length()").value(1))
                .andExpect(jsonPath("$.lignes[0].region").value("FES_MEKNES"))
                .andExpect(jsonPath("$.lignes[0].person_source_value").doesNotExist())
                .andExpect(jsonPath("$.tronquee").value(true));

        // 5. Extraction CSV des mesures : seule l'HbA1c de Rabat
        extraire(id, "MEASUREMENT", "CSV", chercheur())
                .andExpect(status().isOk())
                .andExpect(header().string("X-Extraction-Tronquee", "false"))
                .andExpect(content().string(containsString(
                        "region,measurement_id,person_id,measurement_source_value,measurement_date,"
                                + "value_as_number,unit_source_value\r\n")))
                .andExpect(content().string(containsString("RABAT_SALE_KENITRA,1,3," + HBA1C + ",2024-09-01,7.2,%")));

        // 6. Domaine hors périmètre, autre chercheur, comité : refusés
        extraire(id, "DRUG", "JSON", chercheur()).andExpect(status().isConflict());
        extraire(id, "PERSON", "JSON", utilisateur("chercheur-2", "CHERCHEUR")).andExpect(status().isForbidden());
        extraire(id, "PERSON", "JSON", comite()).andExpect(status().isForbidden());

        // 7. Historique : les 2 extractions réussies, la plus récente en premier, visibles par le comité
        mvc.perform(get(API + "/projects/{id}/extractions", id).with(comite()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].domaine").value("MEASUREMENT"))
                .andExpect(jsonPath("$[1].domaine").value("PERSON"))
                .andExpect(jsonPath("$[1].tronquee").value(true))
                .andExpect(jsonPath("$[1].perimetre.regions.length()").value(2));

        // La copie du périmètre est bien stockée en jsonb
        assertThat(jdbc.queryForObject("SELECT count(*) FROM recherche.extraction "
                + "WHERE projet_id = ? AND jsonb_exists(perimetre -> 'regions', 'FES_MEKNES')", Integer.class, id)).isEqualTo(2);
    }

    @Test
    void sansPerimetreStructureLesStatistiquesSontRefusees() throws Exception {
        Long id = jdbc.queryForObject("""
                INSERT INTO recherche.projet (titre, description, chercheur_id, statut)
                VALUES ('Sans périmètre', 'Description', 'chercheur-1', 'ACCEPTE') RETURNING id
                """, Long.class);

        mvc.perform(get(API + "/projects/{id}/cohort/stats", id).with(chercheur()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(containsString("périmètre structuré")));
        extraire(id, "PERSON", "JSON", chercheur()).andExpect(status().isConflict());
    }
}
