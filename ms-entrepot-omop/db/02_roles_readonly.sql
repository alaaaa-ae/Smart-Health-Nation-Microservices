-- =============================================================================
-- Rôle PostgreSQL en lecture seule pour ms-ia-complications
-- =============================================================================
-- Script idempotent :
--   - Crée le rôle `entrepot_readonly` s'il n'existe pas encore.
--   - Accorde CONNECT sur la base courante, USAGE + SELECT (tables actuelles
--     et futures via ALTER DEFAULT PRIVILEGES) sur les schémas régionaux et
--     `vocab` s'il existe.
--   - Révoque explicitement tout accès aux schémas sensibles (`admin`,
--     `analytics`, `dwh` s'ils existent) et n'accorde aucun droit d'écriture.
--
-- Usage en dev local (placeholder documenté dans ms-entrepot-omop/.env.example) :
--   psql "$DATABASE_URL" -f db/02_roles_readonly.sql
--
-- Pour surcharger le mot de passe à l'exécution :
--   PGOPTIONS="-c app.readonly_password=mon_mot_de_passe" psql "$DATABASE_URL" -f db/02_roles_readonly.sql
-- =============================================================================

DO $$
DECLARE
    ro_password TEXT := COALESCE(
        NULLIF(current_setting('app.readonly_password', true), ''),
        'change_me_readonly'
    );
    sch TEXT;
    allowed_schemas TEXT[] := ARRAY['region_fes', 'region_rabat', 'region_tanger', 'vocab'];
    restricted_schemas TEXT[] := ARRAY['admin', 'analytics', 'dwh'];
BEGIN
    -- 1. Créer le rôle dédié en lecture seule s'il n'existe pas
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'entrepot_readonly') THEN
        EXECUTE format(
            'CREATE ROLE entrepot_readonly WITH LOGIN PASSWORD %L NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION',
            ro_password
        );
    END IF;

    -- 2. Accorder la connexion à la base courante uniquement (sans création)
    EXECUTE format('GRANT CONNECT ON DATABASE %I TO entrepot_readonly', current_database());

    -- 3. Accorder USAGE + SELECT (actuel et futur) sur les schémas autorisés
    FOREACH sch IN ARRAY allowed_schemas LOOP
        IF EXISTS (SELECT 1 FROM information_schema.schemata WHERE schema_name = sch) THEN
            EXECUTE format('REVOKE CREATE ON SCHEMA %I FROM entrepot_readonly', sch);
            EXECUTE format('GRANT USAGE ON SCHEMA %I TO entrepot_readonly', sch);
            EXECUTE format('GRANT SELECT ON ALL TABLES IN SCHEMA %I TO entrepot_readonly', sch);
            EXECUTE format(
                'REVOKE INSERT, UPDATE, DELETE, TRUNCATE ON ALL TABLES IN SCHEMA %I FROM entrepot_readonly',
                sch
            );
            EXECUTE format(
                'ALTER DEFAULT PRIVILEGES IN SCHEMA %I GRANT SELECT ON TABLES TO entrepot_readonly',
                sch
            );
            EXECUTE format(
                'ALTER DEFAULT PRIVILEGES IN SCHEMA %I REVOKE INSERT, UPDATE, DELETE, TRUNCATE ON TABLES FROM entrepot_readonly',
                sch
            );
        END IF;
    END LOOP;

    -- 4. Refuser / révoquer explicitement tout accès aux schémas sensibles
    FOREACH sch IN ARRAY restricted_schemas LOOP
        IF EXISTS (SELECT 1 FROM information_schema.schemata WHERE schema_name = sch) THEN
            EXECUTE format('REVOKE ALL ON SCHEMA %I FROM entrepot_readonly, PUBLIC', sch);
            EXECUTE format('REVOKE ALL ON ALL TABLES IN SCHEMA %I FROM entrepot_readonly, PUBLIC', sch);
            EXECUTE format('REVOKE ALL ON ALL SEQUENCES IN SCHEMA %I FROM entrepot_readonly, PUBLIC', sch);
            EXECUTE format(
                'ALTER DEFAULT PRIVILEGES IN SCHEMA %I REVOKE ALL ON TABLES FROM entrepot_readonly',
                sch
            );
            EXECUTE format(
                'ALTER DEFAULT PRIVILEGES IN SCHEMA %I REVOKE ALL ON SEQUENCES FROM entrepot_readonly',
                sch
            );
        END IF;
    END LOOP;
END $$;
