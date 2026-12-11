"""
Tests du pipeline complet ``traiter_bundle`` (étape 5B) et du journal d'ingestion.

Base PostgreSQL **JETABLE** dédiée (``CREATE DATABASE hdh_traitement_test_<aléa>``),
créée sur le serveur pointé par ``TEST_DATABASE_URL`` puis supprimée ; si le rôle
n'a pas le droit ``CREATEDB``, les tests sont ignorés. Le vocabulaire n'est pas
chargé : ``concept_fn`` est un faux traducteur. Aucun pseudonyme en dur (toujours
calculé par ``pseudonymiser``).
"""

from __future__ import annotations

import json
import os
import pathlib
import uuid
from datetime import datetime, timedelta, timezone

import psycopg
import pytest
from psycopg import sql

from app.services import traiter_bundle as tb
from app.services.conversion_dpi import id_deterministe
from app.services.pseudonymisation import pseudonymiser
from app.services.routage_ressources import vider_caches

RACINE = pathlib.Path(__file__).resolve().parent.parent
SQL_SCHEMA = RACINE / "db" / "omop_schema.sql"
SAMPLES_DPI = RACINE / "data" / "samples" / "dpi"

TEST_DB = os.environ.get("TEST_DATABASE_URL",
                         "postgresql://hdh:change_me@localhost:5432/hdh")
REGIONS = ("region_fes", "region_rabat", "region_tanger")
TABLES_PATIENT = ("visit_occurrence", "condition_occurrence", "measurement",
                  "drug_exposure", "procedure_occurrence")
INS_COMPLET = "INS-0000000001"

# Comptages de référence (data/samples/dpi/ATTENDU.md).
ATTENDU = {
    "region_rabat": {
        "person": 1, "visit_occurrence": 1, "condition_occurrence": 2,
        "measurement": 2, "drug_exposure": 2, "procedure_occurrence": 1,
    },
    "region_tanger": {
        "person": 1, "visit_occurrence": 2, "condition_occurrence": 1,
        "measurement": 2, "drug_exposure": 0, "procedure_occurrence": 0,
    },
}

T0 = datetime(2026, 1, 15, 10, 0, 0, tzinfo=timezone.utc)


# ---------------------------------------------------------------------------
# Utilitaires SQL (identiques à tests/test_ecriture_omop.py)
# ---------------------------------------------------------------------------
def _decouper_sql(sql_texte: str) -> list[str]:
    instructions: list[str] = []
    tampon: list[str] = []
    i, n = 0, len(sql_texte)
    while i < n:
        c = sql_texte[i]
        if c == "-" and i + 1 < n and sql_texte[i + 1] == "-":
            fin = sql_texte.find("\n", i)
            fin = n if fin == -1 else fin + 1
            tampon.append(sql_texte[i:fin])
            i = fin
            continue
        if c == "'":
            j = i + 1
            while j < n:
                if sql_texte[j] == "'":
                    if j + 1 < n and sql_texte[j + 1] == "'":
                        j += 2
                        continue
                    j += 1
                    break
                j += 1
            tampon.append(sql_texte[i:j])
            i = j
            continue
        if c == "$":
            j = i + 1
            while j < n and (sql_texte[j].isalnum() or sql_texte[j] == "_"):
                j += 1
            if j < n and sql_texte[j] == "$":
                tag = sql_texte[i:j + 1]
                k = sql_texte.find(tag, j + 1)
                assert k != -1, f"dollar-quote non fermé : {tag}"
                tampon.append(sql_texte[i:k + len(tag)])
                i = k + len(tag)
                continue
        if c == ";":
            instr = "".join(tampon).strip()
            if instr:
                instructions.append(instr)
            tampon = []
            i += 1
            continue
        tampon.append(c)
        i += 1
    reste = "".join(tampon).strip()
    if reste:
        instructions.append(reste)
    return instructions


def _a_du_sql(instr: str) -> bool:
    for ligne in instr.splitlines():
        s = ligne.strip()
        if s and not s.startswith("--"):
            return True
    return False


def _appliquer(conn, chemin_sql: pathlib.Path) -> None:
    for instr in _decouper_sql(chemin_sql.read_text(encoding="utf-8")):
        if _a_du_sql(instr):
            conn.execute(instr)


