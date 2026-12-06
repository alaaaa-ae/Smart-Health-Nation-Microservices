"""Anonymized, in-process counters for the assistant.

Only event names, language codes, providers and refusal reasons are counted.
No message text, no session identifier and no user data is stored here, so a
log line or a snapshot cannot re-identify a citizen.
"""

from collections import Counter
from threading import Lock

_COUNTERS: Counter[tuple[str, str, str]] = Counter()
_LOCK = Lock()


def _record(event: str, language: str, detail: str) -> None:
    with _LOCK:
        _COUNTERS[(event, language, detail)] += 1


def record_answer(language: str, provider: str) -> None:
    _record("answer", language, provider)


def record_refusal(language: str, reason: str) -> None:
    _record("refusal", language, reason)


def snapshot() -> dict[str, int]:
    with _LOCK:
        return {
            f"{event}.{language}.{detail}": count
            for (event, language, detail), count in sorted(_COUNTERS.items())
        }


def reset() -> None:
    with _LOCK:
        _COUNTERS.clear()
