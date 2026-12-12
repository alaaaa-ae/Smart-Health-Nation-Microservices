"""
Tests unitaires et d'intégration HTTP (TestClient) pour la vérification JWT RS256,
le cache JWKS (avec refresh sur kid inconnu), les scopes et ROLE_SUPERVISION.
"""

from __future__ import annotations

import json
import time
from contextlib import contextmanager
from typing import Any

import httpx
import jwt
import pytest
from cryptography.hazmat.primitives.asymmetric import rsa
from fastapi import FastAPI
from fastapi.testclient import TestClient

from app.config import (
    get_identity_issuer,
    get_ingest_scope,
    get_jwk_set_uri,
    get_jwt_audience,
    get_opposition_scope,
    get_role_supervision,
    get_roles_claim,
)
from app.routers.ingest import router as _ingest_router
from app.routers.quality import router as _quality_router
from app.security.jwt_auth import clear_jwks_cache


def _construire_app_de_test() -> FastAPI:
    """
    Compose l'application de test SANS importer ``app.main``.

    Contexte : ``app.main`` importe ``app.routers.supervision``, qui fait
    ``from app.security import exiger_supervision`` ; cet import échoue à cause
    d'une collision de noms PRÉEXISTANTE (le module ``app/security.py`` est masqué
    par le paquet ``app/security/``). Ce point est HORS PÉRIMÈTRE 5C et n'est pas
    corrigé ici. On monte donc localement uniquement les routeurs exercés par ces
    tests (``ingest`` + ``quality``) et ``/health`` : le comportement des
    dépendances de sécurité testé est strictement identique.
    """
    application = FastAPI(title="ms-entrepot-omop")
    application.include_router(_ingest_router, prefix="/api/v1/entrepot")
    application.include_router(_quality_router, prefix="/api/v1/entrepot")

    @application.get("/health")
    def health():
        return {"status": "ok", "service": "ms-entrepot-omop"}

    return application


app = _construire_app_de_test()


def _generate_rsa_keypair() -> tuple[rsa.RSAPrivateKey, dict[str, Any]]:
    private_key = rsa.generate_private_key(public_exponent=65537, key_size=2048)
    public_jwk = json.loads(jwt.algorithms.RSAAlgorithm.to_jwk(private_key.public_key()))
    public_jwk["use"] = "sig"
    public_jwk["alg"] = "RS256"
    return private_key, public_jwk


def _make_token(
    private_key: rsa.RSAPrivateKey,
    kid: str | None = "key-1",
    *,
    iss: str | None = "http://localhost:8001",
    aud: str | list[str] | None = "platform-api",
    exp_offset: int | None = 300,
    nbf_offset: int | None = -10,
    extra_claims: dict[str, Any] | None = None,
    algorithm: str = "RS256",
) -> str:
    now = int(time.time())
    payload: dict[str, Any] = {"sub": "test-client"}
    if iss is not None:
        payload["iss"] = iss
    if aud is not None:
        payload["aud"] = aud
    if exp_offset is not None:
        payload["exp"] = now + exp_offset
    if nbf_offset is not None:
        payload["nbf"] = now + nbf_offset
    if extra_claims:
        payload.update(extra_claims)

    headers: dict[str, Any] = {}
    if kid is not None:
        headers["kid"] = kid

    return jwt.encode(payload, private_key, algorithm=algorithm, headers=headers)


@pytest.fixture(autouse=True)
def reset_security_state(monkeypatch):
    clear_jwks_cache()
    monkeypatch.delenv("IDENTITY_ISSUER", raising=False)
    monkeypatch.delenv("IDENTITY_JWK_SET_URI", raising=False)
    monkeypatch.delenv("JWT_AUDIENCE", raising=False)
    monkeypatch.delenv("ROLES_CLAIM", raising=False)
    monkeypatch.delenv("INGEST_SCOPE", raising=False)
    monkeypatch.delenv("OPPOSITION_SCOPE", raising=False)
    monkeypatch.delenv("ROLE_SUPERVISION", raising=False)
    yield
    clear_jwks_cache()