# ---------------------------------------------------------------------------
# Fixtures
# ---------------------------------------------------------------------------
@pytest.fixture(scope="module")
def schema() -> str:
    """Base jetable avec le schéma OMOP appliqué (jamais la base partagée)."""
    nom = "hdh_traitement_test_" + uuid.uuid4().hex[:10]
    try:
        with psycopg.connect(TEST_DB, autocommit=True) as c:
            c.execute(f'CREATE DATABASE "{nom}"')
    except psycopg.Error as e:  # pragma: no cover - dépend des droits du serveur
        pytest.skip(f"Base jetable impossible à créer (droit CREATEDB requis) : {e}")

    info = psycopg.conninfo.conninfo_to_dict(TEST_DB)
    info["dbname"] = nom
    dsn = psycopg.conninfo.make_conninfo(**info)
    try:
        with psycopg.connect(dsn, autocommit=True) as c:
            _appliquer(c, SQL_SCHEMA)
        yield dsn
    finally:
        with psycopg.connect(TEST_DB, autocommit=True) as c:
            try:
                c.execute(f'DROP DATABASE IF EXISTS "{nom}" WITH (FORCE)')
            except psycopg.Error:  # pragma: no cover - PostgreSQL < 13
                c.execute(f'DROP DATABASE IF EXISTS "{nom}"')


@pytest.fixture(autouse=True)
def _cle_pseudonyme(monkeypatch):
    monkeypatch.setenv("PSEUDONYM_KEY", "cle-de-test-traiter-bundle")


@pytest.fixture(autouse=True)
def _caches_propres():
    vider_caches()
    yield
    vider_caches()


# ---------------------------------------------------------------------------
# Utilitaires de test
# ---------------------------------------------------------------------------
def _charger(nom: str) -> dict:
    with open(SAMPLES_DPI / nom, encoding="utf-8") as flux:
        return json.load(flux)


def _dossier_remplacable() -> dict:
    dossier = _charger("bundle_dpi_complet.json")
    # Le jeu de lecture tolérante contient une visite non routable. On garde
    # son organisation isolée pour vérifier qu'elle ne bloque pas le rejeu.
    dossier["entry"] = [
        entree for entree in dossier["entry"] if entree["resource"]["id"] != "cons-045"
    ]
    return dossier


def faux_concept(code, systeme):
    return {
        "E11.9": 1, "44054006": 2, "8867-4": 3, "85354-9": 4, "33756-8": 5,
        "430193006": 6, "A10BA02": 7, "A10BB12": 8,
    }.get(str(code), 0)


def _horloge_fixe():
    return T0


def _horloge_sequence(*valeurs):
    valeurs = iter(valeurs)
    return lambda: next(valeurs)


def _payload_ins(payload: dict, ins: str) -> dict:
    """Copie du payload avec l'INS du Patient remplacé (rien d'autre)."""
    copie = json.loads(json.dumps(payload))
    for entree in copie.get("entry", []):
        ressource = entree.get("resource") or {}
        if ressource.get("resourceType") == "Patient":
            for identifiant in ressource.get("identifier", []):
                if identifiant.get("system") == "urn:ma:ins":
                    identifiant["value"] = ins
    return copie


def _pseudo_et_id(ins: str):
    pseudo = pseudonymiser(ins)
    return pseudo, id_deterministe("person", pseudo)


def _comptage_patient(conn, region: str, person_id: int) -> dict[str, int]:
    comptage: dict[str, int] = {}
    for table in ("person",) + TABLES_PATIENT:
        comptage[table] = conn.execute(
            sql.SQL("SELECT count(*) FROM {}.{} WHERE person_id = %s").format(
                sql.Identifier(region), sql.Identifier(table)),
            (person_id,),
        ).fetchone()[0]
    return comptage


def _comptage_toutes_regions(conn, person_id: int) -> dict[str, dict[str, int]]:
    return {region: _comptage_patient(conn, region, person_id) for region in REGIONS}


def _care_site_id(id_fhir: str) -> int:
    return id_deterministe("care_site", id_fhir)


def _nb_journaux(conn) -> int:
    return conn.execute("SELECT count(*) FROM admin.journal_ingestion").fetchone()[0]


def _dernier_journal(conn):
    return conn.execute(
        "SELECT id, statut, pseudonyme, erreur, regions, duree_ms "
        "FROM admin.journal_ingestion ORDER BY id DESC LIMIT 1"
    ).fetchone()


def _dump_table(conn, table: str) -> str:
    lignes = conn.execute(
        sql.SQL("SELECT * FROM admin.{}").format(sql.Identifier(table))
    ).fetchall()
    return json.dumps(lignes, default=str, ensure_ascii=False)


def _ecrire_doublon(dsn: str, region: str, person_id: int, pseudo: str) -> None:
    """Insère (hors transaction du test) une personne portant DÉJÀ ``person_id``."""
    with psycopg.connect(dsn, autocommit=True) as c:
        c.execute(
            sql.SQL(
                "INSERT INTO {}.person "
                "(person_id, person_source_value, gender_concept_id, tranche_age) "
                "VALUES (%s, %s, 8507, '40-44') ON CONFLICT (person_id) DO NOTHING"
            ).format(sql.Identifier(region)),
            (person_id, pseudo),
        )


