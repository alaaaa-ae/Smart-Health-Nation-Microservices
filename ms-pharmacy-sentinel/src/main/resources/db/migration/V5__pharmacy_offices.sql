CREATE TABLE pharmacy_office (
    code VARCHAR(64) PRIMARY KEY,
    name VARCHAR(160) NOT NULL,
    address VARCHAR(255) NOT NULL,
    region_code VARCHAR(32) NOT NULL,
    province_code VARCHAR(32) NOT NULL,
    commune_code VARCHAR(32),
    phone VARCHAR(32),
    active BOOLEAN NOT NULL DEFAULT TRUE,
    latitude NUMERIC NOT NULL CHECK (latitude BETWEEN -90 AND 90),
    longitude NUMERIC NOT NULL CHECK (longitude BETWEEN -180 AND 180)
);
