package ma.smarthealth.g5.discharge.domain;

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

@Entity
@Table(name = "discharge_workflows")
public class DischargeWorkflow {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "patient_ins", nullable = false, length = 64)
    private String patientIns;

    @Column(name = "encounter_id", nullable = false, unique = true, length = 100)
    private String encounterId;

    @Column(name = "doctor_inpe", nullable = false, length = 64)
    private String doctorInpe;

    @Column(name = "hospital_id", nullable = false, length = 64)
    private String hospitalId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 40)
    private DischargeStatus status = DischargeStatus.PREPARING;

    @Column(name = "medical_validated_at")
    private Instant medicalValidatedAt;

    @Column(name = "departure_confirmed_at")
    private Instant departureConfirmedAt;

    @Column(name = "confirmed_by", length = 100)
    private String confirmedBy;

    @Column(name = "invoice_id", length = 100)
    private String invoiceId;

    @Enumerated(EnumType.STRING)
    @Column(name = "invoice_status", nullable = false, length = 30)
    private InvoiceStatus invoiceStatus = InvoiceStatus.NOT_CREATED;

    /** Prepared final FHIR snapshot; populated only after confirmed G5 departure. */
    @Column(name = "final_bundle_json", columnDefinition = "longtext")
    private String finalBundleJson;

    /** G4 and validated clinical inputs captured under the treating physician's G1 token. */
    @Column(name = "final_bundle_inputs_json", columnDefinition = "longtext")
    private String finalBundleInputsJson;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        this.createdAt = now;
        this.updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        this.updatedAt = Instant.now();
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getPatientIns() {
        return patientIns;
    }

    public void setPatientIns(String patientIns) {
        this.patientIns = patientIns;
    }

    public String getEncounterId() {
        return encounterId;
    }

    public void setEncounterId(String encounterId) {
        this.encounterId = encounterId;
    }

    public String getDoctorInpe() {
        return doctorInpe;
    }

    public void setDoctorInpe(String doctorInpe) {
        this.doctorInpe = doctorInpe;
    }

    public String getHospitalId() {
        return hospitalId;
    }

    public void setHospitalId(String hospitalId) {
        this.hospitalId = hospitalId;
    }

    public DischargeStatus getStatus() {
        return status;
    }

    public void setStatus(DischargeStatus status) {
        this.status = status;
    }

    public Instant getMedicalValidatedAt() {
        return medicalValidatedAt;
    }

    public void setMedicalValidatedAt(Instant medicalValidatedAt) {
        this.medicalValidatedAt = medicalValidatedAt;
    }

    public Instant getDepartureConfirmedAt() {
        return departureConfirmedAt;
    }

    public void setDepartureConfirmedAt(Instant departureConfirmedAt) {
        this.departureConfirmedAt = departureConfirmedAt;
    }

    public String getConfirmedBy() {
        return confirmedBy;
    }

    public void setConfirmedBy(String confirmedBy) {
        this.confirmedBy = confirmedBy;
    }

    public String getInvoiceId() {
        return invoiceId;
    }

    public void setInvoiceId(String invoiceId) {
        this.invoiceId = invoiceId;
    }

    public InvoiceStatus getInvoiceStatus() {
        return invoiceStatus;
    }

    public void setInvoiceStatus(InvoiceStatus invoiceStatus) {
        this.invoiceStatus = invoiceStatus;
    }

    public String getFinalBundleJson() { return finalBundleJson; }

    public void setFinalBundleJson(String finalBundleJson) { this.finalBundleJson = finalBundleJson; }

    public String getFinalBundleInputsJson() { return finalBundleInputsJson; }

    public void setFinalBundleInputsJson(String finalBundleInputsJson) { this.finalBundleInputsJson = finalBundleInputsJson; }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
