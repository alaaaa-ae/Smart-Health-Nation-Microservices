"""Tests du script ``db/init/10_recherche_vues.sh`` (rôle + vues ``recherche_vues``).

Isolation (base JETABLE uniquement)
-----------------------------------
Ces tests démarrent un conteneur Docker **jetable** (image ``postgres:16``, nom
unique ``hdh-recherche-test-<aléa>``, port hôte aléatoire), y créent une base
dédiée, puis suppriment **exclusivement** le conteneur qu'ils ont eux-mêmes créé
(par son nom exact, jamais par motif ni par nom fixe). Aucun autre conteneur,
volume ou base n'est touché : la base partagée ``data-hub-postgres`` n'est
**jamais** référencée ici. Si Docker est absent (ou indisponible), les tests sont
**ignorés** avec une raison explicite (``pytest.skip``), jamais en échec.

Le conteneur rejoue la même séquence d'initialisation que ``docker-compose`` :
``00_omop_schema.sql`` → ``01_supervision_dwh.sh`` → ``02_roles_readonly.sql``
→ (script sous test) → ``004_analytics.sql``. Le script sous test est exécuté
via ``sh`` dans le conteneur, avec les variables ``POSTGRES_USER`` /
``POSTGRES_DB`` / ``RECHERCHE_RO_PASSWORD`` (mot de passe de TEST, factice,
généré par le test : jamais écrit dans un fichier ni affiché).

La version HISTORIQUE du script (pour le test de rétro-compatibilité) est
enregistrée dans ``tests/fixtures/10_recherche_vues_ancienne.sh`` ; la version
INTERMÉDIAIRE (ayant déjà créé ``condition_end_date``) est enregistrée dans
``tests/fixtures/10_recherche_vues_intermediaire.sh`` : les tests ne dépendent
donc pas de ``git show HEAD`` (qui changerait après un commit).

Rappel du contrat : les colonnes existantes des vues (consommées par
``ms-recherche``, cf. ``VueOmop.java``) gardent leur nom, leur type et leur
ordre ; les nouvelles colonnes sont **ajoutées à la fin**.
"""

from __future__ import annotations

import datetime
import pathlib
import re
import shutil
import subprocess
import time
import uuid

import pytest

RACINE = pathlib.Path(__file__).resolve().parent.parent
DEPOT = RACINE.parent

SCRIPT = RACINE / "db" / "init" / "10_recherche_vues.sh"
SQL_SCHEMA = RACINE / "db" / "omop_schema.sql"
SH_SUPERVISION = RACINE / "db" / "01_supervision_dwh.sh"
SQL_ROLES = RACINE / "db" / "02_roles_readonly.sql"
SQL_ANALYTICS = RACINE / "db" / "migrations" / "004_analytics.sql"
FIXTURE_ANCIENNE = RACINE / "tests" / "fixtures" / "10_recherche_vues_ancienne.sh"
FIXTURE_INTERMEDIAIRE = RACINE / "tests" / "fixtures" / "10_recherche_vues_intermediaire.sh"

IMAGE = "postgres:16"
USER_ADMIN = "hdh"
MDP_ADMIN = "hdh-mdp-test"
MDP_COLLECTE = "collecte-test"
# Mot de passe de TEST : FACTICE, généré à l'exécution du test. Jamais un secret
# réel, jamais écrit dans un fichier, jamais affiché dans les logs ni le résumé.
MDP_RO = "ro-" + uuid.uuid4().hex
# Nom de conteneur TOUJOURS unique et préfixé (jamais « pg-test », qui désigne un
# conteneur utilisateur existant) ; généré ici et gardé pour la suppression finale.
NOM_CONTENEUR = "hdh-recherche-test-" + uuid.uuid4().hex[:8]
# Étiquette posée sur le conteneur, pour ne retirer QUE celui que le test a créé.
ETIQUETTE = "hdh-recherche-vues-test=1"

REGIONS = ("region_fes", "region_rabat", "region_tanger")
TABLES_OMOP = ("person", "visit_occurrence", "condition_occurrence",
               "measurement", "drug_exposure", "procedure_occurrence")

