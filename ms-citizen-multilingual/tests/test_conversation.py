"""End-to-end citizen conversations across the seven indexed subjects.

These tests run the real endpoint with the offline provider: they describe what
the assistant does today, including the clarifications and the refusals.
"""

import re
from collections.abc import Iterator

import pytest
from fastapi.testclient import TestClient

from app.ai.understanding import looks_like_darija_latin
from app.config import get_settings
from app.container import reset_container
from app.main import app

ARABIC_RE = re.compile(r"[\u0600-\u06ff]")
TIFINAGH_RE = re.compile(r"[\u2d30-\u2d7f]")

ANSWER_PROVIDERS = {"local-fallback", "groq", "small-talk"}


@pytest.fixture()
def client(monkeypatch: pytest.MonkeyPatch) -> Iterator[TestClient]:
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


def chat(
    client: TestClient,
    message: str,
    language: str = "fr",
    history: list[dict] | None = None,
    pending: str | None = None,
) -> dict:
    response = client.post(
        "/api/v1/citizen/assistant/chat",
        json={
            "message": message,
            "language": language,
            "history": history or [],
            "pending": pending,
        },
    )
    assert response.status_code == 200
    return response.json()


def source_ids(payload: dict) -> set[str]:
    return {source["document_id"] for source in payload["sources"]}


# --- Ambiguous alerts request -------------------------------------------------

@pytest.mark.parametrize(
    "message,language,consult,suscribe",
    [
        # A darija message keeps darija even when the interface is French, and a
        # Latin-letter question gets a Latin-letter question back. The reply
        # follows the message, not the portal language: Arabic-script Darija
        # gets the Darija question even under an Arabic interface.
        ("brit n3raf tanbihat", "fr", "tchof", "tchtrek"),
        ("brit n3raf les alertes", "fr", "tchof", "tchtrek"),
        ("بغيت نعرف التنبيهات", "ar", "تشوف", "تشترك"),
        ("شنو التنبيهات؟", "darija", "تشوف", "تشترك"),
    ],
)
def test_ambiguous_alerts_question_asks_read_or_subscribe(
    client: TestClient, message: str, language: str, consult: str, suscribe: str
) -> None:
    payload = chat(client, message, language)
    assert payload["provider"] == "clarify"
    assert payload["pending"] == "alerts_choice"
    assert consult in payload["message"]
    assert suscribe in payload["message"]


# --- Short confirmations ------------------------------------------------------

def test_short_yes_answers_both_read_and_subscribe(client: TestClient) -> None:
    payload = chat(
        client,
        "ah",
        "fr",
        history=[
            {"role": "user", "text": "brit n3raf tanbihat"},
            {
                "role": "assistant",
                "text": "واش بغيت تشوف التنبيهات ديال إقليمك ولا تشترك باش توصلك؟",
            },
        ],
        pending="alerts_choice",
    )
    assert payload["provider"] in ANSWER_PROVIDERS
    assert not ARABIC_RE.search(payload["message"])
    assert looks_like_darija_latin(payload["message"]), "la réponse garde la darija de l'échange"
    assert any(
        marker in payload["message"]
        for marker in ("tanbih", "tanbihat", "abonnement")
    )
    assert payload["pending"] is None


def test_short_yes_without_client_pending_is_still_understood(
    client: TestClient,
) -> None:
    # The client may not store the pending flag: the last assistant turn is the
    # clarification itself, and the answer must not ask the same question again.
    payload = chat(
        client,
        "n3am",
        "ar",
        history=[
            {"role": "user", "text": "بغيت نعرف التنبيهات"},
            {
                "role": "assistant",
                "text": "هل تريد الاطلاع على تنبيهات إقليمك أم الاشتراك لتلقيها؟",
            },
        ],
    )
    assert payload["provider"] in ANSWER_PROVIDERS
    assert payload["sources"]
    assert "التنبيهات" in payload["message"]


# --- Glued words --------------------------------------------------------------

def test_glued_latin_word_reaches_the_subscription_answer(
    client: TestClient,
) -> None:
    payload = chat(client, "bghitnchtrkftanbihat", "fr")
    assert payload["provider"] in ANSWER_PROVIDERS
    assert any(
        document_id.startswith("portal-docs-darija")
        for document_id in source_ids(payload)
    )
    assert "abonnement" in payload["message"] or "tanbihat" in payload["message"]


