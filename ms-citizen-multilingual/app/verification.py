"""One-time codes for the account-free alert unsubscribe journey.

Codes live in process memory: the demo runs a single instance. Each challenge
is bound to the province, channel and normalized contact it was issued for, so
a verified code cannot cancel a subscription entered under other details.
"""

import hashlib
import secrets
from dataclasses import dataclass
from datetime import UTC, datetime, timedelta
from threading import Lock
from uuid import uuid4


def normalize_contact(channel: str, contact: str) -> str:
    """Compare e-mails case-insensitively and phones on their last nine digits.

    "+212 6 00 00 00 00" and "0600000000" are the same line, so the last nine
    digits are what both signup and unsubscribe match on.
    """
    value = contact.strip()
    if channel == "email":
        return value.lower()
    digits = "".join(character for character in value if character.isdigit())
    return digits[-9:]


def _digest(code: str) -> str:
    return hashlib.sha256(code.encode("utf-8")).hexdigest()


@dataclass
class Challenge:
    province_code: str
    channel: str
    contact: str
    code_digest: str
    expires_at: datetime
    attempts_left: int


class VerificationStore:
    def __init__(self, ttl_seconds: int = 600, max_attempts: int = 5) -> None:
        self.ttl_seconds = ttl_seconds
        self._max_attempts = max_attempts
        self._ttl = timedelta(seconds=ttl_seconds)
        self._items: dict[str, Challenge] = {}
        self._lock = Lock()

    def issue(self, province_code: str, channel: str, contact: str) -> tuple[str, str]:
        now = datetime.now(UTC)
        code = f"{secrets.randbelow(1_000_000):06d}"
        request_id = str(uuid4())
        with self._lock:
            self._purge(now)
            self._items[request_id] = Challenge(
                province_code=province_code,
                channel=channel,
                contact=normalize_contact(channel, contact),
                code_digest=_digest(code),
                expires_at=now + self._ttl,
                attempts_left=self._max_attempts,
            )
        return request_id, code

    def verify(self, request_id: str, code: str) -> Challenge | None:
        """Consume the code on success. A wrong code spends one attempt; an
        expired or exhausted request is dropped and answers like an unknown one.
        """
        now = datetime.now(UTC)
        with self._lock:
            challenge = self._items.get(request_id)
            if challenge is None:
                return None
            if now >= challenge.expires_at:
                del self._items[request_id]
                return None
            if not secrets.compare_digest(challenge.code_digest, _digest(code.strip())):
                challenge.attempts_left -= 1
                if challenge.attempts_left <= 0:
                    del self._items[request_id]
                return None
            del self._items[request_id]
            return challenge

    def clear(self) -> None:
        with self._lock:
            self._items.clear()

    def _purge(self, now: datetime) -> None:
        expired = [key for key, item in self._items.items() if now >= item.expires_at]
        for key in expired:
            del self._items[key]
