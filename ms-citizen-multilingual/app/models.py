from datetime import datetime
from enum import StrEnum
from typing import Literal
from uuid import UUID, uuid4

from pydantic import BaseModel, ConfigDict, Field, model_validator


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


class ApplicantQuality(StrEnum):
    PHARMACIEN_RESPONSABLE = "PHARMACIEN_RESPONSABLE"
    TITULAIRE = "TITULAIRE"
    REPRESENTANT = "REPRESENTANT"


class PharmacyApplicationDocument(BaseModel):
    """Small supporting-document envelope kept with the application.

    ``content_base64`` is optional so Sentinel can first integrate the request
    contract without requiring a binary-object store. Production deployments
    should replace it with an object-storage key.
    """

    model_config = ConfigDict(extra="forbid", populate_by_name=True)

    filename: str = Field(min_length=1, max_length=180)
    content_type: str = Field(alias="contentType", min_length=3, max_length=120)
    content_base64: str | None = Field(default=None, alias="contentBase64", max_length=7_000_000)


class PharmacyApplicationApplicant(BaseModel):
    model_config = ConfigDict(extra="forbid", populate_by_name=True)

    nom: str = Field(min_length=1, max_length=100)
    prenom: str = Field(min_length=1, max_length=100)
    email: str = Field(
        min_length=5,
        max_length=180,
        pattern=r"^[^\s@]+@[^\s@]+\.[^\s@]+$",
    )
    telephone: str = Field(min_length=6, max_length=32)
    qualite: ApplicantQuality


class PharmacyResponsiblePharmacist(BaseModel):
    model_config = ConfigDict(extra="forbid", populate_by_name=True)

    nom: str = Field(min_length=1, max_length=100)
    prenom: str = Field(min_length=1, max_length=100)
    cin: str = Field(min_length=3, max_length=32)
    email: str = Field(
        min_length=5,
        max_length=180,
        pattern=r"^[^\s@]+@[^\s@]+\.[^\s@]+$",
    )
    telephone: str = Field(min_length=6, max_length=32)


class PharmacyApplicationLocation(BaseModel):
    model_config = ConfigDict(extra="forbid", populate_by_name=True)

    name: str = Field(min_length=1, max_length=160)
    address: str = Field(min_length=1, max_length=255)
    region_code: str = Field(alias="regionCode", min_length=2, max_length=64)
    province_code: str = Field(alias="provinceCode", min_length=2, max_length=64)
    commune_code: str = Field(alias="communeCode", min_length=2, max_length=64)
    phone: str | None = Field(default=None, min_length=6, max_length=32)
    latitude: float | None = Field(default=None, ge=-90, le=90)
    longitude: float | None = Field(default=None, ge=-180, le=180)
    authorization_number: str | None = Field(
        default=None, alias="authorizationNumber", max_length=100
    )

    @model_validator(mode="after")
    def coordinates_are_a_pair(self) -> "PharmacyApplicationLocation":
        if (self.latitude is None) != (self.longitude is None):
            raise ValueError("latitude and longitude must be provided together")
        return self


class PharmacyIntegrationRequest(BaseModel):
    """Public application; it never creates an office or an identity account."""

    model_config = ConfigDict(extra="forbid", populate_by_name=True)

    external_request_id: UUID = Field(default_factory=uuid4, alias="externalRequestId")
    form_language: SupportedLanguage = Field(alias="formLanguage")
    applicant: PharmacyApplicationApplicant
    pharmacy: PharmacyApplicationLocation
    responsible_pharmacist: PharmacyResponsiblePharmacist = Field(alias="responsiblePharmacist")
    documents: list[PharmacyApplicationDocument] = Field(default_factory=list, max_length=5)
    consent: Literal[True]


class PharmacyIntegrationStatus(StrEnum):
    RECEIVED = "RECEIVED"
    SUBMITTED_TO_SENTINEL = "SUBMITTED_TO_SENTINEL"
    PENDING_SENTINEL_REVIEW = "PENDING_SENTINEL_REVIEW"
    RETRY_REQUIRED = "RETRY_REQUIRED"


class PharmacyIntegrationResponse(BaseModel):
    model_config = ConfigDict(populate_by_name=True)

    external_request_id: UUID = Field(alias="externalRequestId")
    status: PharmacyIntegrationStatus
    received_at: datetime = Field(alias="receivedAt")
    sentinel_request_id: str | None = Field(default=None, alias="sentinelRequestId")
    detail: str


class PharmacyReferentialCommune(BaseModel):
    code: str
    names: dict[str, str]


class PharmacyReferentialProvince(BaseModel):
    code: str
    names: dict[str, str]
    communes: list[PharmacyReferentialCommune]


class PharmacyReferentialRegion(BaseModel):
    code: str
    names: dict[str, str]
    provinces: list[PharmacyReferentialProvince]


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
