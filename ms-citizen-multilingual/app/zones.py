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


# Temporary public referential used by the form until Sentinel exposes its
# official region/province/commune catalog. Codes are stable examples and must
# be replaced by the shared Sentinel referential before production rollout.
PHARMACY_REFERENTIALS: tuple[dict[str, Any], ...] = (
    {
        "code": "RABAT_SALE_KENITRA",
        "names": {"fr": "Rabat-Salé-Kénitra", "ar": "الرباط سلا القنيطرة", "darija": "الرباط سلا القنيطرة", "zgh": "ⵕⵕⴱⴰⵟ ⵙⵍⴰ ⵍⵇⵏⵉⵟⵔⴰ"},
        "provinces": (
            {"code": "RABAT", "names": {"fr": "Rabat", "ar": "الرباط", "darija": "الرباط", "zgh": "ⵕⵕⴱⴰⵟ"}, "communes": (
                {"code": "RABAT", "names": {"fr": "Rabat", "ar": "الرباط", "darija": "الرباط", "zgh": "ⵕⵕⴱⴰⵟ"}},
                {"code": "TEMARA", "names": {"fr": "Témara", "ar": "تمارة", "darija": "تمارة", "zgh": "ⵜⵎⴰⵔⴰ"}},
            )},
            {"code": "SALE", "names": {"fr": "Salé", "ar": "سلا", "darija": "سلا", "zgh": "ⵙⵍⴰ"}, "communes": (
                {"code": "SALE", "names": {"fr": "Salé", "ar": "سلا", "darija": "سلا", "zgh": "ⵙⵍⴰ"}},
            )},
        ),
    },
    {
        "code": "TANGER_TETOUAN_AL_HOCEIMA",
        "names": {"fr": "Tanger-Tétouan-Al Hoceïma", "ar": "طنجة تطوان الحسيمة", "darija": "طنجة تطوان الحسيمة", "zgh": "ⵟⴰⵏⵊⴰ ⵜⵉⵟⵟⴰⵡⴰⵏ ⵍⵃⵓⵙⵉⵎⴰ"},
        "provinces": (
            {"code": "TETOUAN", "names": {"fr": "Tétouan", "ar": "تطوان", "darija": "تطوان", "zgh": "ⵜⵉⵟⵟⴰⵡⴰⵏ"}, "communes": (
                {"code": "TETOUAN", "names": {"fr": "Tétouan", "ar": "تطوان", "darija": "تطوان", "zgh": "ⵜⵉⵟⵟⴰⵡⴰⵏ"}},
                {"code": "MARTIL", "names": {"fr": "Martil", "ar": "مرتيل", "darija": "مرتيل", "zgh": "ⵎⴰⵔⵜⵉⵍ"}},
                {"code": "MDIQ", "names": {"fr": "M'diq", "ar": "المضيق", "darija": "المضيق", "zgh": "ⵎⴹⵉⵇ"}},
            )},
        ),
    },
    {
        "code": "CASABLANCA_SETAT",
        "names": {"fr": "Casablanca-Settat", "ar": "الدار البيضاء سطات", "darija": "كازا سطات", "zgh": "ⴰⵏⴼⴰ ⵙⵟⴰⵜ"},
        "provinces": (
            {"code": "CASABLANCA", "names": {"fr": "Casablanca", "ar": "الدار البيضاء", "darija": "كازا", "zgh": "ⴰⵏⴼⴰ"}, "communes": (
                {"code": "CASABLANCA", "names": {"fr": "Casablanca", "ar": "الدار البيضاء", "darija": "كازا", "zgh": "ⴰⵏⴼⴰ"}},
            )},
        ),
    },
)
