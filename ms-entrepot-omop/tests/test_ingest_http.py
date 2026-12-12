"""
Tests HTTP de ``POST /ingest/fhir`` (étape 5C).

Le routeur est une simple couche d'adaptation : il ouvre une connexion
(``get_ingest_connection``, ``autocommit=True``), appelle
``traiter_bundle(bundle, conn, source="http")`` et traduit le résultat en HTTP.

Deux niveaux :

- **Fabrique de connexion** : ``get_ingest_connection()`` ouvre bien en
  ``autocommit=True`` et ferme la connexion dans tous les cas (testée avec un
  ``psycopg.connect`` monkey-patché, sans base réelle).
- **Routeur** : ni ``traiter_bundle`` ni la connexion ne sont réels (service et
  fabrique espionnés/factices) : on vérifie le mapping résultats/exceptions ->
  HTTP, la transmission exacte du payload et de ``source="http"``, l'autocommit,
  la fermeture de la connexion et l'absence de donnée sensible dans les réponses
  d'erreur.

L'application de test est montée localement (routeur ``ingest`` uniquement) et la
dépendance ``verify_jwt`` est neutralisée via ``dependency_overrides`` : ces tests
vérifient la couche HTTP du routeur, pas la sécurité JWT (couverte par
``tests/test_jwt_auth.py``). On évite ainsi d'importer ``app.main``, bloqué par une
collision de noms préexistante hors périmètre 5C (voir ``test_jwt_auth.py``).
"""

from __future__ import annotations

from contextlib import contextmanager

import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient

from app.config import get_ingest_scope
from app.database import get_ingest_connection
from app.routers.ingest import router as ingest_router
from app.security.jwt_auth import verify_jwt
from app.services.traiter_bundle import (
    STATUT_ACCEPTE,
    STATUT_REJETE,
    STATUT_SANS_REGION,
    ErreurJournal,
    ErreurTraitement,
    ResultatTraitement,
)


# ---------------------------------------------------------------------------
# Fabrique de connexion : autocommit + fermeture garantie
# ---------------------------------------------------------------------------

class _FausseConnexion:
    """Connexion factice : mémorise si ``close()`` a été appelée."""

    def __init__(self) -> None:
        self.fermee = False

    def close(self) -> None:
        self.fermee = True


def _patch_connect(monkeypatch, *connexions):
    """Monkey-patche ``app.database.psycopg.connect`` et capture les arguments."""
    import app.database as database

    captured: list[tuple[tuple, dict]] = []
    file_ = list(connexions)

    def faux_connect(*args, **kwargs):
        captured.append((args, kwargs))
        return file_.pop(0)

    monkeypatch.setenv("DATABASE_URL", "postgresql://fake:fake@localhost:5432/fake")
    monkeypatch.setattr(database.psycopg, "connect", faux_connect)
    return captured


def test_get_ingest_connection_autocommit(monkeypatch):
    connexion = _FausseConnexion()
    captured = _patch_connect(monkeypatch, connexion)

    with get_ingest_connection() as conn:
        assert conn is connexion
        assert not conn.fermee

    assert captured[0][1] == {"autocommit": True}
    assert connexion.fermee is True


def test_get_ingest_connection_ferme_sur_exception(monkeypatch):
    connexion = _FausseConnexion()
    _patch_connect(monkeypatch, connexion)

    with pytest.raises(RuntimeError):
        with get_ingest_connection() as conn:
            assert conn is connexion
            raise RuntimeError("boom")

    assert connexion.fermee is True


# ---------------------------------------------------------------------------
# Routeur : application de test + espions
# ---------------------------------------------------------------------------

class _ConnexionIngest:
    """Connexion factice d'ingestion (``autocommit=True``), trace la fermeture."""

    def __init__(self) -> None:
        self.autocommit = True
        self.fermee = False

    def close(self) -> None:
        self.fermee = True


