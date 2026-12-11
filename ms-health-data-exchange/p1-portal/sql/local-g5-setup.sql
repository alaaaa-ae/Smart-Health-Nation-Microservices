-- Local development only. Run against a fresh, isolated MySQL installation.
-- Scribe owns its Flyway migrations; Discharge applies V1-V5 after this baseline.
SET NAMES utf8mb4;
SET time_zone = '+00:00';
CREATE DATABASE IF NOT EXISTS exchange_db CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE DATABASE IF NOT EXISTS scribe_db CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
USE exchange_db;
CREATE TABLE IF NOT EXISTS exchange_requests (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    patient_ins VARCHAR(64) NOT NULL,
    encounter_id VARCHAR(100) NULL,
    requesting_doctor_inpe VARCHAR(64) NOT NULL,
    source_hospital_id VARCHAR(64) NOT NULL,
    target_hospital_id VARCHAR(64) NOT NULL,
    document_reference VARCHAR(255) NULL,
    reason VARCHAR(500) NOT NULL,
    request_mode VARCHAR(20) NOT NULL DEFAULT 'NORMAL',
    document_category VARCHAR(64) NOT NULL,
    consent_token_hash CHAR(64) NULL,
    consent_expires_at DATETIME(3) NULL,
    consent_decided_at DATETIME(3) NULL,
    authorization_expires_at DATETIME(3) NULL,
    email_delivery_status VARCHAR(20) NOT NULL DEFAULT 'NOT_REQUIRED',
    status ENUM('PENDING','AWAITING_AUTHORIZATION','AUTHORIZED','REJECTED','EXPIRED','COMPLETED','FAILED') NOT NULL DEFAULT 'PENDING',
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    INDEX idx_exchange_patient (patient_ins),
    INDEX idx_exchange_doctor_hospital (requesting_doctor_inpe, target_hospital_id, status),
    INDEX idx_exchange_status_created (status, created_at),
    UNIQUE INDEX uq_exchange_consent_token (consent_token_hash),
    INDEX idx_exchange_consent_expiry (status, consent_expires_at),
    INDEX idx_exchange_authorization_expiry (status, authorization_expires_at)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS exchange_request_events (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    request_id BIGINT UNSIGNED NOT NULL,
    event_type VARCHAR(60) NOT NULL,
    actor_id VARCHAR(100) NULL,
    details VARCHAR(500) NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    CONSTRAINT fk_exchange_event_request FOREIGN KEY (request_id) REFERENCES exchange_requests(id) ON DELETE RESTRICT ON UPDATE CASCADE,
    INDEX idx_exchange_event_request_date (request_id, created_at)
) ENGINE=InnoDB;

CREATE DATABASE IF NOT EXISTS discharge_db CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
USE discharge_db;
CREATE TABLE IF NOT EXISTS discharge_workflows (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    patient_ins VARCHAR(64) NOT NULL,
    encounter_id VARCHAR(100) NOT NULL,
    doctor_inpe VARCHAR(64) NOT NULL,
    hospital_id VARCHAR(64) NOT NULL,
    status ENUM('PREPARING','WAITING_MEDICAL_VALIDATION','WAITING_DEPARTURE','WAITING_G4_SYNC','COMPLETED','CANCELLED') NOT NULL DEFAULT 'PREPARING',
    medical_validated_at DATETIME(3) NULL,
    departure_confirmed_at DATETIME(3) NULL,
    confirmed_by VARCHAR(100) NULL,
    invoice_id VARCHAR(100) NULL,
    invoice_status ENUM('NOT_CREATED','CREATED','FAILED') NOT NULL DEFAULT 'NOT_CREATED',
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uq_discharge_encounter (encounter_id),
    INDEX idx_discharge_patient (patient_ins),
    INDEX idx_discharge_hospital_status (hospital_id, status),
    INDEX idx_discharge_status_created (status, created_at),
    INDEX idx_discharge_invoice (invoice_id)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS discharge_steps (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    discharge_id BIGINT UNSIGNED NOT NULL,
    step_type ENUM('REPORT','PRESCRIPTION','MEDICAL_DECISION','INSTRUCTIONS') NOT NULL,
    status ENUM('PENDING','COMPLETED','NOT_APPLICABLE') NOT NULL DEFAULT 'PENDING',
    completed_at DATETIME(3) NULL,
    completed_by VARCHAR(100) NULL,
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    CONSTRAINT fk_discharge_step_workflow FOREIGN KEY (discharge_id) REFERENCES discharge_workflows(id)
        ON DELETE RESTRICT ON UPDATE CASCADE,
    UNIQUE KEY uq_discharge_step (discharge_id, step_type),
    INDEX idx_discharge_step_status (status)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS discharge_events (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    discharge_id BIGINT UNSIGNED NOT NULL,
    event_type VARCHAR(70) NOT NULL,
    actor_id VARCHAR(100) NULL,
    details VARCHAR(500) NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    CONSTRAINT fk_discharge_event_workflow FOREIGN KEY (discharge_id) REFERENCES discharge_workflows(id)
        ON DELETE RESTRICT ON UPDATE CASCADE,
    INDEX idx_discharge_event_date (discharge_id, created_at)
) ENGINE=InnoDB;
