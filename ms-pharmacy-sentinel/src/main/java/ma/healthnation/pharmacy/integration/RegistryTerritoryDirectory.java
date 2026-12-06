package ma.healthnation.pharmacy.integration;

import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import ma.healthnation.pharmacy.entity.PharmacyTerritory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Resolves office territory codes from the pharmacy registry maintained by M1. */
@Component
@ConditionalOnProperty(prefix = "pharmacy.territories", name = "provider", havingValue = "registry")
public class RegistryTerritoryDirectory implements TerritoryDirectory {
    private final JdbcTemplate jdbc;

    public RegistryTerritoryDirectory(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Map<String, PharmacyTerritory> findByPharmacyCodes(Set<String> pharmacyCodes) {
        if (pharmacyCodes == null || pharmacyCodes.isEmpty()) {
            return Map.of();
        }

        String placeholders = String.join(",", java.util.Collections.nCopies(pharmacyCodes.size(), "?"));
        String sql = """
                SELECT code, region_code, province_code, commune_code
                FROM pharmacy_office
                WHERE code IN (%s)
                """.formatted(placeholders);

        return jdbc.query(sql, (rs, rowNumber) -> Map.entry(
                        rs.getString("code"),
                        new PharmacyTerritory(
                                rs.getString("region_code"), null,
                                rs.getString("province_code"), null,
                                rs.getString("commune_code"), null)),
                pharmacyCodes.toArray())
                .stream()
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    @Override
    public String sourceName() {
        return "M1_PHARMACY_REGISTRY";
    }
}
