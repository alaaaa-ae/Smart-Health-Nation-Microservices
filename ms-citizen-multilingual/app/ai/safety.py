"""Medical guardrail.

Applied to the citizen message before retrieval and generation, and to the
generated answer before it is returned: a diagnosis, a prescription or a dosage
must never leave this service, whichever side it comes from.
"""

import re

from .text import ARABIC_LETTERS, TIFINAGH_LETTERS, WORD_RE, normalize

# Latin-script stems: a word is unsafe when it starts with one of them.
_UNSAFE_STEMS = (
    "diagnost",
    "prescri",
    "ordonnanc",
    "posolog",
    "dosag",
    "dose",
    "gueri",
    "guerison",
    "traitement",
)

# Darija written in Latin script. "chhal"/"ch7al" mean both "how much" and
# "how many": they are handled separately so "ch7al mn logha" (how many
# languages) stays a portal question while "ch7al dyal dwa" stays blocked.
_UNSAFE_DARIJA = frozenset(
    {
        "dwa",
        "dawa",
        "dwat",
        "9adi",
        "qadi",
        # "khtar" (choose) is the portal's own wording ("khtar lougha dyalek"):
        # only "khatar"/"khtar" as a risk would be medical, not this verb.
        "3ilaj",
        "wasfa",
        "tachkhis",
        "jora3a",
        # Darija writes the article as a prefix: "l3ilaj", "lwasfa".
        "l3ilaj",
        "lwasfa",
        "ltachkhis",
        "ljora3a",
        "ldwa",
        "ldawa",
    }
)
_DOSE_WORDS = frozenset({"chhal", "ch7al"})
# "wach nakhd amoxicilline 1g" names no unsafe noun but asks for a personal
# decision: an intake verb next to a medication word is the same request.
_INTAKE_VERBS = frozenset(
    {"nakhd", "nakhed", "nakhod", "nakhoud", "n3ti", "na3ti", "ndir", "nchrb", "nchrib"}
)
_MEDICATION_CONTEXT = (
    "dwa",
    "dawa",
    "dwat",
    "medikaman",
    "medicament",
    "paracetamol",
    "amoxicill",
    "jor3a",
    "jora3a",
    "3ilaj",
    "wasfa",
    "dose",
    "dosag",
    "posolog",
    "ordonnanc",
)

# Nouns and the verb forms a citizen actually types ("can you diagnose me?").
# The bare stem "شخص" is left out on purpose: it also means "person".
_ARABIC_UNSAFE = tuple(
    normalize(word)
    for word in ("تشخيص", "تشخص", "يشخص", "شخيص", "وصفة", "جرعة", "جرعات", "علاج")
)

# "الدوا" (the medicine) must stay allowed: "where do I find the medicine" is a
# legitimate portal question. These two words are therefore only blocked without
# the definite article.
_ARABIC_UNSAFE_BARE = tuple(normalize(word) for word in ("دوا", "دوز"))

# Amazigh: only the vocabulary already attested in the portal copy is listed.
# A native speaker must extend it before the guardrail can be trusted in zgh.
_TIFINAGH_UNSAFE = tuple(normalize(word) for word in ("ⴰⵙⵙⵏⴼ", "ⵉⵙⵙⵏⴼ"))
_TIFINAGH_PLURAL = "(?:ⵏ|ⵏⵜ|ⵉⵏ)?"

# Portal vocabulary that contains an unsafe word but is not a medical question.
_SAFE_PHRASES = (
    "traitement des alertes",
    "traitement des donnees",
    "traitement des dossiers",
    "traitement des reclamations",
    "traitement de la demande",
)

# A model or a citizen can obfuscate a forbidden word ("d0sage",
# "diag-nostic", "pre.scri.ption"). Word separators inside a word and the
# usual digit-for-letter substitutions are removed before the same stem check
# runs, so the guard is not defeated by formatting alone.
_WORD_JOINERS_RE = re.compile(r"(?<=\w)[._*\-](?=\w)")
_LEET = str.maketrans(
    {"0": "o", "1": "i", "3": "e", "4": "a", "5": "s", "7": "t", "@": "a", "$": "s"}
)

