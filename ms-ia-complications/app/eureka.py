"""Enregistrement Netflix Eureka : register + heartbeat + deregister.

Le registre (service-registry, port 8761) accepte du JSON simple, donc trois
appels HTTP suffisent (POST / PUT / DELETE) : la bibliothèque standard évite
d'ajouter une dépendance d'exécution.

L'identifiant d'application reste ``ms-ia-complications`` : c'est le service ID
attendu par la route gateway (``lb://ms-ia-complications``).
"""

from __future__ import annotations

import json
import logging
import socket
import threading
from urllib.error import HTTPError, URLError
from urllib.parse import quote
from urllib.request import Request, urlopen

from app.config import (
    APP_NAME,
    get_eureka_enabled,
    get_eureka_heartbeat_seconds,
    get_eureka_instance_hostname,
    get_eureka_instance_prefer_ip_address,
    get_eureka_url,
    get_service_port,
)

logger = logging.getLogger(__name__)

_TIMEOUT_SECONDS = 5.0


def _resolve_ip(host: str) -> str:
    try:
        return socket.gethostbyname(host)
    except OSError:
        return host


def instance_payload() -> dict:
    """Construit le document d'instance annoncé au registre."""
    host = get_eureka_instance_hostname() or socket.gethostname()
    if get_eureka_instance_prefer_ip_address():
        host = _resolve_ip(host)
    port = get_service_port()
    base_url = f"http://{host}:{port}"
    app = APP_NAME.upper()
    heartbeat = int(get_eureka_heartbeat_seconds())
    return {
        "instanceId": f"{APP_NAME}:{host}:{port}",
        "hostName": host,
        "app": app,
        "ipAddr": _resolve_ip(host),
        "vipAddress": APP_NAME,
        "secureVipAddress": APP_NAME,
        "status": "UP",
        "overriddenStatus": "UNKNOWN",
        "countryId": 1,
        "port": {"$": port, "@enabled": "true"},
        "securePort": {"$": 443, "@enabled": "false"},
        "homePageUrl": f"{base_url}/",
        "statusPageUrl": f"{base_url}/info",
        "healthCheckUrl": f"{base_url}/health",
        "leaseInfo": {"renewalIntervalInSecs": heartbeat, "durationInSecs": heartbeat * 3},
        "metadata": {},
        "dataCenterInfo": {
            "@class": "com.netflix.appinfo.InstanceInfo$DefaultDataCenterInfo",
            "name": "MyOwn",
        },
    }


class EurekaRegistration:
    """Enregistre une instance et renouvelle son bail dans un thread daemon."""

    def __init__(self, url: str, instance: dict, heartbeat_seconds: float) -> None:
        self._base = url.rstrip("/") + "/"
        self._app = instance["app"]
        self._instance = instance
        self._instance_id = instance["instanceId"]
        self._heartbeat_seconds = heartbeat_seconds
        self._stop = threading.Event()
        self._registered = False
        self._thread: threading.Thread | None = None

    @property
    def _app_url(self) -> str:
        return f"{self._base}apps/{self._app}"

    @property
    def _instance_url(self) -> str:
        return f"{self._app_url}/{quote(self._instance_id, safe='')}"

    def start(self) -> None:
        self._thread = threading.Thread(
            target=self._run, name="eureka-registration", daemon=True
        )
        self._thread.start()

    def stop(self) -> None:
        """Arrête le heartbeat puis se désenregistre proprement (à l'arrêt du service)."""
        self._stop.set()
        if self._thread is not None:
            self._thread.join(timeout=_TIMEOUT_SECONDS)
        if self._registered:
            self._deregister()

    def _run(self) -> None:
        self._register()
        while not self._stop.wait(self._heartbeat_seconds):
            self._heartbeat()

    def _register(self) -> None:
        body = json.dumps({"instance": self._instance}).encode("utf-8")
        request = Request(
            self._app_url,
            data=body,
            method="POST",
            headers={"Content-Type": "application/json", "Accept": "application/json"},
        )
        try:
            with urlopen(request, timeout=_TIMEOUT_SECONDS) as response:
                self._registered = 200 <= response.status < 300
        except (HTTPError, URLError, OSError) as error:
            self._registered = False
            logger.warning("Eureka: échec de l'enregistrement (%s)", error)
            return
        if self._registered:
            logger.info("Eureka: instance %s enregistrée sous %s", self._instance_id, self._app)

    def _heartbeat(self) -> None:
        request = Request(self._instance_url, method="PUT")
        try:
            with urlopen(request, timeout=_TIMEOUT_SECONDS):
                return
        except HTTPError as error:
            if error.code == 404:
                # Bail expiré (redémarrage du registre ou partition longue) : se réenregistrer.
                logger.info("Eureka: bail perdu, nouvel enregistrement")
                self._register()
                return
            logger.debug("Eureka: heartbeat refusé (%s)", error)
        except (URLError, OSError) as error:
            logger.debug("Eureka: heartbeat échoué (%s)", error)

    def _deregister(self) -> None:
        request = Request(self._instance_url, method="DELETE")
        try:
            with urlopen(request, timeout=_TIMEOUT_SECONDS):
                logger.info("Eureka: instance %s désenregistrée", self._instance_id)
        except (HTTPError, URLError, OSError) as error:
            logger.debug("Eureka: échec du désenregistrement (%s)", error)


def register() -> EurekaRegistration | None:
    """Démarre l'enregistrement quand il est activé ; ne bloque ni ne lève au démarrage."""
    if not get_eureka_enabled():
        return None
    registration = EurekaRegistration(
        get_eureka_url(), instance_payload(), get_eureka_heartbeat_seconds()
    )
    registration.start()
    return registration
