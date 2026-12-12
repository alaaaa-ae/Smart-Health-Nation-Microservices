-- Membre 3 : signaux sanitaires (plage de migrations V20 à V29).
-- A signal is a statistical deviation to be reviewed by an administrator; it never
-- becomes a public alert by itself (alerts belong to the alerting module).

CREATE TABLE sanitary_signal (
    id              UUID PRIMARY KEY,
    signal_type     VARCHAR(32)  NOT NULL CHECK (signal_type IN ('SALES_SPIKE', 'SHORTAGE_CLUSTER', 'MISSING_REPORTS')),
    region_code     VARCHAR(32)  NOT NULL,
    -- Therapeutic class (SALES_SPIKE), medication "system|code" (SHORTAGE_CLUSTER) or '' (MISSING_REPORTS).
    subject         VARCHAR(400) NOT NULL DEFAULT '',
    period_start    DATE         NOT NULL,
    period_end      DATE         NOT NULL CHECK (period_end >= period_start),
    observed_value  NUMERIC      NOT NULL,
    expected_value  NUMERIC      NOT NULL,
    score           NUMERIC      NOT NULL,
    status          VARCHAR(16)  NOT NULL DEFAULT 'NEW'
                    CHECK (status IN ('NEW', 'DISMISSED', 'ESCALATED')),
    detected_at     TIMESTAMPTZ  NOT NULL,
    reviewed_by_uid VARCHAR(64),
    reviewed_at     TIMESTAMPTZ,
    review_note     VARCHAR(500),
    CHECK ((status = 'NEW') = (reviewed_at IS NULL)),
    CHECK ((reviewed_at IS NULL) = (reviewed_by_uid IS NULL))
);

-- Detection can be replayed: one signal per type, region, subject and period.
CREATE UNIQUE INDEX sanitary_signal_unique
    ON sanitary_signal (signal_type, region_code, subject, period_start);

CREATE INDEX sanitary_signal_by_detection ON sanitary_signal (detected_at DESC);
CREATE INDEX sanitary_signal_by_status ON sanitary_signal (status, detected_at DESC);
