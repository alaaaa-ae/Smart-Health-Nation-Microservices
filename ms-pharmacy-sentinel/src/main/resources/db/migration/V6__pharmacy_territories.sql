CREATE TABLE pharmacy_territory (
    province_code VARCHAR(32) PRIMARY KEY,
    region_code VARCHAR(32) NOT NULL
);

-- Demo province codes shared with Citizen. Replace or extend through a migration
-- when the team adopts the authoritative territorial contract.
INSERT INTO pharmacy_territory (province_code, region_code) VALUES
    ('RAB', 'RABAT-SALE-KENITRA'),
    ('CAS', 'CASABLANCA-SETTAT'),
    ('FES', 'FES-MEKNES'),
    ('MAR', 'MARRAKECH-SAFI'),
    ('TET', 'TANGER-TETOUAN-AL-HOCEIMA'),
    ('TNG', 'TANGER-TETOUAN-AL-HOCEIMA');