# ---------------------------------------------------------------------------
# 1. Dossier complet accepté
# ---------------------------------------------------------------------------
def test_dossier_complet_accepte(schema):
    pseudo, person_id = _pseudo_et_id(INS_COMPLET)
    with psycopg.connect(schema, autocommit=True) as conn:
        resultat = tb.traiter_bundle(_charger("bundle_dpi_complet.json"), conn, "http",
                                     concept_fn=faux_concept, horloge=_horloge_fixe)

        assert resultat.statut == "accepte"
        assert resultat.code_http == 200
        assert resultat.journal_id is not None
        assert resultat.pseudonyme == pseudo
        assert resultat.regions == ("region_rabat", "region_tanger")
        assert resultat.nb_anomalies == 2

        # Données conformes à ATTENDU.md (comptage par patient).
        for region, attendu in ATTENDU.items():
            comptage = _comptage_patient(conn, region, person_id)
            for table, nb in attendu.items():
                assert comptage[table] == nb, (region, table)

        # care_site présent (un par établissement routé).
        for region, id_fhir in (("region_rabat", "CHU-RAB-01"), ("region_tanger", "HOP-TNG-01")):
            n = conn.execute(
                sql.SQL("SELECT count(*) FROM {}.care_site WHERE care_site_id = %s").format(
                    sql.Identifier(region)),
                (_care_site_id(id_fhir),),
            ).fetchone()[0]
            assert n == 1, region

        # Une ligne de journal et 2 anomalies reliées.
        journal = _dernier_journal(conn)
        assert journal[0] == resultat.journal_id
        assert journal[1] == "accepte"
        n_anomalies = conn.execute(
            "SELECT count(*) FROM admin.anomalies WHERE journal_id = %s",
            (resultat.journal_id,),
        ).fetchone()[0]
        assert n_anomalies == 2


# ---------------------------------------------------------------------------
# 2. Rejeu (idempotence)
# ---------------------------------------------------------------------------
def test_rejeu_trois_fois_memes_comptages(schema):
    pseudo, person_id = _pseudo_et_id(INS_COMPLET)
    with psycopg.connect(schema, autocommit=True) as conn:
        avant = _nb_journaux(conn)
        for _ in range(3):
            resultat = tb.traiter_bundle(_dossier_remplacable(), conn, "kafka",
                                         concept_fn=faux_concept, horloge=_horloge_fixe)
            assert resultat.statut == "accepte"
            assert resultat.nb_anomalies == 1
        assert _nb_journaux(conn) == avant + 3

        for region, attendu in ATTENDU.items():
            comptage = _comptage_patient(conn, region, person_id)
            for table, nb in attendu.items():
                assert comptage[table] == nb, (region, table)


# ---------------------------------------------------------------------------
# 3. Rejets (aucune donnée écrite)
# ---------------------------------------------------------------------------
def test_bundle_illisible_rejete_400(schema):
    with psycopg.connect(schema, autocommit=True) as conn:
        avant = _nb_journaux(conn)
        avant_personnes = {
            region: conn.execute(
                sql.SQL("SELECT count(*) FROM {}.person").format(sql.Identifier(region))
            ).fetchone()[0]
            for region in REGIONS
        }
        resultat = tb.traiter_bundle(_charger("bundle_illisible.json"), conn, "http",
                                     concept_fn=faux_concept, horloge=_horloge_fixe)
        assert resultat.statut == "rejete"
        assert resultat.code_http == 400
        assert resultat.pseudonyme == "inconnu"
        assert _nb_journaux(conn) == avant + 1
        journal = _dernier_journal(conn)
        assert journal[1] == "rejete"
        assert journal[2] == "inconnu"
        assert journal[3] == "BundleIllisible"
        # Aucune donnée OMOP écrite (base inchangée).
        for region in REGIONS:
            n = conn.execute(
                sql.SQL("SELECT count(*) FROM {}.person").format(sql.Identifier(region))
            ).fetchone()[0]
            assert n == avant_personnes[region], region


def test_bundle_sans_patient_rejete_422(schema):
    with psycopg.connect(schema, autocommit=True) as conn:
        resultat = tb.traiter_bundle(_charger("bundle_sans_patient.json"), conn, "kafka",
                                     concept_fn=faux_concept, horloge=_horloge_fixe)
        assert resultat.statut == "rejete"
        assert resultat.code_http == 422
        journal = _dernier_journal(conn)
        assert journal[2] == "inconnu"
        assert journal[3] == "BundleInutilisable"


