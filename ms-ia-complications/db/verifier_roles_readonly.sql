\set ON_ERROR_STOP on

-- =============================================================================
-- Vérification des droits de complications_ro (à lancer APRÈS 01_roles_readonly.sql)
-- =============================================================================
-- Échoue (RAISE EXCEPTION) si un droit d'écriture a été accordé par erreur ou si
-- un accès aux schémas region_* subsiste. À exécuter avec un compte administrateur :
--   psql "$DATABASE_URL" -f db/verifier_roles_readonly.sql
-- =============================================================================

DO $$
DECLARE
    vue TEXT;
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'complications_ro') THEN
        RAISE EXCEPTION 'Le rôle complications_ro n''existe pas';
    END IF;

    IF NOT EXISTS (SELECT 1 FROM information_schema.schemata WHERE schema_name = 'recherche_vues') THEN
        RAISE NOTICE 'Schéma recherche_vues absent : rien à vérifier';
        RETURN;
    END IF;

    IF NOT has_schema_privilege('complications_ro', 'recherche_vues', 'USAGE') THEN
        RAISE EXCEPTION 'USAGE doit être accordé sur recherche_vues';
    END IF;
    IF has_schema_privilege('complications_ro', 'recherche_vues', 'CREATE') THEN
        RAISE EXCEPTION 'CREATE ne doit pas être accordé sur recherche_vues';
    END IF;

    FOR vue IN
        SELECT table_name FROM information_schema.views WHERE table_schema = 'recherche_vues'
    LOOP
        IF NOT has_table_privilege('complications_ro', format('recherche_vues.%I', vue), 'SELECT') THEN
            RAISE EXCEPTION 'SELECT manquant sur recherche_vues.%', vue;
        END IF;
        IF has_table_privilege('complications_ro', format('recherche_vues.%I', vue), 'INSERT')
           OR has_table_privilege('complications_ro', format('recherche_vues.%I', vue), 'UPDATE')
           OR has_table_privilege('complications_ro', format('recherche_vues.%I', vue), 'DELETE')
           OR has_table_privilege('complications_ro', format('recherche_vues.%I', vue), 'TRUNCATE') THEN
            RAISE EXCEPTION 'Droit d''écriture accordé à tort sur recherche_vues.%', vue;
        END IF;
    END LOOP;

    IF EXISTS (
        SELECT 1 FROM information_schema.schemata s
        WHERE left(s.schema_name, 7) = 'region_'
          AND (has_schema_privilege('complications_ro', s.schema_name, 'USAGE')
               OR has_schema_privilege('complications_ro', s.schema_name, 'CREATE'))
    ) THEN
        RAISE EXCEPTION 'Aucun accès aux schémas region_* ne doit être accordé';
    END IF;
END $$;

SELECT 'Droits complications_ro conformes' AS resultat;
