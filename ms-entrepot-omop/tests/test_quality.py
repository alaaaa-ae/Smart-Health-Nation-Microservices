import os
import psycopg
import pytest
from app.quality import rules
from app.quality.report import build_report, enregistrer_rapports, lire_derniers_rapports
from app.quality.stats import build_stats

TEST_DB = os.environ.get("TEST_DATABASE_URL",
                         "postgresql://hdh:change_me@localhost:5432/hdh")
S = "pg_temp"


@pytest.fixture
def conn():
    c = psycopg.connect(TEST_DB, autocommit=True)
    c.execute("CREATE TEMP TABLE person (person_id int, person_source_value text, gender_concept_id int)")
    c.execute("CREATE TEMP TABLE visit_occurrence (visit_occurrence_id int, visit_start_datetime timestamptz, visit_end_datetime timestamptz)")
    c.execute("CREATE TEMP TABLE condition_occurrence (condition_occurrence_id int, condition_concept_id int)")
    c.execute("CREATE TEMP TABLE measurement (measurement_id int, measurement_concept_id int, value_as_number numeric)")
    yield c
    c.close()


def test_completude_person(conn):
    conn.execute("""INSERT INTO person VALUES
        (1,'P-8F3A2C91',8507),(2,'P-1A2B3C4D',8532),(3,NULL,8507)""")
    assert rules.completude_person(conn, S) == (3, 1)


def test_completude_visit(conn):
    conn.execute("INSERT INTO visit_occurrence VALUES (1,'2024-01-01','2024-01-02'),(2,NULL,NULL)")
    assert rules.completude_visit(conn, S) == (2, 1)


def test_coherence_visit_dates(conn):
    conn.execute("""INSERT INTO visit_occurrence VALUES
        (1,'2024-01-01','2024-01-05'),
        (2,'2024-03-10','2024-03-01'),
        (3,'2999-01-01',NULL)""")
    assert rules.coherence_visit_dates(conn, S) == (3, 2)


def test_coherence_hba1c(conn):
    conn.execute("""INSERT INTO measurement VALUES
        (1,3004410,7.2),(2,3004410,45),(3,3004410,1.0),(4,999,500)""")
    assert rules.coherence_hba1c(conn, S) == (3, 2)


def test_codage_sexe(conn):
    conn.execute("INSERT INTO person VALUES (1,'P-1',8507),(2,'P-2',123),(3,'P-3',NULL)")
    assert rules.codage_sexe(conn, S) == (3, 1)


def test_codage_condition(conn):
    conn.execute("INSERT INTO condition_occurrence VALUES (1,201826),(2,0),(3,NULL)")
    assert rules.codage_condition(conn, S) == (3, 2)


def test_report_signale_un_defaut_introduit(conn):
    """Critère de fin du guide : un défaut volontaire apparaît dans le rapport."""
    conn.execute("INSERT INTO visit_occurrence VALUES (1,'2024-03-10','2024-03-01')")
    report = build_report(conn, regions=[S])
    entry = next(e for e in report if e["rule"] == "coherence_visit_dates")
    assert entry["total"] == 1 and entry["defects"] == 1


def test_stats_compte_les_lignes(conn):
    conn.execute("INSERT INTO person VALUES (1,'P-1',8507),(2,'P-2',8532)")
    stats = build_stats(conn, regions=[S])
    assert stats[S]["person"] == 2


def _creer_table_rapport_qualite(conn):
    conn.execute("""
        CREATE TEMP TABLE rapport_qualite (
            id bigserial PRIMARY KEY,
            date timestamptz NOT NULL DEFAULT now(),
            region text NOT NULL,
            table_cible text NOT NULL,
            regle text NOT NULL,
            nb_lignes bigint NOT NULL,
            nb_anomalies bigint NOT NULL,
            bloquant boolean NOT NULL DEFAULT false
        )
    """)


def test_enregistrer_rapports_insere_dans_table(conn):
    _creer_table_rapport_qualite(conn)
    conn.execute("INSERT INTO person VALUES (1,'P-1',8507),(2,'P-2',123)")
    enregistrer_rapports(regions=[S], conn=conn, schema_admin=S)
    rows = conn.execute(
        "SELECT region, table_cible, regle, nb_lignes, nb_anomalies, bloquant FROM rapport_qualite ORDER BY id"
    ).fetchall()
    assert len(rows) == len(rules.RULES)
    codage = next(r for r in rows if r[2] == "codage_sexe")
    assert codage == (S, "person", "codage_sexe", 2, 1, True)


