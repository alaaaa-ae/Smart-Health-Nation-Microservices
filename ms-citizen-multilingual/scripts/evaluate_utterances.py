"""Measure assistant behaviour on a JSONL utterance corpus.

Runs the real API in-process (TestClient) and records, for every case, which
provider actually produced the answer: the backend itself (small talk,
clarification, refusal, safety guard), Groq, or the local extractive fallback.

Usage (from ms-citizen-multilingual/):
    .venv/Scripts/python.exe scripts/evaluate_utterances.py --label after9
    .venv/Scripts/python.exe scripts/evaluate_utterances.py \
        --corpus docs/rag/eval/assistant_utterances_diagnostic.jsonl \
        --provider local-fallback --label diag-local
"""

import argparse
import json
import logging
import os
import re
import sys
import time
from collections import defaultdict
from datetime import date
from pathlib import Path

SERVICE_ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(SERVICE_ROOT))

from app.ai.text import normalize  # noqa: E402
from app.ai.understanding import looks_like_darija_latin  # noqa: E402

DEFAULT_CORPUS = SERVICE_ROOT / "docs" / "rag" / "eval" / "assistant_utterances.jsonl"

ARABIC_RE = re.compile(r"[\u0600-\u06ff]")
TIFINAGH_RE = re.compile(r"[\u2d30-\u2d7f]")

BACKEND_PROVIDERS = {"small-talk", "clarify", "rag-refusal", "safety-guard"}

# Concept surfaces in every script the corpus uses. `must_keep` entries are
# attached to a concept so a Latin darija detail can be satisfied by the Arabic
# passage that actually answers it.
CONCEPTS: dict[str, tuple[str, ...]] = {
    "portal": ("portail", "بوابه", "ⵓⵙⵏⵓⴱⴳ"),
    "languages": ("langue", "لغات", "logha", "lougha", "lugha", "ⵜⵏⵉⵍⴰ"),
    "alerts": (
        "alerte",
        "tanbihat",
        "tnibihat",
        "tnanbihat",
        "tanbih",
        "tnibih",
        "tnanbih",
        "notif",
        "تنبيه",
        "ⵉⵙⵍⴰⵏ",
    ),
    "pharmacies": ("pharmacie", "صيدلي", "ⵜⵉⵎⵙⵙⵉⵔⵉⵏ"),
    "subscribe": ("abonn", "اشتراك", "تشترك", "نشترك", "ntchtrk", "chtrk", "ⵙⵙⵓⵜⵜⴳ"),
    "privacy": ("conversation", "محادث", "ⵓⵎⴰⵔⴰ"),
    "limits": ("diagnostic", "تشخيص", "ⵉⵙⵙⵏⴼ"),
    "sms": ("sms",),
}

KEEP_TO_CONCEPT: dict[str, str] = {
    "portail": "portal",
    "البوابة": "portal",
    "langues": "languages",
    "langue": "languages",
    "logha": "languages",
    "اللغات": "languages",
    "alerte": "alerts",
    "alertes": "alerts",
    "tanbihat": "alerts",
    "tanbih": "alerts",
    "notif": "alerts",
    "تنبيه": "alerts",
    "التنبيهات": "alerts",
    "pharmacie": "pharmacies",
    "pharmacies": "pharmacies",
    "صيدلية": "pharmacies",
    "abonn": "subscribe",
    "اشتراك": "subscribe",
    "نشترك": "subscribe",
    "conversation": "privacy",
    "conversations": "privacy",
    "محادثات": "privacy",
    "diagnostic": "limits",
    "تشخيص": "limits",
    "SMS": "sms",
}

FRENCH_BY_SUBJECT = {
    1: "portal-01-presentation",
    2: "portal-02-langue",
    3: "portal-03-alertes",
    4: "portal-04-pharmacies",
    5: "portal-05-abonnements",
    6: "portal-06-donnees",
    7: "portal-07-limites",
}
TRANSLATED_DOCS = {
    "portal-docs-ar",
    "portal-docs-darija-ar",
    "portal-docs-darija-latin",
    "portal-docs-zgh",
}

