package ma.smarthealth.g5.portal.exchange;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

@Entity
@Table(name = "exchange_requests")
public class ExchangeRequest {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id")
    private Long id;

    @Column(name = "patient_ins", nullable = false, length = 64)
    private String patientIns;

    @Column(name = "encounter_id", length = 100)
    private String encounterId;

    @Column(name = "requesting_doctor_inpe", nullable = false, length = 64)
    private String requestingDoctorInpe;

    @Column(name = "source_hospital_id", nullable = false, length = 64)
    private String sourceHospitalId;

    @Column(name = "target_hospital_id", nullable = false, length = 64)
    private String targetHospitalId;

    @Column(name = "document_reference", length = 255)
    private String documentReference;

    @Column(name = "reason", nullable = false, length = 500)
    private String reason;

    @Enumerated(EnumType.STRING)
    @Column(name = "request_mode", nullable = false, length = 20)
    private ExchangeRequestMode requestMode = ExchangeRequestMode.NORMAL;

    @Column(name = "document_category", nullable = false, length = 64)
    private String documentCategory;

    @Column(name = "consent_token_hash", length = 64, columnDefinition = "char(64)")
    private String consentTokenHash;

    @Column(name = "consent_expires_at")
    private LocalDateTime consentExpiresAt;

    @Column(name = "consent_decided_at")
    private LocalDateTime consentDecidedAt;

    @Column(name = "authorization_expires_at")
    private LocalDateTime authorizationExpiresAt;

    @Column(name = "email_delivery_status", nullable = false, length = 20)
    private String emailDeliveryStatus = "NOT_REQUIRED";

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 30)
    private ExchangeRequestStatus status;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    protected ExchangeRequest() {
    }

    public ExchangeRequest(
            String patientIns,
            String encounterId,
            String requestingDoctorInpe,
            String sourceHospitalId,
            String targetHospitalId,
            String reason,
            String documentCategory,
            ExchangeRequestMode requestMode) {
        this.patientIns = patientIns;
        this.encounterId = encounterId;
        this.requestingDoctorInpe = requestingDoctorInpe;
        this.sourceHospitalId = sourceHospitalId;
        this.targetHospitalId = targetHospitalId;
        this.reason = reason;
        this.documentCategory = documentCategory;
        this.requestMode = requestMode;
        this.status = ExchangeRequestStatus.PENDING;
    }

    @PrePersist
    void setCreationTimestamps() {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    void setUpdatedTimestamp() {
        updatedAt = LocalDateTime.now(ZoneOffset.UTC);
    }

    public Long id() { return id; }
    public String patientIns() { return patientIns; }
    public String encounterId() { return encounterId; }
    public String requestingDoctorInpe() { return requestingDoctorInpe; }
    public String sourceHospitalId() { return sourceHospitalId; }
    public String targetHospitalId() { return targetHospitalId; }
    public String documentReference() { return documentReference; }
    public String reason() { return reason; }
    public String documentCategory() { return documentCategory; }
    public ExchangeRequestMode requestMode() { return requestMode; }
    public String consentTokenHash() { return consentTokenHash; }
    public Instant consentExpiresAt() { return consentExpiresAt == null ? null : consentExpiresAt.toInstant(ZoneOffset.UTC); }
    public Instant consentDecidedAt() { return consentDecidedAt == null ? null : consentDecidedAt.toInstant(ZoneOffset.UTC); }
    public Instant authorizationExpiresAt() { return authorizationExpiresAt == null ? null : authorizationExpiresAt.toInstant(ZoneOffset.UTC); }
    public String emailDeliveryStatus() { return emailDeliveryStatus; }
    public ExchangeRequestStatus status() { return status; }
    public Instant createdAt() { return createdAt == null ? null : createdAt.toInstant(ZoneOffset.UTC); }
    public Instant updatedAt() { return updatedAt == null ? null : updatedAt.toInstant(ZoneOffset.UTC); }
    public LocalDateTime createdAtUtc() { return createdAt; }
    public void setStatus(ExchangeRequestStatus status) { this.status = status; }
    public void setDocumentReference(String documentReference) { this.documentReference = documentReference; }
    public void setConsentTokenHash(String consentTokenHash) { this.consentTokenHash = consentTokenHash; }
    public void setConsentExpiresAt(LocalDateTime consentExpiresAt) { this.consentExpiresAt = consentExpiresAt; }
    public void setConsentDecidedAt(LocalDateTime consentDecidedAt) { this.consentDecidedAt = consentDecidedAt; }
    public void setAuthorizationExpiresAt(LocalDateTime authorizationExpiresAt) { this.authorizationExpiresAt = authorizationExpiresAt; }
    public void setEmailDeliveryStatus(String emailDeliveryStatus) { this.emailDeliveryStatus = emailDeliveryStatus; }
}
