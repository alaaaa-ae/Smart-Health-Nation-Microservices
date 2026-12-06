"""Minimal Netflix Eureka registration over the registry's REST API.

The platform registry (service-registry, port 8761) accepts plain JSON
registrations, so the service needs only POST (register), PUT (heartbeat)
and DELETE (deregister). Keeping this to the standard library avoids adding
a runtime dependency for three HTTP calls.

The application name must stay ``MS-CITIZEN-MULTILINGUAL``: it is the
service ID the API Gateway route already expects (``lb://ms-citizen-multilingual``).
"""

import json
import logging
import socket
import threading
from urllib.error import HTTPError, URLError
from urllib.parse import quote
from urllib.request import Request, urlopen

logger = logging.getLogger(__name__)

_TIMEOUT_SECONDS = 5.0


def _resolve_ip(host: str) -> str:
    try:
        return socket.gethostbyname(host)
    except OSError:
        return host


def instance_payload(settings) -> dict:
    """Build the Eureka instance document advertised by this service."""
    host = settings.eureka_instance_hostname or socket.gethostname()
    if settings.eureka_instance_prefer_ip_address:
        host = _resolve_ip(host)
    port = settings.server_port
    base_url = f"http://{host}:{port}"
    app = settings.app_name.upper()
    heartbeat = int(settings.eureka_heartbeat_seconds)
    return {
        "instanceId": f"{settings.app_name}:{host}:{port}",
        "hostName": host,
        "app": app,
        "ipAddr": _resolve_ip(host),
        "vipAddress": settings.app_name,
        "secureVipAddress": settings.app_name,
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
    """Registers one instance and renews its lease in a daemon thread."""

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
            logger.warning("Eureka: registration failed (%s)", error)
            return
        if self._registered:
            logger.info("Eureka: registered %s as %s", self._instance_id, self._app)

    def _heartbeat(self) -> None:
        request = Request(self._instance_url, method="PUT")
        try:
            with urlopen(request, timeout=_TIMEOUT_SECONDS):
                return
        except HTTPError as error:
            if error.code == 404:
                # Lease expired (registry restart or long partition): register again.
                logger.info("Eureka: lease lost, registering again")
                self._register()
                return
            logger.debug("Eureka: heartbeat rejected (%s)", error)
        except (URLError, OSError) as error:
            logger.debug("Eureka: heartbeat failed (%s)", error)

    def _deregister(self) -> None:
        request = Request(self._instance_url, method="DELETE")
        try:
            with urlopen(request, timeout=_TIMEOUT_SECONDS):
                logger.info("Eureka: deregistered %s", self._instance_id)
        except (HTTPError, URLError, OSError) as error:
            logger.debug("Eureka: deregistration failed (%s)", error)


def register(settings) -> EurekaRegistration | None:
    """Start registration when enabled; never blocks startup or raises."""
    if not settings.eureka_enabled:
        return None
    registration = EurekaRegistration(
        settings.eureka_url, instance_payload(settings), settings.eureka_heartbeat_seconds
    )
    registration.start()
    return registration
