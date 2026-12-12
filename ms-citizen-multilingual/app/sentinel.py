"""Server-to-server adapter for the Pharmacy Sentinel service.

The Citizen Layer never reads Sentinel's database. Public portal requests are
validated and stored locally, then this adapter forwards the reviewed contract
to Sentinel over HTTP. The base URL and optional bearer token are configuration
only; nothing is ever called directly from the browser.
"""

from typing import Any, Protocol

import httpx

from .config import Settings


class SentinelIntegrationError(RuntimeError):
    pass


class SentinelAdapter(Protocol):
    def pharmacies(
        self,
        province_code: str | None = None,
        medication_id: str | None = None,
        on_duty: bool = False,
    ) -> list[dict[str, Any]]: ...

    def medications(self, query: str) -> list[dict[str, Any]]: ...

    def alerts(
        self, language: str | None = None, province_code: str | None = None
    ) -> list[dict[str, Any]]: ...

    def submit_pharmacy_integration_request(self, payload: dict[str, Any]) -> dict[str, Any] | None: ...


class NullSentinelAdapter:
    """No Sentinel contract yet: every lookup returns nothing."""

    def pharmacies(
        self,
        province_code: str | None = None,
        medication_id: str | None = None,
        on_duty: bool = False,
    ) -> list[dict[str, Any]]:
        return []

    def medications(self, query: str) -> list[dict[str, Any]]:
        return []

    def alerts(
        self, language: str | None = None, province_code: str | None = None
    ) -> list[dict[str, Any]]:
        return []

    def submit_pharmacy_integration_request(self, payload: dict[str, Any]) -> dict[str, Any] | None:
        del payload
        return None


class HttpSentinelAdapter(NullSentinelAdapter):
    def __init__(self, settings: Settings) -> None:
        self._settings = settings

    def submit_pharmacy_integration_request(self, payload: dict[str, Any]) -> dict[str, Any]:
        base_url = (self._settings.pharmacy_sentinel_base_url or "").rstrip("/")
        url = f"{base_url}{self._settings.pharmacy_sentinel_request_path}"
        headers = {
            "Accept": "application/json",
            "Content-Type": "application/json",
            "Idempotency-Key": str(payload["externalRequestId"]),
        }
        if self._settings.pharmacy_sentinel_api_token:
            headers["Authorization"] = f"Bearer {self._settings.pharmacy_sentinel_api_token}"
        try:
            response = httpx.post(
                url,
                json=payload,
                headers=headers,
                timeout=self._settings.pharmacy_sentinel_timeout_seconds,
            )
        except httpx.HTTPError as exc:
            raise SentinelIntegrationError("Sentinel request failed") from exc
        if response.status_code not in (200, 201, 202, 409):
            raise SentinelIntegrationError(f"Sentinel returned HTTP {response.status_code}")
        try:
            data = response.json()
        except ValueError:
            data = {}
        return {
            "accepted": response.status_code in (200, 201, 202, 409),
            "status": data.get("status", "PENDING_SENTINEL_REVIEW"),
            "sentinelRequestId": data.get("requestId") or data.get("sentinelRequestId"),
        }
