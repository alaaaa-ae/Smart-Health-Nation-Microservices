package ma.healthnation.pharmacy.dto;

import java.time.Instant;
import java.util.List;

public record ShortageConsolidationResponse(
        Instant asOf,
        String territorySource,
        int unmappedPharmacyCount,
        List<TerritorialShortageStat> results) {
}
