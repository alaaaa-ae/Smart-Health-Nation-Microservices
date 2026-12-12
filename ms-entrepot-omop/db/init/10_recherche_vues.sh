#!/bin/sh
# =============================================================================
# Accès en lecture seule de ms-recherche à l'entrepôt OMOP.
#
# - Rôle ms_recherche_ro : connexion autorisée, transactions en lecture seule,
#   délai maximal par requête, limite de connexions. Aucun droit sur les
#   schémas region_*.
# - Schéma recherche_vues : vues qui fusionnent les régions disponibles et
#   ajoutent la colonne "region" (code court : 'fes', 'rabat', 'tanger').
#   Les vues s'exécutent avec les droits de leur propriétaire : ms_recherche_ro
#   ne voit donc que les colonnes exposées ici.
#
# REGIONS : une seule liste, en tête de la section « Vues autorisées »
#   (ARRAY['region_fes', 'region_rabat', 'region_tanger']). Ajouter une région
#   = ajouter un nom au format region_<code> à cette liste ; le SQL des vues
#   n'a PAS besoin d'être modifié. Chaque région doit exposer les 6 tables OMOP
#   (person, visit_occurrence, condition_occurrence, measurement, drug_exposure,
#   procedure_occurrence) ; le nom doit respecter ^region_[a-z_]+$ ; sinon le
#   script échoue explicitement (RAISE EXCEPTION).
#
# Colonnes exposées — LISTE FINALE (contrat cible avec ms-recherche). Contrainte
#   de compatibilité : les colonnes existantes gardent leur nom, leur type et
#   leur POSITION ; les nouvelles colonnes sont AJOUTÉES À LA FIN.
#   v_person      (4) : region, person_id, gender_concept_id, tranche_age
#                       (tranche_age devient CALCULÉE depuis year_of_birth, avec
#                        repli sur la valeur stockée si year_of_birth est NULL ou
#                        si l'âge calculé est négatif.)
#   v_visit       (8) : region, visit_occurrence_id, person_id, visit_concept_id,
#                       visit_start_datetime, visit_end_datetime,
#                       visit_start_date, visit_end_date
#   v_condition   (8) : region, condition_occurrence_id, person_id,
#                       visit_occurrence_id, condition_source_value,
#                       condition_start_datetime, condition_concept_id,
#                       condition_start_date
#                       (PAS de condition_end_date : le DPI n'envoie jamais de
#                        date de fin de pathologie.)
#   v_measurement(10) : region, measurement_id, person_id,
#                       measurement_source_value, measurement_datetime,
#                       value_as_number, unit_source_value, visit_occurrence_id,
#                       measurement_concept_id, measurement_date
#   v_drug       (12) : region, drug_exposure_id, person_id, drug_source_value,
#                       drug_exposure_start_datetime, drug_exposure_end_datetime,
#                       quantity, drug_concept_id, drug_type_concept_id,
#                       days_supply, drug_exposure_start_date,
#                       drug_exposure_end_date
#                       (drug_concept_id, drug_type_concept_id et days_supply sont
#                        lus tels quels depuis drug_exposure.)
#   v_procedure   (8) : region, procedure_occurrence_id, person_id,
#                       visit_occurrence_id, procedure_concept_id,
#                       procedure_source_value, procedure_datetime, procedure_date
#
# FUSEAU — décalage FIXE UTC+1 (jamais 'Africa/Casablanca', jamais 'UTC+1') :
#   les colonnes *_date et l'année courante de tranche_age utilisent
#   AT TIME ZONE INTERVAL '+01:00'. Le fuseau de référence est celui du Maroc
#   (ni UTC ni celui du serveur) afin qu'un événement à 00:30 (heure du Maroc)
#   reste daté du jour local. La forme POSIX '<+01>-1' est équivalente ; en
#   revanche 'UTC+1' est à proscrire (elle donne UTC-1 : le signe est inversé !).
#   NUANCE RAMADAN : en Ramadan l'heure légale du Maroc repasse à +00 ; un
#   décalage FIXE +01 peut donc faire changer de jour une consultation située
#   entre 23:00 et minuit pendant cette période. Écart ACCEPTÉ : le fuseau
#   'Africa/Casablanca' dépend du tzdata de l'image (non déterministe d'une
#   version à l'autre), le décalage fixe est préférable.
#
# Les colonnes *_date sont dérivées des *_datetime selon le type SQL réel de la
#   colonne : DATE ou TIMESTAMP WITHOUT TIME ZONE -> col::date ;
#   TIMESTAMP WITH TIME ZONE -> (col AT TIME ZONE INTERVAL '+01:00')::date.
#
# RECRÉATION : uniquement CREATE OR REPLACE VIEW (jamais DROP VIEW). Or
#   CREATE OR REPLACE VIEW ne peut qu'AJOUTER des colonnes en fin de vue : il ne
#   peut NI retirer NI réordonner une colonne, et échoue alors avec
#   « ERROR: cannot drop columns from view ». Migration depuis une version
#   intermédiaire ayant déjà créé condition_end_date dans v_condition : procédure
#   MANUELLE côté administrateur (sur une base à recréer), puis rejeu du script
#   (le GRANT final restitue les droits à ms_recherche_ro) :
#       DROP VIEW recherche_vues.v_condition;
#       DROP VIEW recherche_vues.v_measurement;
#       DROP VIEW recherche_vues.v_drug;
#
# Un CHANGEMENT de colonne (nom, type, ordre) casse le contrat : il doit être
#   ANNONCÉ à l'équipe ms-recherche (VueOmop.java).
#
# Colonnes volontairement absentes : person_source_value (pseudonyme),
#   visit_source_value / identifiants FHIR, care_site_source_value et
#   care_site_source_id (établissement), procedure_source_id. Aucun SELECT *.
#
# Exécuté automatiquement par l'image postgres après 00_omop_schema.sql, au
# premier démarrage (volume vide). REJOUABLE sur un volume existant (idempotent :
# CREATE INDEX IF NOT EXISTS, CREATE OR REPLACE VIEW) :
#   docker exec -i -e RECHERCHE_RO_PASSWORD=... data-hub-postgres sh < ms-entrepot-omop/db/init/10_recherche_vues.sh
#
# Ces vues forment le contrat avec ms-recherche (VueOmop.java) : toute
# modification doit être signalée à l'équipe ms-recherche.
# =============================================================================
set -e

