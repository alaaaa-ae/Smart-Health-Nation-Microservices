"""Embedding providers.

The default provider is deterministic and dependency-free, so the service runs
offline (tests, demo on a small machine). Production can switch to a real
multilingual model with ``EMBEDDING_PROVIDER=fastembed``; both expose the same
contract and produce 384-dimension vectors, matching the pgvector column.
"""

import hashlib
import math
import re
from typing import Protocol

DIMENSION = 384

_TOKEN_RE = re.compile(r"[a-z0-9\u00e0-\u00ff\u0600-\u06ff\u2d30-\u2d7f]+", re.IGNORECASE)

_STOPWORDS = frozenset(
    "le la les de des du un une et en a au aux pour par avec sans sur dans que qui "
    "quoi comment ou est sont ce cette ces mon ma mes votre vos nos notre je tu il "
    "elle on nous vous ils elles plus pas ne se sa son ses the of to and is are".split()
)


class Embedder(Protocol):
    dimension: int

    def embed(self, text: str) -> list[float]: ...


def _tokens(text: str) -> list[str]:
    return [token for token in _TOKEN_RE.findall(text.casefold()) if token not in _STOPWORDS]


class HashingEmbedder:
    """Signed feature hashing over words and character trigrams."""

    dimension = DIMENSION

    def embed(self, text: str) -> list[float]:
        vector = [0.0] * self.dimension
        for token in _tokens(text):
            self._add(vector, f"w:{token}")
            if len(token) >= 4:
                padded = f"<{token}>"
                for index in range(len(padded) - 2):
                    self._add(vector, f"c:{padded[index:index + 3]}")

        norm = math.sqrt(sum(value * value for value in vector))
        if norm:
            vector = [value / norm for value in vector]
        return vector

    def _add(self, vector: list[float], feature: str) -> None:
        digest = hashlib.blake2b(feature.encode("utf-8"), digest_size=8).digest()
        value = int.from_bytes(digest, "big")
        sign = 1.0 if value & 1 else -1.0
        vector[(value >> 1) % self.dimension] += sign


class FastEmbedEmbedder:
    """Optional real multilingual model (ONNX, CPU-friendly, ~120 MB)."""

    dimension = DIMENSION

    def __init__(self, model_name: str) -> None:
        from fastembed import TextEmbedding

        self._model = TextEmbedding(model_name=model_name)
        self._model_name = model_name

    def embed(self, text: str) -> list[float]:
        vector = next(iter(self._model.embed([text])))
        return [float(value) for value in vector]


def build_embedder(provider: str, model_name: str) -> Embedder:
    if provider == "fastembed":
        try:
            return FastEmbedEmbedder(model_name)
        except Exception:
            # Missing optional dependency or model: stay functional offline.
            return HashingEmbedder()
    return HashingEmbedder()


def cosine(left: list[float], right: list[float]) -> float:
    return sum(a * b for a, b in zip(left, right))
