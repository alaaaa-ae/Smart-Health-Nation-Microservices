package com.g3.msrecherche.requete;

import com.g3.msrecherche.dto.perimetre.Domaine;
import com.g3.msrecherche.dto.perimetre.PerimetreRecherche;
import com.g3.msrecherche.dto.perimetre.Periode;
import com.g3.msrecherche.dto.perimetre.Region;
import com.g3.msrecherche.dto.perimetre.Sexe;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Construction du SQL : liste fermée de vues/colonnes, valeurs uniquement en paramètres. */
class RequeteOmopBuilderTest {

    private static final String DIABETE = "http://snomed.info/sct|44054006";

    private final RequeteOmopBuilder builder = new RequeteOmopBuilder();

    private static PerimetreRecherche perimetre(Set<Sexe> sexes, Set<String> tranches, Set<String> diagnostics) {
        return new PerimetreRecherche(Set.of(Region.FES_MEKNES, Region.RABAT_SALE_KENITRA),
                new Periode(LocalDate.of(2024, 1, 1), LocalDate.of(2024, 12, 31)),
                sexes, tranches, diagnostics, Set.of("http://loinc.org|4548-4"), Set.of(),
                Set.of(Domaine.PERSON, Domaine.CONDITION, Domaine.MEASUREMENT));
    }

    @Test
    void lesValeursSontDesParametresJamaisDuTexteSql() {
        RequeteOmop requete = builder.comptage(perimetre(Set.of(Sexe.FEMME), Set.of("40-44"), Set.of(DIABETE)));

        assertThat(requete.sql()).contains(":regions", ":sexes", ":tranches", ":diagnostics", ":debut", ":finExclue")
                .doesNotContain("fes", "rabat", "8532", "40-44", "snomed", "2024");
        assertThat(requete.parametres().getValue("regions")).isEqualTo(List.of("fes", "rabat"));
        assertThat(requete.parametres().getValue("sexes")).isEqualTo(List.of(8532));
        assertThat(requete.parametres().getValue("diagnostics")).isEqualTo(List.of(DIABETE));
    }

    @Test
    void laPeriodeInclutLeDernierJour() {
        RequeteOmop requete = builder.comptage(perimetre(Set.of(), Set.of(), Set.of()));

        assertThat(requete.parametres().getValue("debut")).isEqualTo(LocalDate.of(2024, 1, 1));
        assertThat(requete.parametres().getValue("finExclue")).isEqualTo(LocalDate.of(2025, 1, 1));
        assertThat(requete.sql()).contains("e.visit_start_date >= :debut").doesNotContain("_datetime");
    }

    @Test
    void lesFiltresFacultatifsVidesSontOmis() {
        RequeteOmop requete = builder.comptage(perimetre(Set.of(), Set.of(), Set.of()));

        assertThat(requete.sql()).doesNotContain(":sexes", ":tranches", ":diagnostics")
                .contains("recherche_vues.v_visit");
        assertThat(requete.parametres().hasValue("sexes")).isFalse();
    }

    @Test
    void sansDiagnosticLaCohorteReposeSurLesVisitesSinonSurLesDiagnostics() {
        assertThat(builder.comptage(perimetre(Set.of(), Set.of(), Set.of())).sql())
                .contains("v_visit").doesNotContain("v_condition");
        assertThat(builder.comptage(perimetre(Set.of(), Set.of(), Set.of(DIABETE))).sql())
                .contains("v_condition").doesNotContain("v_visit");
    }

    @Test
    void uneValeurMalveillanteResteUnParametre() {
        String injection = "x') OR 1=1; DROP TABLE region_fes.person; --";
        RequeteOmop requete = builder.comptage(perimetre(Set.of(), Set.of(injection), Set.of(injection)));

        assertThat(requete.sql()).doesNotContain("DROP", "OR 1=1");
        assertThat(requete.parametres().getValue("tranches")).isEqualTo(List.of(injection));
    }

    @Test
    void lExtractionNeSelectionneQueLesColonnesDuContrat() {
        RequeteOmop requete = builder.extraction(perimetre(Set.of(), Set.of(), Set.of()), Domaine.MEASUREMENT, 100);

        assertThat(requete.sql())
                .contains("SELECT t.region, t.measurement_id, t.person_id, t.measurement_source_value, "
                        + "t.measurement_date, t.value_as_number, t.unit_source_value")
                .contains("WHERE t.measurement_date >= :debut AND t.measurement_date < :finExclue")
                .contains("FROM recherche_vues.v_measurement t")
                .contains("t.measurement_source_value IN (:codesDomaine)")
                .contains("ORDER BY t.region, t.person_id, t.measurement_id")
                .endsWith("LIMIT :limite")
                .doesNotContain("*");
        assertThat(requete.parametres().getValue("codesDomaine")).isEqualTo(List.of("http://loinc.org|4548-4"));
    }

    @Test
    void laLimiteDemandeUneLigneDePlusPourDetecterLaTroncature() {
        RequeteOmop requete = builder.extraction(perimetre(Set.of(), Set.of(), Set.of()), Domaine.PERSON, 100);

        assertThat(requete.parametres().getValue("limite")).isEqualTo(101);
        assertThat(requete.sql()).doesNotContain(":debut AND t.");
    }

    @Test
    void sansCodeLeDomaineNEstPasFiltreParCode() {
        RequeteOmop requete = builder.extraction(perimetre(Set.of(), Set.of(), Set.of()), Domaine.CONDITION, 10);

        assertThat(requete.sql()).doesNotContain(":codesDomaine");
    }

    @Test
    void unDomaineHorsPerimetreEstRefuse() {
        assertThatThrownBy(() -> builder.extraction(perimetre(Set.of(), Set.of(), Set.of()), Domaine.DRUG, 10))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("DRUG");
    }

    @Test
    void lesStatistiquesRegroupentParRegionSexeEtTranche() {
        assertThat(builder.statistiques(perimetre(Set.of(), Set.of(), Set.of())).sql())
                .contains("GROUPING SETS ((), (p.region), (p.gender_concept_id), (p.tranche_age))")
                .contains("count(DISTINCT p.person_id) AS effectif");
    }

    @Test
    void leComptageCompteLesPatientsDistinctsToutesRegionsConfondues() {
        assertThat(builder.comptage(perimetre(Set.of(), Set.of(), Set.of())).sql())
                .endsWith("SELECT count(DISTINCT person_id) FROM cohorte");
    }

    @Test
    void aucuneColonneExtraiteNeDonneLHeureExacte() {
        for (Domaine domaine : Domaine.values()) {
            assertThat(builder.colonnes(domaine)).noneMatch(c -> c.endsWith("_datetime"));
        }
        assertThat(builder.colonnes(Domaine.DRUG)).contains("drug_type_concept_id", "days_supply");
    }
}