# Structure ATTENDUE (ordre EXACT : nom ET type) après application du script.
# Contrat cible FINAL : c'est la référence unique ; COLONNES_ATTENDUES (noms
# seuls) en est dérivé pour les tests qui ne regardent que les noms.
STRUCTURE_FINALE = {
    "v_person": [
        ("region", "text"),
        ("person_id", "bigint"),
        ("gender_concept_id", "integer"),
        ("tranche_age", "text"),
    ],
    "v_visit": [
        ("region", "text"),
        ("visit_occurrence_id", "bigint"),
        ("person_id", "bigint"),
        ("visit_concept_id", "integer"),
        ("visit_start_datetime", "timestamp with time zone"),
        ("visit_end_datetime", "timestamp with time zone"),
        ("visit_start_date", "date"),
        ("visit_end_date", "date"),
    ],
    "v_condition": [
        ("region", "text"),
        ("condition_occurrence_id", "bigint"),
        ("person_id", "bigint"),
        ("visit_occurrence_id", "bigint"),
        ("condition_source_value", "text"),
        ("condition_start_datetime", "timestamp with time zone"),
        ("condition_concept_id", "integer"),
        ("condition_start_date", "date"),
    ],
    "v_measurement": [
        ("region", "text"),
        ("measurement_id", "bigint"),
        ("person_id", "bigint"),
        ("measurement_source_value", "text"),
        ("measurement_datetime", "timestamp with time zone"),
        ("value_as_number", "numeric"),
        ("unit_source_value", "text"),
        ("visit_occurrence_id", "bigint"),
        ("measurement_concept_id", "integer"),
        ("measurement_date", "date"),
    ],
    "v_drug": [
        ("region", "text"),
        ("drug_exposure_id", "bigint"),
        ("person_id", "bigint"),
        ("drug_source_value", "text"),
        ("drug_exposure_start_datetime", "timestamp with time zone"),
        ("drug_exposure_end_datetime", "timestamp with time zone"),
        ("quantity", "numeric"),
        ("drug_concept_id", "integer"),
        ("drug_type_concept_id", "integer"),
        ("days_supply", "numeric"),
        ("drug_exposure_start_date", "date"),
        ("drug_exposure_end_date", "date"),
    ],
    "v_procedure": [
        ("region", "text"),
        ("procedure_occurrence_id", "bigint"),
        ("person_id", "bigint"),
        ("visit_occurrence_id", "bigint"),
        ("procedure_concept_id", "integer"),
        ("procedure_source_value", "text"),
        ("procedure_datetime", "timestamp with time zone"),
        ("procedure_date", "date"),
    ],
}

# Noms seuls (dérivés), pour les tests qui n'examinent que les noms.
COLONNES_ATTENDUES = {
    vue: [nom for nom, _ in structure] for vue, structure in STRUCTURE_FINALE.items()
}


def _structure_attendue(vue: str) -> list[str]:
    """``position|nom|type`` attendus, dans l'ordre (1-based)."""
    return [f"{i}|{nom}|{typ}" for i, (nom, typ) in enumerate(STRUCTURE_FINALE[vue], start=1)]


# Colonnes PRÉ-EXISTANTES (contrat ms-recherche / VueOmop.java) : elles doivent
# rester, même nom, même type, même ordre, au DÉBUT de chaque vue.
COLONNES_ANCIENNES = {
    "v_person": ["region", "person_id", "gender_concept_id", "tranche_age"],
    "v_visit": ["region", "visit_occurrence_id", "person_id", "visit_concept_id",
                "visit_start_datetime", "visit_end_datetime"],
    "v_condition": ["region", "condition_occurrence_id", "person_id", "visit_occurrence_id",
                    "condition_source_value", "condition_start_datetime"],
    "v_measurement": ["region", "measurement_id", "person_id", "measurement_source_value",
                      "measurement_datetime", "value_as_number", "unit_source_value"],
    "v_drug": ["region", "drug_exposure_id", "person_id", "drug_source_value",
               "drug_exposure_start_datetime", "drug_exposure_end_datetime", "quantity"],
}

# Ne doivent JAMAIS apparaître dans une vue (identifiants / pseudonyme).
COLONNES_INTERDITES = (
    "person_source_value", "visit_source_value", "care_site_source_value",
    "care_site_source_id", "procedure_source_id",
)


# ---------------------------------------------------------------------------
# Outils Docker + psql
# ---------------------------------------------------------------------------
def _docker(*args, stdin=None, check=True):
    """Lance ``docker`` en transmettant le stdin en OCTETS.

    Important (Windows) : en mode texte, :mod:`subprocess` traduit ``\\n`` en
    ``\\r\\n`` à l'écriture sur le stdin du conteneur, ce qui corrompt les scripts
    shell (``set -eu`` devient ``set -eu\\r`` -> « Illegal option »). On encode
    donc le stdin en UTF-8 et on décode explicitement les sorties.
    """
    donnees = stdin.encode("utf-8") if isinstance(stdin, str) else stdin
    kwargs = {"capture_output": True, "check": False}
    if donnees is not None:
        kwargs["input"] = donnees
    else:
        kwargs["stdin"] = subprocess.DEVNULL
    r = subprocess.run(["docker", *args], **kwargs)
    sortie = (r.stdout or b"").decode("utf-8", "replace")
    erreur = (r.stderr or b"").decode("utf-8", "replace")
    if check and r.returncode != 0:
        raise subprocess.CalledProcessError(r.returncode, r.args,
                                            output=sortie, stderr=erreur)
    return subprocess.CompletedProcess(r.args, r.returncode, sortie, erreur)