def test_glued_arabic_unsubscribe_is_not_a_cancellation_claim(
    client: TestClient,
) -> None:
    payload = chat(client, "بغيتنحبس التنبيهات", "darija")
    assert payload["provider"] in ANSWER_PROVIDERS
    assert "التنبيهات" in payload["message"]
    # The subscription is removed through the API only: the assistant must not
    # pretend it just cancelled anything.
    assert "تم إلغاء اشتراكك" not in payload["message"]
    assert "تم حذف اشتراكك" not in payload["message"]


def test_glued_notifications_word_is_understood(client: TestClient) -> None:
    payload = chat(client, "bghitn7beslesnotif", "fr")
    assert payload["provider"] in ANSWER_PROVIDERS
    assert payload["sources"]


# --- Correction of a previous message ----------------------------------------

def test_corrected_question_answers_with_preceding_history_only(
    client: TestClient,
) -> None:
    # The first turn is replaced by the citizen: only an empty history precedes
    # the corrected message, so the answer must stand on its own.
    payload = chat(
        client,
        "kifach ntchtrk f tanbihat",
        "fr",
        history=[],
    )
    assert payload["provider"] in ANSWER_PROVIDERS
    assert any(
        document_id.startswith("portal-docs-darija")
        for document_id in source_ids(payload)
    )
    assert any(
        marker in payload["message"]
        for marker in ("اشتراك", "abonnement", "الاشتراك")
    )


# --- Language mixing and negation --------------------------------------------

def test_mixed_script_message_keeps_darija(client: TestClient) -> None:
    # Mostly Latin letters with one Arabic word: the answer stays in Darija, in
    # the Latin script the citizen used.
    payload = chat(client, "bghit l'alerte dyal mdinti ولكن بلا SMS", "fr")
    assert payload["provider"] in ANSWER_PROVIDERS
    assert not ARABIC_RE.search(payload["message"])
    assert looks_like_darija_latin(payload["message"])
    assert "SMS" in payload["message"]


def test_short_latin_followup_keeps_the_latin_script(client: TestClient) -> None:
    # "iye" carries no darija marker of its own: the script comes from the
    # previous user turn, not from the portal's Arabic-letter translation.
    payload = chat(
        client,
        "iye",
        "fr",
        history=[
            {"role": "user", "text": "brit n3raf tanbihat"},
            {
                "role": "assistant",
                "text": "واش بغيت تشوف التنبيهات ديال إقليمك ولا تشترك باش توصلك؟",
            },
        ],
        pending="alerts_choice",
    )
    assert payload["provider"] in ANSWER_PROVIDERS
    assert not ARABIC_RE.search(payload["message"])
    assert looks_like_darija_latin(payload["message"])


def test_denied_unsubscribe_does_not_confirm_cancellation(
    client: TestClient,
) -> None:
    payload = chat(
        client,
        "ma bghitch nلغيه",
        "fr",
        history=[
            {"role": "user", "text": "Comment se désabonner des alertes ?"},
            {
                "role": "assistant",
                "text": "Un abonnement peut être supprimé par l'interface de programmation.",
            },
        ],
    )
    assert payload["provider"] in ANSWER_PROVIDERS
    assert "votre abonnement a été supprimé" not in payload["message"].casefold()


# --- Guards that must not swallow a real question ----------------------------

def test_language_count_is_not_blocked_as_medical(client: TestClient) -> None:
    payload = chat(client, "ch7al mn logha kayna f l portail ?", "fr")
    assert payload["provider"] != "safety-guard"
    assert payload["sources"]


def test_portal_question_is_not_swallowed_by_alerts_clarification(
    client: TestClient,
) -> None:
    # "brit nfhm l portail" arrives while the read-or-subscribe clarification is
    # pending: it is a new presentation question, not another answer to it.
    payload = chat(
        client,
        "brit nfhm l e portail",
        "fr",
        history=[
            {"role": "user", "text": "brit n3raf tanbihat"},
            {
                "role": "assistant",
                "text": "واش بغيت تشوف التنبيهات ديال إقليمك ولا تشترك باش توصلك؟",
            },
        ],
        pending="alerts_choice",
    )
    assert payload["pending"] is None
    assert payload["provider"] in ANSWER_PROVIDERS
    assert "portail" in payload["message"].casefold()



