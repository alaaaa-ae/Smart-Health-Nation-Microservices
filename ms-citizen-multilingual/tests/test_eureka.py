import json
from types import SimpleNamespace
from urllib.error import HTTPError
from urllib.parse import quote

from app import eureka
from app.config import Settings


class _Response:
    def __init__(self, status: int = 204) -> None:
        self.status = status

    def __enter__(self) -> "_Response":
        return self

    def __exit__(self, *exc) -> bool:
        return False


class _Recorder:
    """Records every Request and optionally fails selected HTTP methods."""

    def __init__(self, status: int = 204, failures: dict | None = None) -> None:
        self.requests = []
        self.status = status
        self.failures = failures or {}

    def __call__(self, request, timeout=None):
        self.requests.append(request)
        failure = self.failures.get(request.get_method())
        if failure is not None:
            raise failure
        return _Response(self.status)


def _settings(**overrides) -> SimpleNamespace:
    values = {
        "app_name": "ms-citizen-multilingual",
        "server_port": 8005,
        "eureka_enabled": True,
        "eureka_url": "http://127.0.0.1:8761/eureka",
        "eureka_instance_hostname": "localhost",
        "eureka_instance_prefer_ip_address": False,
        "eureka_heartbeat_seconds": 30.0,
    }
    values.update(overrides)
    return SimpleNamespace(**values)


def test_payload_uses_the_service_id_the_gateway_route_expects() -> None:
    payload = eureka.instance_payload(_settings())

    assert payload["app"] == "MS-CITIZEN-MULTILINGUAL"
    assert payload["vipAddress"] == "ms-citizen-multilingual"
    assert payload["instanceId"] == "ms-citizen-multilingual:localhost:8005"
    assert payload["status"] == "UP"
    assert payload["port"] == {"$": 8005, "@enabled": "true"}
    assert payload["healthCheckUrl"] == "http://localhost:8005/health"
    assert payload["statusPageUrl"] == "http://localhost:8005/info"
    assert payload["dataCenterInfo"]["@class"] == (
        "com.netflix.appinfo.InstanceInfo$DefaultDataCenterInfo"
    )
    assert payload["leaseInfo"] == {"renewalIntervalInSecs": 30, "durationInSecs": 90}


def test_registration_posts_the_instance_to_the_app_endpoint(monkeypatch) -> None:
    recorder = _Recorder(status=204)
    monkeypatch.setattr(eureka, "urlopen", recorder)
    registration = eureka.EurekaRegistration(
        "http://127.0.0.1:8761/eureka/", eureka.instance_payload(_settings()), 30.0
    )

    registration._register()

    assert len(recorder.requests) == 1
    request = recorder.requests[0]
    assert request.get_method() == "POST"
    assert request.full_url == "http://127.0.0.1:8761/eureka/apps/MS-CITIZEN-MULTILINGUAL"
    headers = {key.lower(): value for key, value in request.headers.items()}
    assert headers["content-type"] == "application/json"
    assert json.loads(request.data)["instance"]["app"] == "MS-CITIZEN-MULTILINGUAL"
    assert registration._registered is True


def test_heartbeat_returns_404_then_registers_again(monkeypatch) -> None:
    not_found = HTTPError(
        "http://127.0.0.1:8761/eureka", 404, "Not Found", hdrs=None, fp=None
    )
    recorder = _Recorder(status=204, failures={"PUT": not_found})
    monkeypatch.setattr(eureka, "urlopen", recorder)
    registration = eureka.EurekaRegistration(
        "http://127.0.0.1:8761/eureka/", eureka.instance_payload(_settings()), 30.0
    )
    registration._registered = True

    registration._heartbeat()

    methods = [request.get_method() for request in recorder.requests]
    assert methods == ["PUT", "POST"]


def test_stop_deregisters_the_instance(monkeypatch) -> None:
    recorder = _Recorder(status=200)
    monkeypatch.setattr(eureka, "urlopen", recorder)
    registration = eureka.EurekaRegistration(
        "http://127.0.0.1:8761/eureka/", eureka.instance_payload(_settings()), 30.0
    )
    registration._registered = True

    registration.stop()

    assert len(recorder.requests) == 1
    request = recorder.requests[0]
    assert request.get_method() == "DELETE"
    assert request.full_url == (
        "http://127.0.0.1:8761/eureka/apps/MS-CITIZEN-MULTILINGUAL/"
        + quote("ms-citizen-multilingual:localhost:8005", safe="")
    )


def test_registration_is_off_by_default(monkeypatch) -> None:
    monkeypatch.delenv("EUREKA_ENABLED", raising=False)
    settings = Settings(_env_file=None)

    assert settings.eureka_enabled is False
    assert eureka.register(settings) is None
