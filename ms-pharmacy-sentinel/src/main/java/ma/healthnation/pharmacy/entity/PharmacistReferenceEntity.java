package ma.healthnation.pharmacy.entity;

/** G3-owned pharmacist-to-pharmacy profile, keyed by the stable G1 account uid. */
public record PharmacistReferenceEntity(String uid, String pharmacyCode) {
}
