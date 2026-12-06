CREATE TABLE pharmacovigilance_report (
    id                         UUID          PRIMARY KEY,
    pharmacy_code              VARCHAR(64)   NOT NULL,
    reporter_uid               VARCHAR(64)   NOT NULL,
    medication_system          VARCHAR(255)  NOT NULL,
    medication_code            VARCHAR(128)  NOT NULL,
    suspected_product_name     VARCHAR(200)  NOT NULL,
    dosage_and_route           VARCHAR(200),
    treatment_started_on       DATE,
    treatment_ended_on         DATE,
    reaction_onset_date        DATE          NOT NULL,
    reaction_description       VARCHAR(4000) NOT NULL,
    reporter_assessed_severity VARCHAR(24)   NOT NULL
        CHECK (reporter_assessed_severity IN ('SERIOUS', 'NON_SERIOUS', 'UNKNOWN')),
    reporter_reported_outcome  VARCHAR(24)   NOT NULL
        CHECK (reporter_reported_outcome IN ('RECOVERED', 'RECOVERING', 'NOT_RECOVERED', 'FATAL', 'UNKNOWN')),
    corrective_action          VARCHAR(1000),
    status                     VARCHAR(24)   NOT NULL CHECK (status = 'LOCAL_RECORDED'),
    reported_at                TIMESTAMPTZ   NOT NULL,
    CONSTRAINT ck_pharmacovigilance_treatment_dates CHECK (
        treatment_started_on IS NULL OR treatment_ended_on IS NULL OR treatment_ended_on >= treatment_started_on
    ),
    CONSTRAINT ck_pharmacovigilance_start_before_event CHECK (
        treatment_started_on IS NULL OR treatment_started_on <= reaction_onset_date
    )
);

CREATE INDEX ix_pharmacovigilance_reporter_reported_at
    ON pharmacovigilance_report (reporter_uid, reported_at DESC);