# ---------------------------------------------------------------------------
# 4. Sans région sur un patient déjà chargé
# ---------------------------------------------------------------------------
def test_sans_region_patient_deja_charge(schema):
    pseudo, person_id = _pseudo_et_id(INS_COMPLET)
    payload_patient_seul = {
        "resourceType": "Bundle",
        "type": "collection",
        "entry": [{"resource": {
            "resourceType": "Patient", "id": "pat-001",
            "identifier": [{"system": "urn:ma:ins", "value": INS_COMPLET}],
            "gender": "female", "birthDate": "1980-04-12",
        }}],
    }
    with psycopg.connect(schema, autocommit=True) as conn:
        # Chargement initial du dossier complet.
        assert tb.traiter_bundle(_dossier_remplacable(), conn, "http",
                                 concept_fn=faux_concept, horloge=_horloge_fixe).statut == "accepte"
        avant = _comptage_toutes_regions(conn, person_id)

        resultat = tb.traiter_bundle(payload_patient_seul, conn, "http",
                                     concept_fn=faux_concept, horloge=_horloge_fixe)
        assert resultat.statut == "sans_region"
        assert resultat.code_http == 200
        assert resultat.regions == ()
        assert _comptage_toutes_regions(conn, person_id) == avant  # base inchangée
        assert _dernier_journal(conn)[1] == "sans_region"


# ---------------------------------------------------------------------------
# 5. Échec d'écriture (violation de clé) : rollback + journal « erreur »
# ---------------------------------------------------------------------------
def test_echec_ecriture_rollback_et_journal_erreur(schema):
    ins = "INS-5B-CONFLIT"
    pseudo, person_id = _pseudo_et_id(ins)
    payload = _payload_ins(_charger("bundle_dpi_complet.json"), ins)
    # Une personne d'un AUTRE dossier occupe DÉJÀ ce person_id -> clé primaire violée.
    _ecrire_doublon(schema, "region_rabat", person_id, "P-AUTRE-DOSSIER")

    with psycopg.connect(schema, autocommit=True) as conn:
        with pytest.raises(tb.ErreurTraitement) as exc:
            tb.traiter_bundle(payload, conn, "kafka", concept_fn=faux_concept,
                              horloge=_horloge_fixe)

        # Message générique : aucune valeur de donnée.
        assert str(exc.value) == tb._MESSAGE_ERREUR
        assert ins not in str(exc.value)

        # Rollback COMPLET des données (aucune ligne fille écrite).
        for region in REGIONS:
            comptage = _comptage_patient(conn, region, person_id)
            for table in TABLES_PATIENT:
                assert comptage[table] == 0, (region, table)

        # Journal écrit MALGRÉ le rollback : statut « erreur », nom d'exception seul.
        journal = _dernier_journal(conn)
        assert journal[1] == "erreur"
        assert journal[2] == pseudo
        assert journal[3] == "UniqueViolation"
        assert ins not in (journal[3] or "")


# ---------------------------------------------------------------------------
# 6. Échec du journal ou de ses anomalies -> rollback du dossier
# ---------------------------------------------------------------------------
@pytest.mark.parametrize("table", ["journal_ingestion", "anomalies"])
def test_echec_journal_annule_remplacement(schema, table):
    ins = f"INS-T22-{table}"
    pseudo, person_id = _pseudo_et_id(ins)
    payload = _payload_ins(_dossier_remplacable(), ins)
    with psycopg.connect(schema, autocommit=True) as conn:
        assert tb.traiter_bundle(payload, conn, "http", concept_fn=faux_concept).statut == "accepte"
        mesures = (
            "SELECT measurement_id, value_as_number FROM region_tanger.measurement "
            "WHERE person_id = %s ORDER BY measurement_id"
        )
        avant = conn.execute(mesures, (person_id,)).fetchall()
        comptages = _comptage_toutes_regions(conn, person_id)
        nb_anomalies = conn.execute("SELECT count(*) FROM admin.anomalies").fetchone()[0]
        observation = next(e["resource"] for e in payload["entry"]
                           if "valueQuantity" in e["resource"])
        observation["valueQuantity"]["value"] = 137

        # Le journal de succès et sa première anomalie sont tous deux écrits
        # dans la transaction clinique. Si seuls les succès sont bloqués, une
        # trace d'erreur indépendante reste possible.
        definition = "statut <> 'accepte'" if table == "journal_ingestion" else "false"
        conn.execute(sql.SQL("ALTER TABLE admin.{} ADD CONSTRAINT test_t22 CHECK ({}) NOT VALID")
                     .format(sql.Identifier(table), sql.SQL(definition)))
        try:
            with pytest.raises(tb.ErreurJournal) as exc:
                tb.traiter_bundle(payload, conn, "http", concept_fn=faux_concept)
            assert isinstance(exc.value.__cause__, psycopg.errors.CheckViolation)
            assert conn.execute(mesures, (person_id,)).fetchall() == avant
            assert _comptage_toutes_regions(conn, person_id) == comptages
            assert conn.execute("SELECT count(*) FROM admin.anomalies").fetchone()[0] == nb_anomalies
            assert conn.execute(
                "SELECT statut, erreur FROM admin.journal_ingestion WHERE pseudonyme = %s ORDER BY id",
                (pseudo,),
            ).fetchall() == [("accepte", None), ("erreur", "CheckViolation")]
        finally:
            conn.execute(sql.SQL("ALTER TABLE admin.{} DROP CONSTRAINT test_t22")
                         .format(sql.Identifier(table)))

        assert tb.traiter_bundle(payload, conn, "http", concept_fn=faux_concept).statut == "accepte"
        assert 137 in {row[1] for row in conn.execute(mesures, (person_id,))}
        assert _comptage_toutes_regions(conn, person_id) == comptages


