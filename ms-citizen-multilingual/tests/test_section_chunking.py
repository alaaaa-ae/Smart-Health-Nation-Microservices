from pathlib import Path

from app.ai.rag import _embedding_text, _split_chunks, build_index
from app.config import Settings


class RecordingEmbedder:
    provider = "hashing"
    model_name = "recording"

    def __init__(self) -> None:
        self.document_texts: list[str] = []

    def embed_document(self, text: str) -> list[float]:
        self.document_texts.append(text)
        return [0.0]

    def embed_query(self, text: str) -> list[float]:
        return [0.0]


def test_chunks_never_merge_two_sections() -> None:
    text = (
        "# Titre\n\n"
        "## Première section\n\n"
        "Texte de la première section.\n\n"
        "## Deuxième section\n\n"
        "Texte de la deuxième section."
    )

    chunks = _split_chunks(text)

    assert [chunk.path for chunk in chunks] == [
        ("Titre",),
        ("Titre", "Première section"),
        ("Titre", "Deuxième section"),
    ]
    assert "Texte de la deuxième section" not in chunks[1].text
    assert "Texte de la première section" not in chunks[2].text
    assert chunks[2].text.startswith("## Deuxième section")


def test_long_section_splits_and_keeps_heading() -> None:
    paragraph = "Une phrase assez longue pour remplir le chunk. " * 4
    text = f"# Titre\n\n## Section longue\n\n{paragraph}\n\n{paragraph}\n\n{paragraph}"

    chunks = _split_chunks(text, max_chars=300)
    section_chunks = [chunk for chunk in chunks if chunk.path == ("Titre", "Section longue")]

    assert len(section_chunks) > 1
    assert all(chunk.text.startswith("## Section longue") for chunk in section_chunks)
    assert all(len(chunk.text) <= 300 for chunk in section_chunks)


def test_heading_levels_build_a_path() -> None:
    text = "# Doc\n\n## A\n\n### A.1\n\nContenu."

    chunks = _split_chunks(text)

    assert chunks[-1].path == ("Doc", "A", "A.1")


def test_preamble_before_first_heading_is_kept() -> None:
    chunks = _split_chunks("Préambule sans titre.\n\n# Titre\n\nSuite.")

    assert chunks[0].path == ()
    assert chunks[0].text == "Préambule sans titre."


def test_embedding_text_carries_document_section_path() -> None:
    chunk = _split_chunks("# Doc\n\n## Alertes\n\nTexte.")[-1]

    text = _embedding_text("portal-03-alertes", "Doc", chunk)

    assert text.startswith("portal-03-alertes · Doc · Alertes")
    assert "Texte." in text


def test_build_index_embeds_section_path() -> None:
    embedder = RecordingEmbedder()
    settings = Settings(knowledge_manifest="docs/rag/knowledge-manifest.json")

    documents = build_index(settings, embedder)

    assert documents
    assert len(embedder.document_texts) == sum(
        len(document.chunks) for document in documents
    )
    assert any(
        "portal-07-limites · Limites de l'assistant · Ce que l'assistant ne fait jamais"
        in text
        for text in embedder.document_texts
    )
    assert all(
        chunk.content.strip() for document in documents for chunk in document.chunks
    )
