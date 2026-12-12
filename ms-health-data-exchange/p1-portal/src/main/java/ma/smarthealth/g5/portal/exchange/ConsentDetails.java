package ma.smarthealth.g5.portal.exchange;

import java.time.Instant;

public record ConsentDetails(
        Long requestId,
        String requestingDoctorId,
        String requestingHospitalId,
        String sourceHospitalId,
        String documentCategory,
        String reason,
        Instant expiresAt) {
}
