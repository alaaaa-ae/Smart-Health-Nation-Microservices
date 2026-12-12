package ma.smarthealth.g5.discharge.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import com.fasterxml.jackson.databind.JsonNode;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

@Entity
@Table(
    name = "discharge_steps",
    uniqueConstraints = @UniqueConstraint(name = "uq_discharge_step", columnNames = {"discharge_id", "step_type"})
)
public class DischargeStep {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "discharge_id", nullable = false)
    private DischargeWorkflow discharge;

    @Enumerated(EnumType.STRING)
    @Column(name = "step_type", nullable = false, length = 30)
    private DischargeStepType stepType;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 30)
    private DischargeStepStatus status = DischargeStepStatus.PENDING;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Column(name = "completed_by", length = 100)
    private String completedBy;

    /** Durable G5 document or decision JSON; the migration adds this column to the existing step table. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "document_content", columnDefinition = "json")
    private JsonNode documentContent;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @PrePersist
    @PreUpdate
    void touch() {
        this.updatedAt = Instant.now();
    }

    public Long getId() {
        return id;
    }

    public DischargeWorkflow getDischarge() {
        return discharge;
    }

    public void setDischarge(DischargeWorkflow discharge) {
        this.discharge = discharge;
    }

    public DischargeStepType getStepType() {
        return stepType;
    }

    public void setStepType(DischargeStepType stepType) {
        this.stepType = stepType;
    }

    public DischargeStepStatus getStatus() {
        return status;
    }

    public void setStatus(DischargeStepStatus status) {
        this.status = status;
    }

    public Instant getCompletedAt() {
        return completedAt;
    }

    public void setCompletedAt(Instant completedAt) {
        this.completedAt = completedAt;
    }

    public String getCompletedBy() {
        return completedBy;
    }

    public void setCompletedBy(String completedBy) {
        this.completedBy = completedBy;
    }

    public JsonNode getDocumentContent() { return documentContent == null ? null : documentContent.deepCopy(); }

    public void setDocumentContent(JsonNode documentContent) {
        this.documentContent = documentContent == null ? null : documentContent.deepCopy();
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
