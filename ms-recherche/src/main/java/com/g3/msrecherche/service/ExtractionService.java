package com.g3.msrecherche.service;

import com.g3.msrecherche.config.RechercheProperties;
import com.g3.msrecherche.dto.extraction.ExtractionHistoriqueResponse;
import com.g3.msrecherche.dto.extraction.ExtractionResponse;
import com.g3.msrecherche.dto.perimetre.Domaine;
import com.g3.msrecherche.dto.perimetre.PerimetreRecherche;
import com.g3.msrecherche.dto.perimetre.Region;
import com.g3.msrecherche.entity.Extraction;
import com.g3.msrecherche.entity.StatutProjet;
import com.g3.msrecherche.exception.BusinessException;
import com.g3.msrecherche.repository.EntrepotOmopRepository;
import com.g3.msrecherche.repository.ExtractionRepository;
import com.g3.msrecherche.requete.RequeteOmop;
import com.g3.msrecherche.requete.RequeteOmopBuilder;
import org.springframework.stereotype.Service;

import java.sql.Date;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Extraction des données d'un projet accepté, selon son périmètre validé par le comité.
 * Responsable : Personne 2 (reprise de la Personne 3).
 * <p>
 * Conditions, vérifiées dans cet ordre :
 * <ol>
 *   <li>le projet existe (404) et appartient au chercheur connecté (403) ;</li>
 *   <li>son périmètre structuré est renseigné (409) ;</li>
 *   <li>il est {@code ACCEPTE} (409) ;</li>
 *   <li>le domaine demandé fait partie du périmètre (409).</li>
 * </ol>
 * Le périmètre appliqué est toujours celui enregistré en base, jamais une valeur envoyée par le client.
 * Chaque extraction est enregistrée dans la table {@code extraction}.
 * <p>
 * Audit : à brancher quand AuditService (Personne 3) sera prêt.
 * Pas de {@code @Transactional} sur la classe : la requête sur l'entrepôt ne doit pas garder de connexion
 * à recherche_db ouverte ; l'enregistrement de l'historique a sa propre transaction (repository).
 */
@Service
public class ExtractionService {

    private final AccesProjet accesProjet;
    private final RequeteOmopBuilder requeteOmopBuilder;
    private final EntrepotOmopRepository entrepotOmopRepository;
    private final ExtractionRepository extractionRepository;
    private final AuditService auditService;
    private final int limiteLignes;

    public ExtractionService(AccesProjet accesProjet, RequeteOmopBuilder requeteOmopBuilder,
                             EntrepotOmopRepository entrepotOmopRepository,
                             ExtractionRepository extractionRepository, RechercheProperties properties,
                             AuditService auditService) {
        this.accesProjet = accesProjet;
        this.requeteOmopBuilder = requeteOmopBuilder;
        this.entrepotOmopRepository = entrepotOmopRepository;
        this.extractionRepository = extractionRepository;
        this.auditService = auditService;
        this.limiteLignes = properties.entrepot().limiteLignes();
    }

    /**
     * @param chercheurId "sub" du JWT ; seul le chercheur du projet peut extraire (le comité ne peut pas)
     */
    public ExtractionResponse extraire(Long projetId, Domaine domaine, String chercheurId) {
        AccesProjet.ProjetAutorise acces = accesProjet.verifier(projetId, chercheurId, false);
        PerimetreRecherche perimetre = acces.perimetre();
        if (acces.projet().getStatut() != StatutProjet.ACCEPTE) {
            throw new BusinessException("Extraction impossible : le projet " + projetId
                    + " n'est pas accepté par le comité (statut " + acces.projet().getStatut() + ")");
        }
        if (!perimetre.domaines().contains(domaine)) {
            throw new BusinessException("Le domaine " + domaine + " ne fait pas partie du périmètre validé "
                    + "(domaines autorisés : " + perimetre.domaines() + ")");
        }

        RequeteOmop requete = requeteOmopBuilder.extraction(perimetre, domaine, limiteLignes);
        List<Map<String, Object>> brutes = entrepotOmopRepository.lignes(requete.sql(), requete.parametres());
        boolean tronquee = brutes.size() > limiteLignes;
        List<Map<String, Object>> lignes = new ArrayList<>();
        for (Map<String, Object> brute : tronquee ? brutes.subList(0, limiteLignes) : brutes) {
            lignes.add(normaliser(brute));
        }

        Extraction extraction = new Extraction();
        extraction.setProjetId(projetId);
        extraction.setChercheurId(chercheurId);
        extraction.setDomaine(domaine);
        extraction.setNbLignes(lignes.size());
        extraction.setTronquee(tronquee);
        extraction.setPerimetre(perimetre);
        extraction = extractionRepository.save(extraction);
        auditService.tracer(chercheurId, "CHERCHEUR", "EXTRACTION_DONNEES", "projet:" + projetId,
                "domaine=" + domaine + ";nbLignes=" + lignes.size() + ";tronquee=" + tronquee);

        return new ExtractionResponse(extraction.getId(), projetId, domaine, requeteOmopBuilder.colonnes(domaine), lignes,
                lignes.size(), tronquee, limiteLignes, extraction.getDateExtraction());
    }

    /** Historique des extractions d'un projet : chercheur propriétaire ou comité. */
    public List<ExtractionHistoriqueResponse> historique(Long projetId, String utilisateurId, boolean membreComite) {
        accesProjet.verifierProjet(projetId, utilisateurId, membreComite);
        List<ExtractionHistoriqueResponse> historique = extractionRepository
                .findByProjetIdOrderByDateExtractionDesc(projetId).stream()
                .map(e -> new ExtractionHistoriqueResponse(e.getId(), e.getProjetId(), e.getChercheurId(),
                        e.getDomaine(), e.getNbLignes(), e.isTronquee(), e.getPerimetre(), e.getDateExtraction()))
                .toList();
        auditService.tracer(utilisateurId, membreComite ? "COMITE_RECHERCHE" : "CHERCHEUR",
                "CONSULTATION_HISTORIQUE_EXTRACTIONS", "projet:" + projetId, "nombre=" + historique.size());
        return historique;
    }

    /** Dates en LocalDate (« 2024-03-01 » en JSON), région en nom d'enum, ordre des colonnes conservé. */
    private static Map<String, Object> normaliser(Map<String, Object> brute) {
        Map<String, Object> ligne = new LinkedHashMap<>();
        brute.forEach((colonne, valeur) -> {
            if (valeur instanceof Date date) {
                valeur = date.toLocalDate();
            } else if (valeur instanceof Timestamp timestamp) {
                valeur = timestamp.toInstant();
            } else if ("region".equals(colonne) && valeur instanceof String code) {
                valeur = regionDepuisCode(code);
            }
            ligne.put(colonne, valeur);
        });
        return ligne;
    }

    private static String regionDepuisCode(String code) {
        for (Region region : Region.values()) {
            if (region.code().equalsIgnoreCase(code) || region.name().equalsIgnoreCase(code)) {
                return region.name();
            }
        }
        return code;
    }
}
