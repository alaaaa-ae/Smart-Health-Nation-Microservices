"""
Tests des routes de supervision (/supervision/*) sans réseau ni DB externe.
"""

from __future__ import annotations

from contextlib import contextmanager
from datetime import datetime, timezone

import pytest
from fastapi.testclient import TestClient

import app.routers.supervision as sup_router
import app.services.journal_supervision as journal_mod
from app.main import app
from app.security.jwt_auth import verify_jwt
from app.services.collecte import collecte_lock


class FakeReadCursor:
    def __init__(self, state: dict):
        self.state = state
        self._rows: list = []
        self._one = None

    def __enter__(self):
        return self

    def __exit__(self, exc_type, exc, tb):
        return False

    def execute(self, query: str, params=None):
        q = " ".join(query.split())
        if "FROM admin.journal_collecte" in q and "WHERE erreur IS NOT NULL" in q:
            errs = {}
            for row in sorted(self.state["journal_collecte"], key=lambda r: (r["collecte_le"], r["id"]), reverse=True):
                if row["erreur"] is not None and row["source"] not in errs:
                    errs[row["source"]] = (row["source"], row["erreur"], row["collecte_le"])
            self._rows = list(errs.values())
        elif "FROM admin.journal_collecte" in q and "WHERE statut = 'ok'" in q:
            ok_nb = {}
            for row in sorted(self.state["journal_collecte"], key=lambda r: (r["collecte_le"], r["id"]), reverse=True):
                if row["statut"] == "ok" and row["source"] not in ok_nb:
                    ok_nb[row["source"]] = (row["source"], row["nb_elements"])
            self._rows = list(ok_nb.values())
        elif "FROM admin.journal_collecte" in q and "statut, collecte_le" in q:
            latest = {}
            for row in sorted(self.state["journal_collecte"], key=lambda r: (r["collecte_le"], r["id"]), reverse=True):
                if row["source"] not in latest:
                    latest[row["source"]] = (row["source"], row["statut"], row["collecte_le"])
            self._rows = list(latest.values())
        elif "FROM admin.journal_collecte" in q and "source, statut" in q:
            latest = {}
            for row in sorted(self.state["journal_collecte"], key=lambda r: (r["collecte_le"], r["id"]), reverse=True):
                if row["source"] not in latest:
                    latest[row["source"]] = (row["source"], row["statut"])
            self._rows = list(latest.values())
        elif "FROM dwh.fait_element f" in q:
            src_filter = params[0]
            code_filter = params[2]
            seen = {}
            for row in sorted(self.state["fait_element"], key=lambda r: (r["collecte_le"], r["id"]), reverse=True):
                if src_filter is not None and row["source"] != src_filter:
                    continue
                if code_filter is not None and row["code"] != code_filter:
                    continue
                key = (row["source"], row["code"])
                if key not in seen:
                    cat = self.state["catalogue"].get(key, {})
                    seen[key] = (
                        row["source"],
                        row["code"],
                        cat.get("libelle"),
                        cat.get("affichage"),
                        row["donnees"],
                        row["collecte_le"],
                    )
            self._rows = list(seen.values())
        elif "FROM dwh.element_catalogue" in q:
            src, cd = params
            cat = self.state["catalogue"].get((src, cd))
            self._one = (cat["libelle"], cat.get("affichage")) if cat else None
        elif "FROM dwh.fait_element" in q:
            src, cd, du_dt, _, au_dt, _, limite = params
            pts = []
            for row in sorted(self.state["fait_element"], key=lambda r: (r["collecte_le"], r["id"])):
                if row["source"] != src or row["code"] != cd:
                    continue
                if du_dt is not None and row["collecte_le"] < du_dt:
                    continue
                if au_dt is not None and row["collecte_le"] > au_dt:
                    continue
                pts.append((row["collecte_le"], row["donnees"]))
            self._rows = pts[:limite]

    def fetchall(self):
        return self._rows

    def fetchone(self):
        return self._one


class FakeReadConn:
    def __init__(self, state: dict):
        self.state = state

    def __enter__(self):
        return self

    def __exit__(self, exc_type, exc, tb):
        return False

    def cursor(self):
        return FakeReadCursor(self.state)


class FakeWriteCursor:
    def __init__(self, state: dict):
        self.state = state

    def __enter__(self):
        return self

    def __exit__(self, exc_type, exc, tb):
        return False

    def execute(self, query: str, params=None):
        if self.state.get("journal_fail"):
            raise RuntimeError("Erreur DB journal simulée")
        client_sub, route, source = params
        self.state["journal_supervision"].append(
            {"client_sub": client_sub, "route": route, "source": source}
        )


class FakeWriteConn:
    def __init__(self, state: dict):
        self.state = state

    def __enter__(self):
        return self

    def __exit__(self, exc_type, exc, tb):
        return False

    @contextmanager
    def transaction(self):
        yield

    def cursor(self):
        return FakeWriteCursor(self.state)