@pytest.fixture()
def rsa_keys():
    priv1, jwk1 = _generate_rsa_keypair()
    jwk1["kid"] = "key-1"
    priv2, jwk2 = _generate_rsa_keypair()
    jwk2["kid"] = "key-2"
    return {
        "priv1": priv1,
        "jwk1": jwk1,
        "priv2": priv2,
        "jwk2": jwk2,
    }


@pytest.fixture()
def mock_jwks(monkeypatch, rsa_keys):
    state = {"keys": [rsa_keys["jwk1"]], "calls": 0}

    def fake_get(url: str, timeout: float = 5.0):
        state["calls"] += 1
        request = httpx.Request("GET", url)
        return httpx.Response(200, json={"keys": state["keys"]}, request=request)

    monkeypatch.setattr("app.security.jwt_auth.httpx.get", fake_get)
    return state


@pytest.fixture()
def client():
    return TestClient(app)


@pytest.fixture(autouse=True)
def _ingest_sans_db(monkeypatch):
    """
    Évite toute connexion PostgreSQL réelle sur POST /ingest/fhir (étape 5C).

    Le pipeline ``traiter_bundle`` reste réel ; seule la fabrique de connexion est
    remplacée par une connexion factice (``autocommit=True``). Un Bundle vide est
    ainsi rejeté (422) sans toucher la base.
    """
    from contextlib import contextmanager
    from unittest.mock import MagicMock

    @contextmanager
    def _faux_contexte():
        yield MagicMock(autocommit=True)

    monkeypatch.setattr("app.routers.ingest.get_ingest_connection", _faux_contexte)


# ---------------------------------------------------------------------------
# Configuration dynamique
# ---------------------------------------------------------------------------


def test_config_jwt_defaults():
    assert get_identity_issuer() == "http://localhost:8001"
    assert get_jwk_set_uri() == "http://localhost:8001/oauth2/jwks"
    assert get_jwt_audience() == "platform-api"
    assert get_roles_claim() == "roles"
    assert get_ingest_scope() == "entrepot.ingest"
    assert get_opposition_scope() == "entrepot.opposition"
    assert get_role_supervision() == ["SUPER_ADMIN"]


def test_config_jwt_env_overrides(monkeypatch):
    monkeypatch.setenv("IDENTITY_ISSUER", "https://auth.example.ma")
    monkeypatch.setenv("IDENTITY_JWK_SET_URI", "https://auth.example.ma/jwks")
    monkeypatch.setenv("JWT_AUDIENCE", "custom-api")
    monkeypatch.setenv("ROLES_CLAIM", "realm_roles")
    monkeypatch.setenv("INGEST_SCOPE", "custom.ingest")
    monkeypatch.setenv("OPPOSITION_SCOPE", "custom.opposition")
    monkeypatch.setenv("ROLE_SUPERVISION", "HUB_ADMIN")

    assert get_identity_issuer() == "https://auth.example.ma"
    assert get_jwk_set_uri() == "https://auth.example.ma/jwks"
    assert get_jwt_audience() == "custom-api"
    assert get_roles_claim() == "realm_roles"
    assert get_ingest_scope() == "custom.ingest"
    assert get_opposition_scope() == "custom.opposition"
    assert get_role_supervision() == ["HUB_ADMIN"]


# ---------------------------------------------------------------------------
# Endpoints publics
# ---------------------------------------------------------------------------


@pytest.mark.parametrize("path", ["/health", "/docs", "/openapi.json"])
def test_endpoints_publics_accessibles_sans_jwt(client, path):
    response = client.get(path)
    assert response.status_code == 200


# ---------------------------------------------------------------------------
# Vérification JWT -> 401
# ---------------------------------------------------------------------------


