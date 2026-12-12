"""Configuration de ms-ia-complications (G3 — Health Data Hub).

Chaque valeur est lue dans ``os.environ`` au moment de l'appel, jamais à
l'import : les tests peuvent modifier l'environnement (monkeypatch.setenv) et
aucun secret n'est jamais écrit en dur dans le code.
"""

from __future__ import annotations

import os
from pathlib import Path

# Racine du service (dossier ms-ia-complications/).
SERVICE_DIR = Path(__file__).resolve().parent.parent

# Identité du service : DOIT rester identique au vipAddress Eureka et à la
# route gateway (lb://ms-ia-complications).
APP_NAME = "ms-ia-complications"
# Préfixe servi par la gateway, sans réécriture de chemin.
ROUTE_PREFIX = "/api/v1/complications"

# --- Validation JWT (contrats G1 ms-identite-ins) ---------------------------
_IDENTITY_ISSUER_DEFAUT = "http://localhost:8001"
_JWK_SET_URI_DEFAUT = "http://localhost:8001/oauth2/jwks"
_JWT_AUDIENCE_DEFAUT = "platform-api"
_ROLES_CLAIM_DEFAUT = "roles"

# --- Rôles attendus par endpoint -------------------------------------------
_ROLE_PREDICT_DEFAUT = "medecin"          # POST /predict
_ROLE_MODELS_READ_DEFAUT = "medecin"      # GET  /models
_ROLE_MODELS_TRAIN_DEFAUT = "SUPER_ADMIN"  # POST /models/train

# --- Eureka -----------------------------------------------------------------
_EUREKA_URL_DEFAUT = "http://localhost:8761/eureka/"
_EUREKA_HEARTBEAT_DEFAUT = 30.0

# --- Divers -----------------------------------------------------------------
_PORT_DEFAUT = 8008
_DOCS_ENABLED_DEFAUT = True


def get_identity_issuer() -> str:
    """Émetteur (``iss``) attendu dans les jetons JWT."""
    return os.environ.get("IDENTITY_ISSUER") or _IDENTITY_ISSUER_DEFAUT


def get_jwk_set_uri() -> str:
    """URL du JWKS servant à vérifier la signature RS256."""
    return os.environ.get("IDENTITY_JWK_SET_URI") or _JWK_SET_URI_DEFAUT


def get_jwt_audience() -> str:
    """Audience (``aud``) attendue dans les jetons JWT."""
    return os.environ.get("JWT_AUDIENCE") or _JWT_AUDIENCE_DEFAUT


def get_roles_claim() -> str:
    """Nom du claim portant la liste des rôles."""
    return os.environ.get("ROLES_CLAIM") or _ROLES_CLAIM_DEFAUT


def get_role_predict() -> str:
    """Rôle requis pour POST /predict (liste séparée par des virgules possible)."""
    return os.environ.get("ROLE_PREDICT") or _ROLE_PREDICT_DEFAUT


def get_role_models_read() -> str:
    """Rôle requis pour GET /models."""
    return os.environ.get("ROLE_MODELS_READ") or _ROLE_MODELS_READ_DEFAUT


def get_role_models_train() -> str:
    """Rôle requis pour POST /models/train."""
    return os.environ.get("ROLE_MODELS_TRAIN") or _ROLE_MODELS_TRAIN_DEFAUT


def get_service_port() -> int:
    """Port HTTP du service (annoncé à Eureka)."""
    return int(os.environ.get("SERVICE_PORT") or _PORT_DEFAUT)


def get_docs_enabled() -> bool:
    """Active ``/docs``, ``/redoc`` et ``/openapi.json`` (désactivables en production)."""
    valeur = os.environ.get("DOCS_ENABLED")
    if valeur is None:
        return _DOCS_ENABLED_DEFAUT
    return valeur.strip().lower() in {"1", "true", "yes", "on"}


def get_eureka_enabled() -> bool:
    """Active l'enregistrement Eureka (désactivé par défaut)."""
    return (os.environ.get("EUREKA_ENABLED") or "false").strip().lower() in {"1", "true", "yes", "on"}


def get_eureka_url() -> str:
    return os.environ.get("EUREKA_URL") or _EUREKA_URL_DEFAUT


def get_eureka_instance_hostname() -> str | None:
    """Nom d'hôte annoncé à Eureka (résolu par la gateway)."""
    valeur = (os.environ.get("EUREKA_INSTANCE_HOSTNAME") or "").strip()
    return valeur or None


def get_eureka_instance_prefer_ip_address() -> bool:
    return (os.environ.get("EUREKA_INSTANCE_PREFER_IP_ADDRESS") or "false").strip().lower() in {
        "1",
        "true",
        "yes",
        "on",
    }


def get_eureka_heartbeat_seconds() -> float:
    """Intervalle de renouvellement du bail (secondes)."""
    return float(os.environ.get("EUREKA_HEARTBEAT_SECONDS") or _EUREKA_HEARTBEAT_DEFAUT)


def get_database_url_readonly() -> str:
    """URL PostgreSQL du rôle en lecture seule (complications_ro)."""
    url = os.environ.get("DATABASE_URL_READONLY")
    if not url:
        raise RuntimeError(
            "La variable d'environnement DATABASE_URL_READONLY est absente ou vide."
        )
    return url


def get_modeles_dir() -> Path:
    """Dossier des artefacts de modèle (catalogue GET /models)."""
    chemin = os.environ.get("MODELES_DIR")
    return Path(chemin) if chemin else SERVICE_DIR / "modele"
