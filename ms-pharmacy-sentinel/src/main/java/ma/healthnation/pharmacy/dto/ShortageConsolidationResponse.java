package ma.healthnation.pharmacy.dto;

import java.time.Instant;
import java.util.List;
import ma.healthnation.pharmacy.entity.PharmacySector;

public record ShortageConsolidationResponse(
        Instant asOf,
        String territorySource,
        PharmacySector sector,
        int unmappedPharmacyCount,
        List<TerritorialShortageStat> results) {

    public ShortageConsolidationResponse(Instant asOf, String territorySource,
                                         int unmappedPharmacyCount, List<TerritorialShortageStat> results) {
        this(asOf, territorySource, PharmacySector.PRIVATE, unmappedPharmacyCount, results);
    }
}
