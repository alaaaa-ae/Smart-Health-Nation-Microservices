-- Durable G5 outbox: one stable event identity per immutable finalized Bundle.
-- At-least-once delivery is intentional; receivers deduplicate by event_id.
USE discharge_db;

CREATE TABLE discharge_final_bundle_outbox (
    id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    event_id    VARCHAR(100) NOT NULL,
    discharge_id BIGINT UNSIGNED NOT NULL,
    topic       VARCHAR(249) NOT NULL,
    payload_json LONGTEXT NOT NULL,
    attempts    INT NOT NULL DEFAULT 0,
    published_at DATETIME(3) NULL,
    last_error  VARCHAR(120) NULL,
    created_at  DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    CONSTRAINT uq_final_bundle_outbox_event UNIQUE (event_id),
    CONSTRAINT uq_final_bundle_outbox_discharge UNIQUE (discharge_id),
    CONSTRAINT fk_final_bundle_outbox_workflow FOREIGN KEY (discharge_id)
        REFERENCES discharge_workflows (id) ON DELETE RESTRICT ON UPDATE CASCADE,
    INDEX idx_final_bundle_outbox_pending (published_at, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