@pytest.mark.parametrize(
    "method,path",
    [
        ("POST", "/api/v1/entrepot/ingest/fhir"),
        ("GET", "/api/v1/entrepot/quality/reports"),
        ("GET", "/api/v1/entrepot/stats"),
    ],
)
def test_sans_jeton_retourne_401(client, method, path):
    response = client.request(method, path)
    assert response.status_code == 401


def test_schema_non_bearer_retourne_401(client):
    response = client.get("/api/v1/entrepot/stats", headers={"Authorization": "Basic dXNlcjpwYXNz"})
    assert response.status_code == 401


def test_jeton_malforme_retourne_401(client):
    response = client.get("/api/v1/entrepot/stats", headers={"Authorization": "Bearer pas.un.jwt"})
    assert response.status_code == 401


def test_jeton_hs256_refuse_401(client):
    token = jwt.encode(
        {
            "iss": "http://localhost:8001",
            "aud": "platform-api",
            "exp": int(time.time()) + 300,
            "nbf": int(time.time()) - 10,
            "roles": ["SUPER_ADMIN"],
        },
        "secret-symetrique-de-test-32-octets-minimum",
        algorithm="HS256",
        headers={"kid": "key-1"},
    )
    response = client.get("/api/v1/entrepot/stats", headers={"Authorization": f"Bearer {token}"})
    assert response.status_code == 401


def test_jeton_sans_kid_retourne_401(client, rsa_keys, mock_jwks):
    token = _make_token(rsa_keys["priv1"], kid=None, extra_claims={"roles": ["SUPER_ADMIN"]})
    response = client.get("/api/v1/entrepot/stats", headers={"Authorization": f"Bearer {token}"})
    assert response.status_code == 401


def test_jeton_kid_inconnu_apres_refresh_retourne_401(client, rsa_keys, mock_jwks):
    token = _make_token(rsa_keys["priv2"], kid="kid-inexistant", extra_claims={"roles": ["SUPER_ADMIN"]})
    response = client.get("/api/v1/entrepot/stats", headers={"Authorization": f"Bearer {token}"})
    assert response.status_code == 401
    assert mock_jwks["calls"] == 1


def test_jeton_mauvaise_signature_retourne_401(client, rsa_keys, mock_jwks):
    # Signé avec priv2 mais annonce kid="key-1" (dont la clé publique est jwk1)
    token = _make_token(rsa_keys["priv2"], kid="key-1", extra_claims={"roles": ["SUPER_ADMIN"]})
    response = client.get("/api/v1/entrepot/stats", headers={"Authorization": f"Bearer {token}"})
    assert response.status_code == 401


def test_jeton_expire_retourne_401(client, rsa_keys, mock_jwks):
    token = _make_token(rsa_keys["priv1"], exp_offset=-60, extra_claims={"roles": ["SUPER_ADMIN"]})
    response = client.get("/api/v1/entrepot/stats", headers={"Authorization": f"Bearer {token}"})
    assert response.status_code == 401


def test_jeton_nbf_futur_retourne_401(client, rsa_keys, mock_jwks):
    token = _make_token(rsa_keys["priv1"], nbf_offset=300, exp_offset=600, extra_claims={"roles": ["SUPER_ADMIN"]})
    response = client.get("/api/v1/entrepot/stats", headers={"Authorization": f"Bearer {token}"})
    assert response.status_code == 401


@pytest.mark.parametrize(
    "kwargs",
    [
        {"exp_offset": None},
        {"nbf_offset": None},
        {"iss": None},
        {"aud": None},
    ],
)
def test_jeton_claim_obligatoire_manquant_retourne_401(client, rsa_keys, mock_jwks, kwargs):
    token = _make_token(rsa_keys["priv1"], extra_claims={"roles": ["SUPER_ADMIN"]}, **kwargs)
    response = client.get("/api/v1/entrepot/stats", headers={"Authorization": f"Bearer {token}"})
    assert response.status_code == 401


