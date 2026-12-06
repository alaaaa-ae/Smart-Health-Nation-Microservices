import pytest

from app.ai.embedder import HashingEmbedder
from app.ai.rag import (
    IndexedChunk,
    IndexedDocument,
    MemoryKnowledgeStore,
    RetrievedChunk,
)
from app.ai.service import CitizenAssistant, reciprocal_rank_fusion
from app.ai.understanding import analyze
from app.config import Settings


def _chunk(document_id: str, index: int = 0) -> RetrievedChunk:
    return RetrievedChunk(
        document_id=document_id,
        title=document_id,
        chunk_index=index,
        content="",
        score=0.0,
    )


def _document(document_id: str, language: str, content: str) -> IndexedDocument:
    return IndexedDocument(
        document_id=document_id,
        title=document_id,
        language=language,
        version="1",
        status="VALIDATED_PUBLIC",
        checksum="",
        source_path="",
        chunks=(IndexedChunk(document_id, 0, content, []),),
    )


def test_rrf_uses_positions_and_keeps_candidates_from_both_rankings():
    vector = [_chunk("a"), _chunk("b"), _chunk("c")]
    lexical = [_chunk("c"), _chunk("b"), _chunk("d")]

    fused = reciprocal_rank_fusion(vector, lexical, k=60)

    assert [hit.document_id for hit in fused] == ["c", "b", "a", "d"]
    assert all(hit.score > 0 for hit in fused)


def test_rrf_weights_let_one_ranking_dominate():
    vector = [_chunk("a"), _chunk("b"), _chunk("c")]
    lexical = [_chunk("c"), _chunk("b"), _chunk("d")]

    assert [
        hit.document_id for hit in reciprocal_rank_fusion(vector, lexical, weights=(1.0, 0.0))
    ] == ["a", "b", "c"]
    assert [
        hit.document_id for hit in reciprocal_rank_fusion(vector, lexical, weights=(0.0, 1.0))
    ] == ["c", "b", "d"]


def test_lexical_search_ranks_by_term_frequency_and_filters_language():
    store = MemoryKnowledgeStore(
        [
            _document("pharm", "fr", "Pharmacies de garde et medicaments"),
            _document("alertes", "fr", "Alertes par SMS et courriel"),
            _document("ar", "ar", "التنبيهات عبر الرسائل القصيرة"),
        ]
    )

    hits = store.lexical_search(("pharmacie de garde",), "fr", 5)
    assert hits and hits[0].document_id == "pharm"

    arabic = store.lexical_search(("التنبيهات",), "ar", 5)
    assert [hit.document_id for hit in arabic] == ["ar"]

    assert store.lexical_search(("pharmacie",), "ar", 5) == []


class _StubStore:
    def __init__(self) -> None:
        self._vector = RetrievedChunk(
            document_id="vector",
            title="vector",
            chunk_index=0,
            content="pharmacie de garde",
            score=0.9,
        )
        self._lexical = RetrievedChunk(
            document_id="lexical",
            title="lexical",
            chunk_index=0,
            content="pharmacie de garde",
            score=3.0,
        )

    def search(self, query_embedding, k, min_score, language=None):
        return [self._vector]

    def lexical_search(self, queries, language, k):
        return [self._lexical]

    def documents(self):
        return []

    def count(self) -> int:
        return 2


def _assistant(hybrid: bool) -> CitizenAssistant:
    settings = Settings(
        ai_provider="local-fallback",
        rag_hybrid_enabled=hybrid,
        rag_top_k=10,
    )
    return CitizenAssistant(settings, HashingEmbedder(), _StubStore())


def test_hybrid_search_merges_vector_and_lexical_candidates():
    assistant = _assistant(hybrid=True)
    analysis = analyze("pharmacie de garde", "fr")

    hits = assistant._hybrid_search(analysis, analysis.language)

    assert {hit.document_id for hit in hits} == {"vector", "lexical"}


def test_primary_search_falls_back_to_vectors_when_hybrid_is_off():
    assistant = _assistant(hybrid=False)
    analysis = analyze("pharmacie de garde", "fr")

    hits = assistant._primary_search(analysis, analysis.language)

    assert [hit.document_id for hit in hits] == ["vector"]
