"""Zones offered by the subscription form.

The real list of provinces belongs to the Pharmacy Sentinel contract (Dev 2).
Until that contract is wired, the portal exposes a small demo catalog whose
codes match the ones the alert payloads already use (``TET``, ``RAB``, ...).
Replace this module with a Sentinel lookup once the province endpoint exists.
"""

from typing import Any

# The alert payloads and the subscription form both match on ``province_code``:
# the territory level of the contract is the province. The six codes below are
# a demo catalogue, not the official Sentinel list.
ZONES: tuple[dict[str, Any], ...] = (
    {
        "code": "TET",
        "level": "province",
        "catalog": "demo",
        "names": {"fr": "Tétouan", "ar": "تطوان", "darija": "تطوان", "zgh": "ⵜⵉⵟⵟⴰⵡⴰⵏ"},
    },
    {
        "code": "RAB",
        "level": "province",
        "catalog": "demo",
        "names": {"fr": "Rabat", "ar": "الرباط", "darija": "الرباط", "zgh": "ⵕⵕⴱⴰⵟ"},
    },
    {
        "code": "CAS",
        "level": "province",
        "catalog": "demo",
        "names": {"fr": "Casablanca", "ar": "الدار البيضاء", "darija": "الدار البيضاء", "zgh": "ⴰⵏⴼⴰ"},
    },
    {
        "code": "FES",
        "level": "province",
        "catalog": "demo",
        "names": {"fr": "Fès", "ar": "فاس", "darija": "فاس", "zgh": "ⴼⴰⵙ"},
    },
    {
        "code": "MAR",
        "level": "province",
        "catalog": "demo",
        "names": {"fr": "Marrakech", "ar": "مراكش", "darija": "مراكش", "zgh": "ⵎⵕⵕⴰⴽⵛ"},
    },
    {
        "code": "TNG",
        "level": "province",
        "catalog": "demo",
        "names": {"fr": "Tanger", "ar": "طنجة", "darija": "طنجة", "zgh": "ⵟⴰⵏⵊⴰ"},
    },
)


def zone_label(code: str, language: str) -> str:
    """Localised zone name, falling back to the code then French."""
    for zone in ZONES:
        if zone["code"] == code:
            return zone["names"].get(language) or zone["names"]["fr"]
    return code
