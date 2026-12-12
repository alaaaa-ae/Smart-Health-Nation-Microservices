package ma.healthnation.pharmacy.dto;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import ma.healthnation.pharmacy.entity.SalesBatchStatus;

/** A stored sales batch, without its lines. */
public record SalesBatchResponse(
        UUID id,
        String pharmacyCode,
        LocalDate salesDate,
        String source,
        int recordCount,
        long totalQuantity,
        SalesBatchStatus status,
        String rejectionReason,
        String submittedByUid,
        Instant receivedAt) {
}