class Bac:
    """Base jetable dans le conteneur, avec ses outils ``psql`` / script."""

    def __init__(self, conteneur: str, nom: str):
        self.conteneur = conteneur
        self.nom = nom

    def _exec(self, args, stdin=None, env=None, check=True):
        cmd = ["exec", "-i"]
        for cle, valeur in (env or {}).items():
            cmd += ["-e", f"{cle}={valeur}"]
        cmd += [self.conteneur, *args]
        return _docker(*cmd, stdin=stdin, check=check)

    def psql(self, sql: str, user: str = USER_ADMIN, base: str | None = None, check: bool = True):
        return self._exec(
            ["psql", "-v", "ON_ERROR_STOP=1", "-U", user, "-d", base or self.nom,
             "-tA", "-c", sql],
            check=check,
        )

    def psql_fichier(self, chemin: pathlib.Path):
        return self._exec(
            ["psql", "-v", "ON_ERROR_STOP=1", "-U", USER_ADMIN, "-d", self.nom, "-f", "-"],
            stdin=chemin.read_text(encoding="utf-8"),
        )

    def executer_script(self, contenu: str | None = None, check: bool = True, base: str | None = None):
        if contenu is None:
            contenu = SCRIPT.read_text(encoding="utf-8")
        return self._exec(
            ["sh"], stdin=contenu,
            env={"POSTGRES_USER": USER_ADMIN, "POSTGRES_DB": base or self.nom,
                 "RECHERCHE_RO_PASSWORD": MDP_RO},
            check=check,
        )

    # -- lecture de la structure -------------------------------------------
    def colonnes(self, vue: str) -> list[str]:
        out = self.psql(
            "SELECT column_name FROM information_schema.columns "
            f"WHERE table_schema='recherche_vues' AND table_name='{vue}' "
            "ORDER BY ordinal_position"
        ).stdout
        return [l for l in out.splitlines() if l]

    def types(self, vue: str) -> dict[str, str]:
        out = self.psql(
            "SELECT column_name || '|' || data_type FROM information_schema.columns "
            f"WHERE table_schema='recherche_vues' AND table_name='{vue}' "
            "ORDER BY ordinal_position"
        ).stdout
        return dict(l.split("|", 1) for l in out.splitlines() if l)

    def colonnes_avec_type(self, vue: str) -> list[str]:
        """Structure exacte d'une vue : ``position|nom|type``, dans l'ordre."""
        out = self.psql(
            "SELECT ordinal_position || '|' || column_name || '|' || data_type "
            "FROM information_schema.columns "
            f"WHERE table_schema='recherche_vues' AND table_name='{vue}' "
            "ORDER BY ordinal_position"
        ).stdout
        return [l for l in out.splitlines() if l]

    def lignes(self, sql: str, user: str = USER_ADMIN) -> list[str]:
        return [l for l in self.psql(sql, user=user).stdout.splitlines() if l]


# ---------------------------------------------------------------------------
# Fixture conteneur + bases jetables
# ---------------------------------------------------------------------------
def _conteneur_est_le_notre(nom: str) -> bool:
    """Vrai si le conteneur ``nom`` porte bien l'étiquette posée par ce test."""
    r = _docker("inspect", "-f",
                '{{ index .Config.Labels "hdh-recherche-vues-test" }}', nom, check=False)
    return r.returncode == 0 and r.stdout.strip() == "1"


@pytest.fixture(scope="module")
def conteneur():
    if shutil.which("docker") is None:
        pytest.skip("Docker absent : tests des vues recherche_vues ignorés.")
    nom = NOM_CONTENEUR
    try:
        # Nom unique + port hôte ALÉATOIRE sur loopback, étiquette de traçabilité.
        _docker("run", "-d", "--name", nom,
                "--label", ETIQUETTE,
                "-p", "127.0.0.1::5432",
                "-e", f"POSTGRES_USER={USER_ADMIN}",
                "-e", f"POSTGRES_PASSWORD={MDP_ADMIN}",
                "-e", "POSTGRES_DB=postgres",
                IMAGE)
    except subprocess.CalledProcessError as e:  # pragma: no cover - dépend du poste
        pytest.skip(f"Docker indisponible (démon non démarré ?) : {e.stderr}")

    try:
        limite = time.time() + 90
        while time.time() < limite:
            r = _docker("exec", nom, "psql", "-U", USER_ADMIN, "-d", "postgres",
                        "-tAc", "SELECT 1", check=False)
            if r.returncode == 0 and r.stdout.strip() == "1":
                break
            time.sleep(2)
        else:  # pragma: no cover - dépend du poste
            pytest.skip("Le PostgreSQL jetable n'a pas démarré à temps.")
        yield nom
    finally:
        # On ne supprime QUE le conteneur créé par ce test : vérifié par son
        # étiquette ET son nom exact (jamais par motif, jamais par nom fixe).
        if _conteneur_est_le_notre(nom):
            _docker("rm", "-f", nom, check=False)


