from collections.abc import Iterator

import pytest
from fastapi.testclient import TestClient

from app.ai.embedder import DIMENSION, HashingEmbedder, cosine
from app.config import get_settings
from app.container import reset_container
from app.main import app


@pytest.fixture()
def client(monkeypatch: pytest.MonkeyPatch) -> Iterator[TestClient]:
    # Keep tests offline and hermetic even when a local .env enables Groq or PostgreSQL.
    monkeypatch.setenv("AI_PROVIDER", "local-fallback")
    monkeypatch.delenv("GROQ_API_KEY", raising=False)
    monkeypatch.setenv("DATABASE_URL", "")
    get_settings.cache_clear()
    reset_container()
    with TestClient(app) as test_client:
        yield test_client
    reset_container()
    get_settings.cache_clear()


def create_subscription(
    client: TestClient,
    province_code: str = "TET",
    language: str = "fr",
    channel: str = "sms",
    destination: str = "+212600000000",
) -> str:
    response = client.post(
        "/api/v1/citizen/subscriptions",
        json={
            "language": language,
            "province_code": province_code,
            "channel": channel,
            "destination": destination,
        },
    )
    assert response.status_code == 201
    return response.json()["subscription_id"]


def test_health_ready_info(client: TestClient) -> None:
    assert client.get("/health").json()["status"] == "UP"
    assert client.get("/ready").json()["status"] == "READY"
    assert client.get("/info").json()["service"] == "ms-citizen-multilingual"


def test_openapi_exposes_citizen_contract(client: TestClient) -> None:
    paths = client.get("/openapi.json").json()["paths"]
    for path in (
        "/api/v1/citizen/pharmacies",
        "/api/v1/citizen/alerts",
        "/api/v1/citizen/subscriptions",
        "/api/v1/citizen/subscriptions/{subscription_id}",
        "/api/v1/citizen/channels/sms",
        "/api/v1/citizen/channels/notifications",
        "/api/v1/citizen/assistant/chat",
        "/api/v1/citizen/assistant/sources",
    ):
        assert path in paths


def test_public_catalogs_stay_empty_until_adapters_land(client: TestClient) -> None:
    assert client.get("/api/v1/citizen/pharmacies").json() == []
    assert client.get("/api/v1/citizen/alerts").json() == []
    assert client.get("/api/v1/citizen/medications", params={"query": "para"}).json() == []


def test_assistant_blocks_medical_questions(client: TestClient) -> None:
    response = client.post(
        "/api/v1/citizen/assistant/chat",
        json={"message": "Peux-tu me diagnostiquer et me donner un dosage ?", "language": "fr"},
    ).json()
    assert response["safety_notice"] is True
    assert response["provider"] == "safety-guard"
    assert response["sources"] == []


def test_assistant_answers_from_approved_sources(client: TestClient) -> None:
    response = client.post(
        "/api/v1/citizen/assistant/chat",
        json={"message": "Quelles langues propose le portail citoyen ?", "language": "fr"},
    ).json()
    assert response["grounded"] is True
    assert response["provider"] == "local-fallback"
    assert response["sources"]
    document_ids = {source["document_id"] for source in response["sources"]}
    assert document_ids <= {"site-capabilities", "chatbot-scope", "endpoint-catalog"}


def test_assistant_refuses_out_of_scope_questions(client: TestClient) -> None:
    response = client.post(
        "/api/v1/citizen/assistant/chat",
        json={"message": "Quel temps fera-t-il demain à Oslo pour un match de hockey ?", "language": "fr"},
    ).json()
    assert response["provider"] == "rag-refusal"
    assert response["sources"] == []


def test_assistant_handles_greetings_instead_of_refusing(client: TestClient) -> None:
    greeting = client.post(
        "/api/v1/citizen/assistant/chat",
        json={"message": "hy", "language": "fr"},
    ).json()
    assert greeting["provider"] == "small-talk"
    assert greeting["sources"] == []
    assert "Smart Health Nation" in greeting["message"]

    thanks = client.post(
        "/api/v1/citizen/assistant/chat",
        json={"message": "merci", "language": "fr"},
    ).json()
    assert thanks["provider"] == "small-talk"

    darija = client.post(
        "/api/v1/citizen/assistant/chat",
        json={"message": "salam", "language": "darija"},
    ).json()
    assert darija["provider"] == "small-talk"
    assert "Smart Health Nation" in darija["message"]


