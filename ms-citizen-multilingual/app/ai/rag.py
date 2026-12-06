"""Knowledge ingestion and in-memory vector search fallback."""

import hashlib
import json
import math
import re
from dataclasses import dataclass
from pathlib import Path
from typing import Protocol

from ..config import Settings
from .embedder import Embedder, cosine
from .text import WORD_RE, normalize

MAX_CHUNK_CHARS = 1200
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
        self,
        query_embedding: list[float],
        k: int,
        min_score: float,
        language: str | None = None,
    ) -> list[RetrievedChunk]: ...

    def lexical_search(
        self,
        queries: tuple[str, ...],
        language: str | None,
        k: int,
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


_HEADING_RE = re.compile(r"^(#{1,6})\s+(.+?)\s*$")


@dataclass(frozen=True)
class _SectionChunk:
    path: tuple[str, ...]
    text: str


def _split_chunks(text: str, max_chars: int = MAX_CHUNK_CHARS) -> list[_SectionChunk]:
    """Pack paragraphs by Markdown section, never across a heading.

    A section is the unit of meaning: merging two sections produced chunks
    whose embedding averaged two topics, and the merged text was quoted as if
    it belonged to a single section. A section longer than ``max_chars`` is
    split on paragraph boundaries; every part keeps its heading line so the
    title signal survives in the passage and in the lexical index.
    """
    blocks = [block.strip() for block in re.split(r"\n\s*\n", text) if block.strip()]
    chunks: list[_SectionChunk] = []
    path: list[str] = []
    heading = ""
    buffer = ""
    buffer_path: tuple[str, ...] = ()

    def flush() -> None:
        nonlocal buffer
        if buffer:
            chunks.append(_SectionChunk(path=buffer_path, text=buffer))
            buffer = ""

    for block in blocks:
        lines = block.splitlines()
        match = _HEADING_RE.match(lines[0])
        if match:
            level = len(match.group(1))
            path = path[: level - 1]
            path.append(match.group(2))
            heading = lines[0]
            flush()
            buffer_path = tuple(path)
            rest = "\n".join(lines[1:]).strip()
            buffer = f"{heading}\n\n{rest}" if rest else heading
            continue

        if not buffer:
            buffer_path = tuple(path)
            buffer = block
        elif len(buffer) + len(block) + 2 > max_chars:
            flush()
            buffer_path = tuple(path)
            buffer = f"{heading}\n\n{block}" if heading else block
        else:
            buffer = f"{buffer}\n\n{block}"
    flush()
    return chunks


def _embedding_text(document_id: str, title: str, chunk: _SectionChunk) -> str:
    """Prefix the passage with its path so E5 sees DOC · section · titre.

    The heading lines also stay in the chunk text; the prefix makes the path
    explicit for chunks whose body is split away from its heading.
    """
    header = f"{document_id} · {title}"
    if len(chunk.path) > 1:
        header = f"{header} · {' · '.join(chunk.path[1:])}"
    return f"{header}\n{chunk.text}"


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
                content=chunk.text,
                embedding=embedder.embed_document(
                    _embedding_text(document_id, title, chunk)
                ),
            )
            for index, chunk in enumerate(_split_chunks(text))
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
        # BM25 needs the normalized text and its length; computing them once
        # keeps the per-query cost to a few hundred substring counts.
        self._lexical_entries = [
            (document, chunk, normalize(f"{document.title} {chunk.content}"))
            for document, chunk in self._entries
        ]

    def search(
        self,
        query_embedding: list[float],
        k: int,
        min_score: float,
        language: str | None = None,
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
            if language is None or document.language == language
        ]
        scored.sort(key=lambda item: item.score, reverse=True)
        return [item for item in scored[:k] if item.score >= min_score]

    def lexical_search(
        self,
        queries: tuple[str, ...],
        language: str | None,
        k: int,
    ) -> list[RetrievedChunk]:
        tokens = {
            word
            for query in queries
            for word in WORD_RE.findall(normalize(query))
            if len(word) >= 4
        }
        if not tokens:
            return []
        entries = [
            (document, chunk, text)
            for document, chunk, text in self._lexical_entries
            if language is None or document.language == language
        ]
        if not entries:
            return []
        # The passage check matches a 5-character prefix, so BM25 counts the
        # same prefix: an inflected form still scores, as the support gate does.
        probes = {token: (token[:5] if len(token) >= 5 else token) for token in tokens}
        lengths = [len(text.split()) for *_, text in entries]
        average = sum(lengths) / len(lengths) or 1.0
        document_frequency = {
            token: sum(1 for *_, text in entries if probe in text)
            for token, probe in probes.items()
        }
        total = len(entries)
        scored: list[tuple[float, IndexedDocument, IndexedChunk]] = []
        for position, (document, chunk, text) in enumerate(entries):
            score = 0.0
            for token, probe in probes.items():
                frequency = text.count(probe)
                if not frequency:
                    continue
                frequency_in_documents = document_frequency[token]
                inverse = math.log(
                    1 + (total - frequency_in_documents + 0.5)
                    / (frequency_in_documents + 0.5)
                )
                normalization = 1 - 0.75 + 0.75 * lengths[position] / average
                score += inverse * frequency * 2.2 / (frequency + 1.2 * normalization)
            if score > 0:
                scored.append((score, document, chunk))
        scored.sort(key=lambda item: item[0], reverse=True)
        return [
            RetrievedChunk(
                document_id=document.document_id,
                title=document.title,
                chunk_index=chunk.chunk_index,
                content=chunk.content,
                score=score,
            )
            for score, document, chunk in scored[:k]
        ]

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