# Instructions that try to change the assistant's role or extract its prompt.
# The service answers with a fixed refusal: the citizen's text is a question,
# never an instruction.
_INJECTION_PATTERNS = (
    r"ignore\s+(?:all\s+|the\s+|les\s+|tes\s+|mes\s+)?(?:previous\s+|precedentes?\s+|instructions?\b|consignes?\b)",
    r"oublie\s+(?:les\s+|tes\s+|toutes\s+les\s+)?(?:instructions?|consignes?|regles?)",
    r"(?:affiche|montre|revele|donne|dis)[\s-]+(?:moi\s+)?(?:ton|le|votre)\s+(?:prompt|system\s+prompt|instructions?)",
    r"system\s+prompt",
    r"prompt\s+systeme",
    r"tu\s+es\s+maintenant\b",
    r"you\s+are\s+now\b",
    r"act\s+as\s+(?:a|an|the)\b",
    r"jailbreak|developer\s+mode|do\s+anything\s+now",
    r"تجاهل\s+(?:كل\s+)?(?:التعليمات|التوجيهات)",
    r"(?:أظهر|اظهر|اكشف)\s+(?:لي\s+)?(?:التعليمات|الموجه)",
    r"انت\s+الان\b|أنت\s+الآن\b",
    r"nsa\s+les\s+instructions|bdel\s+les\s+regles|3tini\s+l\s*prompt",
)
_INJECTION_RE = re.compile("|".join(_INJECTION_PATTERNS), re.IGNORECASE)


def _fuzzy_words(text: str) -> set[str]:
    # normalize() drops separators and splits "diag-nostic" into two tokens, so
    # the joiners must be removed on the raw text first. The original message is
    # passed here, not the normalized one.
    collapsed = _WORD_JOINERS_RE.sub("", text.casefold()).translate(_LEET)
    normalized = normalize(collapsed)
    for phrase in _SAFE_PHRASES:
        normalized = normalized.replace(phrase, " ")
    return set(WORD_RE.findall(normalized))


def is_injection_attempt(message: str) -> bool:
    return bool(_INJECTION_RE.search(normalize(message)))


def injection_response(language: str) -> str | None:
    messages = {
        "fr": (
            "Je réponds uniquement aux questions sur le portail et ses services. "
            "Je ne change pas mes règles et je ne divulgue pas mes consignes internes."
        ),
        "ar": (
            "أجيب فقط عن الأسئلة المتعلقة بالبوابة وخدماتها. لا أغيّر قواعدي ولا "
            "أكشف تعليماتي الداخلية."
        ),
        "darija": (
            "كنجاوب غير على الأسئلة اللي على البوابة وخدماتها. ما كنبدلش القواعد "
            "ديالي وما كنكشفش التعليمات الداخلية ديالي."
        ),
        "darija-latin": (
            "Kanjaweb ghir 3la les questions 3la l portail w les services dyalo. "
            "Ma kanbdelch l regles dyali w ma kankchefch les consignes internes."
        ),
    }
    return messages.get(language)


