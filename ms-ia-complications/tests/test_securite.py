"""Tests de sécurité : jeton absent (401), mauvais rôle (403), bon rôle (200).

Un JWKS factice (clé RSA générée pour le test) permet de vérifier la chaîne
complète signature -> claims -> rôle, sans dépendre de ms-identite-ins.
"""

from __future__ import annotations

import json
import time
from typing import Any

import httpx
import jwt
import pytest
from cryptography.hazmat.primitives.asymmetric import rsa
from fastapi.testclient import TestClient

from app.config import ROUTE_PREFIX
from app.main import app
from app.security.jwt_auth import clear_jwks_cache

client = TestClient(app)


def _generer_cle() -> tuple[rsa.RSAPrivateKey, dict[str, Any]]:
    privee = rsa.generate_private_key(public_exponent=65537, key_size=2048)
    jwk = json.loads(jwt.algorithms.RSAAlgorithm.to_jwk(privee.public_key()))
    jwk["use"] = "sig"
    jwk["alg"] = "RS256"
    jwk["kid"] = "key-1"
    return privee, jwk


_PRIVEE, _JWK = _generer_cle()


@pytest.fixture(autouse=True)
def _environnement_propre(monkeypatch):
    """Remet la config à zéro et sert un JWKS factice pour chaque test."""
    for nom in (
        "IDENTITY_ISSUER",
        "IDENTITY_JWK_SET_URI",
        "JWT_AUDIENCE",
        "ROLES_CLAIM",
        "ROLE_PREDICT",
        "ROLE_MODELS_READ",
        "ROLE_MODELS_TRAIN",
    ):
        monkeypatch.delenv(nom, raising=False)
    clear_jwks_cache()

    def faux_get(url: str, timeout: float = 5.0):
        return httpx.Response(200, json={"keys": [_JWK]}, request=httpx.Request("GET", url))

    monkeypatch.setattr("app.security.jwt_auth.httpx.get", faux_get)
    yield
    clear_jwks_cache()


def _jeton(roles: list[str] | None = None, **overrides: Any) -> str:
    maintenant = int(time.time())
    payload: dict[str, Any] = {
        "sub": "test",
        "iss": "http://localhost:8001",
        "aud": "platform-api",
        "exp": maintenant + 300,
        "nbf": maintenant - 10,
    }
    if roles is not None:
        payload["roles"] = roles
    payload.update(overrides)
    return jwt.encode(payload, _PRIVEE, algorithm="RS256", headers={"kid": "key-1"})


ROUTES_PROTEGEES = [
    ("POST", f"{ROUTE_PREFIX}/predict"),
    ("GET", f"{ROUTE_PREFIX}/models"),
    ("POST", f"{ROUTE_PREFIX}/models/train"),
]


# --- Endpoints d'exploitation : publics, sans JWT --------------------------


@pytest.mark.parametrize("chemin", ["/health", "/ready", "/info"])
def test_endpoints_publics_sans_jeton(chemin):
    assert client.get(chemin).status_code == 200


# --- 401 : jeton absent ou invalide ----------------------------------------


@pytest.mark.parametrize("methode,chemin", ROUTES_PROTEGEES)
def test_jeton_absent_retourne_401(methode, chemin):
    assert client.request(methode, chemin).status_code == 401


def test_jeton_malforme_retourne_401():
    reponse = client.get(
        f"{ROUTE_PREFIX}/models", headers={"Authorization": "Bearer pas.un.jwt"}
    )
    assert reponse.status_code == 401


def test_jeton_expire_retourne_401():
    reponse = client.get(
        f"{ROUTE_PREFIX}/models",
        headers={"Authorization": f"Bearer {_jeton(['medecin'], exp=int(time.time()) - 60)}"},
    )
    assert reponse.status_code == 401


# --- 403 : jeton valide mais rôle insuffisant ------------------------------


def test_mauvais_role_retourne_403():
    reponse = client.post(
        f"{ROUTE_PREFIX}/predict",
        headers={"Authorization": f"Bearer {_jeton(['infirmier'])}"},
    )
    assert reponse.status_code == 403


def test_aucun_role_retourne_403():
    reponse = client.get(
        f"{ROUTE_PREFIX}/models", headers={"Authorization": f"Bearer {_jeton()}"}
    )
    assert reponse.status_code == 403


def test_train_refuse_medecin_mais_accepte_admin():
    medecin = {"Authorization": f"Bearer {_jeton(['medecin'])}"}
    admin = {"Authorization": f"Bearer {_jeton(['admin'])}"}
    assert client.post(f"{ROUTE_PREFIX}/models/train", headers=medecin).status_code == 403
    # Bon rôle : la coquille répond 501 (passe l'authentification et le rôle).
    assert client.post(f"{ROUTE_PREFIX}/models/train", headers=admin).status_code == 501


# --- 200 : jeton valide et bon rôle ----------------------------------------


def test_bon_role_retourne_200():
    reponse = client.get(
        f"{ROUTE_PREFIX}/models", headers={"Authorization": f"Bearer {_jeton(['medecin'])}"}
    )
    assert reponse.status_code == 200
    assert "modeles" in reponse.json()


def test_predict_bon_role_passe_lauthentification():
    # /predict est une coquille : 501 attendu (ni 401 ni 403) avec le rôle medecin.
    reponse = client.post(
        f"{ROUTE_PREFIX}/predict", headers={"Authorization": f"Bearer {_jeton(['medecin'])}"}
    )
    assert reponse.status_code == 501