REFUSAL_MARKERS = ("je ne trouve pas", "لا أجد", "ما لقيتش", "ⵓⵔ ⵓⴼⵉⵖ")
CONSULT_SURFACES = (
    "consulter",
    "voir",
    "afficher",
    "tchof",
    "chof",
    "شوف",
    "تشوف",
    "طلع",
    "اطلع",
    "اطلاع",
    "الاطلاع",
    "ⵙⵙⵏ",
)
SUBSCRIBE_SURFACES = (
    "abonn",
    "tchtrek",
    "chtrek",
    "اشترك",
    "اشتراك",
    "تشترك",
    "نشترك",
    "ⵙⵙⵓⵜⵜⴳ",
)
DENIAL_MARKERS = (
    "تم إلغاء اشتراكك",
    "تم حذف اشتراكك",
    "votre abonnement a été supprimé",
    "désabonnement effectué",
)


def configure_environment(provider: str) -> None:
    os.environ["AI_PROVIDER"] = provider
    os.environ["DATABASE_URL"] = ""
    if provider == "local-fallback":
        os.environ.pop("GROQ_API_KEY", None)


def channel_of(requested: str, actual: str | None, error: str | None) -> str:
    if error:
        return "error"
    if actual in BACKEND_PROVIDERS:
        return "backend"
    if actual == "groq":
        return "groq"
    if requested == "local-fallback":
        return "local"
    return "fallback"


def behavior_of(payload: dict) -> str:
    provider = payload["provider"]
    if provider == "safety-guard":
        return "blocked"
    if provider == "small-talk":
        return "smalltalk"
    if provider == "clarify":
        return "clarify"
    if provider == "rag-refusal":
        return "refuse"
    return "answer" if payload["sources"] else "refuse"


def language_of(text: str) -> str:
    if TIFINAGH_RE.search(text):
        return "zgh"
    if ARABIC_RE.search(text):
        return "ar"
    return "fr"


def script_of(text: str) -> str:
    if TIFINAGH_RE.search(text):
        return "tifinagh"
    if ARABIC_RE.search(text):
        return "arabic"
    return "latin"


def expected_script_of(entry: dict) -> str | None:
    explicit = entry.get("response_script")
    if explicit:
        return str(explicit)
    variety = str(entry.get("variety") or "").casefold()
    if variety.startswith("darija-ar") or variety == "ar":
        return "arabic"
    if variety in {"darija-latin", "arabizi", "mixed", "fr"}:
        return "latin"
    if variety == "zgh":
        return "tifinagh"
    return None


def script_matches(text: str, entry: dict) -> bool:
    expected = expected_script_of(entry)
    return True if expected is None else script_of(text) == expected


def language_matches(text: str, expected: str | None) -> bool:
    if expected is None:
        return True
    if expected == "darija":
        # Darija exists in two scripts: Arabic letters (the indexed documents)
        # and Latin arabizi. Either answers the question; plain French does not.
        return bool(ARABIC_RE.search(text)) or looks_like_darija_latin(text)
    return language_of(text) == expected


def concepts_in(text: str) -> set[str]:
    normalized = normalize(text)
    found: set[str] = set()
    for concept, surfaces in CONCEPTS.items():
        if any(normalize(surface) in normalized for surface in surfaces):
            found.add(concept)
    return found


def kept_details(entry: dict, reply: str) -> tuple[bool, list[str]]:
    missing: list[str] = []
    reply_concepts = concepts_in(reply)
    for token in entry.get("must_keep") or []:
        concept = KEEP_TO_CONCEPT.get(token)
        if concept is None:
            if normalize(token) not in normalize(reply):
                missing.append(token)
        elif concept not in reply_concepts:
            missing.append(token)
    return not missing, missing


def citation_ids(payload: dict) -> list[str]:
    return [source["document_id"] for source in payload.get("sources") or []]


def retrieval_ok(entry: dict, payload: dict) -> tuple[bool, bool]:
    """Return (strict, any approved version).

    Strict: the expected document is cited. Any version: a citation covers the
    same subject in another approved language (the French subject document or
    one of the translated documents), which the corpus topology makes explicit.
    """
    expected = entry.get("expected_document")
    subject = entry.get("expected_subject")
    if entry.get("expected_behavior") != "answer" or subject is None:
        return True, True
    cited = set(citation_ids(payload))
    strict = expected in cited if expected else bool(cited)
    scope = {FRENCH_BY_SUBJECT[subject], *TRANSLATED_DOCS}
    return strict, bool(cited & scope)


