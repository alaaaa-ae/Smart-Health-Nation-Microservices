"""Enregistrement REST de l'API OMOP et renouvellement du bail Eureka."""

import asyncio
import logging
from contextlib import asynccontextmanager
from ipaddress import ip_address
from urllib.parse import quote

import httpx

from app.config import get_eureka_enabled, get_eureka_instance_ip, get_eureka_url

logger = logging.getLogger(__name__)

_SERVICE = "ms-entrepot-omop"
_PORT = 8006
_RENOUVELLEMENT_S = 30
_REPRISE_S = 10
_TIMEOUT_S = 5


def _instance(ip: str) -> dict:
    hote = f"[{ip}]" if ":" in ip else ip
    service_url = f"http://{hote}:{_PORT}"
    return {
        "instanceId": f"{_SERVICE}:{ip}:{_PORT}",
        "app": _SERVICE.upper(),
        "hostName": ip,
        "ipAddr": ip,
        "vipAddress": _SERVICE,
        "secureVipAddress": _SERVICE,
        "status": "UP",
        "overriddenStatus": "UNKNOWN",
        "countryId": 1,
        "port": {"$": _PORT, "@enabled": "true"},
        "securePort": {"$": 443, "@enabled": "false"},
        "homePageUrl": f"{service_url}/",
        "statusPageUrl": f"{service_url}/health",
        "healthCheckUrl": f"{service_url}/health",
        "leaseInfo": {
            "renewalIntervalInSecs": _RENOUVELLEMENT_S,
            "durationInSecs": _RENOUVELLEMENT_S * 3,
        },
        "metadata": {},
        "dataCenterInfo": {
            "@class": "com.netflix.appinfo.InstanceInfo$DefaultDataCenterInfo",
            "name": "MyOwn",
        },
    }


def _succes(statut: int | None) -> bool:
    return statut is not None and 200 <= statut < 300


async def _appeler(client: httpx.AsyncClient, methode: str, url: str, **options) -> int | None:
    try:
        async with asyncio.timeout(_TIMEOUT_S):
            reponse = await client.request(methode, url, **options)
    except (httpx.RequestError, TimeoutError) as exc:
        logger.warning("Eureka indisponible pour %s (%s).", methode, type(exc).__name__)
        return None

    statut = reponse.status_code
    if not (_succes(statut) or (statut == 404 and methode in ("PUT", "DELETE"))):
        logger.warning("Requête Eureka %s refusée (HTTP %s).", methode, statut)
    return statut


async def _maintenir(client: httpx.AsyncClient, base: str, instance: dict, arret: asyncio.Event) -> None:
    application_url = f"{base}apps/{instance['app']}"
    instance_url = f"{application_url}/{quote(instance['instanceId'], safe='')}"
    inscrit = False
    try:
        while not arret.is_set():
            delai = _REPRISE_S
            if inscrit:
                statut = await _appeler(client, "PUT", instance_url)
                if statut == 404:
                    inscrit = False
                    logger.info("Bail Eureka perdu, réenregistrement de %s.", _SERVICE)
                elif _succes(statut):
                    delai = _RENOUVELLEMENT_S

            if not inscrit and not arret.is_set():
                statut = await _appeler(client, "POST", application_url, json={"instance": instance})
                inscrit = _succes(statut)
                if inscrit:
                    logger.info("%s enregistré auprès d'Eureka.", _SERVICE)
                    delai = _RENOUVELLEMENT_S

            try:
                await asyncio.wait_for(arret.wait(), timeout=delai)
            except TimeoutError:
                continue
    finally:
        if inscrit:
            statut = await _appeler(client, "DELETE", instance_url)
            if _succes(statut) or statut == 404:
                logger.info("Inscription Eureka terminée pour %s.", _SERVICE)


@asynccontextmanager
async def maintenir_inscription_eureka():
    if not get_eureka_enabled():
        yield
        return

    try:
        url = httpx.URL(get_eureka_url())
        if url.scheme not in ("http", "https") or not url.host or url.userinfo or url.query or url.fragment:
            raise ValueError
        ip = str(ip_address(get_eureka_instance_ip()))
    except (httpx.InvalidURL, ValueError):
        logger.error("Configuration Eureka invalide : vérifier EUREKA_CLIENT_SERVICE_URL_DEFAULTZONE "
                     "et EUREKA_INSTANCE_IP_ADDRESS.")
        yield
        return

    arret = asyncio.Event()
    async with httpx.AsyncClient(trust_env=False) as client:
        tache = asyncio.create_task(
            _maintenir(client, str(url).rstrip("/") + "/", _instance(ip), arret),
            name="eureka-omop",
        )
        try:
            yield
        finally:
            arret.set()
            await tache
