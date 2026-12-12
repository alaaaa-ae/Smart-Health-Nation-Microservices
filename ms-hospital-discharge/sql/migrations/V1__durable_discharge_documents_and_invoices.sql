-- G5 Hospital Discharge persistence migration (MySQL 8+).
-- Apply once, after database/init/001-g5-schema.sql (or the equivalent
-- discharge_db baseline). This migration is additive and preserves all rows.
USE discharge_db;

-- Hibernate maps JsonNode through the native MySQL JSON JDBC type.
ALTER TABLE discharge_steps
    ADD COLUMN document_content JSON NULL AFTER completed_by;

-- Discharge-side invoice snapshot used by the existing G5 receptionist workflow.
-- discharge_id intentionally remains a scalar reference, matching the JPA entity;
-- invoice lines have the existing mandatory ManyToOne relation to their invoice.
CREATE TABLE IF NOT EXISTS discharge_invoices (
    id              BIGINT NOT NULL AUTO_INCREMENT,
    invoice_number  VARCHAR(60) NOT NULL,
    discharge_id    BIGINT NOT NULL,
    patient_ins     VARCHAR(64) NOT NULL,
    encounter_id    VARCHAR(100) NOT NULL,
    hospital_id     VARCHAR(64) NOT NULL,
    currency        VARCHAR(10) NOT NULL,
    total_amount    DECIMAL(12,2) NOT NULL,
    status          ENUM('GENERATED') NOT NULL,
    issued_at       DATETIME(3) NOT NULL,
    issued_by       VARCHAR(100) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uq_discharge_invoice_number UNIQUE (invoice_number),
    CONSTRAINT uq_discharge_invoice_workflow UNIQUE (discharge_id),
    INDEX idx_discharge_invoice_hospital_issued (hospital_id, issued_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS discharge_invoice_lines (
    id          BIGINT NOT NULL AUTO_INCREMENT,
    invoice_id  BIGINT NOT NULL,
    item_code   VARCHAR(64) NOT NULL,
    label       VARCHAR(200) NOT NULL,
    category    VARCHAR(50) NOT NULL,
    quantity    INT NOT NULL,
    unit_price  DECIMAL(12,2) NOT NULL,
    line_total  DECIMAL(12,2) NOT NULL,
    PRIMARY KEY (id),
    INDEX idx_discharge_invoice_line_invoice (invoice_id),
    CONSTRAINT fk_discharge_invoice_line_invoice
        FOREIGN KEY (invoice_id) REFERENCES discharge_invoices (id)
        ON DELETE RESTRICT ON UPDATE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
