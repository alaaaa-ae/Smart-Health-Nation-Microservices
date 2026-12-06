package ma.healthnation.pharmacy.entity;

import java.time.Instant;
import java.util.UUID;

/** Candidate envelope for idempotent import of sales from a pharmacy information system. */
public record SalesIngestionBatchEntity(
        UUID id,
        String pharmacyCode,
        String source,
        String externalBatchReference,
        int recordCount,
        String payloadChecksum,
        String status,
        Instant receivedAt,
        Instant processedAt) {
}
