"""Knowledge ingestion and in-memory vector search fallback."""

import hashlib
import json
import re
from dataclasses import dataclass
from pathlib import Path
from typing import Protocol

from ..config import Settings
from .embedder import Embedder, cosine

MAX_CHUNK_CHARS = 700
DEFAULT_REQUIRED_STATUSES = ("APPROVED_CANDIDATE", "VALIDATED_PUBLIC")


@dataclass(frozen=True)
class IndexedChunk:
    document_id: str
    chunk_index: int
    content: str
    embedding: list[float]


@dataclass(frozen=True)
class IndexedDocument:
    document_id: str
    title: str
    language: str
    version: str
    status: str
    checksum: str
    source_path: str
    chunks: tuple[IndexedChunk, ...]


@dataclass(frozen=True)
class DocumentInfo:
    document_id: str
    title: str
    language: str
    version: str
    status: str
    chunk_count: int


@dataclass(frozen=True)
class RetrievedChunk:
    document_id: str
    title: str
    chunk_index: int
    content: str
    score: float


class KnowledgeStore(Protocol):
    def search(
        self, query_embedding: list[float], k: int, min_score: float
    ) -> list[RetrievedChunk]: ...

    def documents(self) -> list[DocumentInfo]: ...

    def count(self) -> int: ...


def service_root() -> Path:
    return Path(__file__).resolve().parents[2]


def repo_root() -> Path:
    return service_root().parent


def resolve_manifest_path(settings: Settings) -> Path:
    configured = Path(settings.knowledge_manifest)
    if configured.is_absolute():
        return configured
    return service_root() / configured


def _resolve_source_path(raw_path: str) -> Path | None:
    candidates = [repo_root() / raw_path]
    prefix = f"{service_root().name}/"
    if raw_path.startswith(prefix):
        candidates.append(service_root() / raw_path[len(prefix):])
    for candidate in candidates:
        if candidate.is_file():
            return candidate
    return None


def load_manifest(settings: Settings) -> dict:
    path = resolve_manifest_path(settings)
    if not path.is_file():
        return {}
    return json.loads(path.read_text(encoding="utf-8"))


def _split_chunks(text: str, max_chars: int = MAX_CHUNK_CHARS) -> list[str]:
    blocks = [block.strip() for block in re.split(r"\n\s*\n", text) if block.strip()]
    chunks: list[str] = []
    buffer = ""
    for block in blocks:
        if buffer and len(buffer) + len(block) + 2 > max_chars:
            chunks.append(buffer)
            buffer = block
        else:
            buffer = f"{buffer}\n\n{block}" if buffer else block
    if buffer:
        chunks.append(buffer)
    return chunks


def _title_of(text: str, fallback: str) -> str:
    for line in text.splitlines():
        stripped = line.strip()
        if stripped.startswith("#"):
            return stripped.lstrip("#").strip() or fallback
    return fallback


def build_index(settings: Settings, embedder: Embedder) -> list[IndexedDocument]:
    manifest = load_manifest(settings)
    if not manifest:
        return []

    policy = manifest.get("retrieval_policy", {})
    required_statuses = set(policy.get("require_status", DEFAULT_REQUIRED_STATUSES))
    version = str(manifest.get("version", "0"))
    documents: list[IndexedDocument] = []

    for source in manifest.get("sources", []):
        if not source.get("ingest"):
            continue
        if source.get("status") not in required_statuses:
            continue
        path = _resolve_source_path(str(source.get("path", "")))
        if path is None:
            continue

        text = path.read_text(encoding="utf-8")
        document_id = str(source["id"])
        title = _title_of(text, document_id)
        chunks = tuple(
            IndexedChunk(
                document_id=document_id,
                chunk_index=index,
                content=content,
                embedding=embedder.embed(f"{title} {content}"),
            )
            for index, content in enumerate(_split_chunks(text))
        )
        documents.append(
            IndexedDocument(
                document_id=document_id,
                title=title,
                language=str(source.get("language", "fr")),
                version=version,
                status=str(source["status"]),
                checksum=hashlib.sha256(text.encode("utf-8")).hexdigest(),
                source_path=str(path),
                chunks=chunks,
            )
        )
    return documents


class MemoryKnowledgeStore:
    """Vector search fallback used when no PostgreSQL is configured."""

    def __init__(self, documents: list[IndexedDocument]) -> None:
        self._documents = list(documents)
        self._entries = [
            (document, chunk) for document in self._documents for chunk in document.chunks
        ]

    def search(
        self, query_embedding: list[float], k: int, min_score: float
    ) -> list[RetrievedChunk]:
        scored = [
            RetrievedChunk(
                document_id=document.document_id,
                title=document.title,
                chunk_index=chunk.chunk_index,
                content=chunk.content,
                score=cosine(query_embedding, chunk.embedding),
            )
            for document, chunk in self._entries
        ]
        scored.sort(key=lambda item: item.score, reverse=True)
        return [item for item in scored[:k] if item.score >= min_score]

    def documents(self) -> list[DocumentInfo]:
        return [
            DocumentInfo(
                document_id=document.document_id,
                title=document.title,
                language=document.language,
                version=document.version,
                status=document.status,
                chunk_count=len(document.chunks),
            )
            for document in self._documents
        ]

    def count(self) -> int:
        return len(self._documents)