@pytest.fixture()
def app_test():
    """Application FastAPI minimale avec le seul routeur ``ingest``, JWT neutralisé."""
    application = FastAPI()
    application.include_router(ingest_router, prefix="/api/v1/entrepot")
    # Court-circuite la vérification JWT : on fournit un claim portant le scope
    # attendu (la sécurité JWT est testée dans tests/test_jwt_auth.py).
    application.dependency_overrides[verify_jwt] = lambda: {"scope": get_ingest_scope()}
    yield application
    application.dependency_overrides.clear()


@pytest.fixture()
def client(app_test):
    return TestClient(app_test)


@pytest.fixture()
def etat(monkeypatch):
    """Espionne la connexion, le service ``traiter_bundle`` et les rapports."""
    etat = {"connexions": [], "appels": [], "rapports": 0}

    @contextmanager
    def fabrique():
        conn = _ConnexionIngest()
        etat["connexions"].append(conn)
        try:
            yield conn
        finally:
            conn.close()

    def faux_traiter(bundle, conn, source="kafka", **kwargs):
        etat["appels"].append({"bundle": bundle, "conn": conn, "source": source})
        comportement = etat.get("comportement")
        if isinstance(comportement, BaseException):
            raise comportement
        return comportement

    def faux_rapports():
        etat["rapports"] += 1
        return []

    monkeypatch.setattr("app.routers.ingest.get_ingest_connection", fabrique)
    monkeypatch.setattr("app.routers.ingest.traiter_bundle", faux_traiter)
    monkeypatch.setattr("app.routers.ingest.enregistrer_rapports", faux_rapports)
    return etat


def _resultat(
    statut: str,
    *,
    code_http: int = 200,
    regions: tuple[str, ...] = (),
    inseres: dict | None = None,
    supprimes: dict | None = None,
    nb_anomalies: int = 0,
) -> ResultatTraitement:
    return ResultatTraitement(
        statut=statut,
        code_http=code_http,
        journal_id=1,
        pseudonyme="P-00000000",
        regions=regions,
        inseres=inseres if inseres is not None else {},
        supprimes=supprimes if supprimes is not None else {},
        ecartees={},
        nb_anomalies=nb_anomalies,
    )


# ---------------------------------------------------------------------------
# Mapping succès -> 200
# ---------------------------------------------------------------------------

def test_accepte_retourne_200(client, etat):
    etat["comportement"] = _resultat(
        STATUT_ACCEPTE,
        regions=("region_fes",),
        inseres={"region_fes": {"person": 1, "visit_occurrence": 2}},
        supprimes={"region_fes": {"person": 0}},
        nb_anomalies=3,
    )

    response = client.post("/api/v1/entrepot/ingest/fhir", json={"resourceType": "Bundle", "entry": []})

    assert response.status_code == 200
    assert response.json() == {
        "statut": "accepte",
        "regions": ["region_fes"],
        "inseres": {"region_fes": {"person": 1, "visit_occurrence": 2}},
        "supprimes": {"region_fes": {"person": 0}},
        "nb_anomalies": 3,
    }
    assert etat["rapports"] == 1  # rapports enregistrés seulement si `accepte`


def test_sans_region_retourne_200(client, etat):
    etat["comportement"] = _resultat(STATUT_SANS_REGION)

    response = client.post("/api/v1/entrepot/ingest/fhir", json={"resourceType": "Bundle", "entry": []})

    assert response.status_code == 200
    assert response.json()["statut"] == "sans_region"
    assert response.json()["regions"] == []
    assert etat["rapports"] == 0  # pas présenté comme une ingestion réussie


# ---------------------------------------------------------------------------
# Rejets -> 400 / 422 (respect de ResultatTraitement.code_http)
# ---------------------------------------------------------------------------

def test_rejete_400_bundle_illisible(client, etat):
    etat["comportement"] = _resultat(STATUT_REJETE, code_http=400)

    response = client.post("/api/v1/entrepot/ingest/fhir", json={"resourceType": "Bundle"})

    assert response.status_code == 400
    assert response.json() == {"detail": "Bundle illisible."}


def test_rejete_422_bundle_inutilisable(client, etat):
    etat["comportement"] = _resultat(STATUT_REJETE, code_http=422)

    response = client.post("/api/v1/entrepot/ingest/fhir", json={"resourceType": "Bundle"})

    assert response.status_code == 422
    assert response.json() == {"detail": "Bundle inutilisable."}


