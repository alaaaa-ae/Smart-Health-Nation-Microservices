package ma.healthnation.pharmacy.entity;

import java.math.BigDecimal;

/** Office profile persisted in the Pharmacy Sentinel registry. */
public record PharmacyEntity(
        String code,
        String name,
        String address,
        String regionCode,
        String provinceCode,
        String communeCode,
        String phone,
        boolean active,
        BigDecimal latitude,
        BigDecimal longitude,
        PharmacySector sector) {

    public PharmacyEntity(String code, String name, String address, String regionCode, String provinceCode,
                         String communeCode, String phone, boolean active, BigDecimal latitude,
                         BigDecimal longitude) {
        this(code, name, address, regionCode, provinceCode, communeCode, phone, active, latitude,
                longitude, PharmacySector.PRIVATE);
    }
}
