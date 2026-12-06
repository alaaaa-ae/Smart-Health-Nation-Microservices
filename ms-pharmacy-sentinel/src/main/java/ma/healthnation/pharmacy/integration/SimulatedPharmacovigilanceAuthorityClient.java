package ma.healthnation.pharmacy.integration;

import java.util.Map;
import java.util.UUID;

import ma.healthnation.pharmacy.entity.PharmacovigilanceAuthority;
import ma.healthnation.pharmacy.entity.PharmacovigilanceReportEntity;
import ma.healthnation.pharmacy.entity.PharmacovigilanceSubmissionStatus;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Local deterministic API simulator; it makes no network calls and sends no real notifications. */
@Component
public class SimulatedPharmacovigilanceAuthorityClient implements PharmacovigilanceAuthorityClient {
    private final Map<PharmacovigilanceAuthority, String> outcomes;

    public SimulatedPharmacovigilanceAuthorityClient(
            @Value("${pharmacy.pharmacovigilance.simulation.ammps-outcome:ACCEPTED}") String ammpsOutcome,
            @Value("${pharmacy.pharmacovigilance.simulation.capm-outcome:ACCEPTED}") String capmOutcome) {
        this.outcomes = Map.of(PharmacovigilanceAuthority.AMMPS, normalize(ammpsOutcome),
                PharmacovigilanceAuthority.CAPM, normalize(capmOutcome));
    }

    @Override
    public SubmissionReceipt submit(PharmacovigilanceAuthority authority, PharmacovigilanceReportEntity report) {
        String prefix = "SIM-" + authority.name() + "-";
        return switch (outcomes.get(authority)) {
            case "ACCEPTED" -> new SubmissionReceipt(PharmacovigilanceSubmissionStatus.ACCEPTED,
                    prefix + shortId(report.id()),
                    "Acceptation simulee par l'adaptateur de demonstration");
            case "REJECTED" -> new SubmissionReceipt(PharmacovigilanceSubmissionStatus.REJECTED,
                    prefix + shortId(report.id()),
                    "Rejet simule par l'adaptateur de demonstration");
            default -> new SubmissionReceipt(PharmacovigilanceSubmissionStatus.FAILED, null,
                    "Indisponibilite simulee de l'API destinataire");
        };
    }

    private String normalize(String outcome) {
        String normalized = outcome.trim().toUpperCase();
        if (!normalized.equals("ACCEPTED") && !normalized.equals("REJECTED")
                && !normalized.equals("FAILED")) {
            throw new IllegalArgumentException("Outcome de simulation invalide");
        }
        return normalized;
    }

    private String shortId(UUID id) {
        return id.toString().substring(0, 8).toUpperCase();
    }
}
