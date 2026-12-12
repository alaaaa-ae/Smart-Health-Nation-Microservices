"""
Tests du routeur Hub Analytics (``GET /supervision/hub``) — étape 7, sous-étapes 4/7.

Aucune base réelle n'est sollicitée : la connexion de lecture et la journalisation
sont remplacées par des doubles en mémoire, et le JWT est simulé via
``dependency_overrides`` (mêmes conventions que ``tests/test_supervision.py``).

Depuis la sous-étape 7, l'endpoint renvoie une **enveloppe de statistiques**
``{source, genere_le, elements}`` destinée au collecteur du Membre 3
(``app/services/collecte.py``). Les tests vérifient donc explicitement que la
réponse est **acceptée par ``valider_enveloppe()``**.
"""

from __future__ import annotations

from contextlib import contextmanager
from datetime import date, datetime
from decimal import Decimal

import psycopg
import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient

import app.routers.supervision_hub as hub
import app.services.journal_supervision as journal_mod
from app.security.jwt_auth import verify_jwt
from app.services.collecte import valider_enveloppe

_CLAIMS_OK = {"sub": "super-admin-1", "roles": ["SUPER_ADMIN"]}
_ROUTE = "/api/v1/entrepot/supervision/hub"
# Chemin journalisé par le routeur (``hub._ROUTE``), inchangé : les routeurs ne
# sont pas modifiés par l'ajout du préfixe /api/v1/entrepot dans app/main.py.
_ROUTE_JOURNAL = "/supervision/hub"

_SIX_CODES = {
    hub.CODE_INGESTION_PAR_JOUR,
    hub.CODE_INGESTION_SYNTHESE,
    hub.CODE_PATIENTS_PAR_REGION,
    hub.CODE_PREVALENCE,
    hub.CODE_HBA1C,
    hub.CODE_ANOMALIES,
}
_AFFICHAGES_CONNUS = {"kpi", "barres", "courbe", "tableau", "texte"}

D1 = date(2026, 12, 1)
D2 = date(2026, 12, 2)
D3 = date(2026, 12, 3)


# ---------------------------------------------------------------------------
# Doubles de la connexion PostgreSQL
# ---------------------------------------------------------------------------
def _dans_intervalle(jour: date, du: date | None, au: date | None) -> bool:
    return (du is None or jour >= du) and (au is None or jour <= au)


class FakeReadCursor:
    def __init__(self, state: dict):
        self.state = state
        self._rows: list = []

    def __enter__(self):
        return self

    def __exit__(self, exc_type, exc, tb):
        return False

    def execute(self, query: str, params=None):
        q = " ".join(query.split())
        params = params or {}

        if "analytics.v_ingestion_par_jour" in q:
            du, au = params.get("du"), params.get("au")
            self._rows = [
                (r["jour"], r["source"], r["statut"], r["nb_dossiers"])
                for r in self.state["par_jour"]
                if _dans_intervalle(r["jour"], du, au)
            ]
        elif "analytics.v_ingestion_synthese" in q:
            self._rows = [
                (r["source"], r["recus"], r["acceptes"], r["sans_region"],
                 r["rejetes"], r["erreurs"], r["patients_distincts"])
                for r in self.state["synthese"]
            ]
        elif "analytics.v_patients_par_region" in q:
            reg = params.get("region")
            self._rows = [
                (r["region"], r["nb_patients"])
                for r in self.state["patients"] if r["region"] == reg
            ]
        elif "analytics.v_prevalence_par_pathologie" in q:
            reg = params.get("region")
            self._rows = [
                (r["region"], r["condition_concept_id"], r["condition_source_value"], r["nb_patients"])
                for r in self.state["prevalence"] if r["region"] == reg
            ]
        elif "analytics.v_hba1c_par_region" in q:
            reg = params.get("region")
            self._rows = [
                (r["region"], r["nb_mesures"], r["nb_patients"],
                 r["valeur_moyenne"], r["valeur_mediane"], r["mesures_hors_plage"])
                for r in self.state["hba1c"] if r["region"] == reg
            ]
        elif "analytics.v_anomalies_resume" in q:
            du, au = params.get("du"), params.get("au")
            self._rows = [
                (r["jour"], r["source"], r["type_ressource"], r["motif"], r["nb"])
                for r in self.state["anomalies"]
                if _dans_intervalle(r["jour"], du, au)
            ]

    def fetchall(self):
        return self._rows

    def fetchone(self):
        return None