def test_deux_calculs_successifs_conservent_les_deux_series(conn):
    _creer_table_rapport_qualite(conn)
    conn.execute("INSERT INTO person VALUES (1,'P-1',8507)")
    enregistrer_rapports(regions=[S], conn=conn, schema_admin=S)

    conn.execute("INSERT INTO person VALUES (2,'P-2',999)")
    enregistrer_rapports(regions=[S], conn=conn, schema_admin=S)

    nb_total, nb_lots = conn.execute(
        "SELECT COUNT(*), COUNT(DISTINCT date) FROM rapport_qualite"
    ).fetchone()
    assert nb_total == 2 * len(rules.RULES)
    assert nb_lots == 2

    derniers = lire_derniers_rapports(conn, regions=[S], schema_admin=S)
    codage = next(r for r in derniers if r["rule"] == "codage_sexe")
    assert codage["total"] == 2 and codage["defects"] == 1
    assert codage["bloquant"] is True
    assert isinstance(codage["date"], str)


# ---------------------------------------------------------------------------
# Tests unitaires sans DB externe (bloquant, date ISO 8601 UTC, route)
# ---------------------------------------------------------------------------

def test_bloquant_et_date_dans_build_report(monkeypatch):
    from datetime import datetime, timezone

    faux_resultats = {
        "completude_person": (10, 2),      # bloquante avec anomalies -> True
        "completude_visit": (10, 3),       # non bloquante avec anomalies -> False
        "coherence_visit_dates": (10, 0),  # bloquante sans anomalie -> False
        "coherence_hba1c": (5, 0),         # non bloquante sans anomalie -> False
        "codage_sexe": (10, 1),            # bloquante avec anomalies -> True
        "codage_condition": (10, 4),       # non bloquante avec anomalies -> False
    }
    monkeypatch.setattr(
        rules,
        "RULES",
        [
            {**r, "fn": (lambda _conn, _s, nom=r["name"]: faux_resultats[nom])}
            for r in rules.RULES
        ],
    )
    import app.quality.report as report_mod
    monkeypatch.setattr(report_mod, "RULES", rules.RULES)

    lot = datetime(2026, 12, 6, 12, 0, 0, tzinfo=timezone.utc)
    res = build_report(None, regions=["region_fes"], date_lot=lot)
    by_rule = {r["rule"]: r for r in res}

    assert by_rule["completude_person"]["bloquant"] is True
    assert by_rule["codage_sexe"]["bloquant"] is True
    assert by_rule["coherence_visit_dates"]["bloquant"] is False
    assert by_rule["completude_visit"]["bloquant"] is False
    assert by_rule["coherence_hba1c"]["bloquant"] is False
    assert by_rule["codage_condition"]["bloquant"] is False
    assert all(r["date"] == "2026-12-06T12:00:00+00:00" for r in res)


def test_enregistrer_rapports_ecrit_bloquant_et_route_renvoie_date_bloquant(monkeypatch):
    from contextlib import contextmanager
    from fastapi.testclient import TestClient
    import app.quality.report as report_mod
    import app.routers.quality as quality_router
    from app.main import app
    from app.security.jwt_auth import verify_jwt

    inserted = []

    class FakeCursor:
        def __enter__(self):
            return self

        def __exit__(self, *args):
            return False

        def execute(self, query, params=None):
            if params is not None:
                inserted.append(params)

        def fetchall(self):
            return [
                (p[0], p[1], p[2], p[3], p[4], p[5], p[6])
                for p in inserted
            ]

    class FakeConn:
        def __enter__(self):
            return self

        def __exit__(self, *args):
            return False

        @contextmanager
        def transaction(self):
            yield

        def cursor(self):
            return FakeCursor()

    monkeypatch.setattr(
        report_mod,
        "RULES",
        [
            {**r, "fn": (lambda _c, _s, nom=r["name"]: (10, 2) if nom == "completude_person" else (10, 0))}
            for r in rules.RULES
        ],
    )
    monkeypatch.setattr(report_mod, "get_connection", lambda: FakeConn())
    monkeypatch.setattr(quality_router, "get_read_connection", lambda: FakeConn())

    res = enregistrer_rapports(regions=["region_fes"])
    assert len(inserted) == len(rules.RULES)
    comp_row = next(p for p in inserted if p[3] == "completude_person")
    assert comp_row[6] is True
    visit_row = next(p for p in inserted if p[3] == "completude_visit")
    assert visit_row[6] is False

    app.dependency_overrides[verify_jwt] = lambda: {"sub": "sa-1", "roles": ["SUPER_ADMIN"]}
    try:
        with TestClient(app) as client:
            resp = client.get("/api/v1/entrepot/quality/reports")
    finally:
        app.dependency_overrides.pop(verify_jwt, None)

    assert resp.status_code == 200
    body = resp.json()
    assert len(body) == len(rules.RULES)
    assert all("date" in item and "bloquant" in item for item in body)
    comp_api = next(i for i in body if i["rule"] == "completude_person")
    assert comp_api["bloquant"] is True
    assert comp_api["date"] == res[0]["date"]
