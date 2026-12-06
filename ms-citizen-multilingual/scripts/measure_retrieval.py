"""Measure retrieval hit rate on tests/retrieval_cases.json.

Runs the production retrieval path (query analysis, variant merge, lexical
support gate, language bucket) against an in-memory index built from the
manifest. The index is rebuilt with the currently configured embedder, so the
number depends on the embedder only, not on PostgreSQL state.

Usage (from ms-citizen-multilingual/):
    .venv/Scripts/python.exe scripts/measure_retrieval.py --label hashing-baseline

The JSON report is written under docs/rag/eval/.
"""

import argparse
import json
import sys
from datetime import datetime, timezone
from pathlib import Path

SERVICE_ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(SERVICE_ROOT))

from app.ai.embedder import build_embedder  # noqa: E402
from app.ai.rag import MemoryKnowledgeStore, build_index  # noqa: E402
from app.ai.service import CitizenAssistant, _answer_variant  # noqa: E402
from app.ai.understanding import analyze  # noqa: E402
from app.config import get_settings  # noqa: E402

DEFAULT_CASES = SERVICE_ROOT / "tests" / "retrieval_cases.json"
OUTPUT_DIR = SERVICE_ROOT / "docs" / "rag" / "eval"


def first_rank(hits, expected: tuple[str, ...]) -> int | None:
    for position, hit in enumerate(hits, start=1):
        if hit.document_id in expected:
            return position
    return None


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--cases", type=Path, default=DEFAULT_CASES)
    parser.add_argument("--top", type=int, default=5)
    parser.add_argument("--label", default="hashing")
    parser.add_argument("--out", type=Path, default=None)
    parser.add_argument(
        "--store",
        choices=("memory", "pg"),
        default="memory",
        help="memory rebuilds from the manifest; pg measures the stored tsvector path",
    )
    args = parser.parse_args()

    settings = get_settings()
    embedder = build_embedder(settings.embedding_provider, settings.embedding_model)
    if args.store == "pg":
        if not settings.database_url:
            sys.exit("--store pg needs DATABASE_URL")
        from app.storage.postgres import PgKnowledgeStore

        store = PgKnowledgeStore(settings)
    else:
        documents = build_index(settings, embedder)
        if not documents:
            sys.exit(f"no document indexed: check {settings.knowledge_manifest}")
        store = MemoryKnowledgeStore(documents)
    # The provider is never called here; pin the local fallback so a configured
    # Groq key cannot turn a retrieval measurement into a network call.
    assistant = CitizenAssistant(
        settings.model_copy(update={"ai_provider": "local-fallback"}),
        embedder,
        store,
    )

    corpus = json.loads(args.cases.read_text(encoding="utf-8"))
    results = []
    for case in corpus["cases"]:
        analysis = analyze(case["question"], case["portal_language"])
        variant = analysis.variant or _answer_variant(
            analysis.language, case["question"]
        )
        # Same order as CitizenAssistant._answer: run the production primary
        # search (hybrid RRF when enabled, vector-only otherwise), keep the
        # reply script's document when it is present, then take the first `top`.
        hits = assistant._primary_search(analysis, analysis.language)
        hits = assistant._prefer_script(hits, variant)[: args.top]
        expected = tuple(case["expected_documents"])
        results.append(
            {
                "id": case["id"],
                "portal_language": case["portal_language"],
                "question": case["question"],
                "expected_documents": list(expected),
                "analyzed_language": analysis.language,
                "reply_variant": variant,
                "rank": first_rank(hits, expected),
                "top": [
                    {
                        "document_id": hit.document_id,
                        "chunk_index": hit.chunk_index,
                        "score": round(hit.score, 4),
                    }
                    for hit in hits
                ],
            }
        )

    total = len(results)
    hit_at_1 = sum(1 for item in results if item["rank"] == 1)
    hit_at_top = sum(1 for item in results if item["rank"] is not None)
    mrr = sum(1.0 / item["rank"] for item in results if item["rank"]) / total
    catalog = store.documents()
    report = {
        "label": args.label,
        "generated_at": datetime.now(timezone.utc).isoformat(timespec="seconds"),
        "store": args.store,
        "embedding_provider": embedder.provider,
        "embedding_model": embedder.model_name,
        "documents": len(catalog),
        "chunks": sum(document.chunk_count for document in catalog),
        "top_k": args.top,
        "min_score": round(assistant._min_score, 3),
        "hybrid": settings.rag_hybrid_enabled,
        "rrf_k": settings.rag_rrf_k,
        "lexical_weight": settings.rag_lexical_weight,
        "summary": {
            "total": total,
            "hit_at_1": hit_at_1,
            "hit_at_top": hit_at_top,
            "mrr": round(mrr, 4),
        },
        "cases": results,
    }

    out = args.out or OUTPUT_DIR / f"retrieval-{args.label}.json"
    out.write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")

    print(
        f"{args.label}: hit@1 {hit_at_1}/{total}"
        f" ({hit_at_1 / total:.0%}),"
        f" hit@{args.top} {hit_at_top}/{total} ({hit_at_top / total:.0%}),"
        f" MRR {mrr:.3f}"
    )
    misses = [item for item in results if item["rank"] is None]
    for item in misses:
        found = ", ".join(hit["document_id"] for hit in item["top"]) or "nothing"
        print(f"  MISS {item['id']} [{item['analyzed_language']}] -> {found}")
    print(f"report: {out}")


if __name__ == "__main__":
    main()