class FakeReadConn:
    def __init__(self, state: dict):
        self.state = state

    def __enter__(self):
        return self

    def __exit__(self, exc_type, exc, tb):
        return False

    def cursor(self):
        return FakeReadCursor(self.state)


class FakeReadConnErreur:
    """Simule une panne PostgreSQL à l'ouverture du curseur."""

    def __enter__(self):
        return self

    def __exit__(self, exc_type, exc, tb):
        return False

    def cursor(self):
        raise psycopg.OperationalError("connexion impossible (détail interne)")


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


# ---------------------------------------------------------------------------
# État de test + application dédiée
# ---------------------------------------------------------------------------
def _etat() -> dict:
    return {
        "par_jour": [
            {"jour": D1, "source": "kafka", "statut": "accepte", "nb_dossiers": 3},
            {"jour": D2, "source": "kafka", "statut": "accepte", "nb_dossiers": 2},
            {"jour": D3, "source": "http", "statut": "rejete", "nb_dossiers": 1},
        ],
        "synthese": [
            {"source": "kafka", "recus": 5, "acceptes": 5, "sans_region": 0,
             "rejetes": 0, "erreurs": 0, "patients_distincts": 4},
            {"source": "http", "recus": 1, "acceptes": 0, "sans_region": 0,
             "rejetes": 1, "erreurs": 0, "patients_distincts": None},
        ],
        "patients": [
            {"region": None, "nb_patients": 11},
            {"region": "region_fes", "nb_patients": 6},
            {"region": "region_rabat", "nb_patients": 6},
            {"region": "region_tanger", "nb_patients": None},
        ],
        "prevalence": [
            {"region": None, "condition_concept_id": 320128,
             "condition_source_value": "icd10|I10", "nb_patients": 7},
            {"region": "region_fes", "condition_concept_id": 320128,
             "condition_source_value": "icd10|I10", "nb_patients": 5},
            {"region": "region_tanger", "condition_concept_id": 320128,
             "condition_source_value": "icd10|I10", "nb_patients": None},
        ],
        "hba1c": [
            {"region": None, "nb_mesures": 8, "nb_patients": 5,
             "valeur_moyenne": Decimal("7.32"), "valeur_mediane": Decimal("7.25"),
             "mesures_hors_plage": 1},
            {"region": "region_fes", "nb_mesures": None, "nb_patients": None,
             "valeur_moyenne": None, "valeur_mediane": None, "mesures_hors_plage": None},
        ],
        "anomalies": [
            {"jour": D1, "source": "kafka", "type_ressource": "Encounter",
             "motif": "etablissement_inconnu", "nb": 2},
            {"jour": D3, "source": "http", "type_ressource": "Observation",
             "motif": "region_inconnue", "nb": 1},
        ],
        "journal_supervision": [],
        "journal_fail": False,
    }


@pytest.fixture()
def fake_state(monkeypatch) -> dict:
    state = _etat()
    monkeypatch.setattr(hub, "get_read_connection", lambda: FakeReadConn(state))
    monkeypatch.setattr(journal_mod, "get_connection", lambda: FakeWriteConn(state))
    return state


def _app_hub(claims: dict | None = _CLAIMS_OK) -> FastAPI:
    """Application de test n'incluant QUE le routeur Hub (main.py non modifié)."""
    application = FastAPI()
    application.include_router(hub.router, prefix="/api/v1/entrepot")
    if claims is not None:
        application.dependency_overrides[verify_jwt] = lambda: dict(claims)
    return application


def _elements(data: dict) -> dict[str, dict]:
    """Indexe les éléments de l'enveloppe par ``code``."""
    return {el["code"]: el for el in data["elements"]}


