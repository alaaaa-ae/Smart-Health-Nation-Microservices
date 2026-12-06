ALTER TABLE pharmacovigilance_report
    ADD COLUMN destination VARCHAR(16),
    ADD COLUMN submission_status VARCHAR(24) NOT NULL DEFAULT 'NOT_SUBMITTED',
    ADD COLUMN authority_reference VARCHAR(128),
    ADD COLUMN submitted_at TIMESTAMPTZ,
    ADD COLUMN submission_message VARCHAR(500);

ALTER TABLE pharmacovigilance_report
    ADD CONSTRAINT ck_pharmacovigilance_destination
        CHECK (destination IS NULL OR destination IN ('AMMPS', 'CAPM')),
    ADD CONSTRAINT ck_pharmacovigilance_submission_status
        CHECK (submission_status IN ('NOT_SUBMITTED', 'ACCEPTED', 'REJECTED', 'FAILED')),
    ADD CONSTRAINT ck_pharmacovigilance_submission_receipt
        CHECK (submission_status <> 'ACCEPTED' OR (destination IS NOT NULL AND authority_reference IS NOT NULL));

CREATE INDEX ix_pharmacovigilance_submission
    ON pharmacovigilance_report (destination, submission_status, reported_at DESC);