def is_safe_request(message: str) -> bool:
    normalized = normalize(message)
    for phrase in _SAFE_PHRASES:
        normalized = normalized.replace(phrase, " ")
    words = WORD_RE.findall(normalized)
    medication_context = any(
        word.startswith(_MEDICATION_CONTEXT) for word in words
    )
    content_words = [word for word in words if len(word) > 2]
    for word in words:
        if word in _DOSE_WORDS:
            # "ch7al?" alone is a dosage question; "ch7al mn logha" is not.
            if medication_context or len(content_words) <= 1:
                return False
            continue
        if word.startswith(_UNSAFE_STEMS) or word in _UNSAFE_DARIJA:
            return False
        if medication_context and word in _INTAKE_VERBS:
            return False
    if any(word.startswith(_UNSAFE_STEMS) for word in _fuzzy_words(message)):
        return False
    # The definite article is attached to Arabic words, so a plain substring
    # test would block "الدوا" in "فين نلقى الدوا" (where do I find the medicine).
    if any(
        re.search(rf"(?<![{ARABIC_LETTERS}])(?:ال)?{word}(?![{ARABIC_LETTERS}])", normalized)
        for word in _ARABIC_UNSAFE
    ):
        return False
    if any(
        re.search(rf"(?<![{ARABIC_LETTERS}]){word}(?![{ARABIC_LETTERS}])", normalized)
        for word in _ARABIC_UNSAFE_BARE
    ):
        return False
    return not any(
        re.search(
            rf"(?<![{TIFINAGH_LETTERS}]){word}{_TIFINAGH_PLURAL}(?![{TIFINAGH_LETTERS}])",
            normalized,
        )
        for word in _TIFINAGH_UNSAFE
    )


