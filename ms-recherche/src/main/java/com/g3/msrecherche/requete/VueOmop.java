package com.g3.msrecherche.requete;

import com.g3.msrecherche.dto.perimetre.Domaine;
import com.g3.msrecherche.dto.perimetre.PerimetreRecherche;

import java.util.List;
import java.util.Set;
import java.util.function.Function;

/**
 * Liste fermée des vues de l'entrepôt et de leurs colonnes (contrat recherche_vues, étape 12).
 * Seuls ces noms peuvent apparaître dans le SQL généré : ils ne viennent jamais de la requête HTTP.
 * <p>
 * Dates : uniquement les colonnes {@code *_date} (date locale du Maroc), jamais l'heure exacte ({@code *_datetime}).
 * DRUG : {@code drug_type_concept_id} distingue 32838 (prescrit) et 32825 (délivré en pharmacie) ; un médicament
 * prescrit puis délivré donne deux lignes.
 */
enum VueOmop {

    PERSON(Domaine.PERSON, "recherche_vues.v_person",
            List.of("region", "person_id", "gender_concept_id", "tranche_age"),
            null, null, null, null),

    VISIT(Domaine.VISIT, "recherche_vues.v_visit",
            List.of("region", "visit_occurrence_id", "person_id", "visit_concept_id",
                    "visit_start_date", "visit_end_date"),
            "visit_occurrence_id", "visit_start_date", null, null),

    CONDITION(Domaine.CONDITION, "recherche_vues.v_condition",
            List.of("region", "condition_occurrence_id", "person_id", "visit_occurrence_id",
                    "condition_source_value", "condition_start_date"),
            "condition_occurrence_id", "condition_start_date", "condition_source_value",
            PerimetreRecherche::diagnostics),

    MEASUREMENT(Domaine.MEASUREMENT, "recherche_vues.v_measurement",
            List.of("region", "measurement_id", "person_id", "measurement_source_value",
                    "measurement_date", "value_as_number", "unit_source_value"),
            "measurement_id", "measurement_date", "measurement_source_value",
            PerimetreRecherche::mesures),

    DRUG(Domaine.DRUG, "recherche_vues.v_drug",
            List.of("region", "drug_exposure_id", "person_id", "drug_source_value", "drug_type_concept_id",
                    "drug_exposure_start_date", "drug_exposure_end_date", "days_supply", "quantity"),
            "drug_exposure_id", "drug_exposure_start_date", "drug_source_value",
            PerimetreRecherche::medicaments);

    final Domaine domaine;
    final String vue;
    final List<String> colonnes;
    /** Identifiant de ligne (tri stable) ; null pour PERSON. */
    final String colonneId;
    /** Date locale de l'événement ({@code *_date}), filtrée sur la période ; null pour PERSON. */
    final String colonneDate;
    /** Code « système|code » ; null si la vue n'a pas de code filtrable. */
    final String colonneCode;
    /** Codes du périmètre qui filtrent cette vue ; null si aucun. */
    final Function<PerimetreRecherche, Set<String>> codes;

    VueOmop(Domaine domaine, String vue, List<String> colonnes, String colonneId, String colonneDate,
            String colonneCode, Function<PerimetreRecherche, Set<String>> codes) {
        this.domaine = domaine;
        this.vue = vue;
        this.colonnes = colonnes;
        this.colonneId = colonneId;
        this.colonneDate = colonneDate;
        this.colonneCode = colonneCode;
        this.codes = codes;
    }

    static VueOmop de(Domaine domaine) {
        for (VueOmop vue : values()) {
            if (vue.domaine == domaine) {
                return vue;
            }
        }
        throw new IllegalArgumentException("Domaine sans vue : " + domaine);
    }
}
