import logging
from uuid import UUID

from fastapi import APIRouter, status

from .container import get_container
from .models import (
    PharmacyIntegrationRequest,
    PharmacyIntegrationResponse,
    PharmacyIntegrationStatus,
    PharmacyReferentialRegion,
)
from .sentinel import SentinelIntegrationError
from .zones import PHARMACY_REFERENTIALS

logger = logging.getLogger(__name__)
router = APIRouter(prefix="/api/v1/citizen", tags=["pharmacy integration"])


@router.get(
    "/pharmacy-integration-requests/referentials",
    response_model=list[PharmacyReferentialRegion],
)
def list_pharmacy_referentials() -> list[PharmacyReferentialRegion]:
    """Return the form catalog; replace this demo catalog with Sentinel's official one."""
    return [PharmacyReferentialRegion.model_validate(item) for item in PHARMACY_REFERENTIALS]


def _response(record, detail: str) -> PharmacyIntegrationResponse:
    return PharmacyIntegrationResponse(
        externalRequestId=UUID(record.external_request_id),
        status=PharmacyIntegrationStatus(record.status),
        receivedAt=record.created_at,
        sentinelRequestId=record.sentinel_request_id,
        detail=detail,
    )


@router.post(
    "/pharmacy-integration-requests",
    response_model=PharmacyIntegrationResponse,
    status_code=status.HTTP_202_ACCEPTED,
)
def submit_pharmacy_integration_request(
    payload: PharmacyIntegrationRequest,
) -> PharmacyIntegrationResponse:
    """Store a public request, then forward it to Sentinel server-to-server.

    This endpoint never creates a pharmacy or a G1 identity account. The
    Sentinel administration workflow remains responsible for validation.
    """
    container = get_container()
    external_id = str(payload.external_request_id)
    existing = container.pharmacy_integrations.get_by_external_id(external_id)
    if existing:
        return _response(existing, "Demande déjà reçue pour cet identifiant externe.")

    record = container.pharmacy_integrations.create(
        external_request_id=external_id,
        payload=payload.model_dump(mode="json", by_alias=True),
        status=PharmacyIntegrationStatus.RECEIVED.value,
    )

    try:
        sentinel_result = container.sentinel.submit_pharmacy_integration_request(record.payload)
    except SentinelIntegrationError:
        logger.warning("Sentinel unavailable for pharmacy request %s", external_id, exc_info=True)
        record = container.pharmacy_integrations.update(
            record.id,
            PharmacyIntegrationStatus.RETRY_REQUIRED.value,
            error="sentinel_unavailable",
        )
        return _response(record, "Demande enregistrée. Sa transmission sera réessayée.")

    if sentinel_result:
        record = container.pharmacy_integrations.update(
            record.id,
            PharmacyIntegrationStatus.PENDING_SENTINEL_REVIEW.value,
            sentinel_request_id=sentinel_result.get("sentinelRequestId"),
        )
        return _response(record, "Demande transmise à Sentinel pour validation.")

    return _response(
        record,
        "Demande enregistrée. La transmission à Sentinel sera activée dès que le service sera configuré.",
    )
