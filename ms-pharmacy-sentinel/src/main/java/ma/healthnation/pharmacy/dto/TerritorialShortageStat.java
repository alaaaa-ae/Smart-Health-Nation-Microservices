package ma.healthnation.pharmacy.dto;

import ma.healthnation.pharmacy.entity.TerritoryLevel;

public record TerritorialShortageStat(
        TerritoryLevel level,
        String territoryCode,
        String parentTerritoryCode,
        String territoryName,
        String medicationSystem,
        String medicationCode,
        int reportingPharmacyCount,
        int lowStockPharmacyCount,
        int outOfStockPharmacyCount) {
}
