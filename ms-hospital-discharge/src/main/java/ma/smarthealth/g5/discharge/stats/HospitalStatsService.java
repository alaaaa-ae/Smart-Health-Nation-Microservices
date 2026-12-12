package ma.smarthealth.g5.discharge.stats;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.util.EnumMap;
import java.util.Map;
import ma.smarthealth.g5.discharge.domain.DischargeStatus;
import ma.smarthealth.g5.discharge.repository.DischargeWorkflowRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Aggregate-only supervision data; never serializes a workflow or patient identifier. */
@Service
public class HospitalStatsService {
    private final DischargeWorkflowRepository workflows;
    private final ObjectMapper mapper;

    public HospitalStatsService(DischargeWorkflowRepository workflows, ObjectMapper mapper) {
        this.workflows = workflows;
        this.mapper = mapper;
    }

    @Transactional(readOnly = true)
    public ObjectNode snapshot() {
        Map<DischargeStatus, Long> byStatus = new EnumMap<>(DischargeStatus.class);
        workflows.countGroupedByStatus().forEach(row -> byStatus.put(row.getStatus(), row.getTotal()));

        ObjectNode result = mapper.createObjectNode()
                .put("source", "hospitalier")
                .put("genere_le", Instant.now().toString());
        ArrayNode elements = result.putArray("elements");

        var pendingPublication = java.util.List.of(DischargeStatus.WAITING_PUBLICATION, DischargeStatus.WAITING_G4_SYNC);
        long prepared = workflows.countByFinalBundleJsonIsNotNullAndStatusIn(pendingPublication);
        long finalized = byStatus.getOrDefault(DischargeStatus.PUBLISHED, 0L);
        long waiting = byStatus.getOrDefault(DischargeStatus.PREPARING, 0L)
                + byStatus.getOrDefault(DischargeStatus.WAITING_MEDICAL_VALIDATION, 0L)
                + byStatus.getOrDefault(DischargeStatus.WAITING_DEPARTURE, 0L)
                + byStatus.getOrDefault(DischargeStatus.WAITING_PUBLICATION, 0L)
                + byStatus.getOrDefault(DischargeStatus.WAITING_G4_SYNC, 0L) - prepared;
        ObjectNode exits = element(elements, "sorties_medicales", "Sorties médicales", "barres",
                "État G5 : préparées en attente de publication, diffusées après accusé Kafka, ou en attente avant publication. Diffusée ne confirme pas l'enregistrement dans le DPI G4.");
        exits.putObject("donnees").putArray("categories")
                .add("Préparées").add("Finalisées").add("En attente");
        exits.with("donnees").putArray("valeurs").add(prepared).add(finalized).add(waiting);

        ObjectNode hospitals = element(elements, "dossiers_par_etablissement", "Dossiers par établissement", "barres",
                "Nombre de dossiers traités par établissement.");
        ArrayNode categories = hospitals.putObject("donnees").putArray("categories");
        ArrayNode values = hospitals.with("donnees").putArray("valeurs");
        workflows.countGroupedByHospital().forEach(row -> {
            categories.add(row.getHospitalId());
            values.add(row.getTotal());
        });
        return result;
    }

    private ObjectNode element(ArrayNode elements, String code, String label, String display, String description) {
        ObjectNode element = elements.addObject().put("code", code).put("libelle", label)
                .put("affichage", display).put("description", description);
        element.putObject("donnees");
        return element;
    }
}
