CREATE TABLE medication_catalog (
    id UUID PRIMARY KEY,
    system VARCHAR(255) NOT NULL,
    code VARCHAR(128) NOT NULL,
    international_nonproprietary_name VARCHAR(160) NOT NULL,
    brand_name VARCHAR(160) NOT NULL,
    strength VARCHAR(80) NOT NULL,
    pharmaceutical_form VARCHAR(80) NOT NULL,
    atc_code VARCHAR(32),
    dispensing_unit VARCHAR(64) NOT NULL,
    product_class VARCHAR(120) NOT NULL,
    ordonnance_requise BOOLEAN NOT NULL,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    CONSTRAINT medication_catalog_reference_unique UNIQUE (system, code)
);
