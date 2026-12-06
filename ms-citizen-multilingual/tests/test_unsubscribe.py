from collections.abc import Iterator
from datetime import UTC, datetime, timedelta

import pytest
from fastapi.testclient import TestClient

from app.config import get_settings
from app.container import get_container, reset_container
from app.main import app
from app.storage.memory import MemorySubscriptionStore
from app.verification import VerificationStore, normalize_contact

UNSUBSCRIBE = "/api/v1/citizen/subscriptions/unsubscribe"
CONFIRM = "/api/v1/citizen/subscriptions/unsubscribe/confirm"


@pytest.fixture()
def client(monkeypatch: pytest.MonkeyPatch) -> Iterator[TestClient]:
    monkeypatch.setenv("AI_PROVIDER", "local-fallback")
    monkeypatch.delenv("GROQ_API_KEY", raising=False)
    monkeypatch.setenv("DATABASE_URL", "")
    monkeypatch.setenv("EMBEDDING_PROVIDER", "hashing")
    monkeypatch.setenv("NOTIFICATION_PROVIDER_MODE", "simulated")
    monkeypatch.setenv("UNSUBSCRIBE_CODE_TTL_SECONDS", "600")
    monkeypatch.setenv("UNSUBSCRIBE_CODE_MAX_ATTEMPTS", "5")
    get_settings.cache_clear()
    reset_container()
    with TestClient(app) as test_client:
        yield test_client
    reset_container()
    get_settings.cache_clear()


def subscribe(
    client: TestClient,
    province_code: str = "TET",
    channel: str = "email",
    destination: str = "citizen@example.org",
) -> str:
    response = client.post(
        "/api/v1/citizen/subscriptions",
        json={
            "language": "fr",
            "province_code": province_code,
            "channel": channel,
            "destination": destination,
        },
    )
    assert response.status_code == 201
    return response.json()["subscription_id"]


def request_code(
    client: TestClient,
    province_code: str = "TET",
    channel: str = "email",
    destination: str = "citizen@example.org",
) -> dict:
    response = client.post(
        UNSUBSCRIBE,
        json={
            "province_code": province_code,
            "channel": channel,
            "destination": destination,
        },
    )
    assert response.status_code == 201, response.text
    return response.json()


def confirm(client: TestClient, request_id: str, code: str):
    return client.post(CONFIRM, json={"request_id": request_id, "code": code})


def wrong_code(valid: str) -> str:
    return f"{(int(valid) + 1) % 1_000_000:06d}"


def store() -> MemorySubscriptionStore:
    return get_container().subscriptions


def test_email_unsubscribe_cancels_only_the_matching_subscription(client: TestClient) -> None:
    tet_email = subscribe(client, "TET", "email", "Citizen@Example.org")
    tet_sms = subscribe(client, "TET", "sms", "+212600000000")
    rabat_same_email = subscribe(client, "RAB", "email", "Citizen@Example.org")
    other_email = subscribe(client, "TET", "email", "other@example.org")

    challenge = request_code(client, "TET", "email", "  citizen@example.org ")
    assert challenge["delivery"] == "simulated"
    assert challenge["channel"] == "email"
    assert challenge["expires_in_seconds"] == 600
    assert len(challenge["demo_code"]) == 6

    # The demo does not send an e-mail: the code is carried by a SIMULATED event.
    events = get_container().notifications.list_all()
    assert any(
        event.status == "SIMULATED"
        and event.channel == "email"
        and challenge["demo_code"] in event.message
        for event in events
    )

    response = confirm(client, challenge["request_id"], challenge["demo_code"])
    assert response.status_code == 200
    assert response.json() == {
        "status": "cancelled",
        "cancelled": 1,
        "province_code": "TET",
        "channel": "email",
    }

    assert store().get(tet_email) is None
    # Other province, other channel and other contact survive untouched.
    assert store().get(tet_sms) is not None
    assert store().get(rabat_same_email) is not None
    assert store().get(other_email) is not None


def test_sms_unsubscribe_matches_phone_formatting_and_keeps_email(client: TestClient) -> None:
    tet_sms = subscribe(client, "TET", "sms", "+212 6 00 00 00 00")
    tet_email = subscribe(client, "TET", "email", "citizen@example.org")
    tet_sms_other_line = subscribe(client, "TET", "sms", "+212 611 11 11 11")

    challenge = request_code(client, "TET", "sms", "0600000000")
    response = confirm(client, challenge["request_id"], challenge["demo_code"])
    assert response.status_code == 200
    assert response.json()["cancelled"] == 1

    assert store().get(tet_sms) is None
    assert store().get(tet_email) is not None
    assert store().get(tet_sms_other_line) is not None