# ---------------------------------------------------------------------------
# 6bis. L'échec du journal d'erreur préserve la cause clinique initiale
# ---------------------------------------------------------------------------
def test_echec_ecriture_et_journal_chaine(schema, monkeypatch):
    ins = "INS-5B-DOUBLE-ECHEC"
    pseudo, person_id = _pseudo_et_id(ins)
    payload = _payload_ins(_charger("bundle_dpi_complet.json"), ins)
    _ecrire_doublon(schema, "region_rabat", person_id, "P-DOUBLON-DOUBLE-ECHEC")

    def _journal_ko(*args, **kwargs):
        raise RuntimeError("journal indisponible")

    monkeypatch.setattr(tb, "_ecrire_journal", _journal_ko)
    with psycopg.connect(schema, autocommit=True) as conn:
        with pytest.raises(tb.ErreurTraitement) as exc:
            tb.traiter_bundle(payload, conn, "http", concept_fn=faux_concept,
                              horloge=_horloge_fixe)
        assert str(exc.value) == tb._MESSAGE_ERREUR
        assert ins not in str(exc.value)
        ecriture = exc.value.__cause__
        assert isinstance(ecriture, tb.ErreurEcriture)
        assert isinstance(ecriture.__cause__, psycopg.errors.UniqueViolation)
        for erreur in (exc.value, ecriture):
            assert ins not in (str(erreur) or "")


# ---------------------------------------------------------------------------
# 7. Confidentialité : aucune donnée nominative dans le journal / les messages
# ---------------------------------------------------------------------------
def test_confidentialite_aucune_donnee_nominative(schema):
    ins = "INS-5B-PRIVE"
    payload = _payload_ins(_charger("bundle_dpi_complet.json"), ins)
    for entree in payload["entry"]:
        ressource = entree.get("resource") or {}
        if ressource.get("resourceType") == "Patient":
            ressource["telecom"] = [{"system": "phone", "value": "0600000000"}]
            ressource["address"] = [{"line": ["12 rue Exemple"], "city": "Fès"}]

    secrets = ["INS-5B-PRIVE", "Alaoui", "Salma", "12 rue Exemple", "0600000000",
               "Patiente Salma Alaoui"]

    with psycopg.connect(schema, autocommit=True) as conn:
        resultat = tb.traiter_bundle(payload, conn, "http",
                                     concept_fn=faux_concept, horloge=_horloge_fixe)
        assert resultat.statut == "accepte"

        textes = [
            _dump_table(conn, "journal_ingestion"),
            _dump_table(conn, "anomalies"),
            repr(resultat),
        ]
        for texte in textes:
            for secret in secrets:
                assert secret not in texte, (secret, texte[:200])


# ---------------------------------------------------------------------------
# 8. Source enregistrée / source inconnue
# ---------------------------------------------------------------------------
def test_source_kafka_et_http(schema):
    with psycopg.connect(schema, autocommit=True) as conn:
        tb.traiter_bundle(_charger("bundle_dpi_complet.json"), conn, "kafka",
                          concept_fn=faux_concept, horloge=_horloge_fixe)
        assert conn.execute(
            "SELECT source FROM admin.journal_ingestion ORDER BY id DESC LIMIT 1"
        ).fetchone()[0] == "kafka"
        tb.traiter_bundle(_charger("bundle_dpi_complet.json"), conn, "http",
                          concept_fn=faux_concept, horloge=_horloge_fixe)
        assert conn.execute(
            "SELECT source FROM admin.journal_ingestion ORDER BY id DESC LIMIT 1"
        ).fetchone()[0] == "http"


