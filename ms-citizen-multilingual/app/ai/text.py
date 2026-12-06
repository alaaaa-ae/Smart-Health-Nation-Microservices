"""Shared text normalisation for the assistant pipeline.

The specification requires lowercase, Latin accents removed, Arabic variants
unified, tatweel and short vowels removed, Darija digits kept (3, 7, 9) and
punctuation dropped.
"""

import re
import unicodedata

# Arabic punctuation (، ؛ ؟ ٪) lives inside the U+0600-06FF block, so the block
# cannot be used as a word class: "وصفة؟" would become one token and stop
# matching "وصفة". Letters and digits only.
ARABIC_LETTERS = "\u0621-\u064a\u0660-\u0669\u0671-\u06d3"
TIFINAGH_LETTERS = "\u2d30-\u2d7f"

WORD_RE = re.compile(rf"[a-z0-9\u00e0-\u00ff{ARABIC_LETTERS}\u2d30-\u2d7f]+", re.IGNORECASE)

_TATWEEL = "\u0640"
# NFD already turns أ إ آ into ا by dropping the hamza mark; these letters need
# an explicit mapping.
_ARABIC_VARIANTS = str.maketrans({"ة": "ه", "ى": "ي", "ؤ": "و", "ئ": "ي"})


def normalize(text: str) -> str:
    folded = unicodedata.normalize("NFD", text.casefold())
    folded = "".join(ch for ch in folded if unicodedata.category(ch) != "Mn")
    folded = folded.replace(_TATWEEL, "").translate(_ARABIC_VARIANTS)
    return " ".join(WORD_RE.findall(folded))
