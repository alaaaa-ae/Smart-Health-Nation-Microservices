-- Distinguish pending Kafka delivery from broker-acknowledged publication.
-- WAITING_G4_SYNC remains for existing rows and is upgraded by the outbox relay.
USE discharge_db;

ALTER TABLE discharge_workflows
    MODIFY COLUMN status ENUM(
        'PREPARING',
        'WAITING_MEDICAL_VALIDATION',
        'WAITING_DEPARTURE',
        'WAITING_PUBLICATION',
        'PUBLISHED',
        'WAITING_G4_SYNC',
        'COMPLETED',
        'CANCELLED'
    ) NOT NULL DEFAULT 'PREPARING';
