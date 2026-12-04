from fastapi import APIRouter, HTTPException, status

from .container import get_container
from .models import (
    NotificationEventResponse,
    NotificationRequest,
    SmsRequest,
    SubscriptionCreate,
    SubscriptionResponse,
)
from .storage.memory import SIMULATED_STATUS
from .storage.records import NotificationEventRecord

router = APIRouter(prefix="/api/v1/citizen", tags=["notifications"])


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


@router.post(
    "/subscriptions",
    response_model=SubscriptionResponse,
    status_code=status.HTTP_201_CREATED,
)
def create_subscription(payload: SubscriptionCreate) -> SubscriptionResponse:
    container = get_container()
    record = container.subscriptions.create(
        language=payload.language.value,
        province_code=payload.province_code,
        channel=payload.channel,
        destination=payload.destination,
    )
    return SubscriptionResponse(
        subscription_id=record.id,
        status=record.status,
        consent_recorded_at=record.consent_recorded_at,
    )


@router.delete("/subscriptions/{subscription_id}", status_code=status.HTTP_204_NO_CONTENT)
def delete_subscription(subscription_id: str) -> None:
    if not get_container().subscriptions.delete(subscription_id):
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Subscription not found")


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
