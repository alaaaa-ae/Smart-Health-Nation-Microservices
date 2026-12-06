from dataclasses import dataclass
from datetime import datetime


@dataclass(frozen=True)
class SubscriptionRecord:
    id: str
    language: str
    province_code: str
    channel: str
    destination: str
    status: str
    consent_recorded_at: datetime
    created_at: datetime
    owner: str | None = None


@dataclass(frozen=True)
class NotificationEventRecord:
    id: str
    subscription_id: str | None
    alert_id: str | None
    channel: str
    status: str
    message: str
    created_at: datetime
