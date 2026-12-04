"""Groq adapter.

Groq only reformulates the approved passages it receives. It is never the
source of truth and never receives personal or medical data.
"""

import json
from urllib import request

GROQ_URL = "https://api.groq.com/openai/v1/chat/completions"

SYSTEM_PROMPT = (
    "Tu es l'assistant citoyen du portail santé marocain. "
    "Réponds UNIQUEMENT à partir du contexte fourni, dans la langue demandée. "
    "Si le contexte ne contient pas la réponse, dis-le clairement. "
    "Le contexte contient un catalogue avec des statuts (IMPLEMENTÉ, SQUELETTE, "
    "PROTOTYPE, À DÉVELOPPER). Ne dis jamais qu'une fonctionnalité est disponible "
    "si son statut n'est pas IMPLEMENTÉ : dis qu'elle est prévue mais pas encore "
    "disponible. N'invente jamais d'endpoint ni de fonctionnalité. "
    "Ne donne jamais de diagnostic, de prescription, de dosage ni de conseil de "
    "traitement. Sois concis (5 phrases maximum)."
)

_HISTORY_LIMIT = 8
_HISTORY_CHARS = 600


def _format_history(history: list[tuple[str, str]]) -> str:
    lines = []
    for role, text in history[-_HISTORY_LIMIT:]:
        speaker = "Citoyen" if role == "user" else "Assistant"
        lines.append(f"{speaker}: {text.strip()[:_HISTORY_CHARS]}")
    return "\n".join(lines)


class GroqProvider:
    name = "groq"

    def __init__(self, api_key: str, model: str, timeout_seconds: float = 20.0) -> None:
        self._api_key = api_key
        self._model = model
        self._timeout = timeout_seconds

    def generate(
        self,
        question: str,
        passages: list[str],
        language: str,
        history: list[tuple[str, str]] | None = None,
    ) -> str:
        context = "\n\n---\n\n".join(passages)
        parts = [f"Langue de réponse: {language}"]
        recent = _format_history(history or [])
        if recent:
            parts.append(f"Conversation récente (contexte, pas une source):\n{recent}")
        parts.append(f"Contexte approuvé:\n{context}")
        parts.append(f"Question: {question}")
        prompt = "\n\n".join(parts)
        payload = json.dumps(
            {
                "model": self._model,
                "temperature": 0.2,
                "max_tokens": 400,
                "messages": [
                    {"role": "system", "content": SYSTEM_PROMPT},
                    {"role": "user", "content": prompt},
                ],
            }
        ).encode("utf-8")
        req = request.Request(
            GROQ_URL,
            data=payload,
            headers={
                "Authorization": f"Bearer {self._api_key}",
                "Content-Type": "application/json",
                # Groq's edge rejects the default Python-urllib user agent with a 403.
                "User-Agent": "ms-citizen-multilingual/0.2",
            },
            method="POST",
        )
        with request.urlopen(req, timeout=self._timeout) as response:
            data = json.load(response)
        return data["choices"][0]["message"]["content"].strip()
