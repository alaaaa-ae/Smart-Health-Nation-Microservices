-- Données fictives locales pour le registre et le stock.
BEGIN;

DO $$
BEGIN
    IF current_database() <> 'pharmacy' OR inet_server_port() <> 5434 THEN
        RAISE EXCEPTION 'Ce script cible la base locale pharmacy sur le port 5434.';
    END IF;
END $$;

INSERT INTO pharmacy_office
    (code, name, address, province_code, region_code, latitude, longitude, sector)
VALUES
    ('DEMO-STOCK-PUB-RAB', 'Pharmacie publique de démonstration', 'Adresse fictive, Rabat',
     'RAB', 'RABAT-SALE-KENITRA', 34.0209, -6.8416, 'PUBLIC'),
    ('DEMO-STOCK-PRIV-RAB', 'Officine privée de démonstration', 'Adresse fictive, Rabat',
     'RAB', 'RABAT-SALE-KENITRA', 34.0218, -6.8375, 'PRIVATE')
ON CONFLICT (code) DO NOTHING;

INSERT INTO medication_catalog
    (id, system, code, international_nonproprietary_name, brand_name, strength,
     pharmaceutical_form, dispensing_unit, product_class, ordonnance_requise, active)
VALUES
    ('ecda396e-c37d-47b1-bb70-b511360de001', 'DEMO', 'STOCK-DEMO-01', 'Principe actif fictif A',
     'Produit démonstration A', '500 mg', 'Comprimé', 'Boîte', 'Démonstration', false, true),
    ('ecda396e-c37d-47b1-bb70-b511360de002', 'DEMO', 'STOCK-DEMO-02', 'Principe actif fictif B',
     'Produit démonstration B', '250 mg', 'Gélule', 'Boîte', 'Démonstration', true, true)
ON CONFLICT (system, code) DO NOTHING;

WITH initialized AS (
    INSERT INTO pharmacy_inventory (pharmacy_code, medication_id, quantity, updated_at)
    SELECT office.code, medication.id, stock.quantity, CURRENT_TIMESTAMP
    FROM (VALUES ('STOCK-DEMO-01', 24), ('STOCK-DEMO-02', 0)) AS stock(code, quantity)
    JOIN medication_catalog medication ON medication.system = 'DEMO' AND medication.code = stock.code
    JOIN pharmacy_office office ON office.code = 'DEMO-STOCK-PUB-RAB' AND office.sector = 'PUBLIC'
    ON CONFLICT (pharmacy_code, medication_id) DO NOTHING
    RETURNING pharmacy_code, medication_id, quantity, updated_at
)
INSERT INTO pharmacy_inventory_movement
    (pharmacy_code, medication_id, kind, new_quantity, reason, actor_uid, occurred_at)
SELECT pharmacy_code, medication_id, 'INITIAL', quantity, 'Initialisation de démonstration', 'demo-stock', updated_at
FROM initialized;

COMMIT;

SELECT office.code, office.sector, medication.code AS medication_code, inventory.quantity
FROM pharmacy_office office
LEFT JOIN pharmacy_inventory inventory ON inventory.pharmacy_code = office.code
LEFT JOIN medication_catalog medication ON medication.id = inventory.medication_id
WHERE office.code IN ('DEMO-STOCK-PUB-RAB', 'DEMO-STOCK-PRIV-RAB')
ORDER BY office.code, medication.code;
