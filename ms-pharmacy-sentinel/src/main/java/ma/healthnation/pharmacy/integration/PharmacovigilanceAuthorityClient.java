package ma.healthnation.pharmacy.integration;

import ma.healthnation.pharmacy.entity.PharmacovigilanceAuthority;
import ma.healthnation.pharmacy.entity.PharmacovigilanceReportEntity;
import ma.healthnation.pharmacy.entity.PharmacovigilanceSubmissionStatus;

/** Outbound boundary. Replace the demo implementation when an authority API contract is provided. */
public interface PharmacovigilanceAuthorityClient {
    SubmissionReceipt submit(PharmacovigilanceAuthority authority, PharmacovigilanceReportEntity report);

    record SubmissionReceipt(PharmacovigilanceSubmissionStatus status, String reference, String message) {
    }
}