def test_source_inconnue_leve_avant_ecriture(schema):
    with psycopg.connect(schema, autocommit=True) as conn:
        avant = _nb_journaux(conn)
        with pytest.raises(ValueError):
            tb.traiter_bundle(_charger("bundle_dpi_complet.json"), conn, "ftp",
                              concept_fn=faux_concept, horloge=_horloge_fixe)
        assert _nb_journaux(conn) == avant


# ---------------------------------------------------------------------------
# 9. Identifiants d'anomalie : forme d'identifiant exigée, sinon 'invalide'
# ---------------------------------------------------------------------------
def test_identifiant_anomalie_invalide_remplace(schema):
    payload = {
        "resourceType": "Bundle",
        "type": "collection",
        "entry": [
            {"resource": {"resourceType": "Patient", "id": "pat",
                          "identifier": [{"system": "urn:ma:ins", "value": "INS-5B-INVALIDE"}],
                          "gender": "male", "birthDate": "1990-01-01"}},
            {"resource": {"resourceType": "Organization", "id": "org raté",
                          "identifier": [{"system": "urn:ma:etablissement",
                                          "value": "PHARM TET 012 texte libre"}]}},
        ],
    }
    with psycopg.connect(schema, autocommit=True) as conn:
        resultat = tb.traiter_bundle(payload, conn, "http",
                                     concept_fn=faux_concept, horloge=_horloge_fixe)
        assert resultat.statut == "sans_region"
        ligne = conn.execute(
            "SELECT id_ressource_fhir, etablissement_id FROM admin.anomalies "
            "WHERE journal_id = %s ORDER BY id LIMIT 1",
            (resultat.journal_id,),
        ).fetchone()
        assert ligne == ("invalide", "invalide")


def test_identifiant_anomalie_valide_conserve(schema):
    payload = {
        "resourceType": "Bundle",
        "type": "collection",
        "entry": [
            {"resource": {"resourceType": "Patient", "id": "pat",
                          "identifier": [{"system": "urn:ma:ins", "value": "INS-5B-VALIDE"}],
                          "gender": "male", "birthDate": "1990-01-01"}},
            {"resource": {"resourceType": "Organization", "id": "org-rab-99",
                          "identifier": [{"system": "urn:ma:etablissement",
                                          "value": "HOP-INCONNU-99"}]}},
        ],
    }
    with psycopg.connect(schema, autocommit=True) as conn:
        resultat = tb.traiter_bundle(payload, conn, "http",
                                     concept_fn=faux_concept, horloge=_horloge_fixe)
        ligne = conn.execute(
            "SELECT id_ressource_fhir, etablissement_id FROM admin.anomalies "
            "WHERE journal_id = %s ORDER BY id LIMIT 1",
            (resultat.journal_id,),
        ).fetchone()
        assert ligne == ("org-rab-99", "HOP-INCONNU-99")


# ---------------------------------------------------------------------------
# 10. Durée
# ---------------------------------------------------------------------------
def test_duree_ms_calculee(schema):
    horloge = _horloge_sequence(T0, T0 + timedelta(milliseconds=1500))
    with psycopg.connect(schema, autocommit=True) as conn:
        resultat = tb.traiter_bundle(_charger("bundle_dpi_complet.json"), conn, "http",
                                     concept_fn=faux_concept, horloge=horloge)
        duree = conn.execute(
            "SELECT duree_ms FROM admin.journal_ingestion WHERE id = %s",
            (resultat.journal_id,),
        ).fetchone()[0]
        assert duree == 1500


# ---------------------------------------------------------------------------
# 11. Finalisation 5B : contrat autocommit, remplacement multi-régions,
#     ressources écartées, échec de conversion
# ---------------------------------------------------------------------------
def test_autocommit_false_refuse_avant_ecriture(schema):
    payload = _payload_ins(_charger("bundle_dpi_complet.json"), "INS-5B-AUTOCOMMIT")
    _, person_id = _pseudo_et_id("INS-5B-AUTOCOMMIT")
    with psycopg.connect(schema, autocommit=True) as conn:
        avant = _nb_journaux(conn)
    with psycopg.connect(schema, autocommit=False) as conn:
        with pytest.raises(ValueError) as exc:
            tb.traiter_bundle(payload, conn, "http", concept_fn=faux_concept,
                              horloge=_horloge_fixe)
        assert "autocommit" in str(exc.value)
    # Ni données ni journal écrits : vérifié depuis une connexion NEUVE.
    with psycopg.connect(schema, autocommit=True) as conn:
        assert _nb_journaux(conn) == avant
        for region in REGIONS:
            assert _comptage_patient(conn, region, person_id)["person"] == 0, region


