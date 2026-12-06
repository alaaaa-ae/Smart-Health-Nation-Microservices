package ma.healthnation.pharmacy.entity;

/** Territory assignment contract expected from the M1 pharmacy registry. */
public record PharmacyTerritory(
        String regionCode,
        String regionName,
        String provinceCode,
        String provinceName,
        String communeCode,
        String communeName) {
}
