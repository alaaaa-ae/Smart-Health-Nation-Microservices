from fastapi import APIRouter, Header, HTTPException, status

from .container import get_container
from .models import (
    NotificationEventResponse,
    NotificationRequest,
    SmsRequest,
    SubscriptionCreate,
    SubscriptionDetail,
    SubscriptionResponse,
    UnsubscribeChallenge,
    UnsubscribeConfirm,
    UnsubscribeRequest,
    UnsubscribeResult,
)
from .storage.memory import SIMULATED_STATUS
from .storage.records import NotificationEventRecord

router = APIRouter(prefix="/api/v1/citizen", tags=["notifications"])

_TOKEN_HEADER = Header(default=None, alias="X-Citizen-Token")


def _to_event(record: NotificationEventRecord) -> NotificationEventResponse:
    return NotificationEventResponse(
        event_id=record.id,
        subscription_id=record.subscription_id,
        alert_id=record.alert_id,
        channel=record.channel,
        status=record.status,
        message=record.message,
        created_at=record.created_at,
    )


def _require_token(token: str | None) -> str:
    if not token or not token.strip():
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="Missing X-Citizen-Token header",
        )
    return token.strip()


@router.post(
    "/subscriptions",
    response_model=SubscriptionResponse,
    status_code=status.HTTP_201_CREATED,
)
def create_subscription(
    payload: SubscriptionCreate, x_citizen_token: str | None = _TOKEN_HEADER
) -> SubscriptionResponse:
    container = get_container()
    owner = x_citizen_token.strip() if x_citizen_token else None
    record = container.subscriptions.create(
        language=payload.language.value,
        province_code=payload.province_code,
        channel=payload.channel,
        destination=payload.destination,
        owner=owner,
    )
    return SubscriptionResponse(
        subscription_id=record.id,
        status=record.status,
        consent_recorded_at=record.consent_recorded_at,
    )


@router.get("/subscriptions", response_model=list[SubscriptionDetail])
def list_subscriptions(
    x_citizen_token: str | None = _TOKEN_HEADER,
) -> list[SubscriptionDetail]:
    """Read back the subscriptions of the calling citizen only."""
    owner = _require_token(x_citizen_token)
    return [
        SubscriptionDetail(
            subscription_id=record.id,
            language=record.language,
            province_code=record.province_code,
            channel=record.channel,
            destination=record.destination,
            status=record.status,
            consent_recorded_at=record.consent_recorded_at,
            created_at=record.created_at,
        )
        for record in get_container().subscriptions.list_for_owner(owner)
    ]


@router.get("/notifications", response_model=list[NotificationEventResponse])
def list_notifications(
    x_citizen_token: str | None = _TOKEN_HEADER,
) -> list[NotificationEventResponse]:
    """Read back the notification events of the calling citizen only."""
    owner = _require_token(x_citizen_token)
    container = get_container()
    subscription_ids = {
        record.id for record in container.subscriptions.list_for_owner(owner)
    }
    return [
        _to_event(event)
        for event in container.notifications.list_for_subscriptions(subscription_ids)
    ]


@router.delete("/subscriptions/{subscription_id}", status_code=status.HTTP_204_NO_CONTENT)
def delete_subscription(
    subscription_id: str, x_citizen_token: str | None = _TOKEN_HEADER
) -> None:
    """Delete a subscription, only for the citizen who owns it.

    An unknown id and another citizen's id answer the same 404 so the
    endpoint never reveals which subscriptions exist.
    """
    owner = _require_token(x_citizen_token)
    container = get_container()
    record = container.subscriptions.get(subscription_id)
    if record is None or record.owner != owner:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Subscription not found")
    container.subscriptions.delete(subscription_id)


@router.post(
    "/subscriptions/unsubscribe",
    response_model=UnsubscribeChallenge,
    status_code=status.HTTP_201_CREATED,
)
def request_unsubscribe_code(payload: UnsubscribeRequest) -> UnsubscribeChallenge:
    """Send a one-time code through the chosen channel.

    The answer is identical whether or not a subscription matches, so the
    endpoint cannot be used to find out who is subscribed. The demo channel is
    simulated: the code travels as a SIMULATED notification event and is handed
    back to the portal instead of being e-mailed or texted.
    """
    container = get_container()
    if container.settings.notification_provider_mode != "simulated":
        raise HTTPException(
            status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
            detail="No verification provider is configured",
        )
    request_id, code = container.verification.issue(
        payload.province_code, payload.channel, payload.destination
    )
    container.notifications.add(
        subscription_id=None,
        alert_id=None,
        channel=payload.channel,
        status=SIMULATED_STATUS,
        message=f"Code de désabonnement : {code}",
    )
    return UnsubscribeChallenge(
        request_id=request_id,
        channel=payload.channel,
        expires_in_seconds=container.verification.ttl_seconds,
        delivery="simulated",
        demo_code=code,
    )


@router.post(
    "/subscriptions/unsubscribe/confirm",
    response_model=UnsubscribeResult,
)
def confirm_unsubscribe(payload: UnsubscribeConfirm) -> UnsubscribeResult:
    """Cancel only the subscriptions matching the verified province, channel
    and contact. An unknown, expired or exhausted request answers like a wrong
    code, so nothing about existing subscriptions is revealed."""
    container = get_container()
    challenge = container.verification.verify(payload.request_id, payload.code)
    if challenge is None:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="Code incorrect ou expiré. Demandez un nouveau code.",
        )
    cancelled = container.subscriptions.delete_matching(
        challenge.province_code, challenge.channel, challenge.contact
    )
    return UnsubscribeResult(
        status="cancelled",
        cancelled=cancelled,
        province_code=challenge.province_code,
        channel=challenge.channel,
    )


@router.post(
    "/channels/sms",
    response_model=NotificationEventResponse,
    status_code=status.HTTP_201_CREATED,
)
def send_sms(payload: SmsRequest) -> NotificationEventResponse:
    # The destination is validated but never stored: no phone number is kept.
    del payload.destination
    record = get_container().notifications.add(
        subscription_id=None,
        alert_id=None,
        channel="sms",
        status=SIMULATED_STATUS,
        message=payload.message,
    )
    return _to_event(record)


@router.post(
    "/channels/notifications",
    response_model=list[NotificationEventResponse],
    status_code=status.HTTP_201_CREATED,
)
def dispatch_notifications(payload: NotificationRequest) -> list[NotificationEventResponse]:
    container = get_container()
    language = payload.language.value if payload.language else None
    subscriptions = container.subscriptions.list_matching(payload.province_code, language)
    message = payload.message or payload.title
    events = [
        container.notifications.add(
            subscription_id=subscription.id,
            alert_id=payload.alert_id,
            channel=subscription.channel,
            status=SIMULATED_STATUS,
            message=message,
        )
        for subscription in subscriptions
    ]
    return [_to_event(event) for event in events]
