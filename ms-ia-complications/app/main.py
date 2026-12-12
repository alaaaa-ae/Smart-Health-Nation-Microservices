"""Point d'entrée HTTP de ms-ia-complications (FastAPI).

Le service écoute sur le port 8008 et expose ses endpoints métier sous
``/api/v1/complications`` (la gateway ne réécrit pas le chemin). Les endpoints
d'exploitation ``/health``, ``/ready``, ``/info`` restent à la racine et sont
publics : ils servent au healthcheck Docker et à Eureka, sans JWT.

Le cycle de vie enregistre le service auprès d'Eureka au démarrage et le
désenregistre proprement à l'arrêt.
"""

from __future__ import annotations

import logging
from contextlib import asynccontextmanager

from fastapi import FastAPI

from app.config import APP_NAME, ROUTE_PREFIX
from app.eureka import register as enregistrer_eureka
from app.routers.modeles import router as modeles_router

logger = logging.getLogger(__name__)


@asynccontextmanager
async def lifespan(_: FastAPI):
    enregistrement = enregistrer_eureka()
    try:
        yield
    finally:
        if enregistrement is not None:
            enregistrement.stop()


app = FastAPI(title=APP_NAME, lifespan=lifespan)


@app.get("/health", tags=["operations"])
def health() -> dict[str, str]:
    return {"status": "UP", "service": APP_NAME}


@app.get("/ready", tags=["operations"])
def ready() -> dict[str, str]:
    return {"status": "READY", "service": APP_NAME}


@app.get("/info", tags=["operations"])
def info() -> dict[str, str]:
    return {"service": APP_NAME}


# Endpoints métier sous /api/v1/complications (voir app/routers/).
app.include_router(modeles_router, prefix=ROUTE_PREFIX)
