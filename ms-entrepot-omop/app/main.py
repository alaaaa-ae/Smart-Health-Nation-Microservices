import logging
from contextlib import asynccontextmanager

from apscheduler.schedulers.background import BackgroundScheduler
from fastapi import FastAPI

from app.config import get_collecte_intervalle_min, get_sources_stats
from app.eureka_client import maintenir_inscription_eureka
from app.routers.ingest import router as ingest_router
from app.routers.quality import router as quality_router
from app.routers.supervision import router as supervision_router
from app.routers.supervision_hub import router as supervision_hub_router
from app.services.collecte import collecte_lock, collecter_toutes

logger = logging.getLogger(__name__)


def _executer_collecte_securisee() -> None:
    """Exécute collecter_toutes() sous verrou en capturant toute exception."""
    if not collecte_lock.acquire(blocking=False):
        logger.info("Collecte planifiée ignorée : une collecte est déjà en cours.")
        return
    try:
        collecter_toutes()
    except Exception:
        logger.exception("Erreur inattendue lors de la collecte planifiée.")
    finally:
        collecte_lock.release()


@asynccontextmanager
async def lifespan(app: FastAPI):
    async with maintenir_inscription_eureka():
        scheduler: BackgroundScheduler | None = None
        if get_sources_stats():
            scheduler = BackgroundScheduler()
            scheduler.add_job(
                _executer_collecte_securisee,
                trigger="interval",
                minutes=get_collecte_intervalle_min(),
                id="collecte_periodique",
                max_instances=1,
                coalesce=True,
            )
            scheduler.start()
            logger.info("Planificateur de collecte démarré (intervalle: %d min).", get_collecte_intervalle_min())
        app.state.scheduler = scheduler
        try:
            yield
        finally:
            if scheduler is not None:
                scheduler.shutdown(wait=False)
                logger.info("Planificateur de collecte arrêté.")


app = FastAPI(title="ms-entrepot-omop", lifespan=lifespan)


@app.get("/health")
def health():
    return {"status": "ok", "service": "ms-entrepot-omop"}


# Tous les endpoints du service sont servis sous le préfixe /api/v1/entrepot
# (la gateway transmet les chemins sans les réécrire). /health, /docs et
# /openapi.json restent à la racine. Chaque dev ajoute ses routes dans son
# propre APIRouter (app/routers/) puis une ligne include_router(...) ici.
app.include_router(ingest_router, prefix="/api/v1/entrepot")       # POST /api/v1/entrepot/ingest/fhir
app.include_router(quality_router, prefix="/api/v1/entrepot")      # GET /api/v1/entrepot/quality/reports, /api/v1/entrepot/stats
app.include_router(supervision_router, prefix="/api/v1/entrepot")  # /api/v1/entrepot/supervision/*
app.include_router(supervision_hub_router, prefix="/api/v1/entrepot")  # GET /api/v1/entrepot/supervision/hub