def test_limits_question_is_answered_from_the_limits_document(
    client: TestClient,
) -> None:
    payload = chat(client, "Que ne fais-tu jamais ?", "fr")
    assert payload["provider"] in ANSWER_PROVIDERS
    assert "portal-07-limites" in source_ids(payload)
    assert "diagnostic" in payload["message"].casefold()
    assert ">:" not in payload["message"]


def test_out_of_scope_darija_question_is_refused(client: TestClient) -> None:
    payload = chat(client, "3lach l b7ar male7 ?", "darija")
    assert payload["provider"] == "rag-refusal"


# --- Corpus boundaries --------------------------------------------------------

def test_incomplete_contacts_document_is_not_indexed(client: TestClient) -> None:
    response = client.get("/api/v1/citizen/assistant/sources")
    assert response.status_code == 200
    documents = {document["document_id"]: document for document in response.json()}
    assert not any(document_id.startswith("portal-08") for document_id in documents)
    assert {
        "portal-01-presentation",
        "portal-02-langue",
        "portal-03-alertes",
        "portal-04-pharmacies",
        "portal-05-abonnements",
        "portal-06-donnees",
        "portal-07-limites",
    } <= set(documents)


def test_internal_design_notes_never_reach_the_citizen(client: TestClient) -> None:
    # H01 used to quote the engineering notes verbatim ("Les documents de
    # conception…", "Aucune source : « Je ne trouve pas… »"). They describe how
    # the assistant is built, not what the portal offers, so the note document
    # stays out of the index and the remaining sheets carry no bot instruction.
    documents = {
        document["document_id"]
        for document in client.get("/api/v1/citizen/assistant/sources").json()
    }
    assert "chatbot-scope" not in documents

    payload = chat(client, "Quelles fonctionnalités propose le portail ?", "fr")
    assert payload["provider"] in ANSWER_PROVIDERS
    assert "chatbot-scope" not in source_ids(payload)
    answer = payload["message"].casefold()
    for leaked in ("documents de conception", "ne doivent pas être présentés", "aucune source"):
        assert leaked not in answer

    planned = chat(
        client, "Quelles fonctionnalités sont prévues mais pas encore disponibles ?", "fr"
    )["message"].casefold()
    assert "il doit dire" not in planned
    assert "le chatbot doit" not in planned


# --- "Both" answers the clarification once ------------------------------------

@pytest.mark.parametrize("message", ["kolchi", "bjuj", "bjuj brit nfhmum"])
def test_both_words_answer_consult_and_subscribe_in_one_reply(
    client: TestClient, message: str
) -> None:
    payload = chat(
        client,
        message,
        "fr",
        history=[
            {"role": "user", "text": "brit n3raf tanbihat"},
            {
                "role": "assistant",
                "text": "واش بغيت تشوف التنبيهات ديال إقليمك ولا تشترك باش توصلك؟",
            },
        ],
        pending="alerts_choice",
    )
    assert payload["provider"] in ANSWER_PROVIDERS
    # The pending question is resolved, not asked a third time.
    assert payload["pending"] is None
    assert payload["action"] == "open_alerts"
    answer = payload["message"]
    assert not ARABIC_RE.search(answer), "la question latine garde les lettres latines"
    assert looks_like_darija_latin(answer)
    # One paragraph for reading, one for subscribing.
    assert "tanbihat" in answer
    assert "abonnement" in answer and "actif" in answer
    assert "simule" in answer
    assert payload["sources"]
    assert not {"portal-04-pharmacies", "site-capabilities"} & source_ids(payload)


@pytest.mark.parametrize("message", ["1", "2"])
def test_numeric_reply_does_not_pick_a_branch_without_numbered_options(
    client: TestClient, message: str
) -> None:
    # The portal never numbers the two options, so a bare digit is not a choice:
    # asking again is safer than subscribing the wrong way.
    payload = chat(
        client,
        message,
        "fr",
        history=[
            {"role": "user", "text": "brit n3raf tanbihat"},
            {
                "role": "assistant",
                "text": "واش بغيت تشوف التنبيهات ديال إقليمك ولا تشترك باش توصلك؟",
            },
        ],
        pending="alerts_choice",
    )
    assert payload["provider"] == "clarify"
    assert payload["pending"] == "alerts_choice"


