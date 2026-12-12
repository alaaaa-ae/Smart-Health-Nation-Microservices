"""Vérification locale des JWT RS256 (zero-trust).

Même si la gateway a déjà contrôlé le jeton, le service le vérifie lui-même :
signature (JWKS), expiration (``exp``), activation (``nbf``), émetteur (``iss``)
et audience (``aud``). Toute anomalie lève un HTTP 401.

Paramètres (émetteur, URL des clés publiques) lus dans l'environnement, jamais
en dur : voir app/config.py.
"""

from __future__ import annotations

import logging
import threading
from typing import Any

import httpx
import jwt
from fastapi import Depends, HTTPException, status
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer

from app.config import get_identity_issuer, get_jwk_set_uri, get_jwt_audience

logger = logging.getLogger(__name__)

_bearer_scheme = HTTPBearer(auto_error=False)
_jwks_cache: dict[str, dict[str, Any]] = {}
_jwks_lock = threading.Lock()


def clear_jwks_cache() -> None:
    """Vide le cache des clés publiques (utile dans les tests)."""
    with _jwks_lock:
        _jwks_cache.clear()


def _unauthorized(detail: str) -> HTTPException:
    return HTTPException(
        status_code=status.HTTP_401_UNAUTHORIZED,
        detail=detail,
        headers={"WWW-Authenticate": "Bearer"},
    )


def _fetch_jwks(jwks_uri: str) -> dict[str, Any]:
    """Télécharge le JWKS et indexe les clés publiques RSA par ``kid``."""
    response = httpx.get(jwks_uri, timeout=5.0)
    response.raise_for_status()
    payload = response.json()
    if not isinstance(payload, dict) or not isinstance(payload.get("keys"), list):
        raise ValueError("Format JWKS invalide")

    keys_by_kid: dict[str, Any] = {}
    for jwk_dict in payload["keys"]:
        if not isinstance(jwk_dict, dict):
            continue
        kid = jwk_dict.get("kid")
        if not isinstance(kid, str) or not kid:
            continue
        kty = jwk_dict.get("kty")
        if kty is not None and kty != "RSA":
            continue
        keys_by_kid[kid] = jwt.PyJWK.from_dict(jwk_dict).key
    return keys_by_kid


def _get_signing_key(kid: str, jwks_uri: str) -> Any:
    """Retourne la clé du ``kid``, en rechargeant le JWKS s'il est inconnu (rotation)."""
    with _jwks_lock:
        cached = _jwks_cache.get(jwks_uri, {}).get(kid)
        if cached is not None:
            return cached

        try:
            refreshed = _fetch_jwks(jwks_uri)
        except (httpx.HTTPError, ValueError, jwt.PyJWTError) as exc:
            logger.warning("Échec de récupération du JWKS (%s): %s", jwks_uri, type(exc).__name__)
            raise _unauthorized("Impossible de vérifier la signature du jeton") from exc

        _jwks_cache[jwks_uri] = refreshed
        signing_key = refreshed.get(kid)
        if signing_key is None:
            raise _unauthorized("Clé de signature (kid) inconnue")
        return signing_key


def verify_jwt(
    credentials: HTTPAuthorizationCredentials | None = Depends(_bearer_scheme),
) -> dict[str, Any]:
    """Dépendance FastAPI : vérifie le Bearer JWT RS256 et retourne ses claims.

    Lève HTTP 401 si le jeton est absent, malformé, expiré, pas encore actif,
    signé par une clé inconnue, ou porteur d'un émetteur / d'une audience erronés.
    """
    if (
        credentials is None
        or credentials.scheme.lower() != "bearer"
        or not credentials.credentials
        or not credentials.credentials.strip()
    ):
        raise _unauthorized("Jeton d'authentification manquant")

    token = credentials.credentials.strip()

    try:
        header = jwt.get_unverified_header(token)
    except jwt.PyJWTError as exc:
        raise _unauthorized("Jeton JWT malformé") from exc

    if header.get("alg") != "RS256":
        raise _unauthorized("Algorithme JWT non autorisé")

    kid = header.get("kid")
    if not isinstance(kid, str) or not kid.strip():
        raise _unauthorized("Identifiant de clé (kid) manquant dans l'en-tête JWT")

    signing_key = _get_signing_key(kid, get_jwk_set_uri())

    try:
        claims = jwt.decode(
            token,
            key=signing_key,
            algorithms=["RS256"],
            issuer=get_identity_issuer(),
            audience=get_jwt_audience(),
            options={
                "verify_signature": True,
                "verify_exp": True,
                "verify_nbf": True,
                "verify_iss": True,
                "verify_aud": True,
                "require": ["exp", "nbf", "iss", "aud"],
            },
        )
    except jwt.PyJWTError as exc:
        raise _unauthorized("Jeton JWT invalide ou expiré") from exc

    if not isinstance(claims, dict):
        raise _unauthorized("Jeton JWT malformé")

    return claims
