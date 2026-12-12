package ma.healthnation.pharmacy.dto;

import java.util.List;
import java.util.Map;

/**
 * Platform statistics contract (pharmacy-stats-v2): same shape as the G1 /stats endpoint.
 * Field names are part of the contract read by the data warehouse.
 */
public record StatsResponse(String source, String genere_le, List<Element> elements) {

    public record Element(String code, String libelle, String affichage, Map<String, ?> donnees) {}
}
