"""Rebuild the PostgreSQL knowledge index with the configured embedder.

Reads the manifest, re-chunks every approved document, embeds it with the
provider named in the environment (EMBEDDING_PROVIDER / EMBEDDING_MODEL), and
replaces the stored rows and their vector-space descriptor. Refuses to run
without DATABASE_URL: the in-memory store needs no reindexing.

Usage (from ms-citizen-multilingual/):
    DATABASE_URL=postgresql://citizen:citizen@localhost:5435/citizen \
        EMBEDDING_PROVIDER=fastembed \
        .venv/Scripts/python.exe scripts/reindex.py
"""

import sys
from pathlib import Path

SERVICE_ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(SERVICE_ROOT))

from app.ai.embedder import build_embedder  # noqa: E402
from app.ai.rag import build_index  # noqa: E402
from app.config import get_settings  # noqa: E402
from app.storage.postgres import PgKnowledgeStore  # noqa: E402


def main() -> None:
    settings = get_settings()
    if not settings.database_url:
        sys.exit("DATABASE_URL is not set: the in-memory index needs no reindexing")

    embedder = build_embedder(settings.embedding_provider, settings.embedding_model)
    documents = build_index(settings, embedder)
    if not documents:
        sys.exit(f"no document indexed: check {settings.knowledge_manifest}")

    store = PgKnowledgeStore(settings)
    store.ensure_seeded(
        documents,
        embedder.provider,
        embedder.model_name,
        embedder.dimension,
    )
    chunks = sum(len(document.chunks) for document in documents)
    print(
        f"reindexed {len(documents)} documents / {chunks} chunks with "
        f"{embedder.provider} ({embedder.model_name}, {embedder.dimension} dims)"
    )


if __name__ == "__main__":
    main()