if [ -z "$RECHERCHE_RO_PASSWORD" ]; then
    echo "10_recherche_vues.sh : RECHERCHE_RO_PASSWORD est vide, rôle ms_recherche_ro non créé." >&2
    exit 1
fi

psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB" \
     -v ro_pwd="$RECHERCHE_RO_PASSWORD" -v db="$POSTGRES_DB" <<'EOSQL'

-- ---------------------------------------------------------------------------
-- Rôle en lecture seule (inchangé)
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
-- Expression de date dérivée, adaptée au type SQL réel de la colonne.
-- Fonction TEMPORAIRE (pg_temp) : elle n'existe que le temps de la session psql
-- et n'est créée dans aucun schéma permanent.
-- ---------------------------------------------------------------------------
CREATE FUNCTION pg_temp.omop_date_expr(p_schema text, p_table text, p_col text)
RETURNS text LANGUAGE plpgsql AS $fn$
DECLARE
    t text;
BEGIN
    SELECT data_type INTO t
      FROM information_schema.columns
     WHERE table_schema = p_schema AND table_name = p_table AND column_name = p_col;
    IF t IS NULL THEN
        RAISE EXCEPTION 'Colonne introuvable : %.%.%', p_schema, p_table, p_col;
    END IF;
    IF t = 'timestamp with time zone' THEN
        -- Décalage FIXE UTC+1 (fuseau du Maroc) : déterministe, ne dépend pas du
        -- tzdata de l'image. Forme INTERVAL (le signe « + » est explicite).
        RETURN format('(%I AT TIME ZONE INTERVAL ''+01:00'')::date', p_col);
    END IF;
    -- 'date', 'timestamp without time zone', ...
    RETURN format('%I::date', p_col);
END $fn$;

-- ---------------------------------------------------------------------------
-- Vues autorisées + index, générés depuis la liste unique des REGIONS
-- ---------------------------------------------------------------------------
CREATE SCHEMA IF NOT EXISTS recherche_vues;

DO $vues$
DECLARE
    regions TEXT[] := ARRAY['region_fes', 'region_rabat', 'region_tanger'];
    region  TEXT;
    code    TEXT;
    corps   TEXT;
    tranche TEXT;
    d1      TEXT;
    d2      TEXT;
