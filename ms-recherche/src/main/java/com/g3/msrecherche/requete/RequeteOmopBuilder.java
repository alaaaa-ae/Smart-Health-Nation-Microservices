package com.g3.msrecherche.requete;

import com.g3.msrecherche.dto.perimetre.Domaine;
import com.g3.msrecherche.dto.perimetre.PerimetreRecherche;
import com.g3.msrecherche.dto.perimetre.Region;
import com.g3.msrecherche.dto.perimetre.Sexe;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Traduit un périmètre validé en requêtes SQL sur les vues recherche_vues.
 * <p>
 * Règles de sécurité :
 * <ul>
 *   <li>vues et colonnes : uniquement celles de {@link VueOmop} (liste fermée, jamais issue de la requête HTTP) ;</li>
 *   <li>valeurs (régions, dates, codes…) : toujours en paramètres nommés, jamais concaténées au SQL ;</li>
 *   <li>extraction : toujours limitée en nombre de lignes.</li>
 * </ul>
 * Définition de la cohorte : patients des régions demandées, filtrés par sexe et tranche d'âge si précisés, ayant
 * dans la période <b>au moins un des diagnostics demandés</b> ; sans diagnostic demandé, <b>au moins une visite</b>.
 * <p>
 * person_id est le même dans toutes les régions (calculé depuis le pseudonyme) : un patient suivi dans deux régions
 * figure dans chacune. La CTE cohorte garde le couple (region, person_id) pour les jointures avec les vues, mais
 * les effectifs comptent les patients distincts ({@code count(DISTINCT person_id)}) : la somme des effectifs par
 * région peut donc dépasser le total.
 * <p>
 * Période : filtrée sur les colonnes {@code *_date} (date locale du Maroc, calculée par l'entrepôt), jamais sur
 * les {@code *_datetime} (heure exacte : risque de ré-identification, décalage de fuseau).
 */
@Component
public class RequeteOmopBuilder {

    /** Nombre de patients distincts de la cohorte (toutes régions confondues). */
    public RequeteOmop comptage(PerimetreRecherche perimetre) {
        MapSqlParameterSource parametres = new MapSqlParameterSource();
        String sql = cohorte(perimetre, parametres) + "SELECT count(DISTINCT person_id) FROM cohorte";
        return new RequeteOmop(sql, parametres);
    }

    /**
     * Effectifs de la cohorte en patients distincts : total, par région, par sexe et par tranche d'âge (une ligne
     * par groupe). Colonnes : region, gender_concept_id, tranche_age, effectif ; les colonnes non regroupées valent
     * null. Un patient suivi dans deux régions compte une fois dans le total et une fois dans chaque région.
     */
    public RequeteOmop statistiques(PerimetreRecherche perimetre) {
        MapSqlParameterSource parametres = new MapSqlParameterSource();
        String sql = cohorte(perimetre, parametres) + """
                SELECT p.region, p.gender_concept_id, p.tranche_age, count(DISTINCT p.person_id) AS effectif,
                       GROUPING(p.region) AS g_region,
                       GROUPING(p.gender_concept_id) AS g_sexe,
                       GROUPING(p.tranche_age) AS g_tranche
                FROM cohorte c
                JOIN recherche_vues.v_person p ON p.region = c.region AND p.person_id = c.person_id
                GROUP BY GROUPING SETS ((), (p.region), (p.gender_concept_id), (p.tranche_age))
                ORDER BY g_region DESC, g_sexe DESC, g_tranche DESC, p.region, p.gender_concept_id, p.tranche_age
                """;
        return new RequeteOmop(sql, parametres);
    }

    /**
     * Lignes d'un domaine pour les patients de la cohorte, dans la période, triées de façon stable.
     * Diagnostics, mesures et médicaments sont restreints aux codes demandés s'il y en a.
     *
     * @param limite nombre maximal de lignes voulu : la requête en renvoie au plus {@code limite + 1}
     *               pour savoir si le résultat a été tronqué
     */
    public RequeteOmop extraction(PerimetreRecherche perimetre, Domaine domaine, int limite) {
        if (!perimetre.domaines().contains(domaine)) {
            throw new IllegalArgumentException("Domaine non autorisé par le périmètre : " + domaine);
        }
        if (limite < 1) {
            throw new IllegalArgumentException("La limite doit être positive");
        }
        VueOmop vue = VueOmop.de(domaine);
        MapSqlParameterSource parametres = new MapSqlParameterSource();
        StringBuilder sql = new StringBuilder(cohorte(perimetre, parametres));

        String colonnes = vue.colonnes.stream().map(c -> "t." + c).collect(Collectors.joining(", "));
        sql.append("SELECT ").append(colonnes).append('\n')
                .append("FROM ").append(vue.vue).append(" t\n")
                .append("JOIN cohorte c ON c.region = t.region AND c.person_id = t.person_id\n");

        if (vue.colonneDate != null) {
            sql.append("WHERE t.").append(vue.colonneDate).append(" >= :debut AND t.")
                    .append(vue.colonneDate).append(" < :finExclue\n");
            if (vue.codes != null && !vue.codes.apply(perimetre).isEmpty()) {
                sql.append("  AND t.").append(vue.colonneCode).append(" IN (:codesDomaine)\n");
                parametres.addValue("codesDomaine", List.copyOf(vue.codes.apply(perimetre)));
            }
        }

        sql.append("ORDER BY t.region, t.person_id");
        if (vue.colonneId != null) {
            sql.append(", t.").append(vue.colonneId);
        }
        sql.append("\nLIMIT :limite");
        parametres.addValue("limite", limite + 1);
        return new RequeteOmop(sql.toString(), parametres);
    }

    /** Colonnes renvoyées par l'extraction d'un domaine, dans l'ordre (contrat des vues). */
    public List<String> colonnes(Domaine domaine) {
        return VueOmop.de(domaine).colonnes;
    }

    /** CTE "cohorte" (region, person_id) et ses paramètres. */
    private static String cohorte(PerimetreRecherche perimetre, MapSqlParameterSource parametres) {
        if (perimetre.regions().isEmpty()) {
            throw new IllegalArgumentException("Le périmètre doit contenir au moins une région");
        }
        parametres.addValue("regions", codes(perimetre.regions()));
        parametres.addValue("debut", perimetre.periode().debut());
        parametres.addValue("finExclue", perimetre.periode().fin().plusDays(1));

        StringBuilder sql = new StringBuilder("""
                WITH cohorte AS (
                    SELECT p.region, p.person_id
                    FROM recherche_vues.v_person p
                    WHERE p.region IN (:regions)
                """);
        if (!perimetre.sexes().isEmpty()) {
            sql.append("      AND p.gender_concept_id IN (:sexes)\n");
            parametres.addValue("sexes", perimetre.sexes().stream().map(Sexe::conceptId).toList());
        }
        if (!perimetre.tranchesAge().isEmpty()) {
            sql.append("      AND p.tranche_age IN (:tranches)\n");
            parametres.addValue("tranches", List.copyOf(perimetre.tranchesAge()));
        }
        if (!perimetre.diagnostics().isEmpty()) {
            sql.append("""
                          AND EXISTS (
                              SELECT 1 FROM recherche_vues.v_condition e
                              WHERE e.region = p.region AND e.person_id = p.person_id
                                AND e.condition_source_value IN (:diagnostics)
                                AND e.condition_start_date >= :debut AND e.condition_start_date < :finExclue)
                    """);
            parametres.addValue("diagnostics", List.copyOf(perimetre.diagnostics()));
        } else {
            sql.append("""
                          AND EXISTS (
                              SELECT 1 FROM recherche_vues.v_visit e
                              WHERE e.region = p.region AND e.person_id = p.person_id
                                AND e.visit_start_date >= :debut AND e.visit_start_date < :finExclue)
                    """);
        }
        sql.append(")\n");
        return sql.toString();
    }

    private static List<String> codes(Set<Region> regions) {
        return regions.stream().sorted().map(Region::code).toList();   // ordre stable (ordre de l'enum)
    }
}