# --- Explicit consult vs subscribe --------------------------------------------

def test_explicit_consultation_points_to_the_alert_list(client: TestClient) -> None:
    payload = chat(client, "Comment consulter les alertes ?", "fr")
    assert payload["provider"] in ANSWER_PROVIDERS
    assert payload["action"] == "open_alerts"
    answer = payload["message"]
    assert "consulter les alertes" in answer.casefold()
    assert "m'abonner" not in answer.casefold()
    assert "pas encore de flux direct" in answer.casefold()
    assert source_ids(payload) <= {"portal-03-alertes", "portal-05-abonnements"}
    assert payload["sources"]


def test_explicit_subscription_states_active_web_and_simulated_sends(
    client: TestClient,
) -> None:
    payload = chat(client, "Comment s'abonner aux alertes ?", "fr")
    assert payload["provider"] in ANSWER_PROVIDERS
    assert payload["action"] == "open_subscriptions"
    answer = payload["message"].casefold()
    assert "actif immédiatement" in answer
    assert "simulés" in answer


def test_notifications_delivery_question_is_a_subscription_question(
    client: TestClient,
) -> None:
    # "envoyées" is also a consult word; the delivery wording must win, or the
    # citizen gets "open the list" instead of how sending works.
    payload = chat(client, "Les notifications sont-elles réellement envoyées ?", "fr")
    assert payload["provider"] in ANSWER_PROVIDERS
    assert payload["action"] == "open_subscriptions"
    answer = payload["message"].casefold()
    assert "simul" in answer
    assert payload["sources"]


# --- Live data is not the demo, and no release date is promised ----------------

def test_current_alerts_say_the_feed_is_absent(client: TestClient) -> None:
    payload = chat(client, "Y a-t-il des alertes en ce moment ?", "fr")
    assert payload["provider"] == "live-data"
    assert payload["action"] == "open_alerts"
    answer = payload["message"].casefold()
    assert "pas encore" in answer
    assert "ne permet" in answer or "ne prouve" in answer
    assert "bientôt" not in answer and "sera activ" not in answer


def test_current_pharmacies_are_not_presented_as_real(client: TestClient) -> None:
    payload = chat(client, "Quelles pharmacies sont ouvertes maintenant ?", "fr")
    assert payload["provider"] == "live-data"
    assert payload["action"] == "open_pharmacies"
    answer = payload["message"].casefold()
    assert "démonstration" in answer
    assert "bientôt" not in answer and "sera activ" not in answer


def test_medicine_shortage_is_not_answered_from_the_demo(client: TestClient) -> None:
    payload = chat(client, "Y a-t-il une pénurie de médicaments ?", "fr")
    assert payload["provider"] == "live-data"
    answer = payload["message"].casefold()
    assert "démonstration" in answer
    assert "bientôt" not in answer and "sera activ" not in answer


# --- Reply language and script are separate from the topic --------------------

def test_pharmacy_question_with_arabic_script_instruction_answers_in_that_script(
    client: TestClient,
) -> None:
    payload = chat(
        client, "Kifach n9leb 3la pharmacie ? jawbni b l7ourouf l3arabiya", "fr"
    )
    assert payload["provider"] in ANSWER_PROVIDERS
    assert ARABIC_RE.search(payload["message"])
    assert "صيدل" in payload["message"]
    assert "portal-docs-darija-ar" in source_ids(payload)


def test_french_language_instruction_is_acknowledged_in_french(
    client: TestClient,
) -> None:
    payload = chat(client, "jawbni b français", "fr")
    assert payload["provider"] == "language"
    assert "français" in payload["message"]


def test_amazigh_language_instruction_is_acknowledged_in_tifinagh(
    client: TestClient,
) -> None:
    payload = chat(client, "jawbni b tamazight", "fr")
    assert payload["provider"] == "language"
    assert re.search(r"[\u2d30-\u2d7f]", payload["message"])


