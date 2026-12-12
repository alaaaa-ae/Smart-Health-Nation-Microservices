package com.g3.msrecherche.dto.cohorte;

/**
 * Nombre de patients pour une valeur d'un critère.
 *
 * @param valeur région (FES…), sexe (HOMME, FEMME, AUTRE) ou tranche d'âge (40-44…)
 */
public record Effectif(String valeur, long effectif) {
}
