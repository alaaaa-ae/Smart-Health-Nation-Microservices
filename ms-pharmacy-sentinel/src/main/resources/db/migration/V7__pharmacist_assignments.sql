CREATE TABLE pharmacist_assignment (
    id UUID PRIMARY KEY,
    pharmacy_code VARCHAR(64) NOT NULL REFERENCES pharmacy_office(code),
    pharmacist_uid VARCHAR(64) NOT NULL,
    inpe VARCHAR(32) NOT NULL,
    started_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    ended_at TIMESTAMPTZ
);

CREATE UNIQUE INDEX pharmacist_assignment_active_pair
    ON pharmacist_assignment (pharmacist_uid, pharmacy_code)
    WHERE ended_at IS NULL;