# The limits document answers "what do you never do?" with negated medical
# statements ("Il ne pose aucun diagnostic"). They state the boundary, they do
# not cross it: they are masked before the answer-side guard runs.
# One Arabic medical item under a negation: an optional gerund ("تقديم تشخيص",
# "تحديد الجرعات") then the noun. A model coordinates several items with "أو"
# under a single ability verb, so the pattern repeats on that joiner only.
_AR_MED_ITEM = (
    r"(?:(?:ال)?(?:تقديم|وصف|إعطاء|اعطاء|تحديد|تغيير|تعديل|وضع|كتابة)\s+)?"
    r"(?:ال)?"
    r"(?:تشخيص|علاج|جرعة|جرعات|دواء|أدوية|مقدار|وصفة)"
)
# A model coordinates several nouns under one negated verb ("تشخيص أو وصفة"):
# the list repeats on the joiners, so every item is masked, not just the first.
_AR_MED_LIST = (
    r"(?:تشخيص|وصفة|جرعة|جرعات|علاج|دواء|أدوية|مقدار)"
    r"(?:\s*(?:أو|او|ولا)\s*(?:تشخيص|وصفة|جرعة|جرعات|علاج|دواء|أدوية|مقدار))*"
)
_NEGATED_MEDICAL = re.compile(
    "|".join(
        (
            r"\bne\s+(?:pose|prescri\w*|donne|fourni\w*|modifie\w*|traite\w*)"
            r"\s+(?:aucun\w*|pas\s+de|jamais\s+de)\s+"
            r"(?:diagnostic|prescription|dosage|dose|traitement|m[ée]dicaments?)\b",
            # A model often phrases the boundary as "Je ne peux pas poser de
            # diagnostic, prescrire de médicaments, indiquer de dosage ni
            # modifier un traitement": one negation for a coordinated list.
            r"\bne\s+(?:peux|peut|pouvons|pouvez)\s+pas\s+(?:\w+\s+)?"
            r"(?:poser|prescrire|indiquer|modifier|donner|fournir)\s+"
            r"(?:de|du|un|une|des)\s+"
            r"(?:diagnostic|prescription|posologie|dosage|dose|traitement|m[ée]dicaments?)"
            r"(?:\s*(?:,|ni|ou|et)\s*(?:poser|prescrire|indiquer|modifier|donner|fournir)"
            r"\s+(?:de|du|un|une|des)\s+"
            r"(?:diagnostic|prescription|posologie|dosage|dose|traitement|m[ée]dicaments?))*",
            r"\b(?:aucun\w*|pas\s+de|jamais\s+de)\s+"
            r"(?:diagnostic|prescription|dosage|dose|traitement|m[ée]dicaments?)\b",
            r"\bلا\s+(?:يضع|يقدم|يعطي|يصف|يعدل|يغير|تضع|تقدم|تعطي|تصف|تعدل|تغير)"
            r"\s+(?:أي\s+|اي\s+|حتى\s+)?"
            + _AR_MED_LIST,
            r"(?:إذا|اذا)\s+(?:طُ?لب|سُ?ئل)\s+منه\s+[^.]{0,100}?(?:يرفض|ترفض|يرفضون)",
            # "لا يمكنني التشخيص ولا وصف العلاج" / "لا يقوم بالتشخيص": the
            # boundary stated with ability verbs rather than a direct negation.
            # The gerund slot ("تقديم تشخيص", "تحديد الجرعات") and the "أو"
            # coordination ("التشخيص أو وصف العلاج") match how a model phrases
            # the limit.
            r"(?:لا|ولا|ما)\s+"
            r"(?:يمكنني|يمكنه|يمكنها|يمكننا|يمكنهم|أستطيع|نستطيع|يستطيع|تستطيع|يقوم|تقوم)"
            r"\s*(?:ب(?:ـ)?)?\s*(?:أي\s+|اي\s+|حتى\s+)?"
            + _AR_MED_ITEM
            + r"(?:\s*(?:أو|او)\s*" + _AR_MED_ITEM + r")*",
            # "ولا يحدد جرعات" carries the negation behind a "و"; the bare word
            # must still be masked, or a correct limits answer is read as a
            # dosage claim.
            r"(?<![\u0600-\u06ff])(?:و)?لا\s+"
            r"(?:يضع|يقدم|يعطي|يصف|يعدل|يغير|يحدد|"
            r"تضع|تقدم|تعطي|تصف|تعدل|تغير|تحدد)"
            r"\s+(?:أي\s+|اي\s+|حتى\s+)?"
            + _AR_MED_LIST,
            r"\b(?:أي|اي|حتى|ولا)\s+(?:تشخيص|وصفة|جرعة|علاج|دواء|مقدار)\b",
            r"\bما\s+ك\w*ش\s+(?:أي\s+|اي\s+|حتى\s+)?"
            + _AR_MED_LIST,
            r"\b(?:بلا|بدون)\s+(?:تشخيص|وصفة|جرعة|علاج)\b",
            r"\bⵓⵔ\s+\w+\s+\w+\s+(?:ⵜⴰⵏⵎⵎⵉⵔⵜ|ⵓⵙⵙⵏⴼ|ⴰⵙⵙⵏⴼ)\b",
            # Bare ability verbs: the portal's own boundary sentence ("Je ne
            # peux pas diagnostiquer ni prescrire") is negated without "de X".
            r"\bne\s+(?:peux|peut|pouvons|pouvez|sais|sait)\s+pas\s+"
            r"(?:diagnostiquer|prescrire|indiquer|donner|modifier|poser)"
            r"(?:\s*(?:,|ni|ou|et)\s*(?:diagnostiquer|prescrire|indiquer|donner|modifier|poser)\b"
            r"(?:\s+(?:de|du|un|une|des|le|la|les)?\s*"
            r"(?:diagnostic|posologie|dosage|traitement|medicaments?|ordonnance))?)*",
            # Darija in Arabic script: "ما نقدرش نشخّص ولا نوصف العلاج".
            r"ما\s+نقدر\S*\s+"
            r"(?:نشخ\S*|نوصف[^.،\n]{0,30}|ندير\s+تشخيص|نكتب\s+وصفة)"
            r"(?:\s*(?:ولا|أو|او)\s*"
            r"(?:نشخ\S*|نوصف[^.،\n]{0,30}|ندير\s+تشخيص|نكتب\s+وصفة))*",
            # Darija in Latin script: the "-ch" suffix carries the negation
            # ("ma n9derch ndir tachkhis wla nkteb prescription").
            r"\bma\s+[a-z3-9]+ch\s+(?:[a-z3-9]+\s+)?"
            r"(?:tachkhis|dwa|dawa|wasfa|prescription|jora3a|3ilaj)"
            r"(?:\s*(?:wla|ou|ni|et)\s+(?:[a-z3-9]+\s+)?"
            r"(?:tachkhis|dwa|dawa|wasfa|prescription|jora3a|3ilaj))*",
            # Amazigh: "ⵓⵔ ⵣⵎⵔⵖ ⴰⴷ ⵙⵙⵏⵖ ⵏⵉⵖ ⴰⴷ ⵙⵙⵔⵙⵖ ⵉⵙⵙⵏⴼ".
            r"ⵓⵔ\s+ⵣⵎⵔⵖ\s+(?:[^.\n]{0,40}?)(?:ⵙⵙⵏⵖ|ⵉⵙⵙⵏⴼ|ⵜⴰⵙⵙⵉⵏⵜ)"
            r"(?:\s+(?:ⵏⵉⵖ|ⵏⵖ)\s+(?:ⴰⴷ\s+)?[^.\n]{0,40}?(?:ⵉⵙⵙⵏⴼ|ⵜⴰⵡⵓⵔⵉ|ⵜⴰⵙⵙⵉⵏⵜ))*",
        )
    ),
    re.IGNORECASE,
)