def _lignes(data: dict, code: str) -> list:
    return _elements(data)[code]["donnees"]["lignes"]


# ---------------------------------------------------------------------------
# 1. Contrat d'enveloppe : validation réelle par le collecteur du Membre 3
# ---------------------------------------------------------------------------
def test_enveloppe_acceptee_par_le_collecteur(fake_state):
    with TestClient(_app_hub()) as client:
        resp = client.get(_ROUTE)
    assert resp.status_code == 200
    data = resp.json()

    # Forme exacte attendue : ni statut ni collecte_le (relèvent de la collecte).
    assert set(data.keys()) == {"source", "genere_le", "elements"}
    assert data["source"] == "hub"

    # La validation RÉELLE du collecteur (Membre 3) doit accepter la réponse.
    valider_enveloppe(data, nom_attendu="hub")


def test_champs_obligatoires_et_types(fake_state):
    with TestClient(_app_hub()) as client:
        data = client.get(_ROUTE).json()

    assert isinstance(data["source"], str) and data["source"]
    datetime.fromisoformat(data["genere_le"])  # ISO 8601 valide

    assert isinstance(data["elements"], list)
    codes = [el["code"] for el in data["elements"]]
    assert len(codes) == len(set(codes))  # codes uniques

    for el in data["elements"]:
        assert isinstance(el["code"], str) and el["code"].strip()
        assert isinstance(el["libelle"], str) and el["libelle"].strip()  # jamais null/vide
        assert "donnees" in el and el["donnees"] is not None
        assert el["affichage"] in _AFFICHAGES_CONNUS


def test_six_indicateurs_presents(fake_state):
    with TestClient(_app_hub()) as client:
        data = client.get(_ROUTE).json()

    codes = {el["code"] for el in data["elements"]}
    assert _SIX_CODES <= codes
    # + avertissements et oppositions (texte)
    assert {hub.CODE_AVERTISSEMENTS, hub.CODE_OPPOSITIONS} <= codes


# ---------------------------------------------------------------------------
# 2. Niveau géographique : national par défaut, régional si demandé
# ---------------------------------------------------------------------------
def test_reponse_nationale_par_defaut(fake_state):
    with TestClient(_app_hub()) as client:
        data = client.get(_ROUTE).json()

    assert _lignes(data, hub.CODE_PATIENTS_PAR_REGION) == [[None, 11]]
    assert _lignes(data, hub.CODE_PREVALENCE) == [[320128, "icd10|I10", 7]]
    assert _lignes(data, hub.CODE_HBA1C)[0][0] is None

    points = _elements(data)[hub.CODE_INGESTION_PAR_JOUR]["donnees"]["points"]
    assert [p["jour"] for p in points] == ["2026-12-01", "2026-12-02", "2026-12-03"]
    assert len(_lignes(data, hub.CODE_ANOMALIES)) == 2


def test_reponse_regionale_uniquement(fake_state):
    with TestClient(_app_hub()) as client:
        data = client.get(f"{_ROUTE}?region=region_fes").json()

    assert _lignes(data, hub.CODE_PATIENTS_PAR_REGION) == [["region_fes", 6]]
    assert _lignes(data, hub.CODE_PREVALENCE) == [[320128, "icd10|I10", 5]]
    assert _lignes(data, hub.CODE_HBA1C) == [["region_fes", None, None, None, None, None]]


def test_absence_simultanee_national_et_regional(fake_state):
    with TestClient(_app_hub()) as client:
        nat = client.get(_ROUTE).json()
        fes = client.get(f"{_ROUTE}?region=region_fes").json()

    # Les tableaux qui portent la région en colonne (patients, HbA1c) ne
    # mélangent jamais les deux niveaux : national -> région NULL ; régional ->
    # la région seule.
    for code in (hub.CODE_PATIENTS_PAR_REGION, hub.CODE_HBA1C):
        assert all(ligne[0] is None for ligne in _lignes(nat, code))
        assert all(ligne[0] == "region_fes" for ligne in _lignes(fes, code))

    # Prévalence : la région n'est pas une colonne (elle est fixée par la
    # requête) -> on vérifie qu'une réponse ne porte jamais les deux niveaux.
    assert _lignes(nat, hub.CODE_PREVALENCE) == [[320128, "icd10|I10", 7]]
    assert _lignes(fes, hub.CODE_PREVALENCE) == [[320128, "icd10|I10", 5]]


