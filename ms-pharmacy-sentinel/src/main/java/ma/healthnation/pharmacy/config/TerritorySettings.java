package ma.healthnation.pharmacy.config;

import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("pharmacy.territories")
public record TerritorySettings(String provider, List<DemoOfficeTerritory> demoOffices) {
}
