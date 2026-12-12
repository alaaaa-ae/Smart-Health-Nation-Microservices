package com.g3.msrecherche.dto.cohorte;

import com.g3.msrecherche.dto.perimetre.PerimetreRecherche;

import java.time.Instant;
import java.util.List;

/**
 * Effectifs de la cohorte d'un projet, calculés sur l'entrepôt à partir du périmètre structuré.
 * Pas de masquage des petits effectifs (décision d'équipe).
 */
public record StatistiquesCohorteResponse(
        Long projetId,
        PerimetreRecherche perimetre,
        long total,
        List<Effectif> parRegion,
        List<Effectif> parSexe,
        List<Effectif> parTrancheAge,
        Instant calculeLe) {
}
