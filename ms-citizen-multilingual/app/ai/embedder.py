"""Embedding providers.

The default provider is deterministic and dependency-free, so the service runs
offline (tests, demo on a small machine). Production can switch to a real
multilingual model with ``EMBEDDING_PROVIDER=fastembed``; both expose the same
contract and produce 384-dimension vectors, matching the pgvector column.
"""

import hashlib
import logging
import math
import os
import re
from typing import Protocol

logger = logging.getLogger(__name__)

DIMENSION = 384

_TOKEN_RE = re.compile(r"[a-z0-9\u00e0-\u00ff\u0600-\u06ff\u2d30-\u2d7f]+", re.IGNORECASE)

_STOPWORDS = frozenset(
    "le la les de des du un une et en a au aux pour par avec sans sur dans que qui "
    "quoi comment ou est sont ce cette ces mon ma mes votre vos nos notre je tu il "
    "elle on nous vous ils elles plus pas ne se sa son ses the of to and is are".split()
)


class Embedder(Protocol):
    dimension: int
    provider: str
    model_name: str

    # Documents and questions are embedded through separate entry points so a
    # model that expects instruction prefixes (E5: "passage:"/"query:") keeps
    # index vectors and query vectors comparable. The hashing fallback ignores
    # the distinction, but callers must still use the right method.
    def embed(self, text: str) -> list[float]: ...

    def embed_document(self, text: str) -> list[float]: ...

    def embed_query(self, text: str) -> list[float]: ...


def _tokens(text: str) -> list[str]:
    return [token for token in _TOKEN_RE.findall(text.casefold()) if token not in _STOPWORDS]


class HashingEmbedder:
    """Signed feature hashing over words and character trigrams."""

    dimension = DIMENSION
    provider = "hashing"
    model_name = "signed-feature-hashing-v1"

    def embed_document(self, text: str) -> list[float]:
        return self.embed(text)

    def embed_query(self, text: str) -> list[float]:
        return self.embed(text)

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


# fastembed 0.9 ships e5-large but not the small variant, so register it from
# its ONNX export. Xenova mirrors the same weights as a dynamically quantized
# uint8 file (~118 MB), which runs on plain AVX2 CPUs; the intfloat file is
# int8 with AVX-512 VNNI instructions and fails on consumer Intel CPUs.
_CUSTOM_FASTEMBED_MODELS = {
    "intfloat/multilingual-e5-small": {
        "hf": "Xenova/multilingual-e5-small",
        "model_file": "onnx/model_quantized.onnx",
        "size_in_gb": 0.12,
    },
}


def _register_custom_model(TextEmbedding, model_name: str) -> None:
    supported = {entry["model"] for entry in TextEmbedding.list_supported_models()}
    if model_name in supported:
        return
    spec = _CUSTOM_FASTEMBED_MODELS.get(model_name)
    if spec is None:
        return
    from fastembed.common.model_description import ModelSource, PoolingType

    TextEmbedding.add_custom_model(
        model=model_name,
        pooling=PoolingType.MEAN,
        normalization=True,
        sources=ModelSource(hf=spec["hf"]),
        dim=DIMENSION,
        model_file=spec["model_file"],
        description="Multilingual E5 small, quantized ONNX export",
        license="MIT",
        size_in_gb=spec["size_in_gb"],
    )


def _sanitize_no_proxy() -> None:
    # huggingface_hub builds an httpx client from NO_PROXY and httpx rejects
    # bracketed IPv6 entries such as "[::1]" (Invalid port). Strip the brackets
    # in this process only, leaving the user's environment untouched.
    raw = os.environ.get("NO_PROXY")
    if not raw or "[" not in raw:
        return
    cleaned = ",".join(entry.replace("[", "").replace("]", "") for entry in raw.split(","))
    os.environ["NO_PROXY"] = cleaned
    if "no_proxy" in os.environ:
        os.environ["no_proxy"] = cleaned


class FastEmbedEmbedder:
    """Optional real multilingual model (ONNX, CPU-friendly, ~120 MB)."""

    dimension = DIMENSION
    provider = "fastembed"

    def __init__(self, model_name: str) -> None:
        _sanitize_no_proxy()
        from fastembed import TextEmbedding

        _register_custom_model(TextEmbedding, model_name)
        self._model = TextEmbedding(model_name=model_name)
        self.model_name = model_name
        # The pgvector column is fixed at 384 dimensions: refuse a model whose
        # output would make every insert fail.
        probe = list(self._model.embed(["query: dimension probe"]))[0]
        if len(probe) != DIMENSION:
            raise ValueError(
                f"{model_name} returns {len(probe)} dimensions, expected {DIMENSION}"
            )

    def embed_document(self, text: str) -> list[float]:
        return self.embed(f"passage: {text}")

    def embed_query(self, text: str) -> list[float]:
        return self.embed(f"query: {text}")

    def embed(self, text: str) -> list[float]:
        vector = next(iter(self._model.embed([text])))
        return [float(value) for value in vector]


def build_embedder(provider: str, model_name: str) -> Embedder:
    if provider == "fastembed":
        try:
            return FastEmbedEmbedder(model_name)
        except Exception:
            # Missing optional dependency or model: stay functional offline,
            # but say so: a silent quality drop is harder to diagnose than a
            # warning in the service log.
            logger.warning(
                "fastembed unavailable (%s): using the hashing embedder; "
                "the stored index will be rebuilt with hashing vectors",
                model_name,
                exc_info=True,
            )
            return HashingEmbedder()
    return HashingEmbedder()


def cosine(left: list[float], right: list[float]) -> float:
    return sum(a * b for a, b in zip(left, right))