@pytest.fixture()
def fake_state(monkeypatch):
    t1 = datetime(2026, 12, 1, 10, 0, tzinfo=timezone.utc)
    t2 = datetime(2026, 12, 2, 10, 0, tzinfo=timezone.utc)
    state = {
        "catalogue": {
            ("dpi", "consultations"): {"libelle": "Consultations", "affichage": "nombre"},
            ("amo", "fse"): {"libelle": "FSE", "affichage": "barres"},
        },
        "fait_element": [
            {"id": 1, "source": "dpi", "code": "consultations", "donnees": {"valeur": 100}, "collecte_le": t1},
            {"id": 2, "source": "dpi", "code": "consultations", "donnees": {"valeur": 250}, "collecte_le": t2},
            {"id": 3, "source": "amo", "code": "fse", "donnees": {"valeur": 42}, "collecte_le": t1},
        ],
        "journal_collecte": [
            {"id": 1, "source": "dpi", "statut": "ok", "nb_elements": 1, "erreur": None, "collecte_le": t1},
            {"id": 2, "source": "dpi", "statut": "ok", "nb_elements": 1, "erreur": None, "collecte_le": t2},
            {"id": 3, "source": "amo", "statut": "ok", "nb_elements": 1, "erreur": None, "collecte_le": t1},
            {"id": 4, "source": "amo", "statut": "echec", "nb_elements": None, "erreur": "Timeout HTTP", "collecte_le": t2},
        ],
        "journal_supervision": [],
        "journal_fail": False,
    }
    monkeypatch.delenv("SOURCES_STATS", raising=False)
    monkeypatch.setattr(sup_router, "get_read_connection", lambda: FakeReadConn(state))
    monkeypatch.setattr(journal_mod, "get_connection", lambda: FakeWriteConn(state))
    app.dependency_overrides[verify_jwt] = lambda: {"sub": "super-admin-1", "roles": ["SUPER_ADMIN"]}
    try:
        yield state
    finally:
        app.dependency_overrides.pop(verify_jwt, None)


def test_sources_statut_et_erreur(fake_state):
    with TestClient(app) as client:
        resp = client.get("/api/v1/entrepot/supervision/sources")
    assert resp.status_code == 200
    data = {item["source"]: item for item in resp.json()}

    assert data["dpi"]["statut"] == "joignable"
    assert data["dpi"]["nb_elements"] == 1
    assert data["dpi"]["derniere_erreur"] is None

    assert data["amo"]["statut"] == "indisponible"
    assert data["amo"]["nb_elements"] == 1
    assert data["amo"]["derniere_erreur"]["erreur"] == "Timeout HTTP"


def test_indicateurs_renvoie_derniere_valeur_et_source_en_panne(fake_state):
    with TestClient(app) as client:
        resp = client.get("/api/v1/entrepot/supervision/indicateurs")
    assert resp.status_code == 200
    data = {item["source"]: item for item in resp.json()}

    assert data["dpi"]["statut"] == "joignable"
    assert data["dpi"]["elements"][0]["donnees"] == {"valeur": 250}

    assert data["amo"]["statut"] == "indisponible"
    assert data["amo"]["elements"][0]["donnees"] == {"valeur": 42}


def test_historique_trie_dates_invalides_et_inconnu(fake_state):
    with TestClient(app) as client:
        r_ok = client.get("/api/v1/entrepot/supervision/historique?source=dpi&code=consultations")
        assert r_ok.status_code == 200
        pts = r_ok.json()["points"]
        assert len(pts) == 2
        assert pts[0]["donnees"] == {"valeur": 100}
        assert pts[1]["donnees"] == {"valeur": 250}
        assert pts[0]["collecte_le"] < pts[1]["collecte_le"]

        r_bad_date = client.get("/api/v1/entrepot/supervision/historique?source=dpi&code=consultations&du=pas-une-date")
        assert r_bad_date.status_code == 422

        r_404 = client.get("/api/v1/entrepot/supervision/historique?source=dpi&code=inexistant")
        assert r_404.status_code == 404


def test_collecte_resume_et_409_si_deja_en_cours(fake_state, monkeypatch):
    monkeypatch.setattr(sup_router, "collecter_toutes", lambda: {"dpi": {"statut": "ok"}})

    with TestClient(app) as client:
        r_ok = client.post("/api/v1/entrepot/supervision/collecte")
        assert r_ok.status_code == 200
        assert r_ok.json() == {"dpi": {"statut": "ok"}}

        collecte_lock.acquire()
        try:
            r_409 = client.post("/api/v1/entrepot/supervision/collecte")
            assert r_409.status_code == 409
        finally:
            collecte_lock.release()


def test_journal_supervision_enregistre_chaque_appel(fake_state, monkeypatch):
    monkeypatch.setattr(sup_router, "collecter_toutes", lambda: {})
    with TestClient(app) as client:
        client.get("/api/v1/entrepot/supervision/sources")
        client.get("/api/v1/entrepot/supervision/indicateurs?source=dpi")
        client.get("/api/v1/entrepot/supervision/historique?source=dpi&code=consultations")
        client.post("/api/v1/entrepot/supervision/collecte")

    routes = [j["route"] for j in fake_state["journal_supervision"]]
    assert routes == [
        "/supervision/sources",
        "/supervision/indicateurs",
        "/supervision/historique",
        "/supervision/collecte",
    ]
    assert fake_state["journal_supervision"][1]["source"] == "dpi"
    assert all(j["client_sub"] == "super-admin-1" for j in fake_state["journal_supervision"])


def test_erreur_journal_supervision_ne_casse_pas_reponse(fake_state):
    fake_state["journal_fail"] = True
    with TestClient(app) as client:
        resp = client.get("/api/v1/entrepot/supervision/sources")
    assert resp.status_code == 200
    assert len(resp.json()) == 2