def test_transaction_ouverte_refuse_avant_ecriture(schema):
    with psycopg.connect(schema, autocommit=True) as conn, conn.transaction():
        avant = _nb_journaux(conn)
        with pytest.raises(ValueError, match="sans transaction ouverte"):
            tb.traiter_bundle(_dossier_remplacable(), conn, "kafka", concept_fn=faux_concept)
        assert _nb_journaux(conn) == avant


def test_rejeu_apres_echec_commit_kafka(schema, monkeypatch):
    from app import kafka_consumer

    ins = "INS-T22-REJEU-OFFSET"
    pseudo, person_id = _pseudo_et_id(ins)
    message = type("Message", (), {
        "value": lambda self: json.dumps(_payload_ins(_dossier_remplacable(), ins)).encode(),
        "partition": lambda self: 0,
        "offset": lambda self: 42,
    })()
    commits = []

    class Consommateur:
        def commit(self, *, message, asynchronous):
            assert not asynchronous
            # Connexion indépendante : le succès SQL doit déjà être visible
            # quand le worker tente de confirmer l'offset.
            with psycopg.connect(schema, autocommit=True) as conn:
                assert conn.execute(
                    "SELECT statut FROM admin.journal_ingestion WHERE pseudonyme = %s ORDER BY id DESC LIMIT 1",
                    (pseudo,),
                ).fetchone() == ("accepte",)
                commits.append(_comptage_toutes_regions(conn, person_id))
            if len(commits) == 1:
                raise RuntimeError("Échec de confirmation Kafka")
            return []

    monkeypatch.setattr(kafka_consumer, "get_ingest_connection",
                        lambda: psycopg.connect(schema, autocommit=True))
    consommateur = Consommateur()
    assert kafka_consumer.consommer_message(consommateur, None, message) == kafka_consumer.RESULTAT_ARRET
    assert kafka_consumer.consommer_message(consommateur, None, message) == kafka_consumer.RESULTAT_POURSUIVRE
    assert commits[0] == commits[1]
    assert commits[1]["region_rabat"] == ATTENDU["region_rabat"]


def test_succes_commite_journal_et_donnees(schema):
    payload = _payload_ins(_charger("bundle_dpi_complet.json"), "INS-5B-COMMIT")
    pseudo, person_id = _pseudo_et_id("INS-5B-COMMIT")
    with psycopg.connect(schema, autocommit=True) as conn:
        resultat = tb.traiter_bundle(payload, conn, "http", concept_fn=faux_concept,
                                     horloge=_horloge_fixe)
        assert resultat.statut == "accepte"
    # Vue depuis une AUTRE connexion : données ET journal sont bien validés.
    with psycopg.connect(schema, autocommit=True) as conn:
        assert _comptage_patient(conn, "region_rabat", person_id)["person"] == 1
        assert _comptage_patient(conn, "region_tanger", person_id)["person"] == 1
        ligne = conn.execute(
            "SELECT statut, pseudonyme FROM admin.journal_ingestion WHERE id = %s",
            (resultat.journal_id,),
        ).fetchone()
        assert ligne == ("accepte", pseudo)


def test_remplacement_dossier_complet_purge_region_absente(schema):
    pseudo, person_id = _pseudo_et_id(INS_COMPLET)
    complet = _dossier_remplacable()

    # 2e dépôt = dossier COMPLET ACTUALISÉ : plus aucune ressource de Tanger.
    ids_tanger = {"HOP-TNG-01", "cons-043", "cons-044",
                  "obs-cons042-01", "obs-cons042-03", "dr-cons042-01"}
    actualise = json.loads(json.dumps(complet))
    actualise["entry"] = [
        entree for entree in actualise["entry"]
        if (entree.get("resource") or {}).get("id") not in ids_tanger
    ]

    with psycopg.connect(schema, autocommit=True) as conn:
        # 1er dépôt : dossier complet AVEC Tanger.
        premier = tb.traiter_bundle(complet, conn, "http", concept_fn=faux_concept,
                                    horloge=_horloge_fixe)
        assert premier.statut == "accepte"
        assert premier.regions == ("region_rabat", "region_tanger")
        assert _comptage_patient(conn, "region_tanger", person_id)["visit_occurrence"] == 2

        # 2e dépôt : dossier complet ACTUALISÉ, SANS Tanger.
        second = tb.traiter_bundle(actualise, conn, "http", concept_fn=faux_concept,
                                   horloge=_horloge_fixe)
        assert second.statut == "accepte"
        assert second.regions == ("region_rabat",)

        # Tanger purgée : plus AUCUNE ligne de ce patient.
        for table in ("person",) + TABLES_PATIENT:
            assert _comptage_patient(conn, "region_tanger", person_id)[table] == 0, table

        # Rabat reste conforme au dossier actuel.
        for table, nb in ATTENDU["region_rabat"].items():
            assert _comptage_patient(conn, "region_rabat", person_id)[table] == nb, table