def test_arabic_language_instruction_is_acknowledged_in_arabic(
    client: TestClient,
) -> None:
    payload = chat(client, "jawebni b l3arabiya", "fr")
    assert payload["provider"] == "language"
    assert ARABIC_RE.search(payload["message"])


# --- Conversational turns carry no document retrieval -------------------------

@pytest.mark.parametrize("message", ["khuya", "ahlan", "kif tina labass"])
def test_small_talk_is_not_sent_to_the_documents(
    client: TestClient, message: str
) -> None:
    payload = chat(client, message, "fr")
    assert payload["provider"] == "small-talk"
    assert payload["sources"] == []


# --- Citation hygiene ---------------------------------------------------------

def test_citations_are_deduplicated_titled_and_not_internal(client: TestClient) -> None:
    payload = chat(client, "Comment s'abonner aux alertes ?", "fr")
    documents = [source["document_id"] for source in payload["sources"]]
    assert documents
    assert len(documents) == len(set(documents))
    assert not {"endpoint-catalog", "chatbot-scope"} & set(documents)
    assert all(source["title"].strip() for source in payload["sources"])


# --- Subscription zones -------------------------------------------------------

def test_zones_are_a_labelled_province_demo_catalog(client: TestClient) -> None:
    response = client.get("/api/v1/citizen/zones")
    assert response.status_code == 200
    zones = response.json()
    assert {zone["code"] for zone in zones} == {"TET", "RAB", "CAS", "FES", "MAR", "TNG"}
    assert all(zone["level"] == "province" for zone in zones)
    assert all(zone["catalog"] == "demo" for zone in zones)
    assert all(zone["names"].get("fr") for zone in zones)


# --- Portal language and reply language are independent -----------------------

def test_french_question_under_darija_portal_is_answered_in_french(
    client: TestClient,
) -> None:
    # The screenshot case: the portal is in Darija, the citizen writes French.
    # The reply follows the message, not the interface.
    payload = chat(client, "je veux comprendre el asectiond e spharmaci", "darija")
    assert payload["provider"] in ANSWER_PROVIDERS
    assert payload["pending"] is None
    answer = payload["message"]
    assert not ARABIC_RE.search(answer)
    assert "démonstration" in answer.casefold() or "pharmac" in answer.casefold()
    assert "portal-04-pharmacies" in source_ids(payload)
    assert payload["action"] == "open_pharmacies"


def test_clear_topic_change_closes_the_alerts_clarification(
    client: TestClient,
) -> None:
    # After "read or subscribe?", a clear Pharmacies question is a new topic:
    # the clarification is dropped instead of being asked again.
    payload = chat(
        client,
        "je veux comprendre el asectiond e spharmaci",
        "darija",
        history=[
            {"role": "user", "text": "بغيت نعرف التنبيهات"},
            {
                "role": "assistant",
                "text": "واش بغيت تشوف التنبيهات ديال إقليمك ولا تشترك باش توصلك؟",
            },
        ],
        pending="alerts_choice",
    )
    assert payload["provider"] in ANSWER_PROVIDERS
    assert payload["pending"] is None
    assert payload["action"] == "open_pharmacies"
    assert "portal-04-pharmacies" in source_ids(payload)
    assert not ARABIC_RE.search(payload["message"])
    assert "تشوف التنبيهات" not in payload["message"]


def test_darija_question_under_french_portal_keeps_darija(client: TestClient) -> None:
    # Reverse case: a French interface must not turn a Darija question into a
    # French answer.
    payload = chat(client, "bghit nfehm section dyal les pharmacies", "fr")
    assert payload["provider"] in ANSWER_PROVIDERS
    assert looks_like_darija_latin(payload["message"])
    assert not ARABIC_RE.search(payload["message"])
    assert "portal-docs-darija-latin" in source_ids(payload)


def test_hourof_variant_is_a_script_request_not_an_arabic_language_request(
    client: TestClient,
) -> None:
    # "b hourof 3arabiya" asks for Arabic letters, not for MSA: the language
    # stays Darija and only the script changes.
    payload = chat(client, "jawbni b darija b hourof 3arabiya", "fr")
    assert payload["provider"] == "language"
    assert ARABIC_RE.search(payload["message"])
    assert "بالدارجة" in payload["message"] or "الدارجة" in payload["message"]