def test_invalid_code_changes_nothing_and_the_request_stays_usable(client: TestClient) -> None:
    subscription = subscribe(client, "TET", "sms", "+212600000000")
    before = store().count()
    challenge = request_code(client, "TET", "sms", "+212600000000")

    response = confirm(client, challenge["request_id"], wrong_code(challenge["demo_code"]))
    assert response.status_code == 400
    assert response.json()["detail"] == "Code incorrect ou expiré. Demandez un nouveau code."
    assert store().count() == before
    assert store().get(subscription) is not None

    # One wrong attempt does not burn the code: the right one still cancels.
    response = confirm(client, challenge["request_id"], challenge["demo_code"])
    assert response.status_code == 200
    assert store().get(subscription) is None


def test_expired_code_is_rejected_and_changes_nothing(client: TestClient) -> None:
    subscription = subscribe(client, "TET", "email", "citizen@example.org")
    challenge = request_code(client, "TET", "email", "citizen@example.org")

    pending = next(iter(get_container().verification._items.values()))
    pending.expires_at = datetime.now(UTC) - timedelta(seconds=1)

    response = confirm(client, challenge["request_id"], challenge["demo_code"])
    assert response.status_code == 400
    assert store().get(subscription) is not None


def test_unknown_request_is_rejected_like_a_wrong_code(client: TestClient) -> None:
    response = confirm(client, "00000000-0000-0000-0000-000000000000", "123456")
    assert response.status_code == 400
    assert "incorrect" in response.json()["detail"]


def test_code_is_single_use(client: TestClient) -> None:
    subscribe(client, "TET", "email", "citizen@example.org")
    challenge = request_code(client, "TET", "email", "citizen@example.org")

    assert confirm(client, challenge["request_id"], challenge["demo_code"]).status_code == 200
    assert confirm(client, challenge["request_id"], challenge["demo_code"]).status_code == 400


def test_attempts_are_limited(client: TestClient) -> None:
    subscription = subscribe(client, "TET", "email", "citizen@example.org")
    challenge = request_code(client, "TET", "email", "citizen@example.org")
    bad = wrong_code(challenge["demo_code"])

    for _ in range(5):
        assert confirm(client, challenge["request_id"], bad).status_code == 400
    # The request is dropped after five failures: even the right code now fails.
    assert confirm(client, challenge["request_id"], challenge["demo_code"]).status_code == 400
    assert store().get(subscription) is not None


def test_challenge_does_not_reveal_whether_a_subscription_exists(client: TestClient) -> None:
    subscribe(client, "TET", "email", "citizen@example.org")

    known = request_code(client, "TET", "email", "citizen@example.org")
    unknown = request_code(client, "TET", "email", "nobody@example.org")

    assert set(known) == set(unknown)
    for key in ("channel", "expires_in_seconds", "delivery"):
        assert known[key] == unknown[key]

    result = confirm(client, unknown["request_id"], unknown["demo_code"])
    assert result.status_code == 200
    assert result.json()["cancelled"] == 0

    # A verified contact that matches nothing cancels nothing.
    assert store().count() == 1


def test_verification_store_expires_codes() -> None:
    verification = VerificationStore(ttl_seconds=60, max_attempts=1)
    request_id, code = verification.issue("TET", "email", "citizen@example.org")
    assert verification.verify(request_id, "000000" if code != "000000" else "111111") is None
    assert verification.verify(request_id, code) is None  # attempt exhausted

    request_id, code = verification.issue("TET", "email", "citizen@example.org")
    challenge = verification._items[request_id]
    challenge.expires_at = datetime.now(UTC) - timedelta(seconds=1)
    assert verification.verify(request_id, code) is None


def test_normalize_contact() -> None:
    assert normalize_contact("email", "  Citizen@Example.ORG ") == "citizen@example.org"
    assert normalize_contact("sms", "+212 6 00 00 00 00") == normalize_contact("sms", "0600000000")
    assert normalize_contact("sms", "0600000000") != normalize_contact("sms", "0611111111")
