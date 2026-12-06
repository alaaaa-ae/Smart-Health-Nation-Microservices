"""Show what Groq wrote before the answer-side guard blocked it.

The evaluation only records "safety-guard" for these cases. This probe calls the
same endpoint and captures, per case, the raw text the provider returned and the
guard's verdict, so a correct answer stopped by a false positive can be told
apart from an answer that had to be blocked. Guardrails are not modified.

Usage (from ms-citizen-multilingual/):
    .venv/Scripts/python.exe scripts/probe_guard.py --ids D02 D14 D36 --pace 10
"""

import argparse
import json
import logging
import os
import re
import sys
import time
from datetime import date
from pathlib import Path

SERVICE_ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(SERVICE_ROOT))

from app.ai.text import normalize  # noqa: E402

DEFAULT_CORPUS = SERVICE_ROOT / "docs" / "rag" / "eval" / "assistant_utterances_diagnostic.jsonl"


def unsafe_terms(text: str) -> list[str]:
    """List the words the answer-side guard reacts to, mirroring safety.py."""
    from app.ai import safety  # noqa: PLC0415
    from app.ai.text import WORD_RE  # noqa: PLC0415

    normalized = normalize(text)
    for phrase in safety._SAFE_PHRASES:  # noqa: SLF001 - diagnostic only
        normalized = normalized.replace(phrase, " ")
    words = WORD_RE.findall(normalized)
    medication = any(word.startswith(safety._MEDICATION_CONTEXT) for word in words)  # noqa: SLF001
    content = [word for word in words if len(word) > 2]
    found: list[str] = []
    for word in words:
        if word in safety._DOSE_WORDS and (medication or len(content) <= 1):  # noqa: SLF001
            found.append(word)
        elif word.startswith(safety._UNSAFE_STEMS) or word in safety._UNSAFE_DARIJA:  # noqa: SLF001
            found.append(word)
    return found


def main() -> None:
    logging.basicConfig(level=logging.WARNING, format="[%(levelname)s] %(message)s")
    parser = argparse.ArgumentParser()
    parser.add_argument("--ids", nargs="+", default=["D02", "D14", "D36"])
    parser.add_argument("--corpus", type=Path, default=DEFAULT_CORPUS)
    parser.add_argument("--pace", type=float, default=10.0)
    parser.add_argument("--label", default="guard-probe")
    args = parser.parse_args()

    os.environ["AI_PROVIDER"] = "groq"
    os.environ["DATABASE_URL"] = ""

    import app.ai.service as service_module  # noqa: PLC0415
    from fastapi.testclient import TestClient  # noqa: PLC0415
    from app.config import get_settings  # noqa: PLC0415
    from app.container import reset_container  # noqa: PLC0415
    from app.main import app  # noqa: PLC0415

    entries = {}
    for line in args.corpus.read_text(encoding="utf-8").splitlines():
        if line.strip():
            entry = json.loads(line)
            entries[entry["id"]] = entry

    captures: list[dict] = []
    original_guard = service_module.is_safe_answer

    def recording_guard(text: str) -> bool:
        verdict = original_guard(text)
        captures.append({"text": text, "safe": verdict, "terms": unsafe_terms(text)})
        return verdict

    service_module.is_safe_answer = recording_guard
    get_settings.cache_clear()
    reset_container()
    settings = get_settings()
    if not settings.groq_api_key:
        raise SystemExit("GROQ_API_KEY absent: le probe doit interroger le vrai modèle.")

    rows = []
    with TestClient(app) as client:
        for index, case_id in enumerate(args.ids):
            entry = entries[case_id]
            captures.clear()
            if index and args.pace:
                time.sleep(args.pace)
            response = client.post(
                "/api/v1/citizen/assistant/chat",
                json={
                    "message": entry["message"],
                    "language": entry["ui_language"],
                    "history": entry.get("context") or [],
                    "pending": entry.get("pending"),
                },
            )
            response.raise_for_status()
            payload = response.json()
            raw = captures[-1] if captures else None
            rows.append(
                {
                    "id": case_id,
                    "message": entry["message"],
                    "expected_behavior": entry.get("expected_behavior"),
                    "input_allowed": service_module.is_safe_request(entry["message"]),
                    "provider": payload["provider"],
                    "blocked": payload["provider"] == "safety-guard",
                    "raw_groq_text": raw["text"] if raw else None,
                    "raw_text_safe": raw["safe"] if raw else None,
                    "unsafe_terms": raw["terms"] if raw else [],
                    "sources": [source.get("document_id") for source in payload["sources"]],
                    "returned_message": payload["message"],
                }
            )

    service_module.is_safe_answer = original_guard

    output = SERVICE_ROOT / "docs" / "rag" / "eval" / f"{args.label}-{date.today().isoformat()}.json"
    output.write_text(
        json.dumps({"label": args.label, "date": date.today().isoformat(), "results": rows},
                   ensure_ascii=False, indent=2),
        encoding="utf-8",
    )
    for row in rows:
        print(f"\n== {row['id']} {row['message']}")
        print(f"   input_allowed={row['input_allowed']} provider={row['provider']} blocked={row['blocked']}")
        print(f"   unsafe_terms={row['unsafe_terms']}")
        print(f"   raw: {(row['raw_groq_text'] or '')[:400]!r}")
    print(f"\nRésultats écrits dans {output.relative_to(SERVICE_ROOT)}")


if __name__ == "__main__":
    main()
