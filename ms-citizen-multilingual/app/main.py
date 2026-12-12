import logging
from contextlib import asynccontextmanager
from uuid import uuid4

from fastapi import FastAPI, Request
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import JSONResponse

from .assistant_router import router as assistant_router
from .config import get_settings
from .container import get_container
from .eureka import register as register_eureka
from .notifications_router import router as notifications_router
from .pharmacy_integration_router import router as pharmacy_integration_router
from .routers import router

logger = logging.getLogger(__name__)
settings = get_settings()
logging.basicConfig(level=settings.log_level.upper(), format="%(levelname)s %(name)s: %(message)s")


@asynccontextmanager
async def lifespan(_: FastAPI):
    try:
        get_container()
    except Exception:
        logger.warning("Assistant bootstrap failed, endpoints will retry on demand", exc_info=True)
    registration = register_eureka(settings)
    try:
        yield
    finally:
        if registration is not None:
            registration.stop()


app = FastAPI(
    title="Multilingual Citizen Layer",
    description=(
        "Public, multilingual access layer for validated health information, "
        "pharmacy orientation and citizen alert subscriptions."
    ),
    version=settings.app_version,
    lifespan=lifespan,
)

app.add_middleware(
    CORSMiddleware,
    allow_origins=settings.allowed_origins,
    allow_credentials=False,
    allow_methods=["GET", "POST", "DELETE", "OPTIONS"],
    allow_headers=["Content-Type", "Accept", "X-Request-ID"],
)


@app.middleware("http")
async def request_context(request: Request, call_next):
    request_id = request.headers.get("X-Request-ID", str(uuid4()))
    response = await call_next(request)
    response.headers["X-Request-ID"] = request_id
    return response


@app.get("/health", tags=["operations"])
def health() -> dict[str, str]:
    return {"status": "UP", "service": settings.app_name}


@app.get("/ready", tags=["operations"])
def ready() -> dict[str, str]:
    return {"status": "READY", "service": settings.app_name}


@app.get("/info", tags=["operations"])
def info() -> dict[str, str]:
    return {
        "service": settings.app_name,
        "version": settings.app_version,
        "environment": settings.environment,
    }


@app.exception_handler(Exception)
async def unhandled_exception_handler(_: Request, __: Exception) -> JSONResponse:
    return JSONResponse(status_code=500, content={"detail": "Internal server error"})


app.include_router(router)
app.include_router(assistant_router)
app.include_router(notifications_router)
app.include_router(pharmacy_integration_router)

