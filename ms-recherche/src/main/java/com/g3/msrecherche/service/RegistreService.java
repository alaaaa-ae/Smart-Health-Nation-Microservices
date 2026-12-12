package com.g3.msrecherche.service;

import com.g3.msrecherche.dto.CohortStatsResponse;
import com.g3.msrecherche.dto.RegistryResponse;
import com.g3.msrecherche.dto.perimetre.PerimetreRecherche;
import com.g3.msrecherche.exception.ResourceNotFoundException;
import com.g3.msrecherche.repository.EntrepotOmopRepository;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Consultation agrégée du registre à partir des codes SNOMED exposés par la vue v_condition.
 */
@Service
public class RegistreService {

    private static final Pattern CODE_SNOMED = Pattern.compile(
            "^" + Pattern.quote(PerimetreRecherche.PREFIXE_SNOMED) + "\\d{6,18}$");

    private final EntrepotOmopRepository entrepotOmopRepository;
    private final AuditService auditService;

    public RegistreService(EntrepotOmopRepository entrepotOmopRepository, AuditService auditService) {
        this.entrepotOmopRepository = entrepotOmopRepository;
        this.auditService = auditService;
    }

    public RegistryResponse consulterRegistre(String pathology, Authentication authentication) {
        if (pathology == null || !CODE_SNOMED.matcher(pathology.strip()).matches()) {
            throw new IllegalArgumentException("Un code SNOMED CT valide est requis.");
        }
        String code = pathology.strip();
        auditService.tracer(authentication, "CONSULTATION_REGISTRE", "registres", "codeSNOMED=" + code);

        List<Map<String, Object>> lignes = entrepotOmopRepository.lignes("""
                SELECT region, count(DISTINCT person_id) AS effectif, GROUPING(region) AS g_region
                FROM recherche_vues.v_condition
                WHERE condition_source_value = :pathology
                GROUP BY GROUPING SETS ((), (region))
                ORDER BY g_region DESC, region
                """, new MapSqlParameterSource("pathology", code));

        // person_id est le même dans toutes les régions : le total est calculé par l'entrepôt en patients
        // distincts (ligne g_region = 1), jamais en additionnant les régions.
        List<CohortStatsResponse.Aggregate> indicateurs = new ArrayList<>();
        long total = 0;
        for (Map<String, Object> ligne : lignes) {
            long effectif = ((Number) ligne.get("effectif")).longValue();
            if (((Number) ligne.get("g_region")).intValue() == 1) {
                total = effectif;
            } else {
                indicateurs.add(new CohortStatsResponse.Aggregate(
                        "Région " + ((String) ligne.get("region")).toUpperCase(), effectif, "personnes"));
            }
        }
        if (indicateurs.isEmpty()) {
            throw new ResourceNotFoundException("Aucun registre trouvé pour ce code SNOMED CT.");
        }
        indicateurs.add(0, new CohortStatsResponse.Aggregate("Effectif total", total, "personnes"));

        return new RegistryResponse(code, code,
                "Effectifs agrégés par région pour ce code SNOMED CT. Un patient suivi dans plusieurs régions "
                        + "compte dans chacune mais une seule fois dans le total.", indicateurs);
    }
}
