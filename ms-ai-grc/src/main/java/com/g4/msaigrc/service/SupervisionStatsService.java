package com.g4.msaigrc.service;

import com.g4.msaigrc.api.dto.SupervisionStatsResponse;
import com.g4.msaigrc.domain.AiSystemStatus;
import com.g4.msaigrc.persistence.repository.AiSystemRepository;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Aggregate, non-identifying governance indicators for the Health Data Hub. */
@Service
public class SupervisionStatsService {
    private static final String SOURCE = "gouvernance";
    private static final List<AiSystemStatus> AGENCY_REVIEW_STATUSES = List.of(
            AiSystemStatus.PRE_CLASSIFIED,
            AiSystemStatus.ASSIGNED,
            AiSystemStatus.CLASSIFIED,
            AiSystemStatus.IMPACT_ANALYSIS,
            AiSystemStatus.REQUIREMENTS_REVIEW);

    private final AiSystemRepository aiSystems;

    public SupervisionStatsService(AiSystemRepository aiSystems) {
        this.aiSystems = aiSystems;
    }

    public SupervisionStatsResponse snapshot() {
        Map<AiSystemStatus, Long> counts = new LinkedHashMap<>();
        for (AiSystemStatus status : AiSystemStatus.values()) {
            counts.put(status, aiSystems.countByStatus(status));
        }

        long total = counts.values().stream().mapToLong(Long::longValue).sum();
        long awaitingAgency = AGENCY_REVIEW_STATUSES.stream().mapToLong(counts::get).sum();
        List<List<Object>> statusRows = new ArrayList<>();
        counts.forEach((status, count) -> statusRows.add(List.of(status.name(), count)));

        return new SupervisionStatsResponse(SOURCE, Instant.now().truncatedTo(ChronoUnit.SECONDS), List.of(
                kpi("declarations_total", "Déclarations au total", total),
                kpi("ias_enregistrees_total", "IA publiées au registre", counts.get(AiSystemStatus.REGISTERED)),
                kpi("declarations_a_traiter", "Déclarations en cours d’examen par l’Agence", awaitingAgency),
                kpi("declarations_incompletes_total", "Déclarations incomplètes", counts.get(AiSystemStatus.INCOMPLETE)),
                kpi("declarations_rejetees_total", "Déclarations rejetées", counts.get(AiSystemStatus.REJECTED)),
                kpi("declarations_abandonnees_total", "Déclarations abandonnées", counts.get(AiSystemStatus.ABANDONED)),
                new SupervisionStatsResponse.Element("declarations_par_statut", "Déclarations par statut", "tableau",
                        Map.of("colonnes", List.of("statut", "nombre"), "lignes", statusRows))));
    }

    private static SupervisionStatsResponse.Element kpi(String code, String label, long value) {
        return new SupervisionStatsResponse.Element(code, label, "kpi",
                Map.of("valeur", value, "unite", "nombre"));
    }
}
