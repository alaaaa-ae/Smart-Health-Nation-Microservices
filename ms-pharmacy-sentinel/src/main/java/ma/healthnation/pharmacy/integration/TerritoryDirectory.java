package ma.healthnation.pharmacy.integration;

import java.util.Map;
import java.util.Set;

import ma.healthnation.pharmacy.entity.PharmacyTerritory;

/** Replaceable boundary for resolving an M1 pharmacy code to its official territorial hierarchy. */
public interface TerritoryDirectory {
    Map<String, PharmacyTerritory> findByPharmacyCodes(Set<String> pharmacyCodes);

    String sourceName();
}
