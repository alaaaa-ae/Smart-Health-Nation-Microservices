-- HISTORIQUE : remplacee par ../sql/migrations/V1__durable_discharge_documents_and_invoices.sql.
-- Ne pas utiliser comme migration ou procedure d'installation.
-- PROPOSITION POUR BASE LOCALE DE DEMONSTRATION UNIQUEMENT.
-- Ces tables ne figurent pas dans le schema officiel : ne pas executer avant
-- accord explicite de G1 et P4 sur leur presence et leur proprietaire.
-- Aucun changement du schema officiel ni transfert de propriete n'est decide ici.
-- Ne pas utiliser en production ; migration, retention et contraintes restent a valider.
-- Compatibilite Hibernate/MySQL non verifiee.
USE discharge_db;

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
    UNIQUE KEY uq_discharge_invoice_number (invoice_number),
    UNIQUE KEY uq_discharge_invoice_workflow (discharge_id),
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
    CONSTRAINT fk_discharge_invoice_line_invoice FOREIGN KEY (invoice_id)
        REFERENCES discharge_invoices (id) ON DELETE RESTRICT ON UPDATE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Pas de FK discharge_id -> discharge_workflows : la propriete et la contrainte
-- inter-domaines restent a confirmer ; l'entite JPA actuelle ne la declare pas.