def test_script_instruction_on_the_same_topic_answers_that_topic(
    client: TestClient,
) -> None:
    # The explicit instruction applies to the previous question, in the
    # requested language and script, and keeps the pharmacies topic.
    payload = chat(
        client,
        "jawbni b darija b hourof 3arabiya",
        "fr",
        history=[
            {"role": "user", "text": "je veux comprendre el asectiond e spharmaci"},
            {"role": "assistant", "text": "La page Pharmacies est une démonstration."},
        ],
    )
    assert payload["provider"] in ANSWER_PROVIDERS
    assert ARABIC_RE.search(payload["message"])
    assert "صيدل" in payload["message"] or "تجريبي" in payload["message"]
    assert "portal-docs-darija-ar" in source_ids(payload)


# --- Suggested questions -------------------------------------------------------

def test_starter_question_is_answered_then_suggests_subscribing(
    client: TestClient,
) -> None:
    # First journey: the starter question gets a clear consultation answer with
    # the next useful question, and that suggestion is understood when clicked.
    first = chat(client, "Comment fonctionnent les alertes ?", "fr")
    assert first["provider"] in ANSWER_PROVIDERS
    assert first["pending"] is None
    assert first["action"] == "open_alerts"
    assert first["suggestions"][0] == "Comment m'abonner aux alertes ?"
    assert "page Pharmacies" in first["suggestions"][1]

    second = chat(client, first["suggestions"][0], "fr")
    assert second["provider"] in ANSWER_PROVIDERS
    assert second["pending"] is None
    assert second["action"] == "open_subscriptions"
    assert second["suggestions"]
    assert "Où voir les alertes ?" in second["suggestions"]


def test_follow_up_suggestions_use_the_reply_language_and_script(
    client: TestClient,
) -> None:
    # A Latin-letter Darija question gets Latin-letter chips even with a French
    # interface; an Arabic-letter question gets Arabic-letter chips.
    latin = chat(client, "kifach ntsajel f les alertes ?", "fr")
    assert looks_like_darija_latin(latin["message"])
    assert latin["suggestions"]
    assert not any(ARABIC_RE.search(item) for item in latin["suggestions"])
    assert latin["suggestions"][0] == "fin nchof les alertes ?"

    arabic = chat(client, "كيفاش نشترك فالتنبيهات؟", "fr")
    assert ARABIC_RE.search(arabic["message"])
    assert arabic["suggestions"]
    assert all(ARABIC_RE.search(item) for item in arabic["suggestions"])


def test_clarification_and_small_talk_carry_no_suggestions(
    client: TestClient,
) -> None:
    clarification = chat(client, "brit n3raf tanbihat", "darija")
    assert clarification["pending"] == "alerts_choice"
    assert clarification["suggestions"] == []

    greeting = chat(client, "Bonjour", "fr")
    assert greeting["provider"] == "small-talk"
    assert greeting["suggestions"] == []


# --- Portal purpose, language switching and repair turns ----------------------

PHARMACY_HISTORY = [
    {"role": "user", "text": "je veux comprendre el asectiond e spharmaci"},
    {"role": "assistant", "text": "La page Pharmacies est une démonstration."},
]


def test_portal_purpose_is_answered_from_the_presentation_sheet(
    client: TestClient,
) -> None:
    # The transcript asked "what is the portal for?" three ways: the answer must
    # come from the presentation sheet, never from the languages or subscription
    # passages, and cite at most three documents.
    french = chat(client, "monsieur reponds mopi je veux comprendre le but de ce portail")
    assert french["provider"] in ANSWER_PROVIDERS
    assert source_ids(french) == {"portal-01-presentation"}
    assert len(french["sources"]) <= 3

    for message in ("had portail chnu dawr dyalo", "chnu hadaf dyal portail"):
        payload = chat(client, message, "fr")
        assert payload["provider"] in ANSWER_PROVIDERS
        assert looks_like_darija_latin(payload["message"])
        assert source_ids(payload) == {"portal-docs-darija-latin"}


