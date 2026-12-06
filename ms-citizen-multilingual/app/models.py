from datetime import datetime
from enum import StrEnum
from typing import Literal

from pydantic import BaseModel, ConfigDict, Field


class SupportedLanguage(StrEnum):
    AR = "ar"
    DARIJA = "darija"
    AMAZIGH = "zgh"
    FR = "fr"


class PharmacySummary(BaseModel):
    model_config = ConfigDict(extra="forbid")

    pharmacy_id: str
    name: str
    address: str
    province_code: str
    latitude: float | None = None
    longitude: float | None = None
    is_on_duty: bool = False
    availability_last_updated_at: datetime | None = None


class MedicationSummary(BaseModel):
    medication_id: str
    display_name: str
    active_ingredient: str | None = None
    form: str | None = None
    prescription_required: bool | None = None


class AlertSummary(BaseModel):
    alert_id: str
    title: str
    message: str
    language: SupportedLanguage
    province_code: str | None = None
    severity: str
    published_at: datetime


class SubscriptionCreate(BaseModel):
    language: SupportedLanguage
    province_code: str = Field(min_length=2, max_length=32)
    channel: str = Field(pattern="^(web|sms|email|push)$")
    destination: str = Field(min_length=3, max_length=255)


class SubscriptionResponse(BaseModel):
    subscription_id: str
    status: str
    consent_recorded_at: datetime


class UnsubscribeRequest(BaseModel):
    """Details the citizen typed at signup, re-entered to prove the contact."""

    province_code: str = Field(min_length=2, max_length=32)
    channel: Literal["email", "sms"]
    destination: str = Field(min_length=3, max_length=255)


class UnsubscribeChallenge(BaseModel):
    """Identical whether or not a matching subscription exists: the endpoint
    must not reveal subscriptions before the contact is verified."""

    request_id: str
    channel: Literal["email", "sms"]
    expires_in_seconds: int
    delivery: Literal["simulated"]
    # Only filled in when notification_provider_mode is "simulated", so the demo
    # portal can show the code no e-mail or SMS actually carries.
    demo_code: str | None = None


class UnsubscribeConfirm(BaseModel):
    request_id: str = Field(min_length=1, max_length=64)
    code: str = Field(min_length=1, max_length=12)


class UnsubscribeResult(BaseModel):
    status: Literal["cancelled"]
    cancelled: int
    province_code: str
    channel: Literal["email", "sms"]


class SubscriptionDetail(BaseModel):
    """A citizen's own subscription, read back for the management panel."""

    subscription_id: str
    language: SupportedLanguage
    province_code: str
    channel: str
    destination: str
    status: str
    consent_recorded_at: datetime
    created_at: datetime


class ZoneInfo(BaseModel):
    """Zone the portal offers in the subscription form.

    Demo catalog pending the Sentinel province contract: the codes match the
    ones the alert payloads use (TET, RAB, ...). ``level`` states the territory
    level the alert contract matches on; ``catalog`` keeps the UI honest about
    the list being a demonstration.
    """

    code: str
    level: str = "province"
    catalog: str = "demo"
    names: dict[str, str]


class NotificationRequest(BaseModel):
    alert_id: str = Field(min_length=1, max_length=64)
    province_code: str = Field(min_length=2, max_length=32)
    language: SupportedLanguage | None = None
    title: str = Field(default="Alerte sanitaire", min_length=1, max_length=200)
    message: str = Field(default="", max_length=500)


class SmsRequest(BaseModel):
    destination: str = Field(min_length=3, max_length=255)
    message: str = Field(min_length=1, max_length=160)


class NotificationEventResponse(BaseModel):
    event_id: str
    subscription_id: str | None = None
    alert_id: str | None = None
    channel: str
    status: str
    message: str
    created_at: datetime


class SourceRef(BaseModel):
    document_id: str
    title: str
    chunk_index: int


class KnowledgeSource(BaseModel):
    document_id: str
    title: str
    language: str
    version: str
    status: str
    chunk_count: int


class ChatTurn(BaseModel):
    role: Literal["user", "assistant"]
    text: str = Field(min_length=1, max_length=2000)


class AssistantRequest(BaseModel):
    message: str = Field(min_length=1, max_length=2000)
    language: SupportedLanguage = SupportedLanguage.FR
    history: list[ChatTurn] = Field(default_factory=list, max_length=24)
    pending: str | None = Field(default=None, max_length=64)


class AssistantResponse(BaseModel):
    message: str
    provider: str
    grounded: bool
    safety_notice: bool = False
    sources: list[SourceRef] = Field(default_factory=list)
    pending: str | None = None
    action: str | None = None
    suggestions: list[str] = Field(default_factory=list)
    # Variant actually written: fr, ar, darija, darija-latin or zgh.
    language: str | None = None
