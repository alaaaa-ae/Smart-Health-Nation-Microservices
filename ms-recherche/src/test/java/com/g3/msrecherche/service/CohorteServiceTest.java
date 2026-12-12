package com.g3.msrecherche.service;

import com.g3.msrecherche.dto.cohorte.Effectif;
import com.g3.msrecherche.dto.cohorte.StatistiquesCohorteResponse;
import com.g3.msrecherche.entity.StatutProjet;
import com.g3.msrecherche.repository.EntrepotOmopRepository;
import com.g3.msrecherche.requete.RequeteOmopBuilder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CohorteServiceTest {

    @Mock
    private AccesProjet accesProjet;

    @Mock
    private EntrepotOmopRepository entrepot;

    @Mock
    private AuditService auditService;

    private CohorteService service() {
        return new CohorteService(accesProjet, new RequeteOmopBuilder(), entrepot, auditService);
    }

    /** Ligne GROUPING SETS : 0 = regroupé sur la colonne, 1 = non. */
    private static Map<String, Object> ligne(String region, Integer sexe, String tranche, long effectif) {
        Map<String, Object> ligne = new HashMap<>();
        ligne.put("region", region);
        ligne.put("gender_concept_id", sexe);
        ligne.put("tranche_age", tranche);
        ligne.put("effectif", effectif);
        ligne.put("g_region", region == null ? 1 : 0);
        ligne.put("g_sexe", sexe == null ? 1 : 0);
        ligne.put("g_tranche", tranche == null ? 1 : 0);
        return ligne;
    }

    @Test
    void lesLignesDeLEntrepotSontRegroupeesParCritere() {
        when(accesProjet.verifier(1L, "chercheur-1", false)).thenReturn(new AccesProjet.ProjetAutorise(
                AccesProjetTest.projet(1L, "chercheur-1", StatutProjet.SOUMIS), AccesProjetTest.PERIMETRE));
        when(entrepot.lignes(anyString(), any())).thenReturn(List.of(
                ligne(null, null, null, 7),
                ligne("fes", null, null, 4),
                ligne("rabat", null, null, 3),
                ligne(null, 8507, null, 2),
                ligne(null, 8532, null, 5),
                ligne(null, null, "40-44", 7)));

        StatistiquesCohorteResponse stats = service().statistiques(1L, "chercheur-1", false);

        assertThat(stats.total()).isEqualTo(7);
        assertThat(stats.parRegion()).containsExactly(
                new Effectif("FES_MEKNES", 4), new Effectif("RABAT_SALE_KENITRA", 3));
        assertThat(stats.parSexe()).containsExactly(new Effectif("HOMME", 2), new Effectif("FEMME", 5));
        assertThat(stats.parTrancheAge()).containsExactly(new Effectif("40-44", 7));
        assertThat(stats.perimetre()).isEqualTo(AccesProjetTest.PERIMETRE);
        org.mockito.Mockito.verify(auditService).tracer("chercheur-1", "CHERCHEUR",
                "CONSULTATION_STATISTIQUES_COHORTE", "projet:1", "effectifTotal=7");
    }

    @Test
    void petitsEffectifsNonMasques() {
        when(accesProjet.verifier(1L, "chercheur-1", false)).thenReturn(new AccesProjet.ProjetAutorise(
                AccesProjetTest.projet(1L, "chercheur-1", StatutProjet.SOUMIS), AccesProjetTest.PERIMETRE));
        when(entrepot.lignes(anyString(), any())).thenReturn(List.of(
                ligne(null, null, null, 2), ligne("fes", null, null, 2)));

        assertThat(service().statistiques(1L, "chercheur-1", false).parRegion())
                .containsExactly(new Effectif("FES_MEKNES", 2));
    }

    @Test
    void sansAccesLEntrepotNEstPasInterroge() {
        when(accesProjet.verifier(1L, "chercheur-2", false)).thenThrow(new AccessDeniedException("refus"));

        assertThatThrownBy(() -> service().statistiques(1L, "chercheur-2", false))
                .isInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(entrepot);
    }
}
