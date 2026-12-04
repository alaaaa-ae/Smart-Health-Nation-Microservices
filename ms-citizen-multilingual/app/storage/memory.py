"""In-memory stores used for tests and when PostgreSQL is not configured."""

from datetime import UTC, datetime
from threading import Lock
from uuid import uuid4

from .records import NotificationEventRecord, SubscriptionRecord

SUBSCRIPTION_STATUS = "PENDING_VERIFICATION"
SIMULATED_STATUS = "SIMULATED"


class MemorySubscriptionStore:
    def __init__(self) -> None:
        self._items: dict[str, SubscriptionRecord] = {}
        self._lock = Lock()

    def create(
        self, language: str, province_code: str, channel: str, destination: str
    ) -> SubscriptionRecord:
        now = datetime.now(UTC)
        record = SubscriptionRecord(
            id=str(uuid4()),
            language=language,
            province_code=province_code,
            channel=channel,
            destination=destination,
            status=SUBSCRIPTION_STATUS,
            consent_recorded_at=now,
            created_at=now,
        )
        with self._lock:
            self._items[record.id] = record
        return record

    def delete(self, subscription_id: str) -> bool:
        with self._lock:
            return self._items.pop(subscription_id, None) is not None

    def list_matching(
        self, province_code: str, language: str | None = None
    ) -> list[SubscriptionRecord]:
        with self._lock:
            return [
                record
                for record in self._items.values()
                if record.province_code == province_code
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
            self._items.append(record)
        return record

    def list_all(self) -> list[NotificationEventRecord]:
        with self._lock:
            return list(self._items)
