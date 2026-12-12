"""Point d'entrée HTTP de ms-ia-complications (FastAPI).

Les endpoints métier sont servis sous le préfixe plateforme
``/api/v1/complications`` (la gateway ne réécrit pas le chemin) et protégés par
JWT + rôle :

- ``POST /api/v1/complications/predict``      : rôle ROLE_PREDICT (medecin)
- ``GET  /api/v1/complications/models``       : rôle ROLE_MODELS_READ (medecin)
- ``POST /api/v1/complications/models/train`` : rôle ROLE_MODELS_TRAIN (SUPER_ADMIN)

``/health``, ``/ready`` et ``/info`` restent publics (healthcheck Docker +
Eureka, sans JWT). Le cycle de vie enregistre le service auprès d'Eureka au
démarrage et le désenregistre proprement à l'arrêt.
"""

from __future__ import annotations

import os
from contextlib import asynccontextmanager
from pathlib import Path

import pandas as pd
from fastapi import APIRouter, Depends, FastAPI, HTTPException, status

from app.config import (
    APP_NAME,
    ROUTE_PREFIX,
    get_docs_enabled,
    get_role_models_read,
    get_role_models_train,
    get_role_predict,
)
from app.eureka import register as enregistrer_eureka
from app.explainer import expliquer_prediction
from app.registry import DEFAULT_MODELS_DIR, ModelNotFoundError, ModelRegistry
from app.schemas import (
    HealthResponse,
    ModelsListResponse,
    PredictRequest,
    PredictResponse,
    TrainRequest,
    TrainResponse,
)
from app.security.roles import require_role
from app.trainer import entrainer_modele


def get_registry() -> ModelRegistry:
    """Fournit l'instance du registre de modèles (surchargeable en test)."""
    models_dir = Path(os.getenv("MODELS_DIR", str(DEFAULT_MODELS_DIR)))
    return ModelRegistry(models_dir=models_dir)


@asynccontextmanager
async def lifespan(_: FastAPI):
    """Enregistre le service auprès d'Eureka, puis le désenregistre à l'arrêt."""
    enregistrement = enregistrer_eureka()
    try:
        yield
    finally:
        if enregistrement is not None:
            enregistrement.stop()


app = FastAPI(
    title=APP_NAME,
    description=(
        "Microservice G3 — Prédiction du risque de complication clinique chez le patient "
        "diabétique, gestion des versions de modèles et explicabilité des facteurs."
    ),
    version="1.0.0",
    # DOCS_ENABLED=false en production : /docs, /redoc et /openapi.json sont désactivés.
    docs_url="/docs" if get_docs_enabled() else None,
    redoc_url="/redoc" if get_docs_enabled() else None,
    openapi_url="/openapi.json" if get_docs_enabled() else None,
    lifespan=lifespan,
)


# --- Endpoints d'exploitation : publics, sans JWT ---------------------------


@app.get("/health", response_model=HealthResponse, tags=["Supervision"])
def health(registry: ModelRegistry = Depends(get_registry)) -> HealthResponse:
    """Vérifie l'état du service et la disponibilité d'un modèle actif."""
    modeles = registry.list_models()
    return HealthResponse(
        status="UP",
        modele_actif=registry.get_active_version(),
        details={"nb_modeles_disponibles": len(modeles)},
    )


@app.get("/ready", tags=["Supervision"])
def ready() -> dict[str, str]:
    """Sonde de disponibilité (healthcheck Docker)."""
    return {"status": "READY", "service": APP_NAME}


@app.get("/info", tags=["Supervision"])
def info() -> dict[str, str]:
    """Page d'information (statusPageUrl Eureka)."""
    return {"service": APP_NAME}


# --- Endpoints métier : préfixe plateforme + JWT + rôle ---------------------

router = APIRouter(prefix=ROUTE_PREFIX)


@router.get("/models", response_model=ModelsListResponse, tags=["Modèles"])
def list_models(
    _claims: dict = Depends(require_role(get_role_models_read)),
    registry: ModelRegistry = Depends(get_registry),
) -> ModelsListResponse:
    """Liste toutes les versions de modèles disponibles et indique le modèle actif."""
    modeles = registry.list_models()
    return ModelsListResponse(
        modele_actif=registry.get_active_version(),
        total=len(modeles),
        modeles=modeles,
    )


@router.post(
    "/models/train",
    response_model=TrainResponse,
    status_code=status.HTTP_201_CREATED,
    tags=["Modèles"],
)
def train_model(
    requete: TrainRequest,
    _claims: dict = Depends(require_role(get_role_models_train)),
    registry: ModelRegistry = Depends(get_registry),
) -> TrainResponse:
    """Lance un entraînement depuis le pipeline M2 et enregistre une nouvelle version."""
    try:
        info = entrainer_modele(requete, registry)
    except FileNotFoundError as exc:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail=str(exc),
        ) from exc
    except ValueError as exc:
        raise HTTPException(
            status_code=status.HTTP_422_UNPROCESSABLE_ENTITY,
            detail=str(exc),
        ) from exc
    return TrainResponse(modele=info)


def _niveau_risque(probabilite: float, seuil: float) -> str:
    if probabilite >= seuil:
        return "ELEVE"
    if probabilite >= seuil * 0.6:
        return "MODERE"
    return "FAIBLE"


@router.post("/predict", response_model=PredictResponse, tags=["Prédiction"])
async def predict(
    requete: PredictRequest,
    _claims: dict = Depends(require_role(get_role_predict)),
    registry: ModelRegistry = Depends(get_registry),
) -> PredictResponse:
    """Prédit le risque de complication d'un patient à partir de ses variables cliniques."""
    try:
        charge = registry.load_model(requete.version_modele)
    except ModelNotFoundError as exc:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail=str(exc),
        ) from exc

    colonnes_modele = set(charge.preparateur.colonnes_ or [])
    colonnes_autorisees = colonnes_modele | set(charge.preparateur.retirees_)
    inconnues = sorted(set(requete.features.keys()) - colonnes_autorisees)
    if inconnues:
        raise HTTPException(
            status_code=status.HTTP_422_UNPROCESSABLE_ENTITY,
            detail=f"Variables cliniques inconnues : {', '.join(inconnues)}",
        )

    if not any(cle in colonnes_modele for cle in requete.features):
        raise HTTPException(
            status_code=status.HTTP_422_UNPROCESSABLE_ENTITY,
            detail="Au moins une variable utilisée par le modèle doit être fournie.",
        )

    X_brut = pd.DataFrame([requete.features])
    X_pret = charge.preparateur.transform(X_brut)
    proba = float(charge.model.predict_proba(X_pret)[0, 1])

    seuil = float(charge.metadata.get("seuil", 0.35))
    cible = str(charge.metadata.get("cible", "cible_simulee"))
    facteurs = expliquer_prediction(
        charge.model,
        X_pret,
        requete.features,
        metadata=charge.metadata,
        probabilite_predite=proba,
        top_k=5,
    )

    avertissement = (
        "Modèle entraîné sur cible_simulee (démonstration uniquement, résultat non clinique)."
        if cible == "cible_simulee"
        else None
    )

    return PredictResponse(
        patient_id=requete.patient_id,
        version_modele=charge.version,
        cible=cible,
        probabilite_complication=round(proba, 6),
        risque_eleve=(proba >= seuil),
        niveau_risque=_niveau_risque(proba, seuil),
        seuil_decision=seuil,
        facteurs_explicatifs=facteurs,
        avertissement=avertissement,
    )


app.include_router(router)
