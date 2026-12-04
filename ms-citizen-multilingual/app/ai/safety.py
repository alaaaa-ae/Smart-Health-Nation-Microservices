UNSAFE_PATTERNS = (
    "diagnostic",
    "diagnostique",
    "diagnostiquer",
    "diagnose",
    "prescri",
    "ordonnance",
    "posologie",
    "dosage",
    "dose",
    "traitement",
    "guerir",
    "guérir",
    "تشخيص",
    "وصفة",
    "جرعة",
    "دوز",
    "علاج",
    "دوا",
)


def is_safe_request(message: str) -> bool:
    normalized = message.casefold()
    return not any(pattern in normalized for pattern in UNSAFE_PATTERNS)


def safety_response(language: str) -> str:
    messages = {
        "fr": "Je peux fournir une information générale, mais je ne peux pas diagnostiquer ni prescrire. Consultez un professionnel de santé.",
        "ar": "يمكنني تقديم معلومات عامة، لكن لا يمكنني التشخيص أو وصف العلاج. يرجى استشارة مهني صحي.",
        "darija": "نقدر نعطيك معلومات عامة، ولكن ما نقدرش نشخّص ولا نوصف العلاج. سول مهني صحي.",
        "zgh": "ⵣⵎⵔⵖ ⴰⴷ ⴽⵯⵛⵎ ⵉⵙⵍⴰⵏ ⵉⵎⴰⵣⵉⵖⵏ، ⵎⴰⵛⴰ ⵓⵔ ⵣⵎⵔⵖ ⴰⴷ ⵙⵙⵏⵖ ⵏⵉⵖ ⴰⴷ ⵙⵙⵔⵙⵖ ⴰⵙⵙⵏⴼ. ⵙⵇⵙⴰ ⴰⵎⵙⵙⵉⵡⴰⴹ ⵏ ⵓⵙⵏⴰⵡ.",
    }
    return messages.get(language, messages["fr"])