# ---------------------------------------------------------------------------
# 3. Filtrage temporel de l'ingestion et des anomalies
# ---------------------------------------------------------------------------
def test_filtrage_temporel_ingestion_et_anomalies(fake_state):
    with TestClient(_app_hub()) as client:
        jour = client.get(f"{_ROUTE}?du=2026-12-02&au=2026-12-02").json()
        debut = client.get(f"{_ROUTE}?du=2026-12-02").json()
        fin = client.get(f"{_ROUTE}?au=2026-12-02").json()

    jours = lambda d: [p["jour"] for p in _elements(d)[hub.CODE_INGESTION_PAR_JOUR]["donnees"]["points"]]

    assert jours(jour) == ["2026-12-02"]
    assert _lignes(jour, hub.CODE_ANOMALIES) == []  # anomalies D1/D3 -> hors intervalle

    assert jours(debut) == ["2026-12-02", "2026-12-03"]
    assert jours(fin) == ["2026-12-01", "2026-12-02"]
    assert [ligne[0] for ligne in _lignes(fin, hub.CODE_ANOMALIES)] == ["2026-12-01"]


# ---------------------------------------------------------------------------
# 4. Prévalence et HbA1c : pas de filtrage temporel + avertissement
# ---------------------------------------------------------------------------
def test_prevalence_et_hba1c_non_filtrees_temporellement(fake_state):
    with TestClient(_app_hub()) as client:
        sans = client.get(_ROUTE).json()
        avec = client.get(f"{_ROUTE}?du=2026-12-02&au=2026-12-02").json()

    assert _lignes(avec, hub.CODE_PREVALENCE) == _lignes(sans, hub.CODE_PREVALENCE)
    assert _lignes(avec, hub.CODE_HBA1C) == _lignes(sans, hub.CODE_HBA1C)

    avert = _elements(avec)[hub.CODE_AVERTISSEMENTS]["donnees"]["texte"]
    assert "état courant" in avert and "du" in avert


# ---------------------------------------------------------------------------
# 5. Conservation des valeurs NULL issues du masquage (seuil 5)
# ---------------------------------------------------------------------------
def test_masquage_null_conserve(fake_state):
    with TestClient(_app_hub()) as client:
        tanger = client.get(f"{_ROUTE}?region=region_tanger").json()
        fes = client.get(f"{_ROUTE}?region=region_fes").json()

    denom = _lignes(tanger, hub.CODE_PATIENTS_PAR_REGION)
    assert denom == [["region_tanger", None]]                 # < 5 -> masqué

    num = _lignes(tanger, hub.CODE_PREVALENCE)
    assert num == [[320128, "icd10|I10", None]]               # < 5 -> masqué

    assert _lignes(fes, hub.CODE_HBA1C) == [["region_fes", None, None, None, None, None]]


def test_null_non_recalcule_dans_synthese(fake_state):
    with TestClient(_app_hub()) as client:
        data = client.get(_ROUTE).json()

    lignes = _lignes(data, hub.CODE_INGESTION_SYNTHESE)
    # patients_distincts < 5 -> null conservé (jamais remplacé par une chaîne)
    http = [ligne for ligne in lignes if ligne[0] == "http"][0]
    assert http[6] is None


# ---------------------------------------------------------------------------
# 6. Oppositions et avertissements exposés en éléments texte
# ---------------------------------------------------------------------------
def test_oppositions_et_avertissements_en_texte(fake_state):
    with TestClient(_app_hub()) as client:
        data = client.get(_ROUTE).json()

    els = _elements(data)
    assert els[hub.CODE_OPPOSITIONS]["affichage"] == "texte"
    assert els[hub.CODE_OPPOSITIONS]["donnees"]["texte"] == hub.MESSAGE_OPPOSITIONS
    assert els[hub.CODE_AVERTISSEMENTS]["affichage"] == "texte"
    assert els[hub.CODE_AVERTISSEMENTS]["donnees"]["texte"] == hub.AVERTISSEMENT_ETAT_COURANT