# ---------------------------------------------------------------------------
# Exceptions -> 500 (générique)
# ---------------------------------------------------------------------------

def test_erreur_traitement_retourne_500(client, etat):
    etat["comportement"] = ErreurTraitement("échec écriture")
    response = client.post("/api/v1/entrepot/ingest/fhir", json={"resourceType": "Bundle"})
    assert response.status_code == 500


def test_erreur_journal_retourne_500(client, etat):
    etat["comportement"] = ErreurJournal("échec journal")
    response = client.post("/api/v1/entrepot/ingest/fhir", json={"resourceType": "Bundle"})
    assert response.status_code == 500


def test_value_error_retourne_500(client, etat):
    etat["comportement"] = ValueError("source inconnue")
    response = client.post("/api/v1/entrepot/ingest/fhir", json={"resourceType": "Bundle"})
    assert response.status_code == 500


def test_erreur_imprevue_retourne_500(client, etat):
    etat["comportement"] = RuntimeError("panne inattendue")
    response = client.post("/api/v1/entrepot/ingest/fhir", json={"resourceType": "Bundle"})
    assert response.status_code == 500


def test_500_ne_fuite_aucune_donnee_sensible(client, etat):
    # L'exception porte un marqueur « sensible » qui ne doit JAMAIS apparaître.
    etat["comportement"] = ErreurTraitement("INS=SECRET-INS-9999 pseudonyme=P-DEADBEEF")

    response = client.post("/api/v1/entrepot/ingest/fhir", json={"resourceType": "Bundle"})

    assert response.status_code == 500
    assert response.json() == {"detail": "Erreur interne lors du traitement du Bundle."}
    corps = response.text
    for secret in ("SECRET-INS-9999", "P-DEADBEEF", "INS", "pseudonyme"):
        assert secret not in corps


# ---------------------------------------------------------------------------
# Transmission du payload, source, autocommit, cycle de vie de la connexion
# ---------------------------------------------------------------------------

def test_payload_et_source_transmis_exactement(client, etat):
    bundle = {"resourceType": "Bundle", "type": "collection", "entry": [{"resource": {"id": "x"}}]}
    etat["comportement"] = _resultat(STATUT_ACCEPTE, regions=("region_fes",))

    client.post("/api/v1/entrepot/ingest/fhir", json=bundle)

    assert len(etat["appels"]) == 1
    appel = etat["appels"][0]
    assert appel["bundle"] == bundle
    assert appel["source"] == "http"


def test_corps_json_de_type_quelconque_est_accepte(client, etat):
    # ``bundle: Any = Body(...)`` : aucun 422 Pydantic sur un corps non-dict.
    etat["comportement"] = _resultat(STATUT_REJETE, code_http=422)

    response = client.post("/api/v1/entrepot/ingest/fhir", json=["pas", "un", "bundle", 42])

    assert response.status_code == 422  # rejet MÉTIER (service), pas Pydantic
    assert etat["appels"][0]["bundle"] == ["pas", "un", "bundle", 42]


def test_connexion_utilisee_en_autocommit(client, etat):
    etat["comportement"] = _resultat(STATUT_ACCEPTE)

    client.post("/api/v1/entrepot/ingest/fhir", json={"resourceType": "Bundle"})

    conn = etat["appels"][0]["conn"]
    assert conn is etat["connexions"][0]
    assert conn.autocommit is True


def test_connexion_fermee_apres_succes(client, etat):
    etat["comportement"] = _resultat(STATUT_ACCEPTE)

    client.post("/api/v1/entrepot/ingest/fhir", json={"resourceType": "Bundle"})

    assert etat["connexions"][0].fermee is True


def test_connexion_fermee_apres_exception(client, etat):
    etat["comportement"] = ErreurTraitement("échec")

    client.post("/api/v1/entrepot/ingest/fhir", json={"resourceType": "Bundle"})

    assert etat["connexions"][0].fermee is True
