"""Endpoints métier du service — COQUILLES d'intégration.

Ces routes ne contiennent AUCUNE logique de modèle : elles existent uniquement
pour porter l'authentification (401) et le contrôle de rôle (403) demandés, et
seront remplies par l'équipe du modèle M3 sans changer leur contrat de sécurité.

- POST /predict      : rôle ``medecin`` (ROLE_PREDICT)       -> 501 (non implémenté)
- GET  /models       : rôle ``medecin`` (ROLE_MODELS_READ)   -> 200 (catalogue)
- POST /models/train : rôle ``admin``   (ROLE_MODELS_TRAIN)  -> 501 (non implémenté)
"""

from __future__ import annotations

from typing import Any

from fastapi import APIRouter, Depends, HTTPException, status

from app.config import (
    get_modeles_dir,
    get_role_models_read,
    get_role_models_train,
    get_role_predict,
)
from app.security.roles import require_role

router = APIRouter(tags=["modeles"])

_NON_IMPLEMENTE = "Endpoint non implémenté (coquille d'intégration : sécurité uniquement)."


@router.post("/predict")
def predire(_claims: dict[str, Any] = Depends(require_role(get_role_predict))) -> dict[str, Any]:
    """Prédiction du risque de complication — réservée au rôle ``medecin``."""
    raise HTTPException(status_code=status.HTTP_501_NOT_IMPLEMENTED, detail=_NON_IMPLEMENTE)


@router.get("/models")
def lister_modeles(
    _claims: dict[str, Any] = Depends(require_role(get_role_models_read)),
) -> dict[str, Any]:
    """Catalogue des artefacts de modèle — réservé au rôle ``medecin``."""
    dossier = get_modeles_dir()
    fichiers = sorted(p.name for p in dossier.glob("*") if p.is_file()) if dossier.is_dir() else []
    return {"modeles": fichiers}


@router.post("/models/train")
def entrainer(
    _claims: dict[str, Any] = Depends(require_role(get_role_models_train)),
) -> dict[str, Any]:
    """Entraînement du modèle — réservé au rôle ``admin``."""
    raise HTTPException(status_code=status.HTTP_501_NOT_IMPLEMENTED, detail=_NON_IMPLEMENTE)
