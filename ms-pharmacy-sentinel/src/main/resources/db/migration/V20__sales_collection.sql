-- Membre 3 : collecte des ventes (plage de migrations V20 à V29).

-- Offices enrolled in the sentinel network. Kept apart from pharmacy_office so the
-- office registry stays untouched; one row per enrolment period.
CREATE TABLE sentinel_enrollment (
    id            UUID PRIMARY KEY,
    pharmacy_code VARCHAR(64) NOT NULL REFERENCES pharmacy_office(code),
    enrolled_at   TIMESTAMPTZ NOT NULL,
    enrolled_by   VARCHAR(64) NOT NULL,
    ended_at      TIMESTAMPTZ,
    ended_by      VARCHAR(64),
    CHECK ((ended_at IS NULL) = (ended_by IS NULL))
);

CREATE UNIQUE INDEX sentinel_enrollment_one_active
    ON sentinel_enrollment (pharmacy_code)
    WHERE ended_at IS NULL;

-- One batch = the de-identified daily sales of one office. No patient data.
-- Rejected submissions are kept (without lines) so the import KPIs can count them.
CREATE TABLE sales_ingestion_batch (
    id               UUID PRIMARY KEY,
    pharmacy_code    VARCHAR(64) NOT NULL REFERENCES pharmacy_office(code),
    sales_date       DATE        NOT NULL,
    source           VARCHAR(16) NOT NULL CHECK (source IN ('CSV', 'API')),
    payload_checksum CHAR(64)    NOT NULL,
    record_count     INTEGER     NOT NULL CHECK (record_count >= 0),
    total_quantity   BIGINT      NOT NULL CHECK (total_quantity >= 0),
    status           VARCHAR(16) NOT NULL CHECK (status IN ('ACCEPTED', 'REJECTED', 'PENDING')),
    submitted_by_uid VARCHAR(64) NOT NULL,
    received_at      TIMESTAMPTZ NOT NULL,
    -- Short summary of the line errors when status = 'REJECTED' (no line content).
    rejection_reason VARCHAR(500),
    CHECK ((status = 'REJECTED') = (rejection_reason IS NOT NULL))
);

-- At most one accepted batch per office and day; resending the same file is idempotent.
CREATE UNIQUE INDEX sales_batch_one_accepted_per_day
    ON sales_ingestion_batch (pharmacy_code, sales_date)
    WHERE status = 'ACCEPTED';

CREATE INDEX sales_batch_by_date ON sales_ingestion_batch (sales_date, status);
CREATE INDEX sales_batch_by_office ON sales_ingestion_batch (pharmacy_code, received_at DESC);

-- Quantities sold per medication for one batch.
CREATE TABLE sales_line (
    batch_id      UUID   NOT NULL REFERENCES sales_ingestion_batch(id) ON DELETE CASCADE,
    medication_id UUID   NOT NULL REFERENCES medication_catalog(id),
    quantity      BIGINT NOT NULL CHECK (quantity > 0),
    PRIMARY KEY (batch_id, medication_id)
);

CREATE INDEX sales_line_by_medication ON sales_line (medication_id);
