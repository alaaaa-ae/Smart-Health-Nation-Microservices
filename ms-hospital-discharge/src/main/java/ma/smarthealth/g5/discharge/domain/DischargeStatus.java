package ma.smarthealth.g5.discharge.domain;

public enum DischargeStatus {
    PREPARING,
    WAITING_MEDICAL_VALIDATION,
    WAITING_DEPARTURE,
    WAITING_PUBLICATION,
    PUBLISHED,
    /** @deprecated Retained so pre-change rows can be retried and upgraded without a migration. */
    @Deprecated
    WAITING_G4_SYNC,
    COMPLETED,
    CANCELLED
}
