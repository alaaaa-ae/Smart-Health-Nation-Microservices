package ma.healthnation.pharmacy.entity;

/** Candidate normalized state for a stock or availability observation. */
public enum AvailabilityState {
    AVAILABLE,
    LOW_STOCK,
    OUT_OF_STOCK,
    UNKNOWN
}
