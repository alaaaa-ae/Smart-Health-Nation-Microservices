package com.g3.msrecherche.service;

import com.g3.msrecherche.dto.cohorte.Effectif;
import com.g3.msrecherche.dto.cohorte.StatistiquesCohorteResponse;
import com.g3.msrecherche.dto.perimetre.PerimetreRecherche;
import com.g3.msrecherche.dto.perimetre.Region;
import com.g3.msrecherche.dto.perimetre.Sexe;
import com.g3.msrecherche.repository.EntrepotOmopRepository;
import com.g3.msrecherche.requete.RequeteOmop;
import com.g3.msrecherche.requete.RequeteOmopBuilder;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Statistiques agrégées de la cohorte d'un projet (total, par région, sexe et tranche d'âge).
 * Responsable : Personne 2 (reprise de la Personne 3). Pas de masquage des petits effectifs.
 * <p>
 * Accessible au chercheur propriétaire du projet, quel que soit son statut (pour calibrer son périmètre),
 * et au comité (pour juger si le périmètre est proportionné).
 * <p>
 * Volontairement sans {@code @Transactional} : la requête sur l'entrepôt peut durer, inutile de garder
 * une connexion à recherche_db ouverte pendant ce temps.
 */
@Service
public class CohorteService {

    private final AccesProjet accesProjet;
    private final RequeteOmopBuilder requeteOmopBuilder;
    private final EntrepotOmopRepository entrepotOmopRepository;
    private final AuditService auditService;

    public CohorteService(AccesProjet accesProjet, RequeteOmopBuilder requeteOmopBuilder,
                          EntrepotOmopRepository entrepotOmopRepository, AuditService auditService) {
        this.accesProjet = accesProjet;
        this.requeteOmopBuilder = requeteOmopBuilder;
        this.entrepotOmopRepository = entrepotOmopRepository;
        this.auditService = auditService;
    }

    public StatistiquesCohorteResponse statistiques(Long projetId, String utilisateurId, boolean membreComite) {
        PerimetreRecherche perimetre = accesProjet.verifier(projetId, utilisateurId, membreComite).perimetre();
        RequeteOmop requete = requeteOmopBuilder.statistiques(perimetre);
        List<Map<String, Object>> lignes = entrepotOmopRepository.lignes(requete.sql(), requete.parametres());

        long total = 0;
        List<Effectif> parRegion = new ArrayList<>();
        List<Effectif> parSexe = new ArrayList<>();
        List<Effectif> parTranche = new ArrayList<>();
        for (Map<String, Object> ligne : lignes) {
            long effectif = ((Number) ligne.get("effectif")).longValue();
            boolean groupeRegion = regroupe(ligne, "g_region");
            boolean groupeSexe = regroupe(ligne, "g_sexe");
            boolean groupeTranche = regroupe(ligne, "g_tranche");
            if (!groupeRegion && !groupeSexe && !groupeTranche) {
                total = effectif;
            } else if (groupeRegion) {
                parRegion.add(new Effectif(region((String) ligne.get("region")), effectif));
            } else if (groupeSexe) {
                parSexe.add(new Effectif(sexe((Number) ligne.get("gender_concept_id")), effectif));
            } else {
                parTranche.add(new Effectif((String) ligne.get("tranche_age"), effectif));
            }
        }
        auditService.tracer(utilisateurId, membreComite ? "COMITE_RECHERCHE" : "CHERCHEUR",
                "CONSULTATION_STATISTIQUES_COHORTE", "projet:" + projetId, "effectifTotal=" + total);
        return new StatistiquesCohorteResponse(projetId, perimetre, total, parRegion, parSexe, parTranche, Instant.now());
    }

    /** GROUPING(col) = 0 si la ligne est regroupée sur cette colonne. */
    private static boolean regroupe(Map<String, Object> ligne, String colonne) {
        return ((Number) ligne.get(colonne)).intValue() == 0;
    }

    private static String region(String code) {
        for (Region region : Region.values()) {
            if (region.code().equalsIgnoreCase(code) || region.name().equalsIgnoreCase(code)) {
                return region.name();
            }
        }
        return code;
    }

    private static String sexe(Number conceptId) {
        for (Sexe sexe : Sexe.values()) {
            if (conceptId != null && sexe.conceptId() == conceptId.intValue()) {
                return sexe.name();
            }
        }
        return "AUTRE";
    }
}
