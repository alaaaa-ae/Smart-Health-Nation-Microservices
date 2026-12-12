package com.g3.msrecherche.service;

import com.g3.msrecherche.config.RechercheProperties;
import com.g3.msrecherche.dto.extraction.ExtractionResponse;
import com.g3.msrecherche.dto.perimetre.Domaine;
import com.g3.msrecherche.entity.Extraction;
import com.g3.msrecherche.entity.StatutProjet;
import com.g3.msrecherche.exception.BusinessException;
import com.g3.msrecherche.repository.EntrepotOmopRepository;
import com.g3.msrecherche.repository.ExtractionRepository;
import com.g3.msrecherche.requete.RequeteOmopBuilder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ExtractionServiceTest {

    private static final int LIMITE = 2;

    @Mock
    private AccesProjet accesProjet;

    @Mock
    private EntrepotOmopRepository entrepot;

    @Mock
    private ExtractionRepository extractionRepository;

    @Mock
    private AuditService auditService;

    private ExtractionService service() {
        RechercheProperties properties = new RechercheProperties(
                new RechercheProperties.Entrepot(LIMITE), null);
        return new ExtractionService(accesProjet, new RequeteOmopBuilder(), entrepot, extractionRepository,
                properties, auditService);
    }

    private void projet(StatutProjet statut) {
        when(accesProjet.verifier(1L, "chercheur-1", false)).thenReturn(new AccesProjet.ProjetAutorise(
                AccesProjetTest.projet(1L, "chercheur-1", statut), AccesProjetTest.PERIMETRE));
    }

    private static Map<String, Object> personne(String region, long id) {
        Map<String, Object> ligne = new LinkedHashMap<>();
        ligne.put("region", region);
        ligne.put("person_id", id);
        ligne.put("gender_concept_id", 8532);
        ligne.put("tranche_age", "40-44");
        return ligne;
    }

    @ParameterizedTest
    @EnumSource(value = StatutProjet.class, names = {"SOUMIS", "EN_EVALUATION", "REFUSE"})
    void unProjetNonAccepteNePeutPasEtreExtrait(StatutProjet statut) {
        projet(statut);

        assertThatThrownBy(() -> service().extraire(1L, Domaine.PERSON, "chercheur-1"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("n'est pas accepté");
        verifyNoInteractions(entrepot, extractionRepository);
    }

    @Test
    void unDomaineHorsPerimetreEstRefuse() {
        projet(StatutProjet.ACCEPTE);   // le périmètre de test n'autorise que PERSON

        assertThatThrownBy(() -> service().extraire(1L, Domaine.DRUG, "chercheur-1"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("DRUG");
        verifyNoInteractions(entrepot);
    }

    @Test
    void leComiteNePeutPasExtraire() {
        // l'extraction vérifie toujours l'accès en tant que chercheur (membreComite = false)
        when(accesProjet.verifier(1L, "membre-comite", false)).thenThrow(new AccessDeniedException("refus"));

        assertThatThrownBy(() -> service().extraire(1L, Domaine.PERSON, "membre-comite"))
                .isInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(entrepot);
    }

    @Test
    void lExtractionEstNormaliseeEtEnregistree() {
        projet(StatutProjet.ACCEPTE);
        when(entrepot.lignes(anyString(), any())).thenReturn(List.of(personne("fes", 1), personne("rabat", 1)));
        when(extractionRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        ExtractionResponse reponse = service().extraire(1L, Domaine.PERSON, "chercheur-1");

        assertThat(reponse.colonnes()).containsExactly("region", "person_id", "gender_concept_id", "tranche_age");
        assertThat(reponse.lignes()).extracting(l -> l.get("region")).containsExactly("FES_MEKNES", "RABAT_SALE_KENITRA");
        assertThat(reponse.tronquee()).isFalse();
        assertThat(reponse.nbLignes()).isEqualTo(2);

        ArgumentCaptor<Extraction> enregistree = ArgumentCaptor.forClass(Extraction.class);
        verify(extractionRepository).save(enregistree.capture());
        assertThat(enregistree.getValue().getChercheurId()).isEqualTo("chercheur-1");
        assertThat(enregistree.getValue().getDomaine()).isEqualTo(Domaine.PERSON);
        assertThat(enregistree.getValue().getNbLignes()).isEqualTo(2);
        assertThat(enregistree.getValue().getPerimetre()).isEqualTo(AccesProjetTest.PERIMETRE);
        org.mockito.Mockito.verify(auditService).tracer("chercheur-1", "CHERCHEUR", "EXTRACTION_DONNEES",
                "projet:1", "domaine=PERSON;nbLignes=2;tronquee=false");
    }

    @Test
    void auDelaDeLaLimiteLeResultatEstTronque() {
        projet(StatutProjet.ACCEPTE);
        when(entrepot.lignes(anyString(), any()))
                .thenReturn(List.of(personne("fes", 1), personne("fes", 2), personne("fes", 3)));
        when(extractionRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        ExtractionResponse reponse = service().extraire(1L, Domaine.PERSON, "chercheur-1");

        assertThat(reponse.lignes()).hasSize(LIMITE);
        assertThat(reponse.tronquee()).isTrue();
        assertThat(reponse.limiteLignes()).isEqualTo(LIMITE);
    }

    @Test
    void lesDatesDeviennentDesInstants() {
        projet(StatutProjet.ACCEPTE);
        Map<String, Object> ligne = personne("tanger", 1);
        ligne.put("tranche_age", Timestamp.from(Instant.parse("2024-03-01T10:00:00Z")));
        when(entrepot.lignes(anyString(), any())).thenReturn(List.of(ligne));
        when(extractionRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        ExtractionResponse reponse = service().extraire(1L, Domaine.PERSON, "chercheur-1");

        assertThat(reponse.lignes().get(0).get("tranche_age")).isEqualTo(Instant.parse("2024-03-01T10:00:00Z"));
        assertThat(reponse.lignes().get(0).get("region")).isEqualTo("TANGER_TETOUAN_AL_HOCEIMA");
    }

    @Test
    void lesDatesLocalesDeviennentDesLocalDate() {
        projet(StatutProjet.ACCEPTE);
        Map<String, Object> ligne = personne("fes", 1);
        ligne.put("tranche_age", Date.valueOf("2024-03-01"));
        when(entrepot.lignes(anyString(), any())).thenReturn(List.of(ligne));
        when(extractionRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        ExtractionResponse reponse = service().extraire(1L, Domaine.PERSON, "chercheur-1");

        assertThat(reponse.lignes().get(0).get("tranche_age")).isEqualTo(java.time.LocalDate.of(2024, 3, 1));
    }
}
