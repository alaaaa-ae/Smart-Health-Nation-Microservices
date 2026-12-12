ALTER TABLE pharmacy_office
    ADD COLUMN sector VARCHAR(16) NOT NULL DEFAULT 'PRIVATE'
        CHECK (sector IN ('PRIVATE', 'PUBLIC'));

ALTER TABLE dispensation_outbox
    ADD COLUMN sector VARCHAR(16);

UPDATE dispensation_outbox event
SET sector = office.sector
FROM dispensation_transaction transaction_row
JOIN pharmacy_office office ON office.code = transaction_row.office_code
WHERE transaction_row.id = event.dispensation_id;

ALTER TABLE dispensation_outbox
    ALTER COLUMN sector SET NOT NULL,
    ADD CONSTRAINT dispensation_outbox_sector_check CHECK (sector IN ('PRIVATE', 'PUBLIC'));

CREATE INDEX pharmacy_office_sector_territory_idx
    ON pharmacy_office (sector, region_code, province_code, commune_code, active);

-- The multilingual form contract is pending. Store its payload as JSONB so its
-- agreed fields can be mapped without coupling this service to an unfinished form.
CREATE TABLE private_pharmacy_application (
    id UUID PRIMARY KEY,
    external_request_id VARCHAR(128) UNIQUE,
    form_payload JSONB NOT NULL,
    status VARCHAR(24) NOT NULL DEFAULT 'RECEIVED'
        CHECK (status IN ('RECEIVED', 'UNDER_REVIEW', 'APPROVED', 'REJECTED')),
    submitted_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    reviewed_by_uid VARCHAR(64),
    reviewed_at TIMESTAMPTZ,
    review_note VARCHAR(1000),
    created_pharmacy_code VARCHAR(64) REFERENCES pharmacy_office(code),
    CONSTRAINT private_application_review_state_check CHECK (
        (status IN ('RECEIVED', 'UNDER_REVIEW') AND reviewed_at IS NULL)
        OR (status IN ('APPROVED', 'REJECTED') AND reviewed_at IS NOT NULL)
    ),
    CONSTRAINT private_application_approved_pharmacy_check CHECK (
        status <> 'APPROVED' OR created_pharmacy_code IS NOT NULL
    )
);

CREATE INDEX private_pharmacy_application_review_idx
    ON private_pharmacy_application (status, submitted_at);