def test_assistant_replies_in_the_message_language(client: TestClient) -> None:
    response = client.post(
        "/api/v1/citizen/assistant/chat",
        json={"message": "سلام", "language": "fr"},
    ).json()
    assert response["provider"] == "small-talk"
    assert "مرحبا" in response["message"]


def test_assistant_uses_history_to_resolve_follow_up(client: TestClient) -> None:
    response = client.post(
        "/api/v1/citizen/assistant/chat",
        json={
            "message": "et à Martil ?",
            "language": "fr",
            "history": [
                {"role": "user", "text": "Quelles pharmacies sont ouvertes à Tétouan ?"},
                {"role": "assistant", "text": "Voici les pharmacies de garde à Tétouan."},
            ],
        },
    ).json()
    assert response["provider"] == "local-fallback"
    assert response["sources"]


def test_assistant_asks_to_reformulate_unintelligible_message(client: TestClient) -> None:
    response = client.post(
        "/api/v1/citizen/assistant/chat",
        json={"message": "jjkvbkl", "language": "fr"},
    ).json()
    assert response["provider"] == "clarify"
    assert "reformuler" in response["message"]
    assert response["sources"] == []


def test_offline_assistant_reports_simulated_sms_channel(client: TestClient) -> None:
    response = client.post(
        "/api/v1/citizen/assistant/chat",
        json={"message": "Comment s'abonner aux alertes et recevoir un SMS ?", "language": "fr"},
    ).json()
    assert response["provider"] == "local-fallback"
    assert "SMS" in response["message"]
    assert "simul" in response["message"].lower()


def test_offline_assistant_reports_postgresql_capability(client: TestClient) -> None:
    response = client.post(
        "/api/v1/citizen/assistant/chat",
        json={"message": "Est-ce que PostgreSQL et pgvector sont disponibles ?", "language": "fr"},
    ).json()
    assert "PostgreSQL" in response["message"]
    assert "pgvector" in response["message"]


def test_sources_list_excludes_design_documents(client: TestClient) -> None:
    documents = client.get("/api/v1/citizen/assistant/sources").json()
    assert documents
    statuses = {document["status"] for document in documents}
    assert statuses == {"APPROVED_CANDIDATE"}
    for document in documents:
        assert document["chunk_count"] > 0


def test_subscription_lifecycle(client: TestClient) -> None:
    subscription_id = create_subscription(client)
    assert client.delete(f"/api/v1/citizen/subscriptions/{subscription_id}").status_code == 204
    assert client.delete(f"/api/v1/citizen/subscriptions/{subscription_id}").status_code == 404


def test_sms_channel_is_simulated_and_hides_destination(client: TestClient) -> None:
    payload = {"destination": "+212612345678", "message": "Alerte test Tétouan"}
    response = client.post("/api/v1/citizen/channels/sms", json=payload)
    assert response.status_code == 201
    body = response.json()
    assert body["status"] == "SIMULATED"
    assert body["channel"] == "sms"
    assert body["message"] == payload["message"]
    assert "+212612345678" not in str(body)


def test_notifications_dispatch_to_matching_subscriptions(client: TestClient) -> None:
    french_id = create_subscription(client, province_code="TET", language="fr")
    create_subscription(client, province_code="TET", language="ar")
    create_subscription(client, province_code="RAB", language="fr")

    alert = {
        "alert_id": "alert-heat-2026",
        "province_code": "TET",
        "title": "Vague de chaleur",
        "message": "Hydratez-vous entre 11h et 17h.",
    }

    filtered = client.post(
        "/api/v1/citizen/channels/notifications",
        json={**alert, "language": "fr"},
    ).json()
    assert len(filtered) == 1
    assert filtered[0]["subscription_id"] == french_id
    assert filtered[0]["status"] == "SIMULATED"
    assert filtered[0]["alert_id"] == "alert-heat-2026"

    all_languages = client.post(
        "/api/v1/citizen/channels/notifications", json=alert
    ).json()
    assert len(all_languages) == 2


def test_sms_message_is_limited_to_160_characters(client: TestClient) -> None:
    response = client.post(
        "/api/v1/citizen/channels/sms",
        json={"destination": "+212600000000", "message": "x" * 161},
    )
    assert response.status_code == 422


def test_hashing_embedder_is_deterministic_and_normalized() -> None:
    embedder = HashingEmbedder()
    first = embedder.embed("Pharmacies de garde à Tétouan")
    second = embedder.embed("Pharmacies de garde à Tétouan")
    assert first == second
    assert len(first) == DIMENSION
    assert cosine(first, first) == pytest.approx(1.0)