# ---------------------------------------------------------------------------
# 7. Réponses vides : enveloppe toujours valide, listes vides
# ---------------------------------------------------------------------------
def test_reponses_vides(fake_state):
    for cle in ("par_jour", "synthese", "patients", "prevalence", "hba1c", "anomalies"):
        fake_state[cle] = []

    with TestClient(_app_hub()) as client:
        data = client.get(_ROUTE).json()

    valider_enveloppe(data, nom_attendu="hub")  # reste acceptée
    assert _elements(data)[hub.CODE_INGESTION_PAR_JOUR]["donnees"]["points"] == []
    for code in (
        hub.CODE_INGESTION_SYNTHESE, hub.CODE_PATIENTS_PAR_REGION,
        hub.CODE_PREVALENCE, hub.CODE_HBA1C, hub.CODE_ANOMALIES,
    ):
        assert _lignes(data, code) == []


# ---------------------------------------------------------------------------
# 8. Paramètres invalides -> 422
# ---------------------------------------------------------------------------
def test_dates_invalides_et_intervalle_inverse(fake_state):
    with TestClient(_app_hub()) as client:
        assert client.get(f"{_ROUTE}?du=pas-une-date").status_code == 422
        assert client.get(f"{_ROUTE}?au=2026/12/01").status_code == 422
        assert client.get(f"{_ROUTE}?du=2026-12-05&au=2026-12-01").status_code == 422


def test_region_inconnue(fake_state):
    with TestClient(_app_hub()) as client:
        assert client.get(f"{_ROUTE}?region=region_xyz").status_code == 422
        assert client.get(f"{_ROUTE}?region=fes").status_code == 422


# ---------------------------------------------------------------------------
# 9. Authentification et autorisation
# ---------------------------------------------------------------------------
def test_authentification_requise(fake_state):
    with TestClient(_app_hub(claims=None)) as client:
        assert client.get(_ROUTE).status_code == 401


def test_role_insuffisant(fake_state):
    with TestClient(_app_hub(claims={"sub": "user-1", "roles": []})) as client:
        assert client.get(_ROUTE).status_code == 403


# ---------------------------------------------------------------------------
# 10. Journalisation de l'appel
# ---------------------------------------------------------------------------
def test_journaliser_appel_avec_bons_arguments(fake_state):
    with TestClient(_app_hub()) as client:
        client.get(_ROUTE)
        client.get(f"{_ROUTE}?region=region_rabat")

    appels = fake_state["journal_supervision"]
    assert len(appels) == 2
    assert appels[0] == {"client_sub": "super-admin-1", "route": _ROUTE_JOURNAL, "source": None}
    assert appels[1] == {"client_sub": "super-admin-1", "route": _ROUTE_JOURNAL, "source": "region_rabat"}


def test_echec_journalisation_ne_casse_pas_la_reponse(fake_state):
    fake_state["journal_fail"] = True
    with TestClient(_app_hub()) as client:
        resp = client.get(_ROUTE)
    assert resp.status_code == 200


# ---------------------------------------------------------------------------
# 11. Erreur PostgreSQL -> 500 générique, aucune fuite technique
# ---------------------------------------------------------------------------
def test_erreur_postgresql_renvoie_500_generique(fake_state, monkeypatch):
    monkeypatch.setattr(hub, "get_read_connection", lambda: FakeReadConnErreur())

    with TestClient(_app_hub()) as client:
        resp = client.get(_ROUTE)

    assert resp.status_code == 500
    assert resp.json()["detail"] == hub._DETAIL_ERREUR
    for fuite in ("connexion impossible", "psycopg", "analytics", "SELECT", "postgresql://"):
        assert fuite not in resp.text

    # la journalisation est bien tentée malgré l'erreur (bloc finally)
    assert len(fake_state["journal_supervision"]) == 1
