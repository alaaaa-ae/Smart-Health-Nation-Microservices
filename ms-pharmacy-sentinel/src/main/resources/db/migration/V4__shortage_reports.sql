CREATE TABLE shortage_report (
    id                UUID         PRIMARY KEY,
    pharmacy_code     VARCHAR(64)  NOT NULL,
    medication_system VARCHAR(255) NOT NULL,
    medication_code   VARCHAR(128) NOT NULL,
    availability      VARCHAR(24)  NOT NULL CHECK (availability IN ('LOW_STOCK', 'OUT_OF_STOCK')),
    status            VARCHAR(24)  NOT NULL CHECK (status IN ('REPORTED', 'RESOLVED')),
    reporter_uid      VARCHAR(64)  NOT NULL,
    reported_at       TIMESTAMPTZ  NOT NULL,
    resolved_by_uid   VARCHAR(64),
    resolved_at       TIMESTAMPTZ,
    CONSTRAINT ck_shortage_resolution_fields CHECK (
        (status = 'REPORTED' AND resolved_by_uid IS NULL AND resolved_at IS NULL)
        OR (status = 'RESOLVED' AND resolved_by_uid IS NOT NULL AND resolved_at IS NOT NULL)
    )
);

-- Prevent duplicate active reports from one pharmacy for the same medication reference.
CREATE UNIQUE INDEX uk_shortage_active_pharmacy_medication
    ON shortage_report (pharmacy_code, medication_system, medication_code)
    WHERE status = 'REPORTED';

CREATE INDEX ix_shortage_pharmacy_reported_at
    ON shortage_report (pharmacy_code, reported_at DESC);

CREATE INDEX ix_shortage_medication_reported_at
    ON shortage_report (medication_system, medication_code, reported_at DESC);

CREATE TABLE shortage_report_event (
    id          BIGSERIAL    PRIMARY KEY,
    report_id   UUID         NOT NULL REFERENCES shortage_report (id),
    event_type  VARCHAR(24)  NOT NULL CHECK (event_type IN ('REPORTED', 'RESOLVED')),
    actor_uid   VARCHAR(64)  NOT NULL,
    occurred_at TIMESTAMPTZ  NOT NULL
);

CREATE INDEX ix_shortage_report_event_report_id
    ON shortage_report_event (report_id, occurred_at);
