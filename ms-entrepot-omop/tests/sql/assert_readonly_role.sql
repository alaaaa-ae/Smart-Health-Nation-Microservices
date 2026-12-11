\set ON_ERROR_STOP on

-- Vérification en lecture seule des droits de entrepot_readonly.
-- À exécuter avec un compte administrateur après les migrations et
-- l'application de db/02_roles_readonly.sql.
DO $$
DECLARE
    schema_name TEXT;
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'entrepot_readonly') THEN
        RAISE EXCEPTION 'Le rôle entrepot_readonly n''existe pas';
    END IF;

    IF NOT has_schema_privilege('entrepot_readonly', 'region_fes', 'USAGE') THEN
        RAISE EXCEPTION 'USAGE doit être accordé sur region_fes';
    END IF;
    IF NOT has_table_privilege('entrepot_readonly', 'region_fes.person', 'SELECT') THEN
        RAISE EXCEPTION 'SELECT doit être accordé sur region_fes.person';
    END IF;
    IF has_table_privilege('entrepot_readonly', 'region_fes.person', 'INSERT') THEN
        RAISE EXCEPTION 'INSERT ne doit pas être accordé sur region_fes.person';
    END IF;
    IF has_table_privilege('entrepot_readonly', 'region_fes.person', 'UPDATE') THEN
        RAISE EXCEPTION 'UPDATE ne doit pas être accordé sur region_fes.person';
    END IF;
    IF has_table_privilege('entrepot_readonly', 'region_fes.person', 'DELETE') THEN
        RAISE EXCEPTION 'DELETE ne doit pas être accordé sur region_fes.person';
    END IF;

    IF EXISTS (SELECT 1 FROM information_schema.schemata WHERE schema_name = 'vocab') THEN
        IF NOT has_schema_privilege('entrepot_readonly', 'vocab', 'USAGE') THEN
            RAISE EXCEPTION 'USAGE doit être accordé sur vocab lorsqu''il existe';
        END IF;
        IF to_regclass('vocab.concept') IS NOT NULL
           AND NOT has_table_privilege('entrepot_readonly', 'vocab.concept', 'SELECT') THEN
            RAISE EXCEPTION 'SELECT doit être accordé sur vocab.concept lorsqu''il existe';
        END IF;
    END IF;

    FOREACH schema_name IN ARRAY ARRAY['admin', 'dwh', 'analytics'] LOOP
        IF EXISTS (
            SELECT 1 FROM information_schema.schemata s
            WHERE s.schema_name = schema_name
        ) AND (
            has_schema_privilege('entrepot_readonly', schema_name, 'USAGE')
            OR has_schema_privilege('entrepot_readonly', schema_name, 'CREATE')
        ) THEN
            RAISE EXCEPTION 'Aucun accès au schéma protégé % ne doit être accordé', schema_name;
        END IF;
    END LOOP;
END $$;

SELECT 'Droits entrepot_readonly conformes' AS resultat;