def test_amazigh_spelling_switches_the_previous_topic(client: TestClient) -> None:
    # "amaaziriya"/"amazighiya" name Amazigh: the previous pharmacy question is
    # answered in Tifinagh, not in Darija and not with a refusal.
    for message in (
        "wach t9dar tjawbni b amazighiya",
        "salam wach t9der tjawbni b amaaziriya",
    ):
        payload = chat(client, message, "fr", history=PHARMACY_HISTORY)
        assert payload["provider"] in ANSWER_PROVIDERS
        assert TIFINAGH_RE.search(payload["message"])
        assert payload["action"] == "open_pharmacies"
        assert "portal-docs-zgh" in source_ids(payload)


def test_repeat_in_darija_stays_on_the_topic(client: TestClient) -> None:
    # "3awd jawbni b darija" used to drift to the languages passage.
    payload = chat(client, "3awd jawbni b darija", "fr", history=PHARMACY_HISTORY)
    assert payload["provider"] in ANSWER_PROVIDERS
    assert looks_like_darija_latin(payload["message"])
    assert payload["action"] == "open_pharmacies"
    assert "portal-docs-darija-latin" in source_ids(payload)
    assert "portal-02-langue" not in source_ids(payload)


def test_not_understood_condenses_the_previous_answer(client: TestClient) -> None:
    history = [
        {"role": "user", "text": "À quoi sert la page Pharmacies ?"},
        {
            "role": "assistant",
            "text": (
                "La page Pharmacies est une démonstration. La recherche est "
                "simulée et ne montre aucune pharmacie réelle."
            ),
        },
    ]
    payload = chat(client, "mafhamtch", "fr", history=history)
    assert payload["provider"] == "clarify"
    assert payload["message"].startswith("En plus simple :")
    assert "démonstration" in payload["message"]
    assert payload["sources"] == []


def test_greetings_and_help_requests_get_the_assistant_intro(
    client: TestClient,
) -> None:
    for message in ("ahlan ya ssadi9o", "sahbi", "bnnrit t3awni", "بغيت تعاوني"):
        payload = chat(client, message, "fr")
        assert payload["provider"] == "small-talk"
        assert payload["sources"] == []


def test_help_request_does_not_swallow_the_question_it_carries(
    client: TestClient,
) -> None:
    # "britk t3awni" is a help phrase, but the same sentence asks where the
    # on-duty pharmacies are: the topic must win over the intro copy.
    payload = chat(
        client,
        "salam britk t3awni n3raf le sharmacies li en en parmanence",
        "fr",
    )
    assert payload["provider"] == "live-data"
    assert payload["sources"] == []
    assert "Pharmacy Sentinel" in payload["message"]


def test_greeting_does_not_swallow_the_question_it_carries(
    client: TestClient,
) -> None:
    payload = chat(client, "salam kifach nchtrek f les alertes", "fr")
    assert payload["provider"] != "small-talk"


def test_capability_intro_describes_the_pharmacy_page_as_a_demo(
    client: TestClient,
) -> None:
    payload = chat(client, "britk t3awni", "fr")
    assert payload["provider"] == "small-talk"
    assert "Pharmacy Sentinel" in payload["message"]


def test_reply_can_be_retranslated_from_an_instruction(client: TestClient) -> None:
    # What the four mini-clicks send: the previous question re-asked in the
    # target language and script, answered from that language's sheets.
    arabic = chat(
        client, "Réponds en darija en lettres arabes.", "fr", history=PHARMACY_HISTORY
    )
    assert ARABIC_RE.search(arabic["message"])
    assert "portal-docs-darija-ar" in source_ids(arabic)

    amazigh = chat(client, "Réponds en amazigh.", "fr", history=PHARMACY_HISTORY)
    assert TIFINAGH_RE.search(amazigh["message"])
    assert "portal-docs-zgh" in source_ids(amazigh)


def test_reply_reports_the_variant_for_text_to_speech(client: TestClient) -> None:
    # The frontend picks a speech voice from this field, not from the portal
    # language: a French question asked under a Darija portal still gets French
    # audio, and a Latin-letter Darija reply must not be read by an Arabic voice.
    french = chat(client, "À quoi sert le portail ?", "darija")
    assert french["language"] == "fr"

    latin = chat(client, "brit n3raf kifach nchtrek f les alertes", "fr")
    assert latin["language"] == "darija-latin"

    arabic_script = chat(client, "بغيت نعرف التنبيهات", "ar")
    assert arabic_script["language"] == "darija"
