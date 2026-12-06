"""Embedder contract: metadata, E5 prefixes and per-provider thresholds."""

from app.ai.embedder import FastEmbedEmbedder, HashingEmbedder
from app.ai.rag import MemoryKnowledgeStore
from app.ai.service import CitizenAssistant
from app.config import Settings


class _FakeFastEmbedModel:
    def __init__(self) -> None:
        self.seen: list[str] = []

    def embed(self, texts: list[str]):
        self.seen.append(texts[0])
        return iter([[0.0] * 384])


class _StubFastEmbed(HashingEmbedder):
    provider = "fastembed"
    model_name = "stub-e5"


def test_hashing_embedder_reports_provider_and_ignores_prefixes() -> None:
    embedder = HashingEmbedder()
    assert embedder.provider == "hashing"
    assert embedder.model_name
    assert embedder.embed_document("texte") == embedder.embed_query("texte")


def test_fastembed_embeds_documents_and_queries_with_e5_prefixes() -> None:
    embedder = object.__new__(FastEmbedEmbedder)
    model = _FakeFastEmbedModel()
    embedder._model = model
    embedder.model_name = "intfloat/multilingual-e5-small"

    embedder.embed_document("les alertes")
    embedder.embed_query("comment recevoir les alertes")

    assert model.seen == [
        "passage: les alertes",
        "query: comment recevoir les alertes",
    ]


def test_threshold_follows_the_embedder_actually_in_use() -> None:
    settings = Settings(rag_min_score=0.15, rag_min_score_fastembed=0.7)
    hashing = CitizenAssistant(settings, HashingEmbedder(), MemoryKnowledgeStore([]))
    fast = CitizenAssistant(settings, _StubFastEmbed(), MemoryKnowledgeStore([]))

    assert hashing._min_score == 0.15
    assert fast._min_score == 0.7
