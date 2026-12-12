package ma.smarthealth.g5.discharge.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;

/** Durable G5 delivery intent for one immutable, finalized FHIR Bundle. */
@Entity
@Table(name = "discharge_final_bundle_outbox", uniqueConstraints = {
        @UniqueConstraint(name = "uq_final_bundle_outbox_event", columnNames = "event_id"),
        @UniqueConstraint(name = "uq_final_bundle_outbox_discharge", columnNames = "discharge_id")
})
public class FinalBundleOutbox {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "event_id", nullable = false, length = 100)
    private String eventId;

    @Column(name = "discharge_id", nullable = false)
    private Long dischargeId;

    @Column(name = "topic", nullable = false, length = 249)
    private String topic;

    @Column(name = "payload_json", nullable = false, columnDefinition = "longtext")
    private String payloadJson;

    @Column(name = "attempts", nullable = false)
    private int attempts;

    @Column(name = "published_at")
    private Instant publishedAt;

    @Column(name = "last_error", length = 120)
    private String lastError;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected FinalBundleOutbox() {}

    public FinalBundleOutbox(String eventId, Long dischargeId, String topic, String payloadJson) {
        this.eventId = eventId;
        this.dischargeId = dischargeId;
        this.topic = topic;
        this.payloadJson = payloadJson;
    }

    @PrePersist
    void onCreate() { createdAt = Instant.now(); }

    public Long getId() { return id; }
    public String getEventId() { return eventId; }
    public Long getDischargeId() { return dischargeId; }
    public String getTopic() { return topic; }
    public String getPayloadJson() { return payloadJson; }
    public int getAttempts() { return attempts; }
    public void incrementAttempts() { attempts++; }
    public Instant getPublishedAt() { return publishedAt; }
    public void setPublishedAt(Instant value) { publishedAt = value; }
    public String getLastError() { return lastError; }
    public void setLastError(String value) { lastError = value; }
    public Instant getCreatedAt() { return createdAt; }
}
