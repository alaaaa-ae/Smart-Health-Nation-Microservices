"""In-memory stores used for tests and when PostgreSQL is not configured."""

from datetime import UTC, datetime
from threading import Lock
from uuid import uuid4

from ..verification import normalize_contact
from .records import (
    NotificationEventRecord,
    PharmacyIntegrationRequestRecord,
    SubscriptionRecord,
)

ACTIVE_STATUS = "ACTIVE"
SIMULATED_STATUS = "SIMULATED"


class MemorySubscriptionStore:
    def __init__(self) -> None:
        self._items: dict[str, SubscriptionRecord] = {}
        self._lock = Lock()

    def create(
        self,
        language: str,
        province_code: str,
        channel: str,
        destination: str,
        owner: str | None = None,
    ) -> SubscriptionRecord:
        now = datetime.now(UTC)
        record = SubscriptionRecord(
            id=str(uuid4()),
            language=language,
            province_code=province_code,
            channel=channel,
            destination=destination,
            # The citizen consent is recorded at creation and every channel is
            # simulated, so the subscription is active at once and eligible for
            # the simulated events of its province.
            status=ACTIVE_STATUS,
            consent_recorded_at=now,
            created_at=now,
            owner=owner,
        )
        with self._lock:
            self._items[record.id] = record
        return record

    def delete(self, subscription_id: str) -> bool:
        with self._lock:
            return self._items.pop(subscription_id, None) is not None

    def delete_matching(self, province_code: str, channel: str, contact: str) -> int:
        """Cancel only the subscriptions matching province, channel and the
        already-normalized contact; return how many were removed."""
        with self._lock:
            ids = [
                record.id
                for record in self._items.values()
                if record.province_code == province_code
                and record.channel == channel
                and normalize_contact(record.channel, record.destination) == contact
            ]
            for subscription_id in ids:
                del self._items[subscription_id]
            return len(ids)

    def get(self, subscription_id: str) -> SubscriptionRecord | None:
        with self._lock:
            return self._items.get(subscription_id)

    def list_for_owner(self, owner: str | None) -> list[SubscriptionRecord]:
        """A citizen only sees the subscriptions recorded under their token."""
        with self._lock:
            return [
                record
                for record in self._items.values()
                if owner is not None and record.owner == owner
            ]

    def list_matching(
        self, province_code: str, language: str | None = None
    ) -> list[SubscriptionRecord]:
        with self._lock:
            return [
                record
                for record in self._items.values()
                if record.status == ACTIVE_STATUS
                and record.province_code == province_code
                and (language is None or record.language == language)
            ]

    def count(self) -> int:
        with self._lock:
            return len(self._items)


class MemoryNotificationStore:
    def __init__(self) -> None:
        self._items: list[NotificationEventRecord] = []
        self._lock = Lock()

    def add(
        self,
        subscription_id: str | None,
        alert_id: str | None,
        channel: str,
        status: str,
        message: str,
    ) -> NotificationEventRecord:
        record = NotificationEventRecord(
            id=str(uuid4()),
            subscription_id=subscription_id,
            alert_id=alert_id,
            channel=channel,
            status=status,
            message=message,
            created_at=datetime.now(UTC),
        )
        with self._lock:
            # Idempotence: replaying the same validated alert for the same
            # subscription must not create a second event.
            if subscription_id is not None and alert_id is not None:
                for existing in self._items:
                    if (
                        existing.subscription_id == subscription_id
                        and existing.alert_id == alert_id
                    ):
                        return existing
            self._items.append(record)
        return record

    def list_all(self) -> list[NotificationEventRecord]:
        with self._lock:
            return list(self._items)

    def list_for_subscriptions(
        self, subscription_ids: set[str]
    ) -> list[NotificationEventRecord]:
        with self._lock:
            return [
                record
                for record in self._items
                if record.subscription_id in subscription_ids
            ]


class MemoryPharmacyIntegrationStore:
    def __init__(self) -> None:
        self._items: dict[str, PharmacyIntegrationRequestRecord] = {}
        self._by_external_id: dict[str, str] = {}
        self._lock = Lock()

    def create(
        self,
        external_request_id: str,
        payload: dict,
        status: str,
        sentinel_request_id: str | None = None,
        error: str | None = None,
    ) -> PharmacyIntegrationRequestRecord:
        now = datetime.now(UTC)
        with self._lock:
            existing_id = self._by_external_id.get(external_request_id)
            if existing_id:
                return self._items[existing_id]
            record = PharmacyIntegrationRequestRecord(
                id=str(uuid4()),
                external_request_id=external_request_id,
                payload=payload,
                status=status,
                sentinel_request_id=sentinel_request_id,
                error=error,
                created_at=now,
                updated_at=now,
            )
            self._items[record.id] = record
            self._by_external_id[external_request_id] = record.id
            return record

    def get_by_external_id(self, external_request_id: str) -> PharmacyIntegrationRequestRecord | None:
        with self._lock:
            record_id = self._by_external_id.get(external_request_id)
            return self._items.get(record_id) if record_id else None

    def update(
        self,
        record_id: str,
        status: str,
        sentinel_request_id: str | None = None,
        error: str | None = None,
    ) -> PharmacyIntegrationRequestRecord:
        with self._lock:
            current = self._items[record_id]
            updated = PharmacyIntegrationRequestRecord(
                id=current.id,
                external_request_id=current.external_request_id,
                payload=current.payload,
                status=status,
                sentinel_request_id=sentinel_request_id or current.sentinel_request_id,
                error=error,
                created_at=current.created_at,
                updated_at=datetime.now(UTC),
            )
            self._items[record_id] = updated
            return updated
