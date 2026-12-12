ALTER TABLE pharmacy_inventory
    ADD COLUMN reorder_threshold BIGINT NOT NULL DEFAULT 0
        CHECK (reorder_threshold >= 0);

ALTER TABLE shortage_report
    ADD COLUMN source VARCHAR(24) NOT NULL DEFAULT 'DECLARED'
        CHECK (source IN ('DECLARED', 'AUTOMATIC'));

ALTER TABLE shortage_report_event
    DROP CONSTRAINT shortage_report_event_event_type_check,
    ADD CONSTRAINT shortage_report_event_event_type_check
        CHECK (event_type IN ('REPORTED', 'RESOLVED', 'AVAILABILITY_CHANGED'));

CREATE INDEX ix_shortage_automatic_active_inventory
    ON shortage_report (pharmacy_code, medication_system, medication_code)
    WHERE status = 'REPORTED' AND source = 'AUTOMATIC';