def test_jeton_mauvais_iss_retourne_401(client, rsa_keys, mock_jwks):
    token = _make_token(rsa_keys["priv1"], iss="http://evil-issuer:9999", extra_claims={"roles": ["SUPER_ADMIN"]})
    response = client.get("/api/v1/entrepot/stats", headers={"Authorization": f"Bearer {token}"})
    assert response.status_code == 401


def test_jeton_mauvais_aud_retourne_401(client, rsa_keys, mock_jwks):
    token = _make_token(rsa_keys["priv1"], aud="autre-api", extra_claims={"roles": ["SUPER_ADMIN"]})
    response = client.get("/api/v1/entrepot/stats", headers={"Authorization": f"Bearer {token}"})
    assert response.status_code == 401


def test_jwks_injoignable_retourne_401(client, rsa_keys, monkeypatch):
    def failing_get(url: str, timeout: float = 5.0):
        raise httpx.ConnectError("connexion refusée")

    monkeypatch.setattr("app.security.jwt_auth.httpx.get", failing_get)
    token = _make_token(rsa_keys["priv1"], extra_claims={"roles": ["SUPER_ADMIN"]})
    response = client.get("/api/v1/entrepot/stats", headers={"Authorization": f"Bearer {token}"})
    assert response.status_code == 401


# ---------------------------------------------------------------------------
# Cache JWKS & rotation sur kid inconnu
# ---------------------------------------------------------------------------


def test_cache_jwks_et_refresh_sur_nouveau_kid(client, rsa_keys, mock_jwks, monkeypatch):
    @contextmanager
    def fake_read_conn():
        yield object()

    monkeypatch.setattr("app.routers.quality.get_read_connection", fake_read_conn)
    monkeypatch.setattr("app.routers.quality.build_stats", lambda conn: {"region_fes": {"person": 0}})

    token1 = _make_token(rsa_keys["priv1"], kid="key-1", extra_claims={"roles": ["SUPER_ADMIN"]})
    r1 = client.get("/api/v1/entrepot/stats", headers={"Authorization": f"Bearer {token1}"})
    r2 = client.get("/api/v1/entrepot/stats", headers={"Authorization": f"Bearer {token1}"})
    assert r1.status_code == 200
    assert r2.status_code == 200
    assert mock_jwks["calls"] == 1  # mis en cache

    # Rotation : nouveau kid key-2 ajouté au JWKS
    mock_jwks["keys"] = [rsa_keys["jwk1"], rsa_keys["jwk2"]]
    token2 = _make_token(
        rsa_keys["priv2"],
        kid="key-2",
        aud=["other-service", "platform-api"],
        extra_claims={"roles": ["SUPER_ADMIN"]},
    )
    r3 = client.get("/api/v1/entrepot/stats", headers={"Authorization": f"Bearer {token2}"})
    assert r3.status_code == 200
    assert mock_jwks["calls"] == 2  # rechargement déclenché par kid inconnu


# ---------------------------------------------------------------------------
# Scopes sur POST /ingest/fhir
# ---------------------------------------------------------------------------


@pytest.mark.parametrize(
    "scope_claim",
    [
        "entrepot.ingest",
        "openid entrepot.ingest profile",
        ["openid", "entrepot.ingest"],
    ],
)
def test_ingest_scope_valide_autorise(client, rsa_keys, mock_jwks, scope_claim):
    token = _make_token(rsa_keys["priv1"], extra_claims={"scope": scope_claim})
    # Bundle vide -> passe l'auth (pas 401/403) et échoue sur validation métier (422)
    response = client.post(
        "/api/v1/entrepot/ingest/fhir",
        json={"resourceType": "Bundle", "entry": []},
        headers={"Authorization": f"Bearer {token}"},
    )
    assert response.status_code == 422


