package ma.smarthealth.g5.portal.exchange;

import java.time.Instant;

public record ExchangeRequestResponse(
        Long requestId,
        String patientIns,
        String patientReference,
        String encounterId,
        String requestingUserId,
        String requestingDoctorId,
        String sourceHospitalId,
        String targetHospitalId,
        String documentCategory,
        String reason,
        ExchangeRequestMode requestMode,
        String emailDeliveryStatus,
        Instant authorizationExpiresAt,
        ExchangeRequestStatus status,
        Instant createdAt,
        Instant updatedAt) {

    public static ExchangeRequestResponse from(ExchangeRequest request) {
        return from(request, null, null, request.documentCategory());
    }

    public static ExchangeRequestResponse from(
            ExchangeRequest request, String patientReference, String requestingUserId, String documentCategory) {
        return new ExchangeRequestResponse(
                request.id(),
                request.patientIns(),
                patientReference,
                request.encounterId(),
                requestingUserId,
                request.requestingDoctorInpe(),
                request.sourceHospitalId(),
                request.targetHospitalId(),
                documentCategory == null ? request.documentCategory() : documentCategory,
                request.reason(),
                request.requestMode(),
                request.emailDeliveryStatus(),
                request.authorizationExpiresAt(),
                request.status(),
                request.createdAt(),
                request.updatedAt());
    }
}
