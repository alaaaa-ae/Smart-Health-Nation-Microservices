package ma.healthnation.pharmacy.integration;

import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import ma.healthnation.pharmacy.config.TerritorySettings;
import ma.healthnation.pharmacy.entity.PharmacyTerritory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Configuration-backed fixture used until M1 publishes its registry contract. */
@Component
@ConditionalOnProperty(prefix = "pharmacy.territories", name = "provider", havingValue = "demo", matchIfMissing = true)
public class DemoTerritoryDirectory implements TerritoryDirectory {
    private final TerritorySettings settings;

    public DemoTerritoryDirectory(TerritorySettings settings) {
        this.settings = settings;
    }

    @Override
    public Map<String, PharmacyTerritory> findByPharmacyCodes(Set<String> pharmacyCodes) {
        if (settings.demoOffices() == null) {
            return Map.of();
        }
        return settings.demoOffices().stream()
                .filter(office -> pharmacyCodes.contains(office.pharmacyCode()))
                .collect(Collectors.toMap(
                        office -> office.pharmacyCode(), office -> office.territory(), (first, ignored) -> first));
    }

    @Override
    public String sourceName() {
        return "DEMO";
    }
}
