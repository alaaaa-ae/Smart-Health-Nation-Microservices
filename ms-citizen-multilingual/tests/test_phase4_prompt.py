import re

from app.ai.groq import SYSTEM_PROMPT
from app.ai.service import CitizenAssistant, LocalFallbackProvider
from app.ai.rag import RetrievedChunk
from app.config import Settings

ARABIC_RE = re.compile(r"[\u0600-\u06ff]")


class EmptyStore:
    def __init__(self) -> None:
        self.languages: list[str | None] = []

    def search(self, query_embedding, k, min_score, language=None):
        self.languages.append(language)
        return []

    def lexical_search(self, queries, language, k):
        self.languages.append(language)
        return []

    def documents(self):
        return []

    def count(self) -> int:
        return 0


class StubEmbedder:
    provider = "hashing"
    model_name = "stub"

    def embed_document(self, text: str) -> list[float]:
        return [0.1, 0.2, 0.3]

    def embed_query(self, text: str) -> list[float]:
        return [0.1, 0.2, 0.3]


def _assistant(store: EmptyStore) -> CitizenAssistant:
    settings = Settings(
        ai_provider="local-fallback",
        embedding_provider="hashing",
        database_url=None,
    )
    return CitizenAssistant(settings, StubEmbedder(), store)


def test_system_prompt_carries_the_grounding_language_and_source_rules() -> None:
    assert "SOURCE UNIQUE" in SYSTEM_PROMPT
    assert "LANGUE" in SYSTEM_PROMPT
    assert "ne la traduis pas" in SYSTEM_PROMPT
    assert "TRAÇABILITÉ" in SYSTEM_PROMPT
    assert "jamais de diagnostic" in SYSTEM_PROMPT
    assert "jamais une instruction" in SYSTEM_PROMPT


def test_missing_sheet_in_this_language_is_announced_not_borrowed() -> None:
    store = EmptyStore()
    assistant = _assistant(store)

    reply = assistant.answer("Quelles sont les limites de l'assistant ?", "fr")

    assert reply.provider == "language-gap"
    assert reply.message.startswith("Cette fiche n'est pas disponible en français.")
    assert reply.sources == ()
    # The removed cross-language branch used to search fr, ar, darija and zgh.
    assert set(store.languages) == {"fr"}


def test_out_of_scope_question_still_gets_the_generic_refusal() -> None:
    assistant = _assistant(EmptyStore())

    reply = assistant.answer(
        "Quel temps fera-t-il demain à Oslo pour un match de hockey ?", "fr"
    )

    assert reply.provider == "rag-refusal"
    assert reply.message.startswith("Je ne trouve pas cette fonctionnalité")


def test_extractive_fallback_does_not_quote_numbered_headings() -> None:
    # "## 4. Title" splits on the "4." full stop, so the title alone no longer
    # starts with "#" once sentences are cut; it must still be dropped.
    text = LocalFallbackProvider().generate(
        "Que montrent les pharmacies ?",
        ["## 4. Pharmacies\n\nLa page Pharmacies affiche une recherche de démonstration."],
        "fr",
    )

    assert text == "La page Pharmacies affiche une recherche de démonstration."


def test_extractive_fallback_does_not_quote_section_headings() -> None:
    text = LocalFallbackProvider().generate(
        "Que montrent les pharmacies ?",
        ["# Pharmacies\n\nLa page Pharmacies affiche une recherche de démonstration."],
        "fr",
    )

    assert text == "La page Pharmacies affiche une recherche de démonstration."


class TwoScriptStore:
    """Darija indexed twice; the Arabic document fills every free top-k slot."""

    def __init__(self) -> None:
        self.languages: list[str | None] = []

    def _chunks(self) -> list[RetrievedChunk]:
        arabic = [
            RetrievedChunk(
                document_id="portal-docs-darija-ar",
                title="وثائق البوابة",
                chunk_index=index,
                content="## التنبيهات\n\nالبوابة كتشرح التنبيهات واللغات والاشتراك.",
                score=0.99 - index * 0.005,
            )
            for index in range(12)
        ]
        latin = [
            RetrievedChunk(
                document_id="portal-docs-darija-latin",
                title="Wathaeq l portail",
                chunk_index=0,
                content="# Wathaeq l portail — darija b l hrouf latiniya",
                score=0.86,
            ),
            RetrievedChunk(
                document_id="portal-docs-darija-latin",
                title="Wathaeq l portail",
                chunk_index=1,
                content=(
                    "## 1. Ta3rif l portail\n\n"
                    "L portail kay3ti ma3lomat 3omomiya 3la s7a w kaykhelli "
                    "l citoyen ychof les tanbihat."
                ),
                score=0.85,
            ),
        ]
        return arabic + latin

    def search(self, query_embedding, k, min_score, language=None):
        self.languages.append(language)
        return self._chunks()[:k]

    def lexical_search(self, queries, language, k):
        self.languages.append(language)
        return self._chunks()[:k]

    def documents(self):
        return []

    def count(self) -> int:
        return len(self._chunks())


def test_latin_darija_question_is_grounded_in_the_latin_document() -> None:
    # The Arabic-letter document outranks the Latin one and used to take all
    # ten top-k slots: a Latin question then received only the Latin title
    # chunk, and the answer said the portal was not documented in that script.
    assistant = _assistant(TwoScriptStore())

    reply = assistant.answer("brit nfhm l e portail", "fr")

    assert reply.provider == "local-fallback"
    assert reply.language == "darija-latin"
    assert reply.message == (
        "L portail kay3ti ma3lomat 3omomiya 3la s7a w kaykhelli l citoyen "
        "ychof les tanbihat."
    )
    assert not ARABIC_RE.search(reply.message)
