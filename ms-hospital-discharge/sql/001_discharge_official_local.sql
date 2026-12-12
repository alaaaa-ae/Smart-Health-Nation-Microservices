-- Extrait du schema officiel G5 : uniquement discharge_db et ses trois tables.
-- Fichier separe pour initialisation locale ; ne modifie pas le SQL officiel.
SET NAMES utf8mb4;
SET time_zone = '+00:00';
CREATE DATABASE IF NOT EXISTS discharge_db CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;

USE discharge_db;

CREATE TABLE IF NOT EXISTS discharge_workflows (
    id                       BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    patient_ins              VARCHAR(64) NOT NULL,
    encounter_id             VARCHAR(100) NOT NULL,          -- ID Encounter chez G4
    doctor_inpe              VARCHAR(64) NOT NULL,
    hospital_id              VARCHAR(64) NOT NULL,
    status                   ENUM(
                                 'PREPARING',
                                 'WAITING_MEDICAL_VALIDATION',
                                 'WAITING_DEPARTURE',
                                 'WAITING_PUBLICATION',
                                 'PUBLISHED',
                                 'WAITING_G4_SYNC',
                                 'COMPLETED',
                                 'CANCELLED'
                             ) NOT NULL DEFAULT 'PREPARING',
    medical_validated_at     DATETIME(3) NULL,
    departure_confirmed_at   DATETIME(3) NULL,
    confirmed_by             VARCHAR(100) NULL,             -- ID utilisateur reception (G1)
    invoice_id               VARCHAR(100) NULL,             -- Reference facture chez G1 uniquement
    invoice_status           ENUM('NOT_CREATED', 'CREATED', 'FAILED')
                             NOT NULL DEFAULT 'NOT_CREATED',
    final_bundle_json        LONGTEXT NULL,
    final_bundle_inputs_json LONGTEXT NULL,
    created_at               DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at               DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)
                                      ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uq_discharge_encounter (encounter_id),
    INDEX idx_discharge_patient (patient_ins),
    INDEX idx_discharge_hospital_status (hospital_id, status),
    INDEX idx_discharge_status_created (status, created_at),
    INDEX idx_discharge_invoice (invoice_id)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS discharge_steps (
    id                       BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    discharge_id             BIGINT UNSIGNED NOT NULL,
    step_type                ENUM(
                                 'REPORT',              -- Compte rendu valide
                                 'PRESCRIPTION',        -- Prescription validee, si necessaire
                                 'MEDICAL_DECISION',    -- Decision medicale de sortie
                                 'INSTRUCTIONS'        -- Consignes expliquees/remises
                             ) NOT NULL,
    status                   ENUM('PENDING', 'COMPLETED', 'NOT_APPLICABLE')
                             NOT NULL DEFAULT 'PENDING',
    completed_at             DATETIME(3) NULL,
    completed_by             VARCHAR(100) NULL,
    updated_at               DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)
                                      ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    CONSTRAINT fk_discharge_step_workflow
        FOREIGN KEY (discharge_id) REFERENCES discharge_workflows(id)
        ON DELETE RESTRICT ON UPDATE CASCADE,
    UNIQUE KEY uq_discharge_step (discharge_id, step_type),
    INDEX idx_discharge_step_status (status)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS discharge_events (
    id                       BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    discharge_id             BIGINT UNSIGNED NOT NULL,
    event_type               VARCHAR(70) NOT NULL,          -- MEDICAL_VALIDATED, INVOICE_CREATED, DEPARTURE_CONFIRMED...
    actor_id                 VARCHAR(100) NULL,
    details                  VARCHAR(500) NULL,             -- Motif/status technique, pas de dossier medical
    created_at               DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    CONSTRAINT fk_discharge_event_workflow
        FOREIGN KEY (discharge_id) REFERENCES discharge_workflows(id)
        ON DELETE RESTRICT ON UPDATE CASCADE,
    INDEX idx_discharge_event_date (discharge_id, created_at)
) ENGINE=InnoDB;
