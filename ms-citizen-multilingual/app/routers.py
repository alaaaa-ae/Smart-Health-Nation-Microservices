from fastapi import APIRouter, Query

from .models import AlertSummary, MedicationSummary, PharmacySummary

router = APIRouter(prefix="/api/v1/citizen", tags=["citizen"])


@router.get("/pharmacies", response_model=list[PharmacySummary])
def search_pharmacies(
    province_code: str | None = Query(default=None, max_length=32),
    medication_id: str | None = Query(default=None, max_length=64),
    on_duty: bool = False,
) -> list[PharmacySummary]:
    """Return public pharmacy data supplied by the sentinel adapter."""
    del province_code, medication_id, on_duty
    return []


@router.get("/medications", response_model=list[MedicationSummary])
def search_medications(query: str = Query(min_length=2, max_length=120)) -> list[MedicationSummary]:
    """Search the public medication catalog through its future adapter."""
    del query
    return []


@router.get("/alerts", response_model=list[AlertSummary])
def list_public_alerts(
    language: str | None = Query(default=None, max_length=16),
    province_code: str | None = Query(default=None, max_length=32),
) -> list[AlertSummary]:
    """List validated and published alerts only."""
    del language, province_code
    return []