@pytest.mark.parametrize(
    "extra_claims",
    [
        {},
        {"scope": ""},
        {"scope": "entrepot.ingest.admin"},
        {"scope": ["entrepot.read"]},
        {"roles": ["SUPER_ADMIN"]},
    ],
)
def test_ingest_scope_manquant_ou_insuffisant_retourne_403(client, rsa_keys, mock_jwks, extra_claims):
    token = _make_token(rsa_keys["priv1"], extra_claims=extra_claims)
    response = client.post(
        "/api/v1/entrepot/ingest/fhir",
        json={"resourceType": "Bundle", "entry": []},
        headers={"Authorization": f"Bearer {token}"},
    )
    assert response.status_code == 403


def test_ingest_scope_personnalise_via_env(client, rsa_keys, mock_jwks, monkeypatch):
    monkeypatch.setenv("INGEST_SCOPE", "dpi.write")
    token_default = _make_token(rsa_keys["priv1"], extra_claims={"scope": "entrepot.ingest"})
    token_custom = _make_token(rsa_keys["priv1"], extra_claims={"scope": "dpi.write"})

    r1 = client.post(
        "/api/v1/entrepot/ingest/fhir",
        json={"resourceType": "Bundle", "entry": []},
        headers={"Authorization": f"Bearer {token_default}"},
    )
    r2 = client.post(
        "/api/v1/entrepot/ingest/fhir",
        json={"resourceType": "Bundle", "entry": []},
        headers={"Authorization": f"Bearer {token_custom}"},
    )
    assert r1.status_code == 403
    assert r2.status_code == 422


# ---------------------------------------------------------------------------
# Rôles (ROLE_SUPERVISION) sur /quality/reports et /stats
# ---------------------------------------------------------------------------


@pytest.mark.parametrize(
    "roles_claim",
    [
        ["SUPER_ADMIN"],
        ["CHERCHEUR", "SUPER_ADMIN", "MEDECIN"],  # vérifie l'appartenance, pas roles[0]
    ],
)
def test_supervision_role_valide_autorise_quality_et_stats(client, rsa_keys, mock_jwks, monkeypatch, roles_claim):
    @contextmanager
    def fake_read_conn():
        yield object()

    monkeypatch.setattr("app.routers.quality.get_read_connection", fake_read_conn)
    monkeypatch.setattr("app.routers.quality.lire_derniers_rapports", lambda conn, regions=None: [])
    monkeypatch.setattr("app.routers.quality.enregistrer_rapports", lambda: [])
    monkeypatch.setattr("app.routers.quality.build_stats", lambda conn: {})

    token = _make_token(rsa_keys["priv1"], extra_claims={"roles": roles_claim})
    headers = {"Authorization": f"Bearer {token}"}

    assert client.get("/api/v1/entrepot/quality/reports", headers=headers).status_code == 200
    assert client.get("/api/v1/entrepot/stats", headers=headers).status_code == 200


@pytest.mark.parametrize(
    "extra_claims",
    [
        {},
        {"roles": []},
        {"roles": ["CHERCHEUR"]},
        {"roles": "SUPER_ADMIN"},  # doit être une liste
        {"scope": "entrepot.ingest"},  # client_credentials sans roles
    ],
)
def test_supervision_role_absent_ou_insuffisant_retourne_403(client, rsa_keys, mock_jwks, extra_claims):
    token = _make_token(rsa_keys["priv1"], extra_claims=extra_claims)
    headers = {"Authorization": f"Bearer {token}"}

    assert client.get("/api/v1/entrepot/quality/reports", headers=headers).status_code == 403
    assert client.get("/api/v1/entrepot/stats", headers=headers).status_code == 403


