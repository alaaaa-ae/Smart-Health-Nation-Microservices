from collections.abc import Iterator
from types import SimpleNamespace

import pytest
from fastapi.testclient import TestClient

from app.ai.embedder import DIMENSION, HashingEmbedder, cosine
from app.ai.understanding import looks_like_darija_latin
from app.config import get_settings
from app.container import get_container, reset_container
from app.main import app


@pytest.fixture()
def client(monkeypatch: pytest.MonkeyPatch) -> Iterator[TestClient]:
    # Keep tests offline and hermetic even when a local .env enables Groq or PostgreSQL.
    monkeypatch.setenv("AI_PROVIDER", "local-fallback")
    monkeypatch.delenv("GROQ_API_KEY", raising=False)
    monkeypatch.setenv("DATABASE_URL", "")
    monkeypatch.setenv("EMBEDDING_PROVIDER", "hashing")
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
    token: str | None = None,
) -> str:
    headers = {"X-Citizen-Token": token} if token else None
    response = client.post(
        "/api/v1/citizen/subscriptions",
        json={
            "language": language,
            "province_code": province_code,
            "channel": channel,
            "destination": destination,
        },
        headers=headers,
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
        "/api/v1/citizen/pharmacy-integration-requests",
        "/api/v1/citizen/pharmacy-integration-requests/referentials",
        "/api/v1/citizen/alerts",
        "/api/v1/citizen/subscriptions",
        "/api/v1/citizen/subscriptions/{subscription_id}",
        "/api/v1/citizen/subscriptions/unsubscribe",
        "/api/v1/citizen/subscriptions/unsubscribe/confirm",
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


def pharmacy_application_payload(external_id: str = "7b9c1b55-1a78-4e0a-a1ee-fd0f9a332001") -> dict:
    return {
        "externalRequestId": external_id,
        "formLanguage": "fr",
        "applicant": {
            "nom": "Exemple",
            "prenom": "Nadia",
            "email": "nadia@example.ma",
            "telephone": "+212600000000",
            "qualite": "PHARMACIEN_RESPONSABLE",
        },
        "pharmacy": {
            "name": "Pharmacie Exemple",
            "address": "12 rue Exemple",
            "regionCode": "RABAT_SALE_KENITRA",
            "provinceCode": "RABAT",
            "communeCode": "RABAT",
            "phone": "+212500000000",
            "latitude": 34.02,
            "longitude": -6.84,
            "authorizationNumber": None,
        },
        "responsiblePharmacist": {
            "nom": "Exemple",
            "prenom": "Nadia",
            "cin": "AB123456",
            "email": "nadia@example.ma",
            "telephone": "+212600000000",
        },
        "documents": [],
        "consent": True,
    }


def test_pharmacy_application_is_stored_and_idempotent(client: TestClient) -> None:
    payload = pharmacy_application_payload()
    first = client.post("/api/v1/citizen/pharmacy-integration-requests", json=payload)
    assert first.status_code == 202
    assert first.json()["status"] == "RECEIVED"

    replay = client.post("/api/v1/citizen/pharmacy-integration-requests", json=payload)
    assert replay.status_code == 202
    assert replay.json()["externalRequestId"] == payload["externalRequestId"]
    assert replay.json()["status"] == "RECEIVED"


def test_pharmacy_application_requires_explicit_consent(client: TestClient) -> None:
    payload = pharmacy_application_payload("7b9c1b55-1a78-4e0a-a1ee-fd0f9a332002")
    payload["consent"] = False
    response = client.post("/api/v1/citizen/pharmacy-integration-requests", json=payload)
    assert response.status_code == 422


def test_pharmacy_application_referentials_are_nested(client: TestClient) -> None:
    response = client.get("/api/v1/citizen/pharmacy-integration-requests/referentials")
    assert response.status_code == 200
    assert response.json()[0]["provinces"][0]["communes"]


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
    approved = {
        document["document_id"]
        for document in client.get("/api/v1/citizen/assistant/sources").json()
    }
    document_ids = {source["document_id"] for source in response["sources"]}
    assert document_ids <= approved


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
        json={
            "message": "Le canal SMS envoie-t-il réellement les messages après un abonnement ?",
            "language": "fr",
        },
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
    subscription_id = create_subscription(client, token="citizen-a")
    headers = {"X-Citizen-Token": "citizen-a"}
    assert (
        client.delete(
            f"/api/v1/citizen/subscriptions/{subscription_id}", headers=headers
        ).status_code
        == 204
    )
    assert (
        client.delete(
            f"/api/v1/citizen/subscriptions/{subscription_id}", headers=headers
        ).status_code
        == 404
    )


def test_delete_subscription_is_scoped_to_its_owner(client: TestClient) -> None:
    a = create_subscription(client, token="citizen-a", channel="web", destination="Tétouan")
    b = create_subscription(client, token="citizen-b", channel="web", destination="Tétouan")
    headers_a = {"X-Citizen-Token": "citizen-a"}
    headers_b = {"X-Citizen-Token": "citizen-b"}
    delete_url = "/api/v1/citizen/subscriptions/{}"

    # No token: the caller cannot be identified, so nothing is deleted.
    assert client.delete(delete_url.format(a)).status_code == 400
    # Another citizen's id answers like an unknown id: no existence leak.
    assert client.delete(delete_url.format(a), headers=headers_b).status_code == 404
    assert client.delete(delete_url.format("00000000-0000-0000-0000-000000000000"), headers=headers_a).status_code == 404
    # A's subscription survived both attempts.
    a_list = client.get("/api/v1/citizen/subscriptions", headers=headers_a).json()
    assert {item["subscription_id"] for item in a_list} == {a}

    # Each citizen can delete their own subscription.
    assert client.delete(delete_url.format(a), headers=headers_a).status_code == 204
    assert client.delete(delete_url.format(b), headers=headers_b).status_code == 204
    # A second delete of the same id is a 404 for the owner too.
    assert client.delete(delete_url.format(a), headers=headers_a).status_code == 404
    assert client.get("/api/v1/citizen/subscriptions", headers=headers_a).json() == []
    assert client.get("/api/v1/citizen/subscriptions", headers=headers_b).json() == []

    # After A's unsubscribe, a new simulated alert for the zone must not
    # recreate an event for that subscription (B deleted theirs too).
    events = client.post(
        "/api/v1/citizen/channels/notifications",
        json={
            "alert_id": "alert-after-unsubscribe",
            "province_code": "TET",
            "title": "Vague de chaleur",
        },
    ).json()
    assert events == []
    assert (
        client.get(
            "/api/v1/citizen/notifications", headers=headers_a
        ).json()
        == []
    )


def test_delete_subscription_refuses_an_anonymous_subscription(client: TestClient) -> None:
    # Created without a token, the record has no owner: no token can match it.
    anonymous = create_subscription(client)
    assert (
        client.delete(
            f"/api/v1/citizen/subscriptions/{anonymous}",
            headers={"X-Citizen-Token": "citizen-a"},
        ).status_code
        == 404
    )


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
    french_id = create_subscription(
        client, province_code="TET", language="fr", channel="web", destination="Tétouan"
    )
    create_subscription(
        client, province_code="TET", language="ar", channel="web", destination="Tétouan"
    )
    create_subscription(
        client, province_code="RAB", language="fr", channel="web", destination="Rabat"
    )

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


def test_every_channel_is_active_at_creation(client: TestClient) -> None:
    web = client.post(
        "/api/v1/citizen/subscriptions",
        json={
            "language": "darija",
            "province_code": "TET",
            "channel": "web",
            "destination": "Tétouan",
        },
    ).json()
    assert web["status"] == "ACTIVE"

    sms = client.post(
        "/api/v1/citizen/subscriptions",
        json={
            "language": "darija",
            "province_code": "TET",
            "channel": "sms",
            "destination": "+212600000000",
        },
    ).json()
    assert sms["status"] == "ACTIVE"


def test_dispatch_serves_every_channel_of_the_zone(client: TestClient) -> None:
    web_id = create_subscription(
        client,
        token="citizen-a",
        province_code="TET",
        channel="web",
        destination="Tétouan",
    )
    sms_id = create_subscription(
        client,
        token="citizen-b",
        province_code="TET",
        channel="sms",
        destination="+212600000000",
    )

    events = client.post(
        "/api/v1/citizen/channels/notifications",
        json={"alert_id": "alert-all-channels", "province_code": "TET", "title": "Test"},
    ).json()

    # Both channels are active at creation and served for their province.
    assert {event["subscription_id"] for event in events} == {web_id, sms_id}
    assert {event["channel"] for event in events} == {"web", "sms"}
    assert {event["status"] for event in events} == {"SIMULATED"}

    for token in ("citizen-a", "citizen-b"):
        assert (
            len(
                client.get(
                    "/api/v1/citizen/notifications",
                    headers={"X-Citizen-Token": token},
                ).json()
            )
            == 1
        )


def test_sms_and_email_are_active_and_receive_events(client: TestClient) -> None:
    sms = create_subscription(
        client, token="citizen-sms", channel="sms", destination="+212600000001"
    )
    email = create_subscription(
        client, token="citizen-email", channel="email", destination="synthetic@example.test"
    )
    for subscription_id, token in ((sms, "citizen-sms"), (email, "citizen-email")):
        listed = client.get(
            "/api/v1/citizen/subscriptions", headers={"X-Citizen-Token": token}
        ).json()
        assert [item["subscription_id"] for item in listed] == [subscription_id]
        assert listed[0]["status"] == "ACTIVE"

    events = client.post(
        "/api/v1/citizen/channels/notifications",
        json={"alert_id": "alert-sms-email-flow", "province_code": "TET", "title": "Test"},
    ).json()
    assert {event["subscription_id"] for event in events} == {sms, email}
    assert {event["channel"] for event in events} == {"sms", "email"}
    for token in ("citizen-sms", "citizen-email"):
        assert (
            len(
                client.get(
                    "/api/v1/citizen/notifications", headers={"X-Citizen-Token": token}
                ).json()
            )
            == 1
        )


def test_active_sms_and_email_receive_simulated_events_without_duplicates(
    client: TestClient,
) -> None:
    sms = create_subscription(
        client, token="citizen-sms", channel="sms", destination="+212600000001"
    )
    email = create_subscription(
        client, token="citizen-email", channel="email", destination="synthetic@example.test"
    )

    alert = {
        "alert_id": "alert-sms-email-active",
        "province_code": "TET",
        "title": "Vague de chaleur",
        "message": "Hydratez-vous.",
    }
    first = client.post("/api/v1/citizen/channels/notifications", json=alert).json()
    by_subscription = {event["subscription_id"]: event for event in first}
    assert set(by_subscription) == {sms, email}
    assert by_subscription[sms]["channel"] == "sms"
    assert by_subscription[email]["channel"] == "email"
    assert {event["status"] for event in first} == {"SIMULATED"}

    replay = client.post("/api/v1/citizen/channels/notifications", json=alert).json()
    assert {event["event_id"] for event in replay} == {
        event["event_id"] for event in first
    }
    for token in ("citizen-sms", "citizen-email"):
        assert (
            len(
                client.get(
                    "/api/v1/citizen/notifications",
                    headers={"X-Citizen-Token": token},
                ).json()
            )
            == 1
        )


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


def test_assistant_does_not_promise_unimplemented_features(client: TestClient) -> None:
    greeting = client.post(
        "/api/v1/citizen/assistant/chat",
        json={"message": "bonjour", "language": "fr"},
    ).json()
    assert greeting["provider"] == "small-talk"
    assert "pharmacie" not in greeting["message"].lower()
    assert "abonner" in greeting["message"].lower()

    refusal = client.post(
        "/api/v1/citizen/assistant/chat",
        json={"message": "Quel temps fera-t-il demain à Oslo pour un match de hockey ?", "language": "fr"},
    ).json()
    assert refusal["provider"] == "rag-refusal"
    assert "pharmacie" not in refusal["message"].lower()


def test_assistant_redacts_personal_data_before_answering(client: TestClient) -> None:
    response = client.post(
        "/api/v1/citizen/assistant/chat",
        json={
            "message": "Comment s'abonner aux alertes ? Mon numéro est le 0612345678.",
            "language": "fr",
        },
    ).json()
    assert "0612345678" not in response["message"]


def test_provider_receives_redacted_question_and_history(
    client: TestClient, monkeypatch: pytest.MonkeyPatch
) -> None:
    captured: dict[str, object] = {}

    class SpyProvider:
        name = "spy"

        def generate(self, question, passages, language, history=None):
            captured["question"] = question
            captured["history"] = history
            return "réponse"

    monkeypatch.setattr(get_container().assistant, "_provider", SpyProvider())
    response = client.post(
        "/api/v1/citizen/assistant/chat",
        json={
            "message": "Comment s'abonner aux alertes ? 0612345678",
            "language": "fr",
            "history": [{"role": "user", "text": "Mon email est amine@example.ma"}],
        },
    ).json()

    assert response["provider"] == "spy"
    assert "[TEL]" in captured["question"]
    assert "0612345678" not in captured["question"]
    assert captured["history"] == [("user", "Mon email est [EMAIL]")]


def test_unsafe_provider_answer_is_replaced_by_the_safety_message(
    client: TestClient, monkeypatch: pytest.MonkeyPatch
) -> None:
    class LeakyProvider:
        name = "leaky"

        def generate(self, question, passages, language, history=None):
            return "La posologie est de 500 mg toutes les six heures."

    monkeypatch.setattr(get_container().assistant, "_provider", LeakyProvider())
    response = client.post(
        "/api/v1/citizen/assistant/chat",
        json={"message": "Comment s'abonner aux alertes ?", "language": "fr"},
    ).json()

    assert response["provider"] == "safety-guard"
    assert "500 mg" not in response["message"]
    assert response["sources"] == []


def test_empty_provider_completion_falls_back_to_the_local_answer(
    client: TestClient, monkeypatch: pytest.MonkeyPatch
) -> None:
    # A reasoning model can spend every token on its reasoning and return an
    # empty string. That is a provider failure, not an answer: the citizen must
    # still get the extractive answer over the retrieved passages.
    class EmptyProvider:
        name = "groq"

        def generate(self, question, passages, language, history=None):
            return ""

    monkeypatch.setattr(get_container().assistant, "_provider", EmptyProvider())
    response = client.post(
        "/api/v1/citizen/assistant/chat",
        json={"message": "Comment s'abonner aux alertes ?", "language": "fr"},
    ).json()

    assert response["provider"] == "local-fallback"
    assert response["grounded"] is True
    assert response["message"].strip()
    assert "abonn" in response["message"].lower()


def test_rate_limited_groq_falls_back_locally_with_a_single_call(
    client: TestClient, monkeypatch: pytest.MonkeyPatch
) -> None:
    # A free-tier quota answers HTTP 429. The citizen must still get the local
    # extractive answer, and the request must not keep retrying Groq: one call
    # per message, then the fallback.
    from urllib.error import HTTPError

    calls = {"count": 0}

    class RateLimitedProvider:
        name = "groq"

        def generate(self, question, passages, language, history=None):
            calls["count"] += 1
            raise HTTPError(
                "https://api.groq.com/openai/v1/chat/completions",
                429,
                "Too Many Requests",
                None,
                None,
            )

    monkeypatch.setattr(get_container().assistant, "_provider", RateLimitedProvider())
    response = client.post(
        "/api/v1/citizen/assistant/chat",
        json={"message": "Comment s'abonner aux alertes ?", "language": "fr"},
    ).json()

    assert response["provider"] == "local-fallback"
    assert response["grounded"] is True
    assert response["message"].strip()
    assert "abonn" in response["message"].lower()
    assert calls["count"] == 1


def test_truncated_groq_answer_falls_back_locally_with_a_single_call(
    client: TestClient, monkeypatch: pytest.MonkeyPatch
) -> None:
    # finish_reason="length" means the text may end mid-sentence: the service
    # must drop it and answer once from the local extractive fallback.
    from app.ai.groq import GroqTruncatedResponse

    calls = {"count": 0}

    class TruncatedProvider:
        name = "groq"

        def generate(self, question, passages, language, history=None):
            calls["count"] += 1
            raise GroqTruncatedResponse("finish_reason=length")

    monkeypatch.setattr(get_container().assistant, "_provider", TruncatedProvider())
    response = client.post(
        "/api/v1/citizen/assistant/chat",
        json={"message": "Comment s'abonner aux alertes ?", "language": "fr"},
    ).json()

    assert response["provider"] == "local-fallback"
    assert response["grounded"] is True
    assert response["message"].strip()
    assert "abonn" in response["message"].lower()
    assert calls["count"] == 1


def test_groq_length_stop_is_treated_as_a_failed_generation(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    # gpt-oss-120b bills its hidden reasoning against max_tokens: a "length"
    # stop can return a partial sentence. The adapter must refuse it so the
    # service answers once from the local extractive fallback.
    import json as jsonlib

    from app.ai import groq

    class FakeResponse:
        def read(self) -> bytes:
            return jsonlib.dumps(
                {
                    "choices": [
                        {
                            "message": {"content": "L portail huwa site 3omomi li kay3"},
                            "finish_reason": "length",
                        }
                    ]
                }
            ).encode("utf-8")

        def __enter__(self):
            return self

        def __exit__(self, *exc_info) -> bool:
            return False

    monkeypatch.setattr(groq.request, "urlopen", lambda *args, **kwargs: FakeResponse())
    provider = groq.GroqProvider("test-key", "openai/gpt-oss-120b")

    with pytest.raises(groq.GroqTruncatedResponse):
        provider.generate("chno kayn f had l portail ?", ["passage"], "darija-latin")


def test_groq_complete_answer_is_still_returned(monkeypatch: pytest.MonkeyPatch) -> None:
    import json as jsonlib

    from app.ai import groq

    class FakeResponse:
        def read(self) -> bytes:
            return jsonlib.dumps(
                {
                    "choices": [
                        {
                            "message": {"content": "Réponse complète."},
                            "finish_reason": "stop",
                        }
                    ]
                }
            ).encode("utf-8")

        def __enter__(self):
            return self

        def __exit__(self, *exc_info) -> bool:
            return False

    monkeypatch.setattr(groq.request, "urlopen", lambda *args, **kwargs: FakeResponse())
    provider = groq.GroqProvider("test-key", "openai/gpt-oss-120b")

    assert provider.generate("question", ["passage"], "fr") == "Réponse complète."


def test_darija_written_in_latin_letters_is_detected(client: TestClient) -> None:
    """A Latin-letter Darija question is answered in Latin-letter Darija."""
    response = client.post(
        "/api/v1/citizen/assistant/chat",
        json={"message": "wach kayn chi haja jdida f l portail ?", "language": "fr"},
    ).json()

    answer = response["message"]
    assert not any("\u0600" <= char <= "\u06ff" for char in answer)
    assert looks_like_darija_latin(answer)


def test_french_message_with_digits_is_not_taken_for_darija(client: TestClient) -> None:
    response = client.post(
        "/api/v1/citizen/assistant/chat",
        json={"message": "Comment s'abonner aux alertes ?", "language": "fr"},
    ).json()

    assert response["provider"] == "local-fallback"


def test_public_endpoints_read_the_sentinel_adapter(
    client: TestClient, monkeypatch: pytest.MonkeyPatch
) -> None:
    class FakeSentinel:
        def pharmacies(self, province_code=None, medication_id=None, on_duty=False):
            return [
                {
                    "pharmacy_id": "ph-1",
                    "name": "Pharmacie Al Amal",
                    "address": "Rue 1",
                    "province_code": province_code or "TET",
                    "is_on_duty": on_duty,
                }
            ]

        def medications(self, query):
            return [{"medication_id": "med-1", "display_name": "Paracétamol"}]

        def alerts(self, language=None, province_code=None):
            return [
                {
                    "alert_id": "al-1",
                    "title": "Rupture",
                    "message": "Message validé",
                    "language": language or "fr",
                    "severity": "HIGH",
                    "published_at": "2026-12-01T10:00:00Z",
                }
            ]

    monkeypatch.setattr(
        "app.routers.get_container", lambda: SimpleNamespace(sentinel=FakeSentinel())
    )

    pharmacies = client.get(
        "/api/v1/citizen/pharmacies", params={"province_code": "TET", "on_duty": True}
    ).json()
    assert pharmacies[0]["pharmacy_id"] == "ph-1"
    assert pharmacies[0]["is_on_duty"] is True

    medications = client.get("/api/v1/citizen/medications", params={"query": "para"}).json()
    assert medications[0]["display_name"] == "Paracétamol"

    alerts = client.get("/api/v1/citizen/alerts", params={"language": "fr"}).json()
    assert alerts[0]["alert_id"] == "al-1"
    assert alerts[0]["language"] == "fr"


def test_zone_catalog_supports_the_subscription_form(client: TestClient) -> None:
    zones = client.get("/api/v1/citizen/zones").json()
    codes = {zone["code"] for zone in zones}
    assert {"TET", "RAB"} <= codes
    tet = next(zone for zone in zones if zone["code"] == "TET")
    assert tet["names"]["fr"] == "Tétouan"
    # Every offered zone carries the four portal languages.
    assert {"fr", "ar", "darija", "zgh"} <= set(tet["names"])


def test_subscriptions_are_scoped_to_the_calling_citizen(client: TestClient) -> None:
    a1 = create_subscription(client, token="citizen-a")
    a2 = create_subscription(
        client, token="citizen-a", channel="web", destination="Tétouan"
    )
    b1 = create_subscription(client, token="citizen-b")

    a_list = client.get(
        "/api/v1/citizen/subscriptions", headers={"X-Citizen-Token": "citizen-a"}
    ).json()
    assert {item["subscription_id"] for item in a_list} == {a1, a2}
    statuses = {item["subscription_id"]: item["status"] for item in a_list}
    # Every channel is active immediately: consent is recorded at creation and
    # the sends are simulated.
    assert statuses == {a1: "ACTIVE", a2: "ACTIVE"}

    b_list = client.get(
        "/api/v1/citizen/subscriptions", headers={"X-Citizen-Token": "citizen-b"}
    ).json()
    assert {item["subscription_id"] for item in b_list} == {b1}

    # Without a token the citizen cannot be identified: refuse rather than leak.
    assert client.get("/api/v1/citizen/subscriptions").status_code == 400


def test_notifications_are_scoped_per_citizen_and_idempotent(client: TestClient) -> None:
    a = create_subscription(
        client, token="citizen-a", channel="web", destination="Tétouan"
    )
    b = create_subscription(
        client, token="citizen-b", channel="web", destination="Tétouan"
    )
    alert = {
        "alert_id": "alert-heat",
        "province_code": "TET",
        "title": "Vague de chaleur",
        "message": "Hydratez-vous.",
    }

    first = client.post("/api/v1/citizen/channels/notifications", json=alert).json()
    assert len(first) == 2

    # Replaying the same validated alert must not create a second event.
    replay = client.post("/api/v1/citizen/channels/notifications", json=alert).json()
    assert {event["event_id"] for event in replay} == {
        event["event_id"] for event in first
    }

    a_events = client.get(
        "/api/v1/citizen/notifications", headers={"X-Citizen-Token": "citizen-a"}
    ).json()
    assert len(a_events) == 1
    assert a_events[0]["subscription_id"] == a
    assert a_events[0]["alert_id"] == "alert-heat"
    assert a_events[0]["channel"] == "web"
    assert a_events[0]["status"] == "SIMULATED"

    b_events = client.get(
        "/api/v1/citizen/notifications", headers={"X-Citizen-Token": "citizen-b"}
    ).json()
    assert {event["subscription_id"] for event in b_events} == {b}

    assert client.get("/api/v1/citizen/notifications").status_code == 400


def test_alert_for_another_zone_creates_no_notification(client: TestClient) -> None:
    create_subscription(
        client, token="citizen-a", province_code="TET", channel="web",
        destination="Tétouan",
    )
    other = client.post(
        "/api/v1/citizen/channels/notifications",
        json={"alert_id": "alert-rabat", "province_code": "RAB", "title": "Rabat"},
    ).json()
    assert other == []
    events = client.get(
        "/api/v1/citizen/notifications", headers={"X-Citizen-Token": "citizen-a"}
    ).json()
    assert events == []


def test_unsubscribed_citizen_receives_no_new_notification(client: TestClient) -> None:
    subscription_id = create_subscription(
        client, token="citizen-a", channel="web", destination="Tétouan"
    )
    assert (
        client.delete(
            f"/api/v1/citizen/subscriptions/{subscription_id}",
            headers={"X-Citizen-Token": "citizen-a"},
        ).status_code
        == 204
    )

    # A new validated alert after the unsubscribe produces nothing for them.
    events = client.post(
        "/api/v1/citizen/channels/notifications",
        json={"alert_id": "alert-heat", "province_code": "TET", "title": "Chaleur"},
    ).json()
    assert events == []
    assert (
        client.get(
            "/api/v1/citizen/notifications", headers={"X-Citizen-Token": "citizen-a"}
        ).json()
        == []
    )


def test_assistant_points_to_the_subscription_form(client: TestClient) -> None:
    response = client.post(
        "/api/v1/citizen/assistant/chat",
        json={"message": "kifach ntchtrk f tanbihat", "language": "darija"},
    ).json()
    assert response["provider"] == "local-fallback"
    assert response["action"] == "open_subscriptions"
    assert response["sources"]


def test_assistant_greets_without_generic_sources(client: TestClient) -> None:
    response = client.post(
        "/api/v1/citizen/assistant/chat",
        json={"message": "salam akhuya", "language": "darija"},
    ).json()
    assert response["provider"] == "small-talk"
    assert response["sources"] == []
    assert response["message"].strip()


def test_isolated_ah_gets_a_readable_follow_up(client: TestClient) -> None:
    response = client.post(
        "/api/v1/citizen/assistant/chat",
        json={"message": "ah", "language": "fr"},
    ).json()
    assert response["provider"] == "clarify"
    assert response["sources"] == []
    assert response["message"].strip()
