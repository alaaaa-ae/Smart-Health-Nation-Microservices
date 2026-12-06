"""Adapter for the Pharmacy Sentinel service.

The Citizen Layer never reads Sentinel's database: it calls Sentinel's API. The
HTTP implementation is written once the exchange contract is agreed; until then
the null adapter keeps the public endpoints returning empty lists.
"""

from typing import Any, Protocol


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
