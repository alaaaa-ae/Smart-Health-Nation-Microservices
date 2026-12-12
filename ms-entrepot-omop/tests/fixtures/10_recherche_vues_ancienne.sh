#!/bin/sh
# =============================================================================
# Accès en lecture seule de ms-recherche à l'entrepôt OMOP.
#
# - Rôle ms_recherche_ro : connexion autorisée, transactions en lecture seule,
#   délai maximal par requête. Aucun droit sur les schémas region_*.
# - Schéma recherche_vues : 5 vues qui fusionnent les 3 régions et ajoutent la
#   colonne "region". Les vues s'exécutent avec les droits de leur propriétaire,
#   ms_recherche_ro ne voit donc que les colonnes exposées ici.
# - Colonnes volontairement absentes : person_source_value (pseudonyme),
#   visit_source_value (identifiant FHIR), care_site_source_value (établissement).
#
# Exécuté automatiquement par l'image postgres après 00_omop_schema.sql, au
# premier démarrage (volume vide). Idempotent : on peut le relancer sur un
# volume existant :
#   docker exec -i -e RECHERCHE_RO_PASSWORD=... data-hub-postgres sh < ms-entrepot-omop/db/init/10_recherche_vues.sh
#
# Ces vues forment le contrat avec ms-recherche : toute modification doit être
# signalée à l'équipe ms-recherche.
# =============================================================================
set -e

if [ -z "$RECHERCHE_RO_PASSWORD" ]; then
    echo "10_recherche_vues.sh : RECHERCHE_RO_PASSWORD est vide, rôle ms_recherche_ro non créé." >&2
    exit 1
fi

psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB" \
     -v ro_pwd="$RECHERCHE_RO_PASSWORD" -v db="$POSTGRES_DB" <<'EOSQL'

-- ---------------------------------------------------------------------------
-- Rôle en lecture seule
-- ---------------------------------------------------------------------------
DO $$
BEGIN
    IF NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'ms_recherche_ro') THEN
        CREATE ROLE ms_recherche_ro LOGIN;
    END IF;
END $$;

ALTER ROLE ms_recherche_ro PASSWORD :'ro_pwd';
ALTER ROLE ms_recherche_ro SET default_transaction_read_only = on;
ALTER ROLE ms_recherche_ro SET statement_timeout = '30s';
ALTER ROLE ms_recherche_ro CONNECTION LIMIT 10;
GRANT CONNECT ON DATABASE :"db" TO ms_recherche_ro;

-- ---------------------------------------------------------------------------
-- Index utiles aux filtres de ms-recherche (personne, dates, codes)
-- ---------------------------------------------------------------------------
DO $$
DECLARE
    region TEXT;
BEGIN
    FOREACH region IN ARRAY ARRAY['region_fes', 'region_rabat', 'region_tanger'] LOOP
        EXECUTE format('CREATE INDEX IF NOT EXISTS idx_visit_person     ON %I.visit_occurrence (person_id, visit_start_datetime)', region);
        EXECUTE format('CREATE INDEX IF NOT EXISTS idx_condition_person ON %I.condition_occurrence (person_id, condition_start_datetime)', region);
        EXECUTE format('CREATE INDEX IF NOT EXISTS idx_condition_code   ON %I.condition_occurrence (condition_source_value)', region);
        EXECUTE format('CREATE INDEX IF NOT EXISTS idx_measurement_person ON %I.measurement (person_id, measurement_datetime)', region);
        EXECUTE format('CREATE INDEX IF NOT EXISTS idx_measurement_code ON %I.measurement (measurement_source_value)', region);
        EXECUTE format('CREATE INDEX IF NOT EXISTS idx_drug_person      ON %I.drug_exposure (person_id, drug_exposure_start_datetime)', region);
        EXECUTE format('CREATE INDEX IF NOT EXISTS idx_drug_code        ON %I.drug_exposure (drug_source_value)', region);
    END LOOP;
END $$;

-- ---------------------------------------------------------------------------
-- Vues autorisées
-- ---------------------------------------------------------------------------
CREATE SCHEMA IF NOT EXISTS recherche_vues;

CREATE OR REPLACE VIEW recherche_vues.v_person AS
    SELECT 'fes'::text AS region, person_id, gender_concept_id, tranche_age FROM region_fes.person
    UNION ALL
    SELECT 'rabat', person_id, gender_concept_id, tranche_age FROM region_rabat.person
    UNION ALL
    SELECT 'tanger', person_id, gender_concept_id, tranche_age FROM region_tanger.person;

CREATE OR REPLACE VIEW recherche_vues.v_visit AS
    SELECT 'fes'::text AS region, visit_occurrence_id, person_id, visit_concept_id,
           visit_start_datetime, visit_end_datetime FROM region_fes.visit_occurrence
    UNION ALL
    SELECT 'rabat', visit_occurrence_id, person_id, visit_concept_id,
           visit_start_datetime, visit_end_datetime FROM region_rabat.visit_occurrence
    UNION ALL
    SELECT 'tanger', visit_occurrence_id, person_id, visit_concept_id,
           visit_start_datetime, visit_end_datetime FROM region_tanger.visit_occurrence;

CREATE OR REPLACE VIEW recherche_vues.v_condition AS
    SELECT 'fes'::text AS region, condition_occurrence_id, person_id, visit_occurrence_id,
           condition_source_value, condition_start_datetime FROM region_fes.condition_occurrence
    UNION ALL
    SELECT 'rabat', condition_occurrence_id, person_id, visit_occurrence_id,
           condition_source_value, condition_start_datetime FROM region_rabat.condition_occurrence
    UNION ALL
    SELECT 'tanger', condition_occurrence_id, person_id, visit_occurrence_id,
           condition_source_value, condition_start_datetime FROM region_tanger.condition_occurrence;

CREATE OR REPLACE VIEW recherche_vues.v_measurement AS
    SELECT 'fes'::text AS region, measurement_id, person_id, measurement_source_value,
           measurement_datetime, value_as_number, unit_source_value FROM region_fes.measurement
    UNION ALL
    SELECT 'rabat', measurement_id, person_id, measurement_source_value,
           measurement_datetime, value_as_number, unit_source_value FROM region_rabat.measurement
    UNION ALL
    SELECT 'tanger', measurement_id, person_id, measurement_source_value,
           measurement_datetime, value_as_number, unit_source_value FROM region_tanger.measurement;

CREATE OR REPLACE VIEW recherche_vues.v_drug AS
    SELECT 'fes'::text AS region, drug_exposure_id, person_id, drug_source_value,
           drug_exposure_start_datetime, drug_exposure_end_datetime, quantity FROM region_fes.drug_exposure
    UNION ALL
    SELECT 'rabat', drug_exposure_id, person_id, drug_source_value,
           drug_exposure_start_datetime, drug_exposure_end_datetime, quantity FROM region_rabat.drug_exposure
    UNION ALL
    SELECT 'tanger', drug_exposure_id, person_id, drug_source_value,
           drug_exposure_start_datetime, drug_exposure_end_datetime, quantity FROM region_tanger.drug_exposure;

-- ---------------------------------------------------------------------------
-- Droits : uniquement les vues
-- ---------------------------------------------------------------------------
GRANT USAGE ON SCHEMA recherche_vues TO ms_recherche_ro;
GRANT SELECT ON ALL TABLES IN SCHEMA recherche_vues TO ms_recherche_ro;

EOSQL

echo "10_recherche_vues.sh : rôle ms_recherche_ro et schéma recherche_vues prêts."
