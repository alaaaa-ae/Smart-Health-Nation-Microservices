"""Contrat Eureka et cycle de vie FastAPI, avec transport HTTP simulé."""

import asyncio
import json
from functools import partial

import httpx
import pytest
from fastapi.testclient import TestClient
from httpx import AsyncClient

from app import eureka_client
from app.main import app

_URL = "http://eureka.test:8761/eureka"
_IP = "192.0.2.23"
_APPLICATION = "/eureka/apps/MS-ENTREPOT-OMOP"
_INSTANCE = f"{_APPLICATION}/ms-entrepot-omop:{_IP}:8006"


@pytest.fixture(autouse=True)
def configuration_eureka(monkeypatch):
    monkeypatch.setenv("EUREKA_ENABLED", "true")
    monkeypatch.setenv("EUREKA_CLIENT_SERVICE_URL_DEFAULTZONE", _URL)
    monkeypatch.setenv("EUREKA_INSTANCE_IP_ADDRESS", _IP)
    monkeypatch.delenv("SOURCES_STATS", raising=False)


def _simuler_eureka(monkeypatch, handler):
    client = partial(AsyncClient, transport=httpx.MockTransport(handler))
    monkeypatch.setattr(eureka_client.httpx, "AsyncClient", client)


def _interdire_client(monkeypatch):
    def interdit(**options):
        pytest.fail("Le cycle de vie a créé un client HTTP Eureka.")

    monkeypatch.setattr(eureka_client.httpx, "AsyncClient", interdit)


@pytest.mark.parametrize("activation", (None, "false"))
def test_eureka_desactive_preserve_le_demarrage(monkeypatch, activation):
    if activation is None:
        monkeypatch.delenv("EUREKA_ENABLED")
    else:
        monkeypatch.setenv("EUREKA_ENABLED", activation)
    _interdire_client(monkeypatch)

    with TestClient(app) as client:
        assert client.get("/health").json() == {"status": "ok", "service": "ms-entrepot-omop"}


@pytest.mark.parametrize(("variable", "valeur"), (
    ("EUREKA_CLIENT_SERVICE_URL_DEFAULTZONE", ""),
    ("EUREKA_CLIENT_SERVICE_URL_DEFAULTZONE", "http://user:secret-fictif@eureka.test/eureka"),
    ("EUREKA_INSTANCE_IP_ADDRESS", "localhost"),
))
def test_configuration_invalide_preserve_le_demarrage(monkeypatch, caplog, variable, valeur):
    monkeypatch.setenv(variable, valeur)
    _interdire_client(monkeypatch)

    with TestClient(app) as client:
        assert client.get("/health").status_code == 200

    assert "Configuration Eureka invalide" in caplog.text
    assert "secret-fictif" not in caplog.text


def test_inscription_annonce_adresse_et_sante_puis_desinscription(monkeypatch):
    requetes = []

    async def scenario():
        inscription = asyncio.Event()

        async def repondre(request):
            requetes.append(request)
            if request.method == "POST":
                inscription.set()
            return httpx.Response(204 if request.method == "POST" else 200)

        _simuler_eureka(monkeypatch, repondre)
        async with app.router.lifespan_context(app):
            await asyncio.wait_for(inscription.wait(), timeout=3)

    asyncio.run(scenario())

    assert [(r.method, r.url.path) for r in requetes] == [
        ("POST", _APPLICATION), ("DELETE", _INSTANCE),
    ]
    inscription = requetes[0]
    assert inscription.url.host == "eureka.test"
    assert inscription.url.port == 8761
    assert inscription.headers["Content-Type"] == "application/json"
    instance = json.loads(inscription.content)["instance"]
    assert instance["app"] == "MS-ENTREPOT-OMOP"
    assert instance["vipAddress"] == "ms-entrepot-omop"
    assert instance["instanceId"] == f"ms-entrepot-omop:{_IP}:8006"
    assert instance["hostName"] == instance["ipAddr"] == _IP
    assert instance["port"] == {"$": 8006, "@enabled": "true"}
    assert instance["healthCheckUrl"] == f"http://{_IP}:8006/health"
    assert instance["leaseInfo"] == {"renewalIntervalInSecs": 30, "durationInSecs": 90}


def test_renouvellement_periodique(monkeypatch):
    monkeypatch.setattr(eureka_client, "_RENOUVELLEMENT_S", 0.01)
    appels = []

    async def scenario():
        renouvellements = asyncio.Event()

        async def repondre(request):
            appels.append((request.method, request.url.path))
            if appels.count(("PUT", _INSTANCE)) == 2:
                renouvellements.set()
            return httpx.Response(204 if request.method == "POST" else 200)

        _simuler_eureka(monkeypatch, repondre)
        async with eureka_client.maintenir_inscription_eureka():
            await asyncio.wait_for(renouvellements.wait(), timeout=3)

    asyncio.run(scenario())

    assert appels[:3] == [("POST", _APPLICATION), ("PUT", _INSTANCE), ("PUT", _INSTANCE)]
    assert appels[-1] == ("DELETE", _INSTANCE)


def test_indisponibilite_et_reprise_sans_bloquer_fastapi(monkeypatch, caplog):
    monkeypatch.setattr(eureka_client, "_REPRISE_S", 0.01)
    appels = []

    async def scenario():
        demarre = asyncio.Event()
        liberer = asyncio.Event()
        retabli = asyncio.Event()

        async def repondre(request):
            appels.append(request.method)
            if len(appels) == 1:
                demarre.set()
                await liberer.wait()
                raise httpx.ConnectError("détail-confidentiel", request=request)
            if len(appels) == 2:
                return httpx.Response(503)
            retabli.set()
            return httpx.Response(204)

        _simuler_eureka(monkeypatch, repondre)
        async with app.router.lifespan_context(app):
            try:
                await asyncio.wait_for(demarre.wait(), timeout=3)
                async with AsyncClient(transport=httpx.ASGITransport(app=app),
                                       base_url="http://omop.test") as client:
                    assert (await client.get("/health")).status_code == 200
            finally:
                liberer.set()
            await asyncio.wait_for(retabli.wait(), timeout=3)

    asyncio.run(scenario())

    assert appels == ["POST", "POST", "POST", "DELETE"]
    assert "Eureka indisponible pour POST (ConnectError)" in caplog.text
    assert "HTTP 503" in caplog.text
    assert "détail-confidentiel" not in caplog.text


def test_perte_du_bail_pendant_une_panne(monkeypatch):
    monkeypatch.setattr(eureka_client, "_RENOUVELLEMENT_S", 0.01)
    monkeypatch.setattr(eureka_client, "_REPRISE_S", 0.01)
    appels = []

    async def scenario():
        renouvellement_apres_reprise = asyncio.Event()

        async def repondre(request):
            appels.append(request.method)
            if appels == ["POST", "PUT"]:
                raise httpx.ConnectError("registre indisponible", request=request)
            if appels == ["POST", "PUT", "PUT"]:
                return httpx.Response(404)
            if appels == ["POST", "PUT", "PUT", "POST", "PUT"]:
                renouvellement_apres_reprise.set()
            return httpx.Response(204 if request.method == "POST" else 200)

        _simuler_eureka(monkeypatch, repondre)
        async with eureka_client.maintenir_inscription_eureka():
            await asyncio.wait_for(renouvellement_apres_reprise.wait(), timeout=3)

    asyncio.run(scenario())

    assert appels[:5] == ["POST", "PUT", "PUT", "POST", "PUT"]
    assert appels[-1] == "DELETE"
