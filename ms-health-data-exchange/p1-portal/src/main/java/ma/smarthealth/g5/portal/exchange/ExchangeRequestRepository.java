package ma.smarthealth.g5.portal.exchange;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ExchangeRequestRepository extends JpaRepository<ExchangeRequest, Long> {
    @Query("""
            SELECT request FROM ExchangeRequest request
            WHERE request.requestingDoctorInpe = :doctorInpe
              AND request.targetHospitalId = :hospitalId
              AND (:status IS NULL OR request.status = :status)
              AND (:patientIns IS NULL OR request.patientIns = :patientIns)
              AND (:sourceHospitalId IS NULL OR request.sourceHospitalId = :sourceHospitalId)
              AND (:createdFrom IS NULL OR request.createdAt >= :createdFrom)
              AND (:createdTo IS NULL OR request.createdAt <= :createdTo)
            ORDER BY request.createdAt DESC, request.id DESC
            """)
    List<ExchangeRequest> findVisible(
            @Param("doctorInpe") String doctorInpe,
            @Param("hospitalId") String hospitalId,
            @Param("status") ExchangeRequestStatus status,
            @Param("patientIns") String patientIns,
            @Param("sourceHospitalId") String sourceHospitalId,
            @Param("createdFrom") LocalDateTime createdFrom,
            @Param("createdTo") LocalDateTime createdTo);

    Optional<ExchangeRequest> findByIdAndRequestingDoctorInpeAndTargetHospitalId(
            Long id, String requestingDoctorInpe, String targetHospitalId);

    Optional<ExchangeRequest> findByConsentTokenHash(String consentTokenHash);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT request FROM ExchangeRequest request WHERE request.consentTokenHash = :tokenHash")
    Optional<ExchangeRequest> findByConsentTokenHashForUpdate(@Param("tokenHash") String tokenHash);

    boolean existsByPatientInsAndEncounterIdAndRequestingDoctorInpeAndTargetHospitalIdAndSourceHospitalIdAndStatusIn(
            String patientIns,
            String encounterId,
            String requestingDoctorInpe,
            String targetHospitalId,
            String sourceHospitalId,
            List<ExchangeRequestStatus> statuses);

    List<ExchangeRequest> findByStatusInAndCreatedAtBefore(
            List<ExchangeRequestStatus> statuses, LocalDateTime createdAt);

    List<ExchangeRequest> findByStatusInAndAuthorizationExpiresAtIsNotNull(List<ExchangeRequestStatus> statuses);

    List<ExchangeRequest> findByStatusInAndAuthorizationExpiresAtBefore(
            List<ExchangeRequestStatus> statuses, LocalDateTime expiresAt);

    List<ExchangeRequest> findByConsentTokenHashIsNotNullAndConsentExpiresAtBefore(LocalDateTime expiresAt);
}