BEGIN
    -- 1) Liste blanche + présence des 6 tables OMOP dans CHAQUE région
    FOREACH region IN ARRAY regions LOOP
        IF region !~ '^region_[a-z_]+$' THEN
            RAISE EXCEPTION '10_recherche_vues.sh : nom de région invalide (attendu ^region_[a-z_]+$) : %', region;
        END IF;
        IF to_regclass(format('%I.person', region)) IS NULL
           OR to_regclass(format('%I.visit_occurrence', region)) IS NULL
           OR to_regclass(format('%I.condition_occurrence', region)) IS NULL
           OR to_regclass(format('%I.measurement', region)) IS NULL
           OR to_regclass(format('%I.drug_exposure', region)) IS NULL
           OR to_regclass(format('%I.procedure_occurrence', region)) IS NULL THEN
            RAISE EXCEPTION '10_recherche_vues.sh : tables OMOP manquantes dans le schéma % (migration 002 « cible DPI » appliquée ?)', region;
        END IF;
    END LOOP;

    -- 2) Index utiles aux filtres de ms-recherche (personne, dates, codes)
    FOREACH region IN ARRAY regions LOOP
        EXECUTE format('CREATE INDEX IF NOT EXISTS idx_visit_person      ON %I.visit_occurrence (person_id, visit_start_datetime)', region);
        EXECUTE format('CREATE INDEX IF NOT EXISTS idx_condition_person  ON %I.condition_occurrence (person_id, condition_start_datetime)', region);
        EXECUTE format('CREATE INDEX IF NOT EXISTS idx_condition_code    ON %I.condition_occurrence (condition_source_value)', region);
        EXECUTE format('CREATE INDEX IF NOT EXISTS idx_measurement_person ON %I.measurement (person_id, measurement_datetime)', region);
        EXECUTE format('CREATE INDEX IF NOT EXISTS idx_measurement_code ON %I.measurement (measurement_source_value)', region);
        EXECUTE format('CREATE INDEX IF NOT EXISTS idx_drug_person       ON %I.drug_exposure (person_id, drug_exposure_start_datetime)', region);
        EXECUTE format('CREATE INDEX IF NOT EXISTS idx_drug_code         ON %I.drug_exposure (drug_source_value)', region);
        EXECUTE format('CREATE INDEX IF NOT EXISTS idx_drug_end          ON %I.drug_exposure (drug_exposure_end_datetime)', region);
        EXECUTE format('CREATE INDEX IF NOT EXISTS idx_procedure_code    ON %I.procedure_occurrence (procedure_source_value)', region);
        EXECUTE format('CREATE INDEX IF NOT EXISTS idx_procedure_person_date ON %I.procedure_occurrence (person_id, procedure_datetime)', region);
    END LOOP;

    -- 3) v_person : tranche_age calculée (repli sur la valeur stockée)
    --    Année en cours évaluée avec le décalage FIXE UTC+1 (fuseau du Maroc).
    --    year_of_birth NULL ou âge négatif -> NULL -> repli sur tranche_age.
    tranche :=
        'COALESCE(CASE '
        || 'WHEN year_of_birth IS NULL OR (extract(year from (now() AT TIME ZONE INTERVAL ''+01:00''))::int - year_of_birth) < 0 THEN NULL '
        || 'WHEN (extract(year from (now() AT TIME ZONE INTERVAL ''+01:00''))::int - year_of_birth) >= 85 THEN ''85+'' '
        || 'ELSE (((extract(year from (now() AT TIME ZONE INTERVAL ''+01:00''))::int - year_of_birth) / 5) * 5)::text || ''-'' '
        || '|| (((extract(year from (now() AT TIME ZONE INTERVAL ''+01:00''))::int - year_of_birth) / 5) * 5 + 4)::text '
        || 'END, tranche_age)';
    corps := '';
    FOREACH region IN ARRAY regions LOOP
        code := replace(region, 'region_', '');
        corps := corps
              || CASE WHEN corps = '' THEN '' ELSE ' UNION ALL ' END
              || format('SELECT %L::text AS region, person_id, gender_concept_id, %s AS tranche_age FROM %I.person',
                        code, tranche, region);
    END LOOP;
    EXECUTE format('CREATE OR REPLACE VIEW recherche_vues.v_person AS %s', corps);

    -- 4) v_visit
    corps := '';
    FOREACH region IN ARRAY regions LOOP
        code := replace(region, 'region_', '');
        d1 := pg_temp.omop_date_expr(region, 'visit_occurrence', 'visit_start_datetime');
        d2 := pg_temp.omop_date_expr(region, 'visit_occurrence', 'visit_end_datetime');
        corps := corps
              || CASE WHEN corps = '' THEN '' ELSE ' UNION ALL ' END
              || format('SELECT %L::text AS region, visit_occurrence_id, person_id, visit_concept_id, '
                        || 'visit_start_datetime, visit_end_datetime, '
                        || '%s AS visit_start_date, %s AS visit_end_date FROM %I.visit_occurrence',
                        code, d1, d2, region);
    END LOOP;
    EXECUTE format('CREATE OR REPLACE VIEW recherche_vues.v_visit AS %s', corps);

    -- 5) v_condition (pas de date de fin : le DPI n'en envoie jamais)
    corps := '';
    FOREACH region IN ARRAY regions LOOP
        code := replace(region, 'region_', '');
        d1 := pg_temp.omop_date_expr(region, 'condition_occurrence', 'condition_start_datetime');
        corps := corps
              || CASE WHEN corps = '' THEN '' ELSE ' UNION ALL ' END
              || format('SELECT %L::text AS region, condition_occurrence_id, person_id, visit_occurrence_id, '
                        || 'condition_source_value, condition_start_datetime, condition_concept_id, '
                        || '%s AS condition_start_date FROM %I.condition_occurrence',
                        code, d1, region);
    END LOOP;
    EXECUTE format('CREATE OR REPLACE VIEW recherche_vues.v_condition AS %s', corps);

    -- 6) v_measurement
    corps := '';
    FOREACH region IN ARRAY regions LOOP
        code := replace(region, 'region_', '');
        d1 := pg_temp.omop_date_expr(region, 'measurement', 'measurement_datetime');
        corps := corps
              || CASE WHEN corps = '' THEN '' ELSE ' UNION ALL ' END
              || format('SELECT %L::text AS region, measurement_id, person_id, measurement_source_value, '
                        || 'measurement_datetime, value_as_number, unit_source_value, visit_occurrence_id, '
                        || 'measurement_concept_id, %s AS measurement_date FROM %I.measurement',
                        code, d1, region);
    END LOOP;
    EXECUTE format('CREATE OR REPLACE VIEW recherche_vues.v_measurement AS %s', corps);

    -- 7) v_drug
    corps := '';
    FOREACH region IN ARRAY regions LOOP
        code := replace(region, 'region_', '');
        d1 := pg_temp.omop_date_expr(region, 'drug_exposure', 'drug_exposure_start_datetime');
        d2 := pg_temp.omop_date_expr(region, 'drug_exposure', 'drug_exposure_end_datetime');
        corps := corps
              || CASE WHEN corps = '' THEN '' ELSE ' UNION ALL ' END
              || format('SELECT %L::text AS region, drug_exposure_id, person_id, drug_source_value, '
                        || 'drug_exposure_start_datetime, drug_exposure_end_datetime, quantity, drug_concept_id, '
                        || 'drug_type_concept_id, days_supply, '
                        || '%s AS drug_exposure_start_date, %s AS drug_exposure_end_date FROM %I.drug_exposure',
                        code, d1, d2, region);
    END LOOP;
    EXECUTE format('CREATE OR REPLACE VIEW recherche_vues.v_drug AS %s', corps);

    -- 8) v_procedure (vue nouvelle)
    corps := '';
    FOREACH region IN ARRAY regions LOOP
        code := replace(region, 'region_', '');
        d1 := pg_temp.omop_date_expr(region, 'procedure_occurrence', 'procedure_datetime');
        corps := corps
              || CASE WHEN corps = '' THEN '' ELSE ' UNION ALL ' END
              || format('SELECT %L::text AS region, procedure_occurrence_id, person_id, visit_occurrence_id, '
                        || 'procedure_concept_id, procedure_source_value, procedure_datetime, '
                        || '%s AS procedure_date FROM %I.procedure_occurrence',
                        code, d1, region);
    END LOOP;
    EXECUTE format('CREATE OR REPLACE VIEW recherche_vues.v_procedure AS %s', corps);
END $vues$;

-- ---------------------------------------------------------------------------
-- Droits : uniquement les vues (couvre aussi la nouvelle vue v_procedure)
-- ---------------------------------------------------------------------------
GRANT USAGE ON SCHEMA recherche_vues TO ms_recherche_ro;
GRANT SELECT ON ALL TABLES IN SCHEMA recherche_vues TO ms_recherche_ro;

EOSQL

echo "10_recherche_vues.sh : rôle ms_recherche_ro et schéma recherche_vues prêts."
