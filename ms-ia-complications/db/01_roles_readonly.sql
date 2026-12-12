-- =============================================================================
-- Rôle PostgreSQL en LECTURE SEULE pour ms-ia-complications
-- =============================================================================
-- Crée le rôle `complications_ro` avec UNIQUEMENT le droit de lire les vues du
-- schéma `recherche_vues` de l'entrepôt OMOP (v_person, v_visit, v_condition,
-- v_measurement, v_drug, v_procedure) :
--   - aucun INSERT / UPDATE / DELETE / TRUNCATE ;
--   - aucun DDL (aucun CREATE sur le schéma) ;
--   - aucun accès aux schémas de données brutes `region_*` ;
--   - toute transaction du rôle est forcée en lecture seule.
--
-- Idempotent : peut être rejoué sans erreur.
--
-- Usage (dev local) :
--   psql "$DATABASE_URL" -f db/01_roles_readonly.sql
-- Surcharger le mot de passe à l'exécution :
--   PGOPTIONS="-c app.complications_ro_password=mon_mot_de_passe" \
--     psql "$DATABASE_URL" -f db/01_roles_readonly.sql
-- =============================================================================

DO $$
DECLARE
    ro_password TEXT := COALESCE(
        NULLIF(current_setting('app.complications_ro_password', true), ''),
        'change_me_readonly'
    );
    sch TEXT;
BEGIN
    -- 1. Créer (ou mettre à jour) le rôle dédié, aux droits restreints.
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'complications_ro') THEN
        EXECUTE format(
            'CREATE ROLE complications_ro WITH LOGIN PASSWORD %L NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION',
            ro_password
        );
    ELSE
        EXECUTE format(
            'ALTER ROLE complications_ro WITH LOGIN PASSWORD %L NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION',
            ro_password
        );
    END IF;

    -- 2. Durcissement : lecture seule par défaut + garde-fous.
    EXECUTE 'ALTER ROLE complications_ro SET default_transaction_read_only = on';
    EXECUTE 'ALTER ROLE complications_ro SET statement_timeout = ''30s''';
    EXECUTE 'ALTER ROLE complications_ro CONNECTION LIMIT 10';

    -- 3. Connexion à la base courante uniquement (pas de création).
    EXECUTE format('GRANT CONNECT ON DATABASE %I TO complications_ro', current_database());

    -- 4. Lecture seule des vues de l'entrepôt (schéma recherche_vues).
    IF EXISTS (SELECT 1 FROM information_schema.schemata WHERE schema_name = 'recherche_vues') THEN
        EXECUTE 'REVOKE CREATE ON SCHEMA recherche_vues FROM complications_ro';
        EXECUTE 'GRANT USAGE ON SCHEMA recherche_vues TO complications_ro';
        EXECUTE 'GRANT SELECT ON ALL TABLES IN SCHEMA recherche_vues TO complications_ro';
        EXECUTE 'REVOKE INSERT, UPDATE, DELETE, TRUNCATE ON ALL TABLES IN SCHEMA recherche_vues FROM complications_ro';
        EXECUTE 'ALTER DEFAULT PRIVILEGES IN SCHEMA recherche_vues GRANT SELECT ON TABLES TO complications_ro';
        EXECUTE 'ALTER DEFAULT PRIVILEGES IN SCHEMA recherche_vues REVOKE INSERT, UPDATE, DELETE, TRUNCATE ON TABLES FROM complications_ro';
    END IF;

    -- 5. Refuser explicitement l'accès aux schémas de données brutes par région.
    FOR sch IN
        SELECT schema_name FROM information_schema.schemata WHERE left(schema_name, 7) = 'region_'
    LOOP
        EXECUTE format('REVOKE ALL ON SCHEMA %I FROM complications_ro', sch);
        EXECUTE format('REVOKE ALL ON ALL TABLES IN SCHEMA %I FROM complications_ro', sch);
    END LOOP;
END $$;
