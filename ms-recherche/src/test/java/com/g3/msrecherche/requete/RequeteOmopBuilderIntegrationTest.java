package com.g3.msrecherche.requete;

import com.g3.msrecherche.dto.perimetre.Domaine;
import com.g3.msrecherche.dto.perimetre.PerimetreRecherche;
import com.g3.msrecherche.dto.perimetre.Periode;
import com.g3.msrecherche.dto.perimetre.Region;
import com.g3.msrecherche.dto.perimetre.Sexe;
import com.g3.msrecherche.entrepot.EntrepotOmopTestContainer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Le SQL généré s'exécute sur le vrai schéma de l'entrepôt, avec le rôle ms_recherche_ro, et sélectionne
 * les bons patients. Comme dans l'entrepôt réel, person_id est le même dans toutes les régions : le patient 1
 * est suivi à Fès et à Rabat (il ne compte qu'une fois dans les effectifs).
 */
@Testcontainers(disabledWithoutDocker = true)
class RequeteOmopBuilderIntegrationTest {

    private static final String DIABETE = "http://snomed.info/sct|44054006";
    private static final String ASTHME = "http://snomed.info/sct|195967001";
    private static final String HBA1C = "http://loinc.org|4548-4";

    @Container
    static final PostgreSQLContainer<?> ENTREPOT = EntrepotOmopTestContainer.creer();

    private static NamedParameterJdbcTemplate lectureSeule;
    private final RequeteOmopBuilder builder = new RequeteOmopBuilder();

    @BeforeAll
    static void donnees() {
        JdbcTemplate admin = new JdbcTemplate(new DriverManagerDataSource(
                ENTREPOT.getJdbcUrl(), ENTREPOT.getUsername(), ENTREPOT.getPassword()));
        // Patient 1 (femme 40-44, diabétique) : suivi à Fès ET à Rabat
        personne(admin, "region_fes", 1, 8532, "40-44");
        visite(admin, "region_fes", 1, "2024-03-01T10:00:00Z");
        diagnostic(admin, "region_fes", 1, DIABETE, "2024-03-01T10:00:00Z");
        diagnostic(admin, "region_fes", 1, ASTHME, "2024-04-01T10:00:00Z");
        personne(admin, "region_rabat", 1, 8532, "40-44");
        visite(admin, "region_rabat", 1, "2024-07-01T10:00:00Z");
        diagnostic(admin, "region_rabat", 1, DIABETE, "2024-07-01T10:00:00Z");
        // Fès : 2 = homme 40-44, visite seule ; 3 = diabète en 2019 seulement
        personne(admin, "region_fes", 2, 8507, "40-44");
        visite(admin, "region_fes", 2, "2024-05-01T10:00:00Z");
        personne(admin, "region_fes", 3, 8532, "70-74");
        diagnostic(admin, "region_fes", 3, DIABETE, "2019-01-01T10:00:00Z");
        // Rabat : 4 = homme 45-49 diabétique le 31/12/2024 (dernier jour inclus), avec une HbA1c
        personne(admin, "region_rabat", 4, 8507, "45-49");
        visite(admin, "region_rabat", 4, "2024-12-31T10:00:00Z");
        diagnostic(admin, "region_rabat", 4, DIABETE, "2024-12-31T10:00:00Z");
        admin.update("INSERT INTO region_rabat.measurement (person_id, measurement_source_value, measurement_datetime, "
                + "value_as_number, unit_source_value) VALUES (4, ?, '2024-12-31T10:00:00Z', 7.2, '%')", HBA1C);
        admin.update("INSERT INTO region_rabat.measurement (person_id, measurement_source_value, measurement_datetime, "
                + "value_as_number) VALUES (4, 'http://loinc.org|2160-0', '2024-12-31T10:00:00Z', 1.1)");
        // Fuseau du Maroc (UTC+1) : 5 = asthme le 01/01/2024 à 00h30 au Maroc (31/12/2023 23h30 UTC) : inclus ;
        // 6 = asthme le 01/01/2025 à 00h30 au Maroc (31/12/2024 23h30 UTC) : exclu
        personne(admin, "region_fes", 5, 8507, "20-24");
        diagnostic(admin, "region_fes", 5, ASTHME, "2023-12-31T23:30:00Z");
        personne(admin, "region_fes", 6, 8507, "20-24");
        diagnostic(admin, "region_fes", 6, ASTHME, "2024-12-31T23:30:00Z");
        // Tanger : diabétique, mais région non demandée
        personne(admin, "region_tanger", 7, 8532, "40-44");
        diagnostic(admin, "region_tanger", 7, DIABETE, "2024-06-01T10:00:00Z");

        lectureSeule = new NamedParameterJdbcTemplate(new DriverManagerDataSource(
                ENTREPOT.getJdbcUrl(), "ms_recherche_ro", EntrepotOmopTestContainer.MOT_DE_PASSE_RO));
    }

    private static PerimetreRecherche perimetre(Set<Sexe> sexes, Set<String> diagnostics, Set<String> mesures) {
        return new PerimetreRecherche(Set.of(Region.FES_MEKNES, Region.RABAT_SALE_KENITRA),
                new Periode(LocalDate.of(2024, 1, 1), LocalDate.of(2024, 12, 31)),
                sexes, Set.of(), diagnostics, mesures, Set.of(), Set.of(Domaine.values()));
    }

    private long compter(PerimetreRecherche perimetre) {
        RequeteOmop requete = builder.comptage(perimetre);
        return lectureSeule.queryForObject(requete.sql(), requete.parametres(), Long.class);
    }

    private List<Map<String, Object>> extraire(PerimetreRecherche perimetre, Domaine domaine, int limite) {
        RequeteOmop requete = builder.extraction(perimetre, domaine, limite);
        return lectureSeule.queryForList(requete.sql(), requete.parametres());
    }

    @Test
    void laCohorteSuitLesDiagnosticsLaPeriodeEtLesRegions() {
        // Patients 1 (compté une seule fois malgré Fès et Rabat) et 4 ; pas 3 (2019), pas 7 (Tanger)
        assertThat(compter(perimetre(Set.of(), Set.of(DIABETE), Set.of()))).isEqualTo(2);
        assertThat(compter(perimetre(Set.of(Sexe.FEMME), Set.of(DIABETE), Set.of()))).isEqualTo(1);
    }

    @Test
    void sansDiagnosticLaCohorteEstLesPatientsAvecUneVisite() {
        // Patients 1, 2 et 4 (le patient 1 a une visite dans deux régions)
        assertThat(compter(perimetre(Set.of(), Set.of(), Set.of()))).isEqualTo(3);
    }

    @Test
    void laPeriodeSuitLaDateLocaleDuMaroc() {
        // Asthme : patient 1 (avril) et patient 5 (1er janvier 00h30 au Maroc) ; pas le patient 6 (1er janvier 2025)
        assertThat(compter(perimetre(Set.of(), Set.of(ASTHME), Set.of()))).isEqualTo(2);
    }

    @Test
    void lExtractionGardeLesLignesDeChaqueRegion() {
        List<Map<String, Object>> diagnostics = extraire(perimetre(Set.of(), Set.of(DIABETE), Set.of()),
                Domaine.CONDITION, 100);

        // Seulement les codes demandés (pas l'asthme), les deux régions du patient 1, rien de Tanger
        assertThat(diagnostics).extracting(l -> l.get("region") + "/" + l.get("person_id"))
                .containsExactly("fes/1", "rabat/1", "rabat/4");
        assertThat(diagnostics).allSatisfy(l -> assertThat(l.get("condition_source_value")).isEqualTo(DIABETE));
    }

    @Test
    void lesMesuresSontRestreintesAuxCodesDemandes() {
        List<Map<String, Object>> mesures = extraire(perimetre(Set.of(), Set.of(DIABETE), Set.of(HBA1C)),
                Domaine.MEASUREMENT, 100);

        assertThat(mesures).singleElement().satisfies(l -> {
            assertThat(l.keySet()).containsExactly("region", "measurement_id", "person_id",
                    "measurement_source_value", "measurement_date", "value_as_number", "unit_source_value");
            assertThat(l.get("measurement_source_value")).isEqualTo(HBA1C);
            assertThat(l.get("measurement_date")).hasToString("2024-12-31");
        });
    }

    @Test
    void lExtractionDesMedicamentsDistinguePrescritEtDelivre() {
        PerimetreRecherche perimetre = perimetre(Set.of(), Set.of(DIABETE), Set.of());
        JdbcTemplate admin = new JdbcTemplate(new DriverManagerDataSource(
                ENTREPOT.getJdbcUrl(), ENTREPOT.getUsername(), ENTREPOT.getPassword()));
        admin.update("INSERT INTO region_rabat.drug_exposure (person_id, drug_source_value, drug_type_concept_id, "
                + "drug_exposure_start_datetime, days_supply) VALUES (4, 'metformine', 32838, '2024-12-31T10:00:00Z', 30)");
        admin.update("INSERT INTO region_rabat.drug_exposure (person_id, drug_source_value, drug_type_concept_id, "
                + "drug_exposure_start_datetime, days_supply, quantity) "
                + "VALUES (4, 'metformine', 32825, '2024-12-31T15:00:00Z', 30, 60)");

        List<Map<String, Object>> medicaments = extraire(perimetre, Domaine.DRUG, 100);

        assertThat(medicaments).extracting(l -> l.get("drug_type_concept_id")).containsExactly(32838, 32825);
        assertThat(medicaments.get(0).keySet()).noneMatch(c -> c.endsWith("_datetime"));
    }

    @Test
    void laLimiteRenvoieUneLigneDePlus() {
        assertThat(extraire(perimetre(Set.of(), Set.of(), Set.of()), Domaine.PERSON, 1)).hasSize(2);
    }

    @Test
    void lesStatistiquesComptentLesPatientsDistincts() {
        RequeteOmop requete = builder.statistiques(perimetre(Set.of(), Set.of(DIABETE), Set.of()));
        List<Map<String, Object>> lignes = lectureSeule.queryForList(requete.sql(), requete.parametres());

        // Total 2 patients, mais Fès 1 + Rabat 2 = 3 : on ne somme jamais les régions
        assertThat(lignes.get(0)).containsEntry("effectif", 2L).containsEntry("region", null);
        assertThat(lignes).filteredOn(l -> l.get("region") != null)
                .extracting(l -> l.get("region") + "=" + l.get("effectif"))
                .containsExactly("fes=1", "rabat=2");
        assertThat(lignes).filteredOn(l -> l.get("gender_concept_id") != null)
                .extracting(l -> l.get("gender_concept_id") + "=" + l.get("effectif"))
                .containsExactly("8507=1", "8532=1");
    }

    @Test
    void uneValeurMalveillanteNeRenvoieRien() {
        assertThat(compter(perimetre(Set.of(), Set.of("x' OR '1'='1"), Set.of()))).isZero();
    }

    private static void personne(JdbcTemplate admin, String region, long id, int sexe, String tranche) {
        admin.update("INSERT INTO " + region + ".person (person_id, person_source_value, gender_concept_id, tranche_age)"
                + " VALUES (?, ?, ?, ?)", id, region + "-P" + id, sexe, tranche);
    }

    private static void visite(JdbcTemplate admin, String region, long personId, String instantUtc) {
        admin.update("INSERT INTO " + region + ".visit_occurrence (person_id, visit_start_datetime) "
                + "VALUES (?, ?::timestamptz)", personId, instantUtc);
    }

    private static void diagnostic(JdbcTemplate admin, String region, long personId, String code, String instantUtc) {
        admin.update("INSERT INTO " + region + ".condition_occurrence (person_id, condition_source_value, "
                + "condition_start_datetime) VALUES (?, ?, ?::timestamptz)", personId, code, instantUtc);
    }
}