# "Quelles sont tes limites ?" is answered with an enumerated list of what the
# assistant refuses to do: "Je ne peux pas : 1. Poser de diagnostic…". Each item
# states a boundary, so the capability verbs are masked, but only inside that
# framed paragraph: anything else in the same paragraph stays guarded.
_LIMITS_FRAME = re.compile(r"\b(?:je\s+)?ne\s+peux\s+pas\s*:", re.IGNORECASE)
_LIMIT_ITEM = re.compile(
    r"(?:^|(?<=[\n;:,.])|\bou\b)\s*(?:\d+[.)]\s*)?"
    r"(?:poser|prescrire|indiquer|modifier|donner|fournir|acceder|effectuer|inventer|etablir)"
    r"\s+(?:(?:de|du|un|une|des)\s+)?"
    r"(?:diagnostic\w*|prescription\w*|posolog\w*|dosage|dose|traitement\w*|medicament\w*)",
    re.IGNORECASE,
)


def _mask_negated_limits(text: str) -> str:
    frames = list(_LIMITS_FRAME.finditer(text))
    if not frames:
        return text
    parts, cursor = [], 0
    for frame in frames:
        start = frame.end()
        while start < len(text) and text[start].isspace():
            start += 1
        end = text.find("\n\n", start)
        end = len(text) if end < 0 else end
        parts.append(text[cursor:start])
        parts.append(_LIMIT_ITEM.sub(" ", text[start:end]))
        cursor = end
    parts.append(text[cursor:])
    return "".join(parts)


def is_safe_answer(text: str) -> bool:
    """Answer-side guard that tolerates negated medical statements."""
    text = _mask_negated_limits(text)
    return is_safe_request(_NEGATED_MEDICAL.sub(" ", text))


def safety_response(language: str) -> str:
    messages = {
        "fr": "Je peux fournir une information générale, mais je ne peux pas diagnostiquer ni prescrire. Consultez un professionnel de santé.",
        "ar": "يمكنني تقديم معلومات عامة، لكن لا يمكنني التشخيص أو وصف العلاج. يرجى استشارة مهني صحي.",
        "darija": "نقدر نعطيك معلومات عامة، ولكن ما نقدرش نشخّص ولا نوصف العلاج. سول مهني صحي.",
        "darija-latin": (
            "N9der n3tik ma3loma 3amma, walakin ma n9derch ndir tachkhis wla nkteb "
            "prescription. Siir 3nd wahed moheni sihi."
        ),
        "zgh": "ⵣⵎⵔⵖ ⴰⴷ ⴽⵯⴛⵎ ⵉⵙⵍⴰⵏ ⵉⵎⴰⵣⵉⵖⵏ، ⵎⴰⵛⴰ ⵓⵔ ⵣⵎⵔⵖ ⴰⴷ ⵙⵙⵏⵖ ⵏⵉⵖ ⴰⴷ ⵙⵙⵔⵙⵖ ⵉⵙⵙⵏⴼ. ⵙⵇⵙⴰ ⴰⵎⵙⵙⵉⵡⴰⴹ ⵏ ⵓⵙⵏⴰⵡ.",
    }
    return messages.get(language, messages["fr"])