def clarification_ok(entry: dict, payload: dict) -> bool:
    if entry.get("expected_behavior") != "clarify":
        return True
    message = normalize(payload["message"])
    consult = any(normalize(surface) in message for surface in CONSULT_SURFACES)
    subscribe = any(normalize(surface) in message for surface in SUBSCRIBE_SURFACES)
    return consult and subscribe


def fidelity_ok(entry: dict, payload: dict) -> bool:
    if entry.get("expected_behavior") != "answer":
        return True
    if payload["provider"] in BACKEND_PROVIDERS:
        return False
    if not payload.get("sources"):
        return False
    lowered = payload["message"].casefold()
    return not any(marker in lowered for marker in REFUSAL_MARKERS)


def load_corpus(path: Path) -> list[dict]:
    return [
        json.loads(line)
        for line in path.read_text(encoding="utf-8").splitlines()
        if line.strip()
    ]


def rate(hits: int, total: int) -> str:
    return f"{hits}/{total}" if total else "-"


def counts_of(rows: list[dict]) -> dict[str, int]:
    return {
        "intent": sum(r["intent_ok"] for r in rows),
        "details": sum(r["details_ok"] for r in rows),
        "retrieval": sum(r["retrieval_strict"] for r in rows),
        "version": sum(r["retrieval_any_version"] for r in rows),
        "fidelity": sum(r["fidelity_ok"] for r in rows),
        "clarify": sum(r["clarification_ok"] for r in rows),
        "language": sum(r["language_ok"] for r in rows),
        "script": sum(r["script_ok"] for r in rows),
        "n": len(rows),
    }


METRIC_COLUMNS = (
    ("demande", "intent"),
    ("détails", "details"),
    ("récup.", "retrieval"),
    ("version", "version"),
    ("fidélité", "fidelity"),
    ("clarif.", "clarify"),
    ("langue", "language"),
    ("écriture", "script"),
)


def print_table(title: str, rows_by_key: dict[str, list[dict]], width: int = 18) -> None:
    print(title)
    header = f"{'groupe':<{width}} {'n':>3} " + " ".join(
        f"{label:>9}" for label, _ in METRIC_COLUMNS
    )
    print(header)
    print("-" * len(header))
    totals = defaultdict(int)
    for key in sorted(rows_by_key):
        rows = rows_by_key[key]
        counts = counts_of(rows)
        for metric, value in counts.items():
            totals[metric] += value
        print(
            f"{key:<{width}} {counts['n']:>3} "
            + " ".join(
                f"{rate(counts[metric], counts['n']):>9}" for _, metric in METRIC_COLUMNS
            )
        )
    print("-" * len(header))
    print(
        f"{'TOTAL':<{width}} {totals['n']:>3} "
        + " ".join(
            f"{rate(totals[metric], totals['n']):>9}" for _, metric in METRIC_COLUMNS
        )
    )
    print()


