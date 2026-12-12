package ma.healthnation.pharmacy.entity;

/** Last state of a sales ingestion batch. PENDING is reserved for asynchronous API submissions. */
public enum SalesBatchStatus {
    ACCEPTED,
    REJECTED,
    PENDING
}
