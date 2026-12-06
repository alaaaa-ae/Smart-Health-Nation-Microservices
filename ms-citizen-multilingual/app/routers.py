from fastapi import APIRouter, Query

from .container import get_container
from .models import AlertSummary, MedicationSummary, PharmacySummary, ZoneInfo
from .zones import ZONES

router = APIRouter(prefix="/api/v1/citizen", tags=["citizen"])


@router.get("/pharmacies", response_model=list[PharmacySummary])
def search_pharmacies(
    province_code: str | None = Query(default=None, max_length=32),
    medication_id: str | None = Query(default=None, max_length=64),
    on_duty: bool = False,
) -> list[PharmacySummary]:
    """Return public pharmacy data supplied by the Sentinel adapter."""
    sentinel = get_container().sentinel
    return [
        PharmacySummary.model_validate(item)
        for item in sentinel.pharmacies(province_code, medication_id, on_duty)
    ]


@router.get("/medications", response_model=list[MedicationSummary])
def search_medications(query: str = Query(min_length=2, max_length=120)) -> list[MedicationSummary]:
    """Search the public medication catalog through the Sentinel adapter."""
    return [
        MedicationSummary.model_validate(item)
        for item in get_container().sentinel.medications(query)
    ]


@router.get("/alerts", response_model=list[AlertSummary])
def list_public_alerts(
    language: str | None = Query(default=None, max_length=16),
    province_code: str | None = Query(default=None, max_length=32),
) -> list[AlertSummary]:
    """List validated and published alerts only."""
    sentinel = get_container().sentinel
    return [
        AlertSummary.model_validate(item)
        for item in sentinel.alerts(language, province_code)
    ]


@router.get("/zones", response_model=list[ZoneInfo])
def list_zones() -> list[ZoneInfo]:
    """Zones offered by the subscription form (demo catalog, see app/zones.py)."""
    return [ZoneInfo.model_validate(zone) for zone in ZONES]