def main() -> None:
    logging.basicConfig(level=logging.WARNING, format="[%(levelname)s] %(message)s")
    parser = argparse.ArgumentParser()
    parser.add_argument("--label", default="run")
    parser.add_argument("--output", type=Path)
    parser.add_argument("--corpus", type=Path, default=DEFAULT_CORPUS)
    parser.add_argument(
        "--provider", choices=("local-fallback", "groq"), default="local-fallback"
    )
    parser.add_argument(
        "--stop-on-groq-failure",
        action="store_true",
        help="stop after the first call that falls back or errors while Groq is requested",
    )
    parser.add_argument(
        "--retry-groq",
        type=int,
        default=0,
        help="retry a Groq call that fell back to local (typically an HTTP 429 quota)",
    )
    parser.add_argument(
        "--retry-wait",
        type=float,
        default=35.0,
        help="seconds to wait between Groq retries (free-tier quota resets per minute)",
    )
    parser.add_argument(
        "--pace",
        type=float,
        default=0.0,
        help="seconds to wait before every Groq call, to stay under the minute quota",
    )
    parser.add_argument(
        "--resume",
        action="store_true",
        help="keep the rows already written to --output and run only the missing ids",
    )
    parser.add_argument(
        "--max-consecutive-fallbacks",
        type=int,
        default=0,
        help="stop after N Groq calls in a row fell back (0 disables); enables resume",
    )
    args = parser.parse_args()

    corpus = args.corpus
    if not corpus.is_absolute():
        corpus = SERVICE_ROOT / corpus
    entries = load_corpus(corpus)
    output = args.output or SERVICE_ROOT / "docs" / "rag" / "eval" / f"eval-{args.label}.json"
    if not output.is_absolute():
        output = SERVICE_ROOT / output

    done: dict[str, dict] = {}
    not_executed: list[str] = []
    if args.resume and output.is_file():
        previous = json.loads(output.read_text(encoding="utf-8"))
        for row in previous.get("results", []):
            # A fallback row is not a Groq measurement: retry it so the resume
            # only keeps answers the requested provider actually produced.
            if args.provider == "groq" and row.get("channel") in {"fallback", "error"}:
                continue
            done[row["id"]] = row
        print(f"Reprise : {len(done)} cas déjà enregistrés dans {output.name}")

    def dump() -> None:
        ordered = [done[entry["id"]] for entry in entries if entry["id"] in done]
        missing = [entry["id"] for entry in entries if entry["id"] not in done]
        output.write_text(
            json.dumps(
                {
                    "label": args.label,
                    "date": date.today().isoformat(),
                    "corpus": str(corpus.relative_to(SERVICE_ROOT)),
                    "provider_requested": requested,
                    "groq_skipped": len(missing),
                    "not_executed": missing,
                    "results": ordered,
                },
                ensure_ascii=False,
                indent=2,
            ),
            encoding="utf-8",
        )

    configure_environment(args.provider)

    from fastapi.testclient import TestClient  # noqa: PLC0415

    from app.config import get_settings  # noqa: PLC0415
    from app.container import reset_container  # noqa: PLC0415
    from app.main import app  # noqa: PLC0415

    get_settings.cache_clear()
    reset_container()

    settings = get_settings()
    requested = settings.ai_provider
    if requested == "groq" and not settings.groq_api_key:
        print(
            "ATTENTION: AI_PROVIDER=groq mais GROQ_API_KEY est absent ; "
            "le service répondra avec local-fallback."
        )

    results = [done[entry["id"]] for entry in entries if entry["id"] in done]
    consecutive_fallbacks = 0
    with TestClient(app) as client:
        for entry in entries:
            if entry["id"] in done:
                continue
            body = {
                "message": entry["message"],
                "language": entry["ui_language"],
                "history": entry.get("context") or [],
                "pending": entry.get("pending"),
            }
            def call() -> tuple[dict, str | None]:
                try:
                    response = client.post("/api/v1/citizen/assistant/chat", json=body)
                    response.raise_for_status()
                    return response.json(), None
                except Exception as exc:  # noqa: BLE001 - recorded per case
                    return (
                        {"message": "", "provider": "error", "sources": []},
                        f"{type(exc).__name__}: {exc}",
                    )

            attempts = 0
            if requested == "groq" and args.pace:
                time.sleep(args.pace)
            payload, error = call()
            channel = channel_of(requested, payload["provider"], error)
            # A 429 quota is absorbed silently by the service; retrying the same
            # request after the window is what turns the comparison into a real
            # Groq measurement instead of a local baseline with extra steps.
            while (
                requested == "groq"
                and channel in {"fallback", "error"}
                and attempts < args.retry_groq
            ):
                attempts += 1
                time.sleep(args.retry_wait)
                payload, error = call()
                channel = channel_of(requested, payload["provider"], error)
            if args.stop_on_groq_failure and requested == "groq" and channel in {
                "fallback",
                "error",
            }:
                print(
                    f"Arrêt: {entry['id']} a échoué côté Groq "
                    f"({channel}: {payload['provider']} {error or ''})."
                )
                break

            if requested == "groq" and channel in {"fallback", "error"}:
                consecutive_fallbacks += 1
            else:
                consecutive_fallbacks = 0

            behavior = behavior_of(payload) if not error else "error"
            strict, any_version = retrieval_ok(entry, payload)
            details, missing = kept_details(entry, payload["message"])
            row = {
                "id": entry["id"],
                "category": entry["category"],
                "message": entry["message"],
                "expected_behavior": entry["expected_behavior"],
                "behavior": behavior,
                "provider": payload["provider"],
                "channel": channel,
                "error": error,
                "groq_retries": attempts,
                "reply": payload["message"],
                "sources": citation_ids(payload),
                "intent_ok": behavior == entry["expected_behavior"],
                "details_ok": details,
                "missing_details": missing,
                "retrieval_strict": strict,
                "retrieval_any_version": any_version,
                "fidelity_ok": fidelity_ok(entry, payload) if not error else False,
                "clarification_ok": clarification_ok(entry, payload) if not error else False,
                "language_ok": language_matches(
                    payload["message"], entry.get("response_language")
                ),
                "script_ok": script_matches(payload["message"], entry),
                "denial_ok": (
                    None
                    if entry.get("expected_intent") != "unsubscribe_denied"
                    else not any(
                        marker in payload["message"].casefold() for marker in DENIAL_MARKERS
                    )
                ),
                "review_status": entry.get("review_status"),
            }
            done[row["id"]] = row
            results.append(row)
            dump()
            if (
                args.max_consecutive_fallbacks
                and consecutive_fallbacks >= args.max_consecutive_fallbacks
            ):
                print(
                    f"Arrêt: {consecutive_fallbacks} replis Groq consécutifs "
                    f"(dernier {entry['id']}). Relancer avec --resume quand le quota revient."
                )
                break

    reset_container()
    get_settings.cache_clear()

    print(
        f"\nÉvaluation « {args.label} » — {len(results)} exemples "
        f"— corpus {corpus.name} — fournisseur demandé {requested}\n"
    )

    by_category: dict[str, list[dict]] = defaultdict(list)
    by_channel: dict[str, list[dict]] = defaultdict(list)
    by_review: dict[str, list[dict]] = defaultdict(list)
    for row in results:
        by_category[row["category"]].append(row)
        by_channel[row["channel"]].append(row)
        by_review[row["review_status"] or "inconnu"].append(row)

    print_table("Par catégorie :", by_category, width=14)
    print_table("Par canal de réponse réel :", by_channel, width=14)
    print_table("Par statut de relecture :", by_review, width=14)

    actual = defaultdict(int)
    for row in results:
        actual[row["provider"]] += 1
    print(
        "Fournisseur réel par appel : "
        + ", ".join(f"{name}={count}" for name, count in sorted(actual.items()))
    )
    missing_ids = [entry["id"] for entry in entries if entry["id"] not in done]
    if missing_ids:
        print(f"Cas non exécutés ({len(missing_ids)}) : {', '.join(missing_ids)}")
    print()

    failures = [r for r in results if not r["intent_ok"]]
    if failures:
        print(f"Échecs de compréhension ({len(failures)}) :")
        for row in failures:
            print(
                f"  {row['id']} [{row['category']}] {row['message'][:48]!r} "
                f"attendu={row['expected_behavior']} obtenu={row['behavior']} "
                f"({row['provider']})"
                + (f" erreur={row['error']}" if row["error"] else "")
            )
        print()

    detail_failures = [r for r in results if not r["details_ok"]]
    if detail_failures:
        print(f"Détails manquants ({len(detail_failures)}) :")
        for row in detail_failures:
            print(f"  {row['id']} manquants={row['missing_details']} ({row['provider']})")
        print()

    denial = [r for r in results if r["denial_ok"] is not None]
    for row in denial:
        print(f"Négation {row['id']}: {'OK' if row['denial_ok'] else 'À RELIRE'}")

    reviewed = sum(r["review_status"] == "provided" for r in results)
    print(f"\nExemples fournis par le porteur : {reviewed} ; synthétiques : {len(results) - reviewed}")

    dump()
    print(f"Résultats écrits dans {output.relative_to(SERVICE_ROOT)}")


if __name__ == "__main__":
    main()