@pytest.mark.parametrize("defaut", ("etablissement", "observation_orpheline", "entree_invalide"))
def test_remplacement_incomplet_preserve_dossier_multiregional(schema, defaut):
    ins = f"INS-5B-T16-{defaut}"
    pseudo, person_id = _pseudo_et_id(ins)
    complet = _payload_ins(_dossier_remplacable(), ins)
    degrade = _payload_ins(complet, ins)
    ressources = {e["resource"]["id"]: e["resource"] for e in degrade["entry"]}
    if defaut == "etablissement":
        ressources["HOP-TNG-01"]["identifier"][0]["value"] = "HOP-ZZZ-99"
    elif defaut == "observation_orpheline":
        ressources["obs-cons042-01"]["encounter"]["reference"] = "Encounter/absent"
    else:
        degrade["entry"].append({"resource": None})

    with psycopg.connect(schema, autocommit=True) as conn:
        premier = tb.traiter_bundle(complet, conn, "http", concept_fn=faux_concept)
        assert premier.statut == "accepte"
        avant = _comptage_toutes_regions(conn, person_id)
        assert avant["region_tanger"]["visit_occurrence"] == 2
        assert avant["region_rabat"]["visit_occurrence"] == 1

        resultat = tb.traiter_bundle(degrade, conn, "kafka", concept_fn=faux_concept)
        assert (resultat.statut, resultat.code_http) == ("rejete", 422)
        assert resultat.inseres == resultat.supprimes == {}
        assert _comptage_toutes_regions(conn, person_id) == avant
        assert _dernier_journal(conn)[:4] == (
            resultat.journal_id, "rejete", pseudo, "remplacement_incomplet",
        )
        assert resultat.nb_anomalies >= 1


def test_sans_region_conserve_ressources_ecartees(schema):
    payload = {
        "resourceType": "Bundle",
        "type": "collection",
        "entry": [
            {"resource": {"resourceType": "Patient", "id": "pat",
                          "identifier": [{"system": "urn:ma:ins", "value": "INS-5B-ECARTEES"}],
                          "gender": "male", "birthDate": "1990-01-01"}},
            {"resource": {"resourceType": "AllergyIntolerance", "id": "aller-1",
                          "code": {"coding": [{"system": "http://snomed.info/sct",
                                               "code": "372687004"}]}}},
        ],
    }
    with psycopg.connect(schema, autocommit=True) as conn:
        resultat = tb.traiter_bundle(payload, conn, "http", concept_fn=faux_concept,
                                     horloge=_horloge_fixe)
        assert resultat.statut == "sans_region"
        assert resultat.ecartees.get("AllergyIntolerance") == 1
        ecartees_journal = conn.execute(
            "SELECT ressources_ecartees FROM admin.journal_ingestion WHERE id = %s",
            (resultat.journal_id,),
        ).fetchone()[0]
        assert ecartees_journal.get("AllergyIntolerance") == 1


def test_echec_conversion_journalise_erreur(schema, monkeypatch):
    payload = _payload_ins(_charger("bundle_dpi_complet.json"), "INS-5B-CONVERSION")
    pseudo, person_id = _pseudo_et_id("INS-5B-CONVERSION")

    def _convertir_ko(*args, **kwargs):
        raise RuntimeError("bug de conversion")

    monkeypatch.setattr(tb, "convertir", _convertir_ko)
    with psycopg.connect(schema, autocommit=True) as conn:
        avant = _nb_journaux(conn)
        with pytest.raises(tb.ErreurTraitement) as exc:
            tb.traiter_bundle(payload, conn, "http", concept_fn=faux_concept,
                              horloge=_horloge_fixe)
        assert str(exc.value) == tb._MESSAGE_ERREUR
        # Journal « erreur » écrit MALGRÉ l'absence d'écriture de données.
        assert _nb_journaux(conn) == avant + 1
        journal = _dernier_journal(conn)
        assert journal[1] == "erreur"
        assert journal[2] == pseudo          # INS lu avant l'échec -> pseudonyme connu
        assert journal[3] == "RuntimeError"  # nom d'exception seul (jamais str(e))
        assert journal[4] == []              # régions vides : aucune écriture
        # Aucune donnée écrite.
        for region in REGIONS:
            assert _comptage_patient(conn, region, person_id)["person"] == 0, region
