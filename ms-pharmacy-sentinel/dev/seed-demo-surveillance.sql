-- Local demonstration data for the collection & surveillance module (member 3). NEVER run in production.
-- Creates 5 Casablanca and 2 Fès demo offices in the sentinel network, 70 days of sales, a deliberate
-- antibiotics spike in Casablanca-Settat over the last 7 days, a shortage cluster, and two days of
-- missing reports in Fès-Meknès. Re-runnable: existing rows are kept.
--
-- docker exec -i ms-pharmacy-sentinel-pharmacy-db-1 psql -U pharmacy -d pharmacy < dev/seed-demo-surveillance.sql

BEGIN;

INSERT INTO medication_catalog (id, system, code, international_nonproprietary_name, brand_name, strength,
    pharmaceutical_form, atc_code, dispensing_unit, product_class, ordonnance_requise, active) VALUES
    (md5('demo-med-N02BE01')::uuid, 'http://www.whocc.no/atc', 'N02BE01', 'Paracétamol', 'Doliprane', '500 mg', 'Comprimé', 'N02BE01', 'Boîte', 'Analgesiques', false, true),
    (md5('demo-med-J01CA04')::uuid, 'http://www.whocc.no/atc', 'J01CA04', 'Amoxicilline', 'Clamoxyl', '1 g', 'Comprimé', 'J01CA04', 'Boîte', 'Antibiotiques', true, true),
    (md5('demo-med-A10BA02')::uuid, 'http://www.whocc.no/atc', 'A10BA02', 'Metformine', 'Glucophage', '850 mg', 'Comprimé', 'A10BA02', 'Boîte', 'Antidiabetiques', true, true),
    (md5('demo-med-R06AE07')::uuid, 'http://www.whocc.no/atc', 'R06AE07', 'Cétirizine', 'Zyrtec', '10 mg', 'Comprimé', 'R06AE07', 'Boîte', 'Antihistaminiques', false, true)
ON CONFLICT (system, code) DO NOTHING;

INSERT INTO pharmacy_office (code, name, address, region_code, province_code, active, latitude, longitude)
SELECT o.code, o.name, o.address, o.region, o.province, true, o.lat, o.lon
FROM (VALUES
    ('DEMO-CAS-01', 'Pharmacie Démo Maarif',      'Boulevard Zerktouni, Casablanca', 'CASABLANCA-SETTAT', 'CAS', 33.5890, -7.6320),
    ('DEMO-CAS-02', 'Pharmacie Démo Anfa',        'Boulevard d’Anfa, Casablanca',    'CASABLANCA-SETTAT', 'CAS', 33.5930, -7.6410),
    ('DEMO-CAS-03', 'Pharmacie Démo Hay Hassani', 'Avenue Hassan II, Casablanca',    'CASABLANCA-SETTAT', 'CAS', 33.5600, -7.6700),
    ('DEMO-CAS-04', 'Pharmacie Démo Sidi Maarouf','Rue 12, Casablanca',              'CASABLANCA-SETTAT', 'CAS', 33.5320, -7.6390),
    ('DEMO-CAS-05', 'Pharmacie Démo Ain Sebaa',   'Route de Rabat, Casablanca',      'CASABLANCA-SETTAT', 'CAS', 33.6080, -7.5370),
    ('DEMO-FES-01', 'Pharmacie Démo Fès Médina',  'Talaa Kebira, Fès',               'FES-MEKNES',        'FES', 34.0640, -4.9730),
    ('DEMO-FES-02', 'Pharmacie Démo Fès Atlas',   'Avenue des FAR, Fès',             'FES-MEKNES',        'FES', 34.0330, -5.0000)
) AS o(code, name, address, region, province, lat, lon)
ON CONFLICT (code) DO NOTHING;

INSERT INTO sentinel_enrollment (id, pharmacy_code, enrolled_at, enrolled_by)
SELECT md5('demo-enrol-' || o.code)::uuid, o.code, now() - interval '90 days', 'demo-seed'
FROM pharmacy_office o
WHERE o.code LIKE 'DEMO-%'
  AND NOT EXISTS (SELECT 1 FROM sentinel_enrollment e WHERE e.pharmacy_code = o.code AND e.ended_at IS NULL);

-- One accepted batch per office and day over the last 70 days (Fès: nothing for the last 2 days).
WITH days AS (
    SELECT o.code, d::date AS sales_date
    FROM pharmacy_office o
    CROSS JOIN generate_series(current_date - 70, current_date - 1, interval '1 day') AS d
    WHERE o.code LIKE 'DEMO-%'
      AND NOT (o.code LIKE 'DEMO-FES-%' AND d::date >= current_date - 2)
), lines AS (
    SELECT days.code, days.sales_date, m.id AS medication_id,
           -- stable pseudo-random volume per office/day/medication
           (CASE m.product_class WHEN 'Analgesiques' THEN 30 WHEN 'Antibiotiques' THEN 18
                                 WHEN 'Antidiabetiques' THEN 14 ELSE 10 END
            + abs(hashtext(days.code || days.sales_date || m.code)) % 9
            -- the spike: antibiotics in Casablanca over the last 7 days
            + CASE WHEN m.product_class = 'Antibiotiques' AND days.code LIKE 'DEMO-CAS-%'
                        AND days.sales_date >= current_date - 7 THEN 30 ELSE 0 END)::bigint AS quantity
    FROM days
    CROSS JOIN medication_catalog m
    WHERE m.system = 'http://www.whocc.no/atc' AND m.code IN ('N02BE01', 'J01CA04', 'A10BA02', 'R06AE07')
), batches AS (
    INSERT INTO sales_ingestion_batch (id, pharmacy_code, sales_date, source, payload_checksum, record_count,
        total_quantity, status, submitted_by_uid, received_at)
    SELECT md5('demo-batch-' || code || sales_date)::uuid, code, sales_date, 'API',
           md5('demo-batch-' || code || sales_date) || md5(code), count(*), sum(quantity), 'ACCEPTED', 'demo-seed',
           sales_date + interval '1 day 8 hours'
    FROM lines GROUP BY code, sales_date
    ON CONFLICT DO NOTHING
    RETURNING id
)
INSERT INTO sales_line (batch_id, medication_id, quantity)
SELECT md5('demo-batch-' || l.code || l.sales_date)::uuid, l.medication_id, l.quantity
FROM lines l
WHERE md5('demo-batch-' || l.code || l.sales_date)::uuid IN (SELECT id FROM batches);

-- Shortage cluster: amoxicillin reported out of stock by the 5 Casablanca demo offices.
INSERT INTO shortage_report (id, pharmacy_code, medication_system, medication_code, availability, status,
    reporter_uid, reported_at)
SELECT md5('demo-shortage-' || o.code)::uuid, o.code, 'http://www.whocc.no/atc', 'J01CA04', 'OUT_OF_STOCK',
       'REPORTED', 'demo-seed', now() - interval '2 days'
FROM pharmacy_office o
WHERE o.code LIKE 'DEMO-CAS-%'
ON CONFLICT DO NOTHING;

COMMIT;
