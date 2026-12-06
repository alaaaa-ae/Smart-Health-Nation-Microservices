"""Redaction applied before anything leaves the service.

A citizen may type a phone number or an identity number in the chat. Those must
never be forwarded to the generation provider.
"""

import re

_EMAIL_RE = re.compile(r"[\w.+-]+@[\w-]+\.[\w.-]+")
_ID_RE = re.compile(r"\b(?:INS|CNIE|CIN)[-\s]?[A-Z0-9-]{4,}\b|\b[A-Z]{1,2}\d{6,8}\b", re.IGNORECASE)
_PHONE_RE = re.compile(r"(?<![\w.])\+?\d[\d\s().-]{6,}\d(?![\w.])")


def _mask_phone(match: re.Match[str]) -> str:
    # A date such as 2026-12-03 has 8 digits and must stay readable.
    digits = sum(character.isdigit() for character in match.group(0))
    return "[TEL]" if digits >= 9 else match.group(0)


def redact(text: str) -> str:
    text = _EMAIL_RE.sub("[EMAIL]", text)
    text = _ID_RE.sub("[ID]", text)
    return _PHONE_RE.sub(_mask_phone, text)