def _base_preparee(conteneur: str) -> Bac:
    """Base jetable initialisée (00 → 01 → 02 → 004), SANS le script sous test."""
    nom = "base_" + uuid.uuid4().hex[:10]
    bac = Bac(conteneur, nom)
    bac._exec(["psql", "-v", "ON_ERROR_STOP=1", "-U", USER_ADMIN, "-d", "postgres",
               "-c", f'CREATE DATABASE "{nom}"'])
    bac.psql_fichier(SQL_SCHEMA)
    bac._exec(["sh"], stdin=SH_SUPERVISION.read_text(encoding="utf-8"),
              env={"POSTGRES_USER": USER_ADMIN, "POSTGRES_DB": nom,
                   "COLLECTE_HDH_PASSWORD": MDP_COLLECTE})
    bac.psql_fichier(SQL_ROLES)
    bac.psql_fichier(SQL_ANALYTICS)
    return bac


def _annee_courante() -> int:
    """Année en cours dans le fuseau FIXE UTC+1 (règle du script)."""
    return datetime.datetime.now(datetime.timezone(datetime.timedelta(hours=1))).year


def _tranche_attendue(annee_naissance: int) -> str | None:
    """Reproduit la règle de ``pseudonymisation`` sur la SEULE année."""
    age = _annee_courante() - annee_naissance
    if age < 0:
        return None
    if age >= 85:
        return "85+"
    borne = (age // 5) * 5
    return f"{borne}-{borne + 4}"


# ---------------------------------------------------------------------------
# 1. Structure : colonnes, ordre, types
# ---------------------------------------------------------------------------
def test_colonnes_ordre_et_types(conteneur):
    """Égalité EXACTE (position | nom | type) de CHAQUE colonne de CHAQUE vue."""
    bac = _base_preparee(conteneur)
    bac.executer_script()

    for vue in STRUCTURE_FINALE:
        reelles = bac.colonnes_avec_type(vue)          # ['1|region|text', ...]
        assert reelles == _structure_attendue(vue), f"structure exacte de {vue}"


def test_aucune_colonne_interdite(conteneur):
    bac = _base_preparee(conteneur)
    bac.executer_script()
    for vue in COLONNES_ATTENDUES:
        reelles = bac.colonnes(vue)
        for interdit in COLONNES_INTERDITES:
            assert interdit not in reelles, f"{interdit} exposé par {vue}"


def test_liste_unique_des_regions_dans_le_script():
    """Les régions ne sont définies qu'à UN endroit dans le CODE (hors commentaires) :
    le SQL des vues ne les recopie pas."""
    # on ignore les lignes de commentaire (« # … ») pour ne compter que le code
    code = "\n".join(
        l for l in SCRIPT.read_text(encoding="utf-8").splitlines()
        if not l.lstrip().startswith("#")
    )
    assert code.count("region_fes") == 1, "une seule liste de régions attendue"
    assert code.count("region_rabat") == 1
    assert code.count("region_tanger") == 1
    assert "ARRAY['region_fes', 'region_rabat', 'region_tanger']" in code


# ---------------------------------------------------------------------------
# 2. Rôle : droits
# ---------------------------------------------------------------------------
def test_droits_du_role(conteneur):
    bac = _base_preparee(conteneur)
    bac.executer_script()

    # les 4 schémas sensibles existent bien (sinon le test ne prouve rien)
    n = bac.psql(
        "SELECT count(*) FROM information_schema.schemata "
        "WHERE schema_name IN ('vocab','admin','analytics','dwh')"
    ).stdout.strip()
    assert n == "4"

    # lecture des vues autorisée
    assert bac.psql("SELECT count(*) FROM recherche_vues.v_person", user="ms_recherche_ro").returncode == 0
    assert bac.psql("SELECT count(*) FROM recherche_vues.v_procedure", user="ms_recherche_ro").returncode == 0

    # schéma régional refusé au niveau du schéma
    r = bac.psql("SELECT count(*) FROM region_fes.person", user="ms_recherche_ro", check=False)
    assert r.returncode != 0
    assert "permission denied for schema region_fes" in r.stderr

    # écriture refusée (transaction en lecture seule). On tente un DDL : un
    # INSERT dans v_person échouerait d'abord pour « union view not updatable »,
    # tandis qu'un CREATE déclenche directement le contrôle read-only.
    r = bac.psql("CREATE TEMP TABLE ecriture_interdite (x int)",
                 user="ms_recherche_ro", check=False)
    assert r.returncode != 0
    assert "read-only transaction" in r.stderr

    # aucun droit sur vocab / admin / dwh (refus au niveau du schéma)
    for schema, table in (("vocab", "concept"), ("admin", "journal_ingestion"),
                          ("dwh", "element_catalogue")):
        r = bac.psql(f"SELECT count(*) FROM {schema}.{table}", user="ms_recherche_ro", check=False)
        assert r.returncode != 0, f"{schema}.{table} ne devrait pas être lisible"
        assert f"permission denied for schema {schema}" in r.stderr

    # aucun droit sur analytics
    assert bac.psql(
        "SELECT has_schema_privilege('ms_recherche_ro','analytics','USAGE')"
    ).stdout.strip() == "f"
    assert bac.psql(
        "SELECT has_schema_privilege('ms_recherche_ro','recherche_vues','USAGE')"
    ).stdout.strip() == "t"


# ---------------------------------------------------------------------------
# 3. compatibilité : ancien script puis nouveau (vues existantes conservées)
# ---------------------------------------------------------------------------
def _script_precedent() -> str:
    """Version HISTORIQUE du script, enregistrée en fixture (indépendante de git)."""
    return FIXTURE_ANCIENNE.read_text(encoding="utf-8")


def test_ancien_script_puis_nouveau(conteneur):
    bac = _base_preparee(conteneur)

    bac.executer_script(contenu=_script_precedent())
    # l'ancienne version ne crée que les 5 vues historiques (pas de v_procedure)
    av = {vue: bac.colonnes_avec_type(vue) for vue in COLONNES_ANCIENNES}
    for vue, anciennes in COLONNES_ANCIENNES.items():
        assert [c.split("|")[1] for c in av[vue]] == anciennes
    assert bac.colonnes("v_procedure") == [], "v_procedure ne doit pas exister avant"

    # le nouveau script s'applique par-dessus, sans DROP VIEW
    bac.executer_script()
    for vue, structure in av.items():
        maintenant = bac.colonnes_avec_type(vue)
        # préfixe historique : MÊMES position, nom ET type (CREATE OR REPLACE
        # VIEW échouerait si le type d'une colonne existante changeait).
        assert maintenant[:len(structure)] == structure, f"préfixe historique perdu sur {vue}"
    for vue, attendues in COLONNES_ATTENDUES.items():
        assert bac.colonnes(vue) == attendues
    # tranche_age reste de type text et en 4e position de v_person
    assert bac.colonnes_avec_type("v_person")[3] == "4|tranche_age|text"
    # le rôle lit toujours après remplacement des vues
    assert bac.psql("SELECT count(*) FROM recherche_vues.v_visit", user="ms_recherche_ro").returncode == 0
    assert bac.psql("SELECT count(*) FROM recherche_vues.v_procedure", user="ms_recherche_ro").returncode == 0


def test_rejouable_deux_fois(conteneur):
    bac = _base_preparee(conteneur)
    bac.executer_script()
    avant = {vue: bac.colonnes(vue) for vue in COLONNES_ATTENDUES}
    bac.executer_script()  # 2e exécution
    apres = {vue: bac.colonnes(vue) for vue in COLONNES_ATTENDUES}
    assert avant == apres


def test_migration_depuis_version_intermediaire_echoue(conteneur):
    """Depuis la version INTERMÉDIAIRE (ayant déjà créé ``condition_end_date``), le
    nouveau script ÉCHOUE : ``CREATE OR REPLACE VIEW`` ne peut pas RETIRER une
    colonne (« cannot drop columns from view »).

    Ce cas n'a pas à réussir : le test vérifie (1) que l'erreur est EXPLICITE et
    (2) que le script DOCUMENTE, dans son en-tête, la procédure manuelle de
    migration (DROP VIEW de v_condition / v_measurement / v_drug, puis rejeu ; le
    GRANT final restitue les droits au rôle).
    """
    bac = _base_preparee(conteneur)

    # 1) on pose la version intermédiaire -> v_condition contient la colonne en trop
    bac.executer_script(contenu=FIXTURE_INTERMEDIAIRE.read_text(encoding="utf-8"))
    assert "condition_end_date" in bac.colonnes("v_condition")

    # 2) le nouveau script échoue avec un message clair (pas de DROP VIEW silencieux)
    r = bac.executer_script(check=False)
    assert r.returncode != 0
    assert "cannot drop columns from view" in r.stderr

    # 3) la procédure manuelle est bien documentée dans l'en-tête du script
    entete = SCRIPT.read_text(encoding="utf-8")
    assert "cannot drop columns from view" in entete
    for vue in ("v_condition", "v_measurement", "v_drug"):
        assert f"DROP VIEW recherche_vues.{vue}" in entete


# ---------------------------------------------------------------------------
# 4. Données : tranche_age calculée + codes de région courts
# ---------------------------------------------------------------------------
def test_tranche_age_calculee_et_repli(conteneur):
    bac = _base_preparee(conteneur)
    bac.executer_script()

    nait = 1980
    bac.psql(
        "INSERT INTO region_fes.person (person_source_value, gender_concept_id, tranche_age, year_of_birth) "
        "VALUES ('P-YOB', 8507, '00-04', %d)" % nait)
    bac.psql(
        "INSERT INTO region_fes.person (person_source_value, gender_concept_id, tranche_age, year_of_birth) "
        "VALUES ('P-NULL', 8532, '70-74', NULL)")
    bac.psql(
        "INSERT INTO region_fes.person (person_source_value, gender_concept_id, tranche_age, year_of_birth) "
        "VALUES ('P-FUTUR', 8507, '50-54', %d)" % (_annee_courante() + 5))

    lignes = bac.lignes("SELECT tranche_age FROM recherche_vues.v_person ORDER BY person_id")
    assert lignes == [_tranche_attendue(nait), "70-74", "50-54"]

    # 'region' expose le code COURT (jamais 'region_fes')
    assert bac.lignes("SELECT DISTINCT region FROM recherche_vues.v_person") == ["fes"]
    assert bac.lignes(
        "SELECT count(*) FROM recherche_vues.v_person WHERE region LIKE 'region\\_%'") == ["0"]


def test_colonnes_date_derivees_des_datetime(conteneur):
    bac = _base_preparee(conteneur)
    bac.executer_script()
    bac.psql(
        "INSERT INTO region_fes.person (person_source_value, gender_concept_id, tranche_age) "
        "VALUES ('P-DATE', 8507, '40-44')")
    bac.psql(
        "INSERT INTO region_fes.visit_occurrence (person_id, visit_concept_id, visit_start_datetime, visit_end_datetime) "
        "SELECT person_id, 9201, TIMESTAMPTZ '2024-03-15 10:00:00+00', TIMESTAMPTZ '2024-03-16 09:00:00+00' "
        "FROM region_fes.person WHERE person_source_value='P-DATE'")
    assert bac.lignes(
        "SELECT visit_start_date, visit_end_date FROM recherche_vues.v_visit") == ["2024-03-15|2024-03-16"]


def test_date_heure_locale_maroc(conteneur):
    """Décision 1 + fuseau FIXE UTC+1 : un événement daté en heure du Maroc garde
    la date LOCALE.

    Exemples exigés : ``2026-11-20T00:30:00+01:00`` -> ``2026-11-20`` et
    ``2026-11-19T23:30:00+01:00`` -> ``2026-11-19``. La date ne dépend PAS du
    fuseau de session/serveur (décalage fixe, insensible au tzdata de l'image).
    """
    bac = _base_preparee(conteneur)
    bac.executer_script()
    bac.psql(
        "INSERT INTO region_fes.person (person_source_value, gender_concept_id, tranche_age) "
        "VALUES ('P-MINUIT', 8507, '40-44')")
    bac.psql(
        "INSERT INTO region_fes.visit_occurrence (person_id, visit_concept_id, visit_start_datetime) "
        "SELECT person_id, 9201, TIMESTAMPTZ '2026-11-20 00:30:00+01' "
        "FROM region_fes.person WHERE person_source_value='P-MINUIT';"
        "INSERT INTO region_fes.visit_occurrence (person_id, visit_concept_id, visit_start_datetime) "
        "SELECT person_id, 9201, TIMESTAMPTZ '2026-11-19 23:30:00+01' "
        "FROM region_fes.person WHERE person_source_value='P-MINUIT'")

    # 00:30 (+01) reste le 20 ; 23:30 (+01) reste le 19
    assert bac.lignes(
        "SELECT visit_occurrence_id || '|' || visit_start_date FROM recherche_vues.v_visit "
        "ORDER BY visit_occurrence_id") == ["1|2026-11-20", "2|2026-11-19"]

    # la date est indépendante du fuseau de session/serveur : on force Los Angeles
    r = bac._exec(
        ["psql", "-v", "ON_ERROR_STOP=1", "-U", "ms_recherche_ro", "-d", bac.nom,
         "-tA", "-c",
         "SELECT visit_occurrence_id || '|' || visit_start_date "
         "FROM recherche_vues.v_visit ORDER BY visit_occurrence_id"],
        env={"PGTZ": "America/Los_Angeles"})
    assert [l for l in r.stdout.splitlines() if l] == ["1|2026-11-20", "2|2026-11-19"]


# ---------------------------------------------------------------------------
# 5. Requêtes du contrat ms-recherche (VueOmop.java) exécutées avec le rôle
# ---------------------------------------------------------------------------
def test_drug_type_et_days_supply_lus_depuis_drug_exposure(conteneur):
    """``drug_type_concept_id`` et ``days_supply`` viennent de ``drug_exposure``
    (valeur FIGÉE interdite) : on insère une PRESCRIPTION et une DISPENSATION aux
    valeurs différentes, puis on relit la vue."""
    bac = _base_preparee(conteneur)
    bac.executer_script()
    bac.psql(
        "INSERT INTO region_fes.person (person_source_value, gender_concept_id, tranche_age) "
        "VALUES ('P-DRUG', 8507, '40-44');"
        # prescription : drug_type_concept_id = 38000177, days_supply = 30
        "INSERT INTO region_fes.drug_exposure "
        "(person_id, drug_source_value, drug_exposure_start_datetime, drug_type_concept_id, days_supply) "
        "SELECT person_id, 'ATC|J01', TIMESTAMPTZ '2024-03-15 12:00:00+01', 38000177, 30 "
        "FROM region_fes.person WHERE person_source_value='P-DRUG';"
        # dispensation : drug_type_concept_id = 38000175, days_supply = 7
        "INSERT INTO region_fes.drug_exposure "
        "(person_id, drug_source_value, drug_exposure_start_datetime, drug_type_concept_id, days_supply) "
        "SELECT person_id, 'ATC|J02', TIMESTAMPTZ '2024-03-16 12:00:00+01', 38000175, 7 "
        "FROM region_fes.person WHERE person_source_value='P-DRUG'")

    assert bac.lignes(
        "SELECT drug_source_value || '|' || drug_type_concept_id || '|' || days_supply "
        "FROM recherche_vues.v_drug ORDER BY drug_exposure_id"
    ) == ["ATC|J01|38000177|30", "ATC|J02|38000175|7"]


def _jeu_de_donnees(bac: Bac) -> None:
    bac.psql(
        "INSERT INTO region_fes.person (person_source_value, gender_concept_id, tranche_age, year_of_birth) "
        "VALUES ('P-VUE-1', 8507, '00-00', 1980);"
        "INSERT INTO region_fes.visit_occurrence (person_id, visit_concept_id, visit_start_datetime, visit_end_datetime) "
        "SELECT person_id, 9201, TIMESTAMPTZ '2024-03-15 10:00:00+00', TIMESTAMPTZ '2024-03-16 09:00:00+00' "
        "FROM region_fes.person WHERE person_source_value='P-VUE-1';"
        "INSERT INTO region_fes.condition_occurrence (person_id, condition_source_value, condition_start_datetime, condition_end_datetime) "
        "SELECT person_id, 'CIM10|E11', TIMESTAMPTZ '2024-03-15 10:30:00+00', TIMESTAMPTZ '2024-04-01 00:00:00+00' "
        "FROM region_fes.person WHERE person_source_value='P-VUE-1';"
        "INSERT INTO region_fes.measurement (person_id, measurement_source_value, measurement_datetime, value_as_number, unit_source_value) "
        "SELECT person_id, 'LOINC|29463-7', TIMESTAMPTZ '2024-03-15 11:00:00+00', 72.5, 'kg' "
        "FROM region_fes.person WHERE person_source_value='P-VUE-1';"
        "INSERT INTO region_fes.drug_exposure (person_id, drug_source_value, drug_exposure_start_datetime, drug_exposure_end_datetime, quantity) "
        "SELECT person_id, 'ATC|A10BA02', TIMESTAMPTZ '2024-03-15 12:00:00+00', TIMESTAMPTZ '2024-04-15 12:00:00+00', 30 "
        "FROM region_fes.person WHERE person_source_value='P-VUE-1';"
        "INSERT INTO region_fes.procedure_occurrence (procedure_occurrence_id, person_id, procedure_concept_id, procedure_source_value, procedure_datetime) "
        "SELECT 9001, person_id, 0, 'CCAM|ZZZZ', TIMESTAMPTZ '2024-03-15 13:00:00+00' "
        "FROM region_fes.person WHERE person_source_value='P-VUE-1';"
    )


def test_requetes_du_contrat_avec_le_role(conteneur):
    bac = _base_preparee(conteneur)
    bac.executer_script()
    _jeu_de_donnees(bac)

    role = "ms_recherche_ro"
    tranche = _tranche_attendue(1980)

    # cohorte() : v_person filtrée par région / sexe / tranche
    assert bac.lignes(
        "SELECT p.region || '|' || p.person_id FROM recherche_vues.v_person p "
        f"WHERE p.region IN ('fes') AND p.gender_concept_id IN (8507) "
        f"AND p.tranche_age IN ('{tranche}')", user=role) == ["fes|1"]

    # statistiques() : compte distinct par région sur v_condition
    assert bac.lignes(
        "SELECT region || '|' || count(DISTINCT person_id) FROM recherche_vues.v_condition "
        "WHERE condition_source_value = 'CIM10|E11' GROUP BY region ORDER BY region", user=role) == ["fes|1"]

    # extraction() : colonnes exactes de VueOmop, filtre date + code
    assert bac.lignes(
        "SELECT region, measurement_id, person_id, measurement_source_value, measurement_datetime, "
        "value_as_number, unit_source_value FROM recherche_vues.v_measurement "
        "WHERE measurement_datetime >= TIMESTAMPTZ '2020-01-01 00:00:00+00' "
        "AND measurement_datetime < TIMESTAMPTZ '2030-01-01 00:00:00+00' "
        "AND measurement_source_value IN ('LOINC|29463-7') ORDER BY measurement_id LIMIT 10",
        user=role) == ["fes|1|1|LOINC|29463-7|2024-03-15 11:00:00+00|72.5|kg"]

    assert bac.lignes(
        "SELECT region, visit_occurrence_id, person_id, visit_concept_id, visit_start_datetime, visit_end_datetime "
        "FROM recherche_vues.v_visit "
        "WHERE visit_start_datetime >= TIMESTAMPTZ '2020-01-01 00:00:00+00' "
        "AND visit_start_datetime < TIMESTAMPTZ '2030-01-01 00:00:00+00' ORDER BY visit_occurrence_id",
        user=role) == ["fes|1|1|9201|2024-03-15 10:00:00+00|2024-03-16 09:00:00+00"]

    assert bac.lignes(
        "SELECT region, drug_exposure_id, person_id, drug_source_value, drug_exposure_start_datetime, "
        "drug_exposure_end_datetime, quantity FROM recherche_vues.v_drug "
        "WHERE drug_exposure_start_datetime >= TIMESTAMPTZ '2020-01-01 00:00:00+00' "
        "AND drug_source_value IN ('ATC|A10BA02') ORDER BY drug_exposure_id",
        user=role) == ["fes|1|1|ATC|A10BA02|2024-03-15 12:00:00+00|2024-04-15 12:00:00+00|30"]

    # nouvelles colonnes : dates + v_procedure
    assert bac.lignes(
        "SELECT measurement_date FROM recherche_vues.v_measurement", user=role) == ["2024-03-15"]
    assert bac.lignes(
        "SELECT region, procedure_occurrence_id, procedure_concept_id, procedure_source_value, "
        "procedure_datetime, procedure_date FROM recherche_vues.v_procedure", user=role) == [
        "fes|9001|0|CCAM|ZZZZ|2024-03-15 13:00:00+00|2024-03-15"]


# ---------------------------------------------------------------------------
# 6. Génération : 4e région sans modifier le SQL des vues
# ---------------------------------------------------------------------------
def test_ajout_quatrieme_region(conteneur):
    """4e région créée avec le MÊME DDL que ``omop_schema.sql`` (pas une copie LIKE),
    dans la base jetable : aucune modification du SQL des vues n'est nécessaire."""
    bac = _base_preparee(conteneur)

    # On rejoue omop_schema.sql en ajoutant region_tetouan à la liste des régions.
    # Le fichier est idempotent (CREATE ... IF NOT EXISTS) : les 3 régions déjà
    # présentes ne sont pas recréées ; region_tetouan est créée avec exactement le
    # même DDL (mêmes tables, mêmes colonnes, mêmes types).
    ddl = SQL_SCHEMA.read_text(encoding="utf-8").replace(
        "ARRAY['region_fes', 'region_rabat', 'region_tanger']",
        "ARRAY['region_fes', 'region_rabat', 'region_tanger', 'region_tetouan']")
    bac._exec(["psql", "-v", "ON_ERROR_STOP=1", "-U", USER_ADMIN, "-d", bac.nom, "-f", "-"],
              stdin=ddl)

    n = bac.psql(
        "SELECT count(*) FROM information_schema.tables WHERE table_schema='region_tetouan' "
        "AND table_name IN ('person','visit_occurrence','condition_occurrence','measurement',"
        "'drug_exposure','procedure_occurrence')").stdout.strip()
    assert n == "6", "les 6 tables OMOP doivent exister dans la région ajoutée"

    bac.psql(
        "INSERT INTO region_tetouan.person (person_source_value, gender_concept_id, tranche_age) "
        "VALUES ('P-TET', 8507, '30-34')")

    contenu = SCRIPT.read_text(encoding="utf-8").replace(
        "ARRAY['region_fes', 'region_rabat', 'region_tanger']",
        "ARRAY['region_fes', 'region_rabat', 'region_tanger', 'region_tetouan']")
    bac.executer_script(contenu=contenu)

    assert bac.lignes("SELECT DISTINCT region FROM recherche_vues.v_person", user="ms_recherche_ro") == ["tetouan"]
    assert bac.colonnes("v_person") == COLONNES_ATTENDUES["v_person"]


# ---------------------------------------------------------------------------
# 7. Échecs explicites : nom hors liste blanche / tables manquantes
# ---------------------------------------------------------------------------
def test_nom_region_invalide_echoue(conteneur):
    bac = _base_preparee(conteneur)
    contenu = SCRIPT.read_text(encoding="utf-8").replace(
        "ARRAY['region_fes', 'region_rabat', 'region_tanger']",
        "ARRAY['region_fes', 'region_Fes']")
    r = bac.executer_script(contenu=contenu, check=False)
    assert r.returncode != 0
    assert "nom de région invalide" in r.stderr


def test_tables_manquantes_echoue(conteneur):
    bac = _base_preparee(conteneur)
    bac.psql("DROP TABLE region_tanger.procedure_occurrence")
    r = bac.executer_script(check=False)
    assert r.returncode != 0
    assert "tables OMOP manquantes" in r.stderr
