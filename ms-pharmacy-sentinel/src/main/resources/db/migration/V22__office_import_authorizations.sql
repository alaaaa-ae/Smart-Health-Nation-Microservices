ALTER TABLE pharmacy_office
    ALTER COLUMN latitude DROP NOT NULL,
    ALTER COLUMN longitude DROP NOT NULL,
    ADD CONSTRAINT pharmacy_office_coordinate_pair CHECK ((latitude IS NULL) = (longitude IS NULL));

CREATE TABLE pharmacy_office_authorization (
    pharmacy_code VARCHAR(64) PRIMARY KEY REFERENCES pharmacy_office(code),
    number VARCHAR(100) NOT NULL,
    decision_date DATE NOT NULL,
    authority VARCHAR(160) NOT NULL
);
