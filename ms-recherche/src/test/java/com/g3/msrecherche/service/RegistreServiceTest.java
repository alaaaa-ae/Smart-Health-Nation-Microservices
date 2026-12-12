package com.g3.msrecherche.service;

import com.g3.msrecherche.dto.RegistryResponse;
import com.g3.msrecherche.repository.EntrepotOmopRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RegistreServiceTest {

    private static final String CODE = "http://snomed.info/sct|44054006";

    @Mock
    private EntrepotOmopRepository entrepot;

    @Mock
    private AuditService auditService;

    private final UsernamePasswordAuthenticationToken authentication =
            new UsernamePasswordAuthenticationToken("chercheur-1", "n/a",
                    List.of(new SimpleGrantedAuthority("ROLE_CHERCHEUR")));

    private static Map<String, Object> total(long effectif) {
        Map<String, Object> ligne = new java.util.HashMap<>();
        ligne.put("region", null);
        ligne.put("effectif", effectif);
        ligne.put("g_region", 1);
        return ligne;
    }

    private static Map<String, Object> region(String region, long effectif) {
        return Map.of("region", region, "effectif", effectif, "g_region", 0);
    }

    private RegistreService service() {
        return new RegistreService(entrepot, auditService);
    }

    @Test
    void rechercheUnCodeSnomedEtRenvoieLesEffectifsAgreges() {
        when(entrepot.lignes(contains("condition_source_value = :pathology"), any()))
                .thenReturn(List.of(
                        total(28L),
                        region("fes", 13L),
                        region("rabat", 15L)));

        RegistryResponse response = service().consulterRegistre(CODE, authentication);

        assertThat(response.pathologie()).isEqualTo(CODE);
        assertThat(response.indicators()).extracting("label")
                .containsExactly("Effectif total", "Région FES", "Région RABAT");
        assertThat(response.indicators()).extracting("value").containsExactly(28L, 13L, 15L);

        ArgumentCaptor<SqlParameterSource> parameters = ArgumentCaptor.forClass(SqlParameterSource.class);
        verify(entrepot).lignes(contains("condition_source_value = :pathology"), parameters.capture());
        assertThat(parameters.getValue().getValue("pathology")).isEqualTo(CODE);
        verify(auditService).tracer(authentication, "CONSULTATION_REGISTRE", "registres", "codeSNOMED=" + CODE);
    }

    @Test
    void leTotalCompteLesPatientsDistinctsSansAdditionnerLesRegions() {
        // 2 patients diabétiques, dont 1 suivi à Fès et à Rabat : total 2, pas 3
        when(entrepot.lignes(contains("GROUPING SETS ((), (region))"), any()))
                .thenReturn(List.of(
                        total(2L),
                        region("fes", 1L),
                        region("rabat", 2L)));

        RegistryResponse response = service().consulterRegistre(CODE, authentication);

        assertThat(response.indicators()).extracting("value").containsExactly(2L, 1L, 2L);
        verify(entrepot).lignes(contains("count(DISTINCT person_id)"), any());
    }

    @Test
    void petitsEffectifsNonMasquesDansLeRegistre() {
        when(entrepot.lignes(contains("condition_source_value = :pathology"), any()))
                .thenReturn(List.of(
                        total(8L),
                        region("fes", 3L),
                        region("rabat", 5L)));

        RegistryResponse response = service().consulterRegistre(CODE, authentication);

        assertThat(response.indicators()).extracting("value").containsExactly(8L, 3L, 5L);
    }

    @Test
    void rejetteUnCodeInvalideAvantInterrogation() {
        assertThatThrownBy(() -> service().consulterRegistre("44054006", authentication))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(entrepot, auditService);
    }

    @Test
    void retourneUneErreurSiLeCodeEstAbsentDuRegistre() {
        // GROUPING SETS renvoie toujours la ligne du total, à 0 si aucun patient
        when(entrepot.lignes(contains("condition_source_value = :pathology"), any())).thenReturn(List.of(total(0L)));

        assertThatThrownBy(() -> service().consulterRegistre(CODE, authentication))
                .isInstanceOf(com.g3.msrecherche.exception.ResourceNotFoundException.class);
    }
}
