"""Shared citizen lexicon.

Vocabulary is data, not code. Every spelling the portal understands lives in
one alias group here, and the matchers fold the arabizi digits (3, 7, 9, 5, 2)
and doubled letters before comparing. Adding a real spelling a citizen used is
therefore one line, not a new branch in the intent logic.
"""

from __future__ import annotations

import difflib
import re

from .text import normalize

# Arabizi digits stand for Arabic letters: 3=ع, 7=ح, 9=ق, 5=خ, 2=ء. Folding
# them to Latin letters lets "3awd"/"awd" and "t9der"/"tqder" compare to one
# stored spelling. Doubled letters are collapsed for the same reason.
_ARABIZI_FOLD = str.maketrans({"3": "a", "7": "h", "9": "q", "5": "k", "2": ""})
_DOUBLED_RE = re.compile(r"(.)\1+")


def latin_key(text: str) -> str:
    """Fold one Latin/Darija spelling to its comparison key."""
    key = normalize(text).translate(_ARABIZI_FOLD)
    return _DOUBLED_RE.sub(r"\1", key)


# Codes are the reply variants the assistant already produces.
LANGUAGE_ALIASES: dict[str, tuple[str, ...]] = {
    "fr": ("francais", "français", "french", "francophone"),
    "ar": (
        "arabe", "arabiya", "3arabiya", "l3arabiya", "l3arbiya", "arabic",
        "العربية", "عربي", "بالعربية",
    ),
    "darija": (
        "darija", "darja", "ddarija", "darija maghribiya", "arabizi",
        "الدارجة", "بالدارجة", "داريجة",
    ),
    "zgh": (
        "amazigh", "amazighiya", "amazighiyya", "amazighia", "amazighe",
        "amaaziriya", "amaziriya", "amazirya", "tamazight", "tamazigh",
        "tifinagh", "tifinaghe", "berbere", "berber", "zgh",
        "الامازيغية", "الأمازيغية", "امازيغية", "تمازيغت",
        "ⵜⴰⵎⴰⵣⵉⵖⵜ", "ⵜⵉⴼⵉⵏⴰⵖ",
    ),
}

# A greeting before the instruction ("salam, jawbni b ...") does not add a
# question: it must not stop an instruction-only turn from being recognised.
INSTRUCTION_FILLERS = frozenset(
    """
    salam salem salamo ahlan ahlen marhaba marhaban mrhba bonjour bonsoir
    salut hello hi hey azul fellawen ya si labas labass stp svp please
    """.split()
)

# "I did not understand" asks for the previous answer again, simpler.
NOT_UNDERSTOOD_MARKERS = (
    "mafhamtch",
    "mafhamtsh",
    "mafhmtch",
    "mafhamtech",
    "ma fhamtch",
    "ma fhamtsh",
    "ma fhemtch",
    "fhamtch",
    "fhemtch",
    "je n ai pas compris",
    "j ai pas compris",
    "je ne comprends pas",
    "je comprends pas",
    "je comprend pas",
    "pas compris",
    "reformule",
    "reformuler",
    "reformulez",
    "reexplique",
    "re explique",
    "explique autrement",
    "explique mieux",
    "plus simple",
    "autrement",
    "ما فهمتش",
    "مافهمتش",
    "ما فهمت",
    "لم أفهم",
    "لم افهم",
    "أعد الشرح",
    "اعد الشرح",
    "وضح أكثر",
    "وضح اكثر",
    "ⵓⵔ ⴼⵀⵉⵎⵖ",
    "ⵓⵔ ⴼⵀⵎⵖ",
)

# A portal purpose question ("what is the portal for?") is a presentation
# question, not a language or subscription one. Short Latin surfaces are
# matched on word boundaries so "but" never matches "distribution".
PORTAL_PURPOSE_SURFACES = (
    "a quoi sert le portail",
    "a quoi ca sert",
    "ca sert a quoi",
    "but du portail",
    "but de ce portail",
    "role du portail",
    "objectif du portail",
    "presentation du portail",
    "ce que fait le portail",
    "dawr",
    "hadaf",
    "hadef",
    "but",
    "role",
    "maqsad",
    "ma3na",
    "kaykhdem",
    "kaykhdma",
    "kikhdem",
    "khdama",
    "kaydir",
    "الهدف",
    "الدور",
    "المعنى",
    "الغرض",
    "الوظيفة",
    "فايدة",
    "الفايدة",
    "خدمة",
    "اش كيدير",
    "شنو كيدير",
    "كيفاش خدام",
    "ⴰⵎⴰⵙⵙⴰⵢ",
)


def language_code(text: str) -> str | None:
    """Language named in an instruction, tolerating another spelling.

    Exact aliases win; a long Latin token close to an alias (one typo away) is
    accepted next, which covers spellings nobody listed yet.
    """
    normalized = normalize(text)
    if not normalized:
        return None
    for code, aliases in LANGUAGE_ALIASES.items():
        for alias in aliases:
            if normalize(alias) in normalized:
                return code
    tokens = [token for token in normalized.split() if token.isascii() and len(token) >= 5]
    if not tokens:
        return None
    folded = {
        code: [latin_key(alias) for alias in aliases if alias.isascii()]
        for code, aliases in LANGUAGE_ALIASES.items()
    }
    for token in tokens:
        key = latin_key(token)
        for code, keys in folded.items():
            if difflib.get_close_matches(key, keys, n=1, cutoff=0.84):
                return code
    return None


def is_not_understood(text: str) -> bool:
    normalized = normalize(text)
    if not normalized:
        return False
    if len(normalized.split()) > 8:
        return False
    return any(normalize(marker) in normalized for marker in NOT_UNDERSTOOD_MARKERS)