def test_supervision_role_et_claim_personnalises_via_env(client, rsa_keys, mock_jwks, monkeypatch):
    monkeypatch.setenv("ROLES_CLAIM", "custom_roles")
    monkeypatch.setenv("ROLE_SUPERVISION", "HUB_SUPERVISOR")

    @contextmanager
    def fake_read_conn():
        yield object()

    monkeypatch.setattr("app.routers.quality.get_read_connection", fake_read_conn)
    monkeypatch.setattr("app.routers.quality.build_stats", lambda conn: {})

    token_ok = _make_token(rsa_keys["priv1"], extra_claims={"custom_roles": ["USER", "HUB_SUPERVISOR"]})
    token_ko = _make_token(rsa_keys["priv1"], extra_claims={"roles": ["SUPER_ADMIN"]})

    assert client.get("/api/v1/entrepot/stats", headers={"Authorization": f"Bearer {token_ok}"}).status_code == 200
    assert client.get("/api/v1/entrepot/stats", headers={"Authorization": f"Bearer {token_ko}"}).status_code == 403


# ---------------------------------------------------------------------------
# ROLE_SUPERVISION sous forme de LISTE séparée par des virgules
# ---------------------------------------------------------------------------


def test_role_supervision_liste_separee_par_virgules(monkeypatch):
    monkeypatch.setenv("ROLE_SUPERVISION", "SUPER_ADMIN, ROLE_SUPER_ADMIN ,SUPERVISION")
    assert get_role_supervision() == ["SUPER_ADMIN", "ROLE_SUPER_ADMIN", "SUPERVISION"]


def test_supervision_accepte_le_role_par_defaut(client, rsa_keys, mock_jwks, monkeypatch):
    @contextmanager
    def fake_read_conn():
        yield object()

    monkeypatch.setattr("app.routers.quality.get_read_connection", fake_read_conn)
    monkeypatch.setattr("app.routers.quality.lire_derniers_rapports", lambda conn, regions=None: [])
    monkeypatch.setattr("app.routers.quality.enregistrer_rapports", lambda: [])
    monkeypatch.setattr("app.routers.quality.build_stats", lambda conn: {})

    token = _make_token(rsa_keys["priv1"], extra_claims={"roles": ["SUPER_ADMIN"]})
    headers = {"Authorization": f"Bearer {token}"}

    assert client.get("/api/v1/entrepot/quality/reports", headers=headers).status_code == 200
    assert client.get("/api/v1/entrepot/stats", headers=headers).status_code == 200


def test_supervision_autre_role_refuse(client, rsa_keys, mock_jwks):
    # ROLE_SUPER_ADMIN est la forme Spring, pas la valeur du claim : refusée par défaut.
    token = _make_token(
        rsa_keys["priv1"], extra_claims={"roles": ["CHERCHEUR", "MEDECIN", "ROLE_SUPER_ADMIN"]}
    )
    headers = {"Authorization": f"Bearer {token}"}

    assert client.get("/api/v1/entrepot/quality/reports", headers=headers).status_code == 403
    assert client.get("/api/v1/entrepot/stats", headers=headers).status_code == 403


def test_supervision_liste_personnalisee_accepte_un_des_roles(client, rsa_keys, mock_jwks, monkeypatch):
    monkeypatch.setenv("ROLE_SUPERVISION", "HUB_SUPERVISOR,ROLE_HUB_SUPERVISOR")

    @contextmanager
    def fake_read_conn():
        yield object()

    monkeypatch.setattr("app.routers.quality.get_read_connection", fake_read_conn)
    monkeypatch.setattr("app.routers.quality.build_stats", lambda conn: {})

    for role in ("HUB_SUPERVISOR", "ROLE_HUB_SUPERVISOR"):
        token = _make_token(rsa_keys["priv1"], extra_claims={"roles": [role]})
        assert client.get("/api/v1/entrepot/stats", headers={"Authorization": f"Bearer {token}"}).status_code == 200

    token_ko = _make_token(
        rsa_keys["priv1"], extra_claims={"roles": ["SUPER_ADMIN", "ROLE_SUPER_ADMIN"]}
    )
    assert client.get("/api/v1/entrepot/stats", headers={"Authorization": f"Bearer {token_ko}"}).status_code == 403
