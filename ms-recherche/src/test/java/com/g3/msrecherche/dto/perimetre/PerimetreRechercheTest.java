package com.g3.msrecherche.dto.perimetre;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class PerimetreRechercheTest {

    private static ValidatorFactory factory;
    private static Validator validator;
    private static final ObjectMapper JSON = JsonMapper.builder().findAndAddModules().build();

    @BeforeAll
    static void setUp() {
        factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
    }

    @AfterAll
    static void tearDown() {
        factory.close();
    }

    private static PerimetreRecherche perimetre(Set<String> tranches, Set<String> diagnostics, Periode periode) {
        return new PerimetreRecherche(Set.of(Region.FES_MEKNES), periode, Set.of(Sexe.FEMME), tranches,
                diagnostics, Set.of("http://loinc.org|4548-4"),
                Set.of("http://www.nlm.nih.gov/research/umls/rxnorm|860975"), Set.of(Domaine.CONDITION));
    }

    private static Periode annee2024() {
        return new Periode(LocalDate.of(2024, 1, 1), LocalDate.of(2024, 12, 31));
    }

    private Set<String> champsInvalides(Object objet) {
        return validator.validate(objet).stream()
                .map(ConstraintViolation::getPropertyPath)
                .map(Object::toString)
                .collect(java.util.stream.Collectors.toSet());
    }

    @Test
    void perimetreCompletEstValide() {
        assertThat(validator.validate(perimetre(Set.of("40-44", "85+"),
                Set.of("http://snomed.info/sct|44054006"), annee2024()))).isEmpty();
    }

    @Test
    void listesFacultativesAbsentesDeviennentVides() throws Exception {
        PerimetreRecherche p = JSON.readValue("""
                {"regions":["RABAT_SALE_KENITRA"],"periode":{"debut":"2024-01-01","fin":"2024-12-31"},"domaines":["PERSON"]}
                """, PerimetreRecherche.class);
        assertThat(validator.validate(p)).isEmpty();
        assertThat(p.sexes()).isEmpty();
        assertThat(p.diagnostics()).isEmpty();
        assertThat(p.filtreSurCodes()).isFalse();
    }

    @Test
    void regionsEtDomainesObligatoires() {
        PerimetreRecherche p = new PerimetreRecherche(null, annee2024(), null, null, null, null, null, null);
        assertThat(champsInvalides(p)).contains("regions", "domaines");
    }

    @Test
    void periodeObligatoireEtOrdonnee() {
        assertThat(champsInvalides(perimetre(Set.of(), Set.of(), null))).contains("periode");
        Periode inversee = new Periode(LocalDate.of(2025, 1, 1), LocalDate.of(2024, 1, 1));
        assertThat(champsInvalides(perimetre(Set.of(), Set.of(), inversee))).contains("periode.ordonnee");
    }

    @Test
    void trancheAgeInconnueRefusee() {
        assertThat(champsInvalides(perimetre(Set.of("40-49"), Set.of(), annee2024())))
                .contains("tranchesAgeValides");
    }

    @Test
    void codeMalFormeOuInjectionRefuse() {
        assertThat(champsInvalides(perimetre(Set.of(), Set.of("I10"), annee2024())))
                .anyMatch(champ -> champ.startsWith("diagnostics"));
        assertThat(champsInvalides(perimetre(Set.of(),
                Set.of("http://snomed.info/sct|1' OR '1'='1"), annee2024())))
                .anyMatch(champ -> champ.startsWith("diagnostics"));
    }

    @Test
    void valeurInconnueDansUneListeFermeeRejeteeALaLecture() {
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> JSON.readValue("""
                        {"regions":["CASABLANCA"],"periode":{"debut":"2024-01-01","fin":"2024-12-31"},"domaines":["PERSON"]}
                        """, PerimetreRecherche.class))
                .isInstanceOf(com.fasterxml.jackson.databind.exc.InvalidFormatException.class);
    }

    @Test
    void allerRetourJsonSansChampsTechniques() throws Exception {
        PerimetreRecherche p = perimetre(Set.of("40-44"), Set.of("http://snomed.info/sct|44054006"), annee2024());
        String json = JSON.writeValueAsString(p);
        assertThat(json).doesNotContain("tranchesAgeValides", "ordonnee", "filtreSurCodes");
        assertThat(JSON.readValue(json, PerimetreRecherche.class)).isEqualTo(p);
    }

    @Test
    void tranchesAgeDeLEntrepot() {
        assertThat(PerimetreRecherche.TRANCHES_AGE).hasSize(18).startsWith("0-4").endsWith("85+").contains("80-84");
    }
}
