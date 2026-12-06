"""Understanding layer for citizen messages.

The hashing embedder is bound to the script it reads: a Latin darija word never
matches the Arabic translation of the same concept, and a glued word carries no
token at all. This module therefore detects the topic and the requested action
on a lightly segmented copy, expands the query with canonical terms in the
script of the question, and keeps the original message for the provider.
"""

import re
from dataclasses import dataclass, field
from functools import lru_cache

from .text import WORD_RE, normalize
from .vocabulary import (
    INSTRUCTION_FILLERS,
    LANGUAGE_ALIASES,
    PORTAL_PURPOSE_SURFACES,
    is_not_understood,
    language_code,
)

SUPPORTED_LANGUAGES = frozenset({"fr", "ar", "darija", "zgh"})

_ARABIC_RE = re.compile(r"[\u0600-\u06ff]")
_TIFINAGH_RE = re.compile(r"[\u2d30-\u2d7f]")

# Darija written in Latin letters: words that never appear in French, plus the
# digits 3, 7 and 9 used as letters. French has no digit inside a word.
# "shkon" and "kaynshar" are the spellings the approved Darija sheet uses
# ("Shkon kaynshar l alerte"); without them a real question was read as French
# and searched the French documents.
_DARIJA_LATIN_MARKERS = frozenset(
    """
    dyal chhal ch7al 3ilaj bghit bghitch brit britch wach ach kayn mazal 3la daba
    chno kifach kifash 3lach wla b7al ghi n9der t9der khassni ndir nakhd t3awni
    sa7bi l3ba lyoum salam salem salamo sbah lkhir msa chokran choukran bezaf bzaf
    chkoun 3afak n3raf n3rf tanbihat tanbih notif ntchtrk nchtrk chtrk n7bes 7bes
    ilgha ntsajel ntwasel mdinti mdina logha lougha 7odod chof chouf nchof ntsjjl
    chnowa kaydirch kaydira kaydir kolchi kolshi koulchi bjuj bjouj bjoj juj jouj
    chnu chni had hadi hadak hadik dyal dyalo dyali dyalk dyalha dyalhom dawr
    hadaf hadef hna 7na baqi ba9i m3a bla walakin wella bach bnti
    shkon kaynshar kaynsher
    """.split()
)
_DARIJA_DIGIT_RE = re.compile(r"[a-z][379]|[379][a-z]")
# French function words: a message carrying them is French even when the portal
# itself is in Darija. They never appear in a Darija or Arabic sentence.
_FRENCH_MARKERS = frozenset(
    """
    je j ai tu il elle nous vous ils elles le la les un une des du de et ou est
    sont ce cette ces mon ma mes ton ta tes son sa ses notre votre nos vos leur
    leurs pour par avec sans dans sur sous chez que qui quoi comment pourquoi
    quand combien quel quelle quels quelles veux veut voudrais peux peut
    comprendre comprends explique expliquer savoir page pages section fonctionne
    fonctionnent disponible disponibles information informations
    """.split()
)
# Moroccan words that never appear in standard Arabic: they tell an
# Arabic-script Darija question apart from an MSA one, independently of the UI.
_DARIJA_ARABIC_MARKERS = frozenset(
    """
    بغيت بغيتي نعرف شنو اشني واش ديال ديالي كاين كاينة دابا دروك باش غادي
    بزاف خويا اخويا كيفاش كيداير داير علاش فين شحال صافي ماشي واخا نتا نتي
    نتينا حيت عطيني شكون كيتصيفط كيوقع كتحتفظ
    """.split()
)


def _looks_like_darija_arabic(message: str) -> bool:
    tokens = normalize(message).split()
    if set(tokens) & _DARIJA_ARABIC_MARKERS:
        return True
    return any(
        marker in token
        for token in tokens
        for marker in _DARIJA_ARABIC_MARKERS
        if len(marker) >= 4
    )


def _message_language(message: str) -> str | None:
    """Language the message itself is written in, or None when ambiguous."""
    if _ARABIC_RE.search(message):
        if looks_like_darija_latin(message) or _looks_like_darija_arabic(message):
            return "darija"
        # Standard Arabic and Arabic-script Darija share the script: the UI
        # still decides between them when no Darija word marks the message.
        return "ar"
    if _TIFINAGH_RE.search(message):
        return "zgh"
    if looks_like_darija_latin(message):
        return "darija"
    if set(normalize(message).split()) & _FRENCH_MARKERS:
        return "fr"
    return None


def looks_like_darija_latin(message: str) -> bool:
    normalized = normalize(message)
    if set(normalized.split()) & _DARIJA_LATIN_MARKERS:
        return True
    # A glued word carries its darija markers inside the token
    # ("bghitnchtrkftanbihat"): markers of six letters or more are specific
    # enough to be searched inside tokens, shorter ones are not ("notif" is a
    # prefix of the French "notification").
    if any(
        marker in token
        for token in normalized.split()
        for marker in _DARIJA_LATIN_MARKERS
        if len(marker) >= 6
    ):
        return True
    return bool(_DARIJA_DIGIT_RE.search(normalized))


def detect_language(
    message: str,
    fallback: str,
    history: list[tuple[str, str]] | None = None,
) -> str:
    """Return the language the answer must be written in.

    The message comes first, then the language of the exchange for a short or
    ambiguous turn, and only then the interface language. A pending explicit
    request is applied by the caller before this function.
    """
    detected = _message_language(message)
    if detected:
        return "darija" if detected == "ar" and fallback == "darija" else detected
    for role, text in reversed(history or []):
        if role != "user" or _language_instruction_only(text):
            continue
        previous = _message_language(text)
        if previous:
            return "darija" if previous == "ar" and fallback == "darija" else previous
    return fallback if fallback in SUPPORTED_LANGUAGES else "fr"


_LANGUAGE_REQUEST_PHRASES = (
    "reponds en",
    "reponds moi en",
    "repondez en",
    "reponds moi",
    "answer in",
    "parle en",
    "parlez en",
    "write in",
    "jawebni b",
    "jawbni b",
    "jawebni f",
    "jawbni f",
    "jawbni en",
    "tjawbni b",
    "tjawbni f",
    "tjwebni b",
    "njawebk b",
    "جاوبني ب",
    "جاوب ب",
    "اجب ب",
    "رد علي ب",
    "جاوبني بالعربية",
    "ⵙⵙⵓⵍ ⵙ",
)
# "hdar bdarija", "jawbni b darija": the instruction verb is what makes the
# language name a request. Without it "darija" is just a topic word.
_LANGUAGE_REQUEST_TOKENS = frozenset(
    """
    reponds repondez answer parle parlez write jawebni jawbni jwebni tjawbni
    tjwebni tjawb tjawbo njawebk
    hader hdar hder tkellem tkelm kteb ktb
    t9der t9dar t9dro wach 3awd a3wd awd 3awdli t3awd encore again
    جاوبني جاوب اجب هضر تكلم كتب اكتب رد
    """.split()
)
# "b l7ourouf l3arabiya" asks for Arabic letters, not for the Arabic language:
# a Darija question stays Darija, only its script changes.
_SCRIPT_PHRASE_RE = re.compile(
    r"(?:(?:b\s*)?(?:l7ourouf|lhourouf|l7orof|lhorof|7ourouf|7orouf|7rouf"
    r"|hourouf|hourof|horouf|horof|hrouf)"
    r"\s*(?:l3arabiya|l3arbiya|3arabiya|arabiya)?"
    r"|(?:en\s+|avec\s+)?(?:lettres?|alphabet|ecriture)\s+(?:arabes?|arabiya|arabe))"
)
_ARABIC_SCRIPT_PHRASE_RE = re.compile(r"(?:بالحروف|بحروف|حروف)\s*(?:العربية|عربية)?")
_LATIN_SCRIPT_PHRASES = (
    "bilatin",
    "b latin",
    "lhourouf latin",
    "l7ourouf latin",
    "b arabizi",
    "arabizi",
)
_LANGUAGE_INSTRUCTION_WORDS = frozenset(
    """
    jawbni jawebni jwebni tjawbni tjwebni tjawb tjawbo njawebk reponds
    repondez answer parle parlez write
    hader hdar hder tkellem tkelm kteb ktb
    t9der t9dar t9dro wach 3awd a3wd awd 3awdli t3awd encore again
    b f d l en les la le de du des moi me my in please svp
    arabe arabiya 3arabiya l3arabiya l3arbiya arabic
    darija darja ddarija bdarija bddarija
    amazigh tamazight tifinagh zgh francais french latin arabizi
    hourouf hourof horouf horof hrouf bhourouf l7ourouf lhourouf l7orof
    lhorof 7ourouf 7orouf 7rouf lettres lettre arabes alphabet ecriture
    جاوبني جاوب اجب رد علي ب هضر تكلم كتب اكتب
    العربية عربية بالعربية الدارجة بالدارجة الامازيغية بالامازيغية حروف بالحروف
    ⵜⴰⵎⴰⵣⵉⵖⵜ ⵜⵉⴼⵉⵏⴰⵖ ⵙⵙⵓⵍ
    """.split()
)
# Every spelling of a language name is also a fine instruction word; adding a
# new alias to the lexicon must not require a second list edit.
_LANGUAGE_INSTRUCTION_WORDS |= frozenset(
    token
    for aliases in LANGUAGE_ALIASES.values()
    for alias in aliases
    for token in normalize(alias).split()
)


def requested_script(message: str) -> str | None:
    """Script an explicit instruction asks for ("en lettres arabes")."""
    normalized = normalize(message)
    if _SCRIPT_PHRASE_RE.search(normalized) or _ARABIC_SCRIPT_PHRASE_RE.search(normalized):
        return "arabic"
    if "tifinagh" in normalized or "ⵜⵉⴼⵉⵏⴰⵖ" in normalized:
        return "tifinagh"
    if any(phrase in normalized for phrase in _LATIN_SCRIPT_PHRASES):
        return "latin"
    return None


def _has_language_request(normalized: str) -> bool:
    if any(phrase in normalized for phrase in _LANGUAGE_REQUEST_PHRASES):
        return True
    return bool(set(normalized.split()) & _LANGUAGE_REQUEST_TOKENS)


def requested_language(message: str) -> str | None:
    """Detect an explicit request such as "réponds en arabe".

    A script request ("en lettres arabes") is not a language request: it is
    handled by ``requested_script`` so the answer keeps the question's language.
    """
    normalized = normalize(message)
    if not _has_language_request(normalized):
        return None
    scan = _SCRIPT_PHRASE_RE.sub(" ", normalized)
    scan = _ARABIC_SCRIPT_PHRASE_RE.sub(" ", scan)
    return language_code(scan)


def _language_instruction_only(message: str) -> bool:
    """True when the message only asks for a language or a script.

    Such a message carries no question: with a pending clarification it must
    restate that question, alone it must not reach retrieval and be refused.
    A greeting in front ("salam, jawbni b ...") is filler, not a second topic.
    """
    tokens = set(normalize(message).split()) - INSTRUCTION_FILLERS
    return bool(tokens) and tokens <= _LANGUAGE_INSTRUCTION_WORDS


# Concept surfaces are matched as substrings of the normalised message, so a
# plural or a conjugated form is covered by its stem.
_CONCEPT_SURFACES: dict[str, tuple[str, ...]] = {
    "presentation": (
        "a quoi sert",
        "c est quoi le portail",
        "presentation du portail",
        "fonctionnalites du portail",
        "services du portail",
        "ce que fait",
        "resumer",
        "objectif",
        "الغرض",
        "gharad",
        "شنو خدامة",
        "كتقدم",
        "نقدم",
        "وظيفة البوابة",
        "ماذا تقدم البوابة",
        "chno kayn f",
        "chno had l portail",
        "ⵎⴰⵎⴽ ⵉⵙⵙⵏ ⵓⵙⵏⵓⴱⴳ",
    ) + PORTAL_PURPOSE_SURFACES,
    "languages": (
        "langue",
        "logha",
        "lougha",
        "lugha",
        "اللغة",
        "اللغات",
        "لغة",
        "لغات",
        "ⵜⵏⵉⵍⴰ",
        "ⵜⵓⵜⵍⴰⵢⵜ",
    ),
    "alerts": (
        "alerte",
        "notif",
        "tanbihat",
        "tanbih",
        "تنبيه",
        "التنبيهات",
        "إشعار",
        "ⵉⵙⵍⴰⵏ",
    ),
    "pharmacies": (
        "pharmaci",
        # Real spellings: "sharmacies" is what a citizen types when they hear
        # the word; "farmacie"/"farmasi" are common transliterations.
        "sharmaci",
        "farmaci",
        "farmasi",
        "medikaman",
        "medicament",
        "صيدلية",
        "الصيدليات",
        "دواء",
        "ⵜⵉⵎⵙⵙⵉⵔⵉⵏ",
    ),
    "privacy": (
        "conversation",
        "message",
        "donnees personnelles",
        "vie privee",
        "محادث",
        "بيانات شخصية",
        "ⵓⵎⴰⵔⴰ",
    ),
    "limits": (
        "limites",
        "diagnostic",
        "prescription",
        "jamais",
        "abadan",
        "ابدا",
        "تشخيص",
        "حدود",
        "ⵜⵉⵍⴰⵍ",
        "ⵉⵙⵙⵏⴼ",
    ),
}

# "brit nfhm l portail" / "بغيت نفهم البوابة": asking to understand the portal
# itself is a presentation question. Without this rule, an alerts clarification
# left pending swallowed the new question and asked "read or subscribe?" again.
_PORTAL_UNDERSTAND_MARKERS = (
    "nfhm",
    "nfehm",
    "fhm",
    "fehm",
    "comprendre",
    "comprends",
    "explique",
    "expliquer",
    "نفهم",
    "تفهم",
    "فهم",
    "شرح",
    "اشرح",
    "ⴼⵀⵎ",
)
_PORTAL_WORDS = ("portail", "portal", "البوابة", "البوابه", "ⵓⵙⵏⵓⴱⴳ")

_SUBSCRIBE_MARKERS = (
    "abonn",
    "nchtrk",
    "ntchtrk",
    "chtrk",
    "ntsajel",
    "ntsjjl",
    "inscri",
    "اشترك",
    "اشتراك",
    "تشترك",
    "نشترك",
    "نتسجل",
    "تسجل",
    "نسجل",
    "تسجيل",
    "ⵙⵙⵓⵜⵜⴳ",
)
# Answers to "read or subscribe?" that choose both, so the citizen gets the two
# explanations in one reply instead of the same question again.
_BOTH_MARKERS = (
    "kolchi",
    "kolshi",
    "koulchi",
    "kolchiya",
    "bjuj",
    "bjouj",
    "bjoj",
    "juj",
    "jouj",
    "les deux",
    "tous les deux",
    "both",
    "كلشي",
    "بجوج",
    "الجوج",
    "الاثنين",
    "الاثنتين",
    "بزوج",
    "ⵙⵏⴰⵜ",
    "ⵙⵉⵏ",
)
_UNSUBSCRIBE_MARKERS = (
    "n7bes",
    "7bes",
    "n7yed",
    "n7ayed",
    "7yed",
    "7ayed",
    "ilgha",
    "tlghi",
    "لغيه",
    "نلغيه",
    "الغاء",
    "نحيد",
    "desabonn",
    "resilier",
    "arreter",
    "حبس",
    "نوقف",
    "ⴽⴽⵙ",
)
_CONSULT_MARKERS = (
    "nchof",
    "chof",
    "chouf",
    "voir",
    "consulter",
    "afficher",
    "publie",
    "envoy",
    # "how do the alerts work" asks for the same explanation as "how to read
    # them": without these stems the starter question would ask a clarification.
    "fonctionn",
    "تعمل",
    "يعمل",
    "خدام",
    "ⴷⴷⵔⵏ",
    "اجد",
    "اطلع",
    "الاطلاع",
    "شوف",
    "نشوف",
    "n9ra",
    "t9ra",
    "ⵙⵙⵏⵖ",
)
_EXISTENCE_MARKERS = ("wach kayn", "kayn chi", "هل هناك", "هل توجد", "ⵉⵍⵍⴰ")
# A question about notifications or simulated sending is about the delivery
# side of an alert subscription, not about reading the alert list. Without this
# split, "Les notifications sont-elles réellement envoyées ?" would fall into
# the consultation branch because "envoy" is a consult marker.
_DELIVERY_MARKERS = (
    "notification",
    "notifications",
    "simule",
    "simulee",
    "simulees",
    "envoye",
    "envoyee",
    "envoyees",
    "envoyes",
    "إشعار",
    "إشعارات",
    "إرسال",
    "محاكى",
)
# A question about what is true *now* cannot be answered from the portal docs:
# the live link is absent, so an empty list is not a verified empty result.
_CURRENT_ALERT_MARKERS = (
    "en ce moment",
    "actuellement",
    "aujourd hui",
    "maintenant",
    "y a t il",
    "est ce qu il y a",
    "existe t il",
    "il y a des alertes",
    "sont publiees",
    "est publiee",
    "alertes publiees",
    "wach kayn",
    "kayn chi",
    "daba",
    "lyoum",
    "هل هناك",
    "هل توجد",
    "الان",
    "حاليا",
    "اليوم",
    "كاين شي",
    "كاينة شي",
)
_CURRENT_PHARMACY_MARKERS = (
    "en ce moment",
    "actuellement",
    "maintenant",
    "aujourd hui",
    "ouverte",
    "ouvertes",
    "ouvert",
    "ouverts",
    "de garde",
    "garde",
    # "li f permanence" / "en permanence" is the same on-duty question as
    # "de garde"; "parmanence" is the usual spelling in Darija-Latin.
    "permanen",
    "parmanen",
    "horaire",
    "horaires",
    "penurie",
    "rupture",
    "disponible",
    "disponibles",
    "wach kayn",
    "kayn chi",
    "daba",
    "lyoum",
    "هل هناك",
    "هل توجد",
    "الان",
    "حاليا",
    "اليوم",
    "مفتوح",
    "مفتوحة",
    "حراسة",
    "مداومة",
    "نقص",
    "انقطاع",
    "متوفر",
    "متوفرة",
)
_NEGATION_MARKERS = (
    "bghitch",
    "britch",
    "mabghitch",
    "ma bghitch",
    "ma brit",
    "ne veux pas",
    "pas d",
    "sans ",
    "bla ",
    "بلا",
    "بدون",
    "ماشي",
    "لا اريد",
    "ⵓⵔ",
)
_CHANNEL_SURFACES: dict[str, tuple[str, ...]] = {
    "sms": ("sms", "رسالة قصيرة"),
    "email": ("email", "e-mail", "mail", "بريد"),
    # «إشعار» is the alert itself ("I want notifications"), not a delivery
    # channel: it belongs to the alerts concept, not here.
    "push": ("push", "ⵉⵙⵙⵓⵜⵜⴳ"),
    "web": ("web",),
}

_CANONICAL: dict[str, dict[str, tuple[str, ...]]] = {
    "presentation": {
        "fr": ("portail presentation fonctionnalites",),
        "ar": ("البوابة وظيفة",),
        "darija": ("portail البوابة",),
        "zgh": ("ⵓⵙⵏⵓⴱⴳ",),
    },
    "languages": {
        "fr": ("langues disponibles",),
        "ar": ("اللغات المتاحة",),
        # The latin darija document mixes French nouns ("les langues"): both
        # scripts must be present or the question cannot reach the sentence
        # that states how many languages the portal offers.
        "darija": ("lougha langue اللغات",),
        "zgh": ("ⵜⵏⵉⵍⴰ",),
    },
    "alerts": {
        "fr": ("alertes",),
        "ar": ("التنبيهات",),
        "darija": ("alerte التنبيهات",),
        "zgh": ("ⵉⵙⵍⴰⵏ",),
    },
    "consult": {
        "fr": ("consulter afficher",),
        "ar": ("الاطلاع قراءة",),
        "darija": ("chof الاطلاع قرا",),
        "zgh": ("ⵙⵙⵏⵖ",),
    },
    "subscribe": {
        "fr": ("abonnement",),
        "ar": ("اشتراك",),
        "darija": ("abonnement اشتراك",),
        "zgh": ("ⵙⵙⵓⵜⵜⴳ",),
    },
    "unsubscribe": {
        "fr": ("desabonnement supprimer",),
        "ar": ("إلغاء الاشتراك",),
        "darija": ("ilgha إلغاء",),
        "zgh": ("ⴽⴽⵙ",),
    },
    "pharmacies": {
        "fr": ("pharmacie",),
        "ar": ("صيدلية",),
        "darija": ("pharmacie صيدلية",),
        "zgh": ("ⵜⵉⵎⵙⵙⵉⵔⵉⵏ",),
    },
    "privacy": {
        "fr": ("conversations donnees personnelles",),
        "ar": ("المحادثات",),
        "darija": ("conversations المحادثات",),
        "zgh": ("ⵓⵎⴰⵔⴰ",),
    },
    "limits": {
        "fr": ("limites diagnostic prescription",),
        "ar": ("حدود المساعد تشخيص",),
        # "المساعد" is the heading's head noun in the Arabic-script translation:
        # without it the mixed-script query falls under the retrieval floor.
        "darija": ("7odod limites حدود المساعد تشخيص",),
        "zgh": ("ⵜⵉⵍⴰⵍ ⵉⵙⵙⵏⴼ",),
    },
    "sms": {
        "fr": ("SMS",),
        "ar": ("رسالة قصيرة",),
        "darija": ("SMS رسالة قصيرة",),
        "zgh": ("SMS",),
    },
    "email": {
        "fr": ("email",),
        "ar": ("البريد الإلكتروني",),
        "darija": ("email بريد",),
        "zgh": ("email",),
    },
    "push": {
        "fr": ("notification",),
        "ar": ("إشعار",),
        "darija": ("notification إشعار",),
        "zgh": ("ⵉⵙⵙⵓⵜⵜⴳ",),
    },
    "web": {
        "fr": ("web",),
        "ar": ("الويب",),
        "darija": ("web",),
        "zgh": ("web",),
    },
}

# Words that carry no topic: a passage sharing only these with the question is
# not a supporting passage. Used by the lexical guard against hash collisions.
_QUERY_STOPWORDS = frozenset(
    """
    le la les de des du un une et en a au aux pour par avec sur dans que qui
    quoi comment ou est sont ce cette ces mon ma mes ton ta tes votre vos nos
    notre je tu il elle on nous vous ils elles plus pas ne se sa son ses the of
    to and is are how what do does i my your want know can could would please
    quel quelle quels quelles pourquoi quand combien
    ما في من على الى عن مع هذا هذه هاد هو هي هم ان لا لم لن قد ثم او كل بعض غير
    حتى ولا لكن و كان كانت يكون كاين كاينة ديال ف ب ل الا شنو اشني كيفاش واش
    كيوقع يوقع كي كت شي
    chno ach asi kifach kifash wach brit bghit bghitch n3raf n3rf dyal kayn kayna
    fin 3la mn mazal daba 3lach wla ghi b7al khassni ndir n9der t9der 3afak
    """.split()
)


def _segmentation_lexicon() -> frozenset[str]:
    words = set(
        """
        brit bghit bghitch britch n3raf n3rf nchtrk ntchtrk chtrk nchof chof chouf
        n7bes 7bes n7yed 7ayed 7yed 7afed kat7fed ilgha tlghi t7ayed ntsajel
        ntsjjl ntwasel tanbihat tanbih notif notifications alerte alertes les des
        pharmacie pharmacies logha lougha langue langues dyal mdinti mdina iqlim
        iqlimi safha sms email wach chno chnowa kifach kifash 3lach ma man machi
        had hadi hada kayn kayna fin mazal daba safi wakha waxa mzyan n9der t9der
        khassni ndir tdir ntawel tgoul t9ra n9ra voir consulter abonnement
        desabonnement supprimer conversation conversations messages donnees
        limites diagnostic prescription
        """.split()
    )
    words |= set(
        """
        بغيت نعرف نحبس التنبيهات تنبيهات نشترك اشترك كيفاش واش شنو اللغة اللغات
        الصيدلية صيدلية المحادثات محادثات ديال ماشي بلا ولا حتى نعم لا إلغاء
        نلغي حبس وقف أريد اريد كيف ما في من على هذا هذه هاد هو هي كاين كاينة
        فين شحال بزاف واخا صافي نحيد
        """.split()
    )
    return frozenset(words)


_SEGMENT_LEXICON = _segmentation_lexicon()
_ALLOWED_SHORT_PARTS = frozenset({"f", "b", "l", "d"})
_LATIN_GLUED_RE = re.compile(r"[A-Za-z][A-Za-z0-9]{7,}")
_ARABIC_GLUED_RE = re.compile(r"[\u0621-\u064a]{6,}")
# A word that switches script ("finكاينة") is two words glued: no Moroccan word
# mixes Latin and Arabic letters.
_SCRIPT_BOUNDARY_RE = re.compile(
    r"(?<=[A-Za-z0-9])(?=[\u0600-\u06ff])|(?<=[\u0600-\u06ff])(?=[A-Za-z0-9])"
)


def _segment(token: str) -> str | None:
    """Split a glued token on known words, or return None.

    The last fragment may be an unknown word ("...tanbihat" is known, but a
    place name would not be), the first ones must be known: that keeps
    "conversations" from being cut while "bghitn7beslesnotif" is split.
    """
    def split_score(parts: list[str]) -> tuple[int, int]:
        unknown = sum(1 for part in parts if part not in _SEGMENT_LEXICON)
        return unknown, len(parts)

    length = len(token)
    best: list[list[str] | None] = [None] * (length + 1)
    best[0] = []
    for end in range(1, length + 1):
        for start in range(max(0, end - 14), end):
            if best[start] is None:
                continue
            part = token[start:end]
            if len(part) == 1 and part not in _ALLOWED_SHORT_PARTS:
                continue
            known = part in _SEGMENT_LEXICON
            final_unknown = end == length and len(part) >= 3
            if not (known or final_unknown):
                continue
            candidate = best[start] + [part]
            # Prefer a split where every fragment is a known word, even with an
            # extra fragment: "bghit nchtrk f tanbihat" beats
            # "bghit nchtrk ftanbihat".
            if best[end] is None or split_score(candidate) < split_score(best[end]):
                best[end] = candidate
    parts = best[length]
    if not parts or len(parts) < 2:
        return None
    if sum(1 for part in parts if part in _SEGMENT_LEXICON) < 2:
        return None
    return " ".join(parts)


def segment_message(message: str) -> str:
    """Insert spaces inside glued darija words, keeping the rest untouched."""
    def replace_latin(match: re.Match) -> str:
        return _segment(match.group(0)) or match.group(0)

    def replace_arabic(match: re.Match) -> str:
        return _segment(match.group(0)) or match.group(0)

    text = _SCRIPT_BOUNDARY_RE.sub(" ", message)
    text = _LATIN_GLUED_RE.sub(replace_latin, text)
    return _ARABIC_GLUED_RE.sub(replace_arabic, text)


def content_tokens(text: str) -> set[str]:
    """Topic-bearing tokens, used to reject passages that only share filler."""
    return {
        word
        for word in WORD_RE.findall(normalize(text))
        if len(word) >= 4 and word not in _QUERY_STOPWORDS
    }


def has_lexical_support(content: str, tokens: set[str]) -> bool:
    """True when a retrieved passage shares a real word with the question."""
    if not tokens:
        return False
    normalized = normalize(content)
    for token in tokens:
        probe = token[:5] if len(token) >= 5 else token
        if probe in normalized:
            return True
    return False


@dataclass(frozen=True)
class Analysis:
    language: str
    intent: str
    concepts: frozenset[str]
    channels: frozenset[str]
    negated: frozenset[str]
    pending: str | None
    confirm: str | None
    language_request: str | None
    query: str
    variants: tuple[str, ...]
    tokens: frozenset[str] = field(default=())
    # "darija"/"darija-latin" differ only by script; an explicit instruction
    # overrides the script the message itself would have implied.
    variant: str | None = None


_CONFIRM_WORDS = frozenset(
    "ah ahh aha iye ih wah weh oui ouais yes yep n3am naam نعم ايه إيه واه أيوه ⵢⴰⵀ".split()
)
# Whole utterances that mean "yes" in Moroccan talk; handled as phrases so
# "d'accord" (normalized to two tokens) is not lost to the token rule.
_CONFIRM_PHRASES = frozenset(
    {"d accord", "safi", "ok", "okay", "wakha", "waxa", "mzyan", "mzian", "bien sur"}
)
_DENY_WORDS = frozenset("la non no nah machi لا ⵓⵓ".split())


def _confirmation(normalized: str) -> str | None:
    if normalized in _CONFIRM_PHRASES:
        return "yes"
    tokens = normalized.split()
    if len(tokens) > 2:
        return None
    if tokens and all(token in _CONFIRM_WORDS for token in tokens):
        return "yes"
    if tokens and all(token in _DENY_WORDS for token in tokens):
        return "no"
    return None


@lru_cache(maxsize=512)
def _normalized_marker(marker: str) -> str:
    return normalize(marker)


@lru_cache(maxsize=512)
def _short_marker_pattern(marker: str) -> re.Pattern[str]:
    # A short Latin surface must be a whole word: "but" is a portal question,
    # "distribution" is not, and "role" must not read "contrôle".
    return re.compile(rf"(?<![a-z0-9]){re.escape(marker)}(?![a-z0-9])")


def _has_any(text: str, markers: tuple[str, ...]) -> bool:
    """True when a marker occurs in an already-normalized text.

    Surfaces are written in their natural spelling; the message they are
    matched against is normalized (ة/ه, hamza, case, punctuation). Normalizing
    the marker too is what lets «صيدلية», «لغة» or «إشعار» ever match.
    """
    for marker in markers:
        if not marker:
            continue
        normalized = _normalized_marker(marker)
        if normalized.isascii() and " " not in normalized and len(normalized) < 5:
            if _short_marker_pattern(normalized).search(text):
                return True
            continue
        if normalized in text:
            return True
    return False


_CLAUSE_RE = re.compile(r"[,،;؛]\s*|\n+")


def _without_negated_clause(message: str, surfaces: tuple[str, ...]) -> str:
    """Drop the clause that names a refused topic, keep the rest.

    "Je ne veux pas les alertes, je veux les pharmacies" must be answered about
    pharmacies: keeping the whole sentence lets the refused topic's words pull
    alert sentences into the extractive answer.
    """
    parts = [part for part in _CLAUSE_RE.split(message) if part.strip()]
    if len(parts) < 2:
        return message
    kept = [part.strip() for part in parts if not _has_any(normalize(part), surfaces)]
    return ", ".join(kept) if kept else message


def _canonical(concepts: set[str], language: str) -> str:
    terms: list[str] = []
    for concept in sorted(concepts):
        terms.extend(_CANONICAL.get(concept, {}).get(language, ()))
    return " ".join(terms)


def canonical_terms(concepts: set[str] | frozenset[str], language: str) -> str:
    """Canonical search terms for the given concepts, in the answer's script."""
    return _canonical(set(concepts), language)



def analyze(
    message: str,
    ui_language: str,
    history: list[tuple[str, str]] | None = None,
    pending: str | None = None,
) -> Analysis:
    history = history or []
    language = detect_language(message, ui_language, history)
    requested = requested_language(message)
    script = requested_script(message)
    if requested:
        language = requested

    variant: str | None = None
    if requested == "darija":
        # The instruction's own script decides, unless the citizen asked for
        # Arabic letters explicitly.
        if script == "arabic" or _ARABIC_RE.search(message):
            variant = "darija"
        else:
            variant = "darija-latin"
    elif requested in {"ar", "zgh", "fr"}:
        variant = requested
    elif script == "arabic" and language == "darija":
        variant = "darija"
    elif script == "latin" and language == "darija":
        variant = "darija-latin"

    segmented = segment_message(message)
    normalized = normalize(segmented)
    raw_normalized = normalize(message)
    combined = f"{raw_normalized} {normalized}"

    # A client that does not store the pending question still gets the
    # follow-up: the last assistant turn is the clarification itself.
    if pending is None:
        last_assistant = next(
            (text for role, text in reversed(history) if role == "assistant"), ""
        )
        if last_assistant and "التنبيهات" in last_assistant and (
            "تشترك" in last_assistant or "abonn" in last_assistant.lower()
        ):
            pending = "alerts_choice"

    # "jawbni b darija" alone carries no topic. With a previous question it
    # asks for that same question in the requested language and script; with a
    # pending clarification it only changes the language of the question.
    instruction_only = bool(requested or script) and _language_instruction_only(message)
    previous_question = next(
        (
            text
            for role, text in reversed(history)
            if role == "user" and not _language_instruction_only(text)
        ),
        "",
    )
    topic_text = (
        previous_question
        if instruction_only and pending is None and previous_question
        else message
    )
    if topic_text is message:
        topic_combined = combined
    else:
        segmented_topic = segment_message(topic_text)
        topic_combined = f"{normalize(topic_text)} {normalize(segmented_topic)}"

    concepts = {
        concept
        for concept, surfaces in _CONCEPT_SURFACES.items()
        if _has_any(topic_combined, surfaces)
    }
    if "presentation" not in concepts and _has_any(
        topic_combined, _PORTAL_UNDERSTAND_MARKERS
    ) and _has_any(topic_combined, _PORTAL_WORDS):
        concepts.add("presentation")
    channels = {
        channel
        for channel, surfaces in _CHANNEL_SURFACES.items()
        if _has_any(topic_combined, surfaces)
    }
    confirm = _confirmation(normalized)
    negated: set[str] = set()

    subscribe_marker = _has_any(topic_combined, _SUBSCRIBE_MARKERS)
    consult_marker = _has_any(topic_combined, _CONSULT_MARKERS) or _has_any(
        topic_combined, _EXISTENCE_MARKERS
    )
    negate_marker = _has_any(topic_combined, _NEGATION_MARKERS)
    unsubscribe_marker = _has_any(topic_combined, _UNSUBSCRIBE_MARKERS)
    both_marker = _has_any(topic_combined, _BOTH_MARKERS)
    delivery_marker = _has_any(topic_combined, _DELIVERY_MARKERS)
    current_alert = _has_any(topic_combined, _CURRENT_ALERT_MARKERS)
    current_pharmacy = _has_any(topic_combined, _CURRENT_PHARMACY_MARKERS)

    # "ma britch tanbihat, brit les pharmacies" / "Je ne veux pas les alertes,
    # je veux les pharmacies": the alerts topic is refused while another topic
    # is wanted — answer the wanted topic instead of asking to choose again.
    focus_message = topic_text
    if (
        "alerts" in concepts
        and len(concepts) > 1
        and negate_marker
        and not subscribe_marker
        and not consult_marker
        and not unsubscribe_marker
    ):
        concepts.discard("alerts")
        focus_message = _without_negated_clause(topic_text, _CONCEPT_SURFACES["alerts"])

    if negate_marker:
        for channel in channels:
            negated.add(channel)

    if "alerts" in concepts:
        if current_alert and not subscribe_marker and not unsubscribe_marker and not channels:
            # "y a-t-il des alertes en ce moment ?" asks about live data, not
            # about reading or subscribing: the answer must be honest about the
            # missing feed instead of asking the read/subscribe question again.
            # A channel word ("recevoir un SMS quand une alerte est publiée")
            # makes it a how-to-subscribe question, not a live-data one.
            intent = "alerts_current"
        elif unsubscribe_marker:
            intent = "unsubscribe_denied" if _has_any(
                topic_combined,
                ("bghitch", "britch", "mabghitch", "ma bghitch", "ma brit"),
            ) else "unsubscribe"
            concepts.add("unsubscribe")
        elif subscribe_marker:
            intent = "alerts_subscribe"
            concepts.add("subscribe")
        elif channels or delivery_marker:
            # "recevoir les alertes par e-mail" or "les notifications sont-elles
            # envoyées ?" is a subscription question with a delivery detail: the
            # subscription document is the source.
            intent = "alerts_channel"
            concepts.add("subscribe")
        elif consult_marker:
            intent = "alerts_consult"
            concepts.add("consult")
        else:
            intent = "alerts_choice"
    elif subscribe_marker:
        # "l'abonnement", "brit l'abonnement": subscribing is the only thing
        # the portal offers, even when the message does not say "alertes".
        intent = "alerts_subscribe"
        concepts |= {"alerts", "subscribe"}
    elif "pharmacies" in concepts:
        intent = "pharmacies_current" if current_pharmacy else "pharmacies"
    elif "privacy" in concepts:
        intent = "privacy"
    elif "limits" in concepts:
        intent = "limits"
    elif "languages" in concepts:
        intent = "portal_languages"
    elif "presentation" in concepts:
        intent = "portal_presentation"
    else:
        intent = "out_of_scope"

    if pending == "alerts_choice" and both_marker:
        # "kolchi", "bjuj", "bjuj brit nfhmum": both explanations, one reply.
        intent = "alerts_both"
        concepts |= {"alerts", "consult", "subscribe"}
    elif pending == "alerts_choice" and intent in {"out_of_scope", "alerts_choice"}:
        if confirm == "yes":
            intent = "alerts_both"
            concepts |= {"alerts", "consult", "subscribe"}
        elif confirm == "no":
            intent = "alerts_choice"
        elif consult_marker:
            # "bghit nchof ghir" / "chouf liya" answers "read or subscribe?".
            intent = "alerts_consult"
            concepts |= {"alerts", "consult"}
        elif subscribe_marker:
            intent = "alerts_subscribe"
            concepts |= {"alerts", "subscribe"}
        else:
            intent = "alerts_choice"
    elif pending == "alerts_choice" and confirm == "yes" and "alerts" not in concepts:
        intent = "alerts_both"
        concepts |= {"alerts", "consult", "subscribe"}
    elif intent == "out_of_scope" and confirm is not None:
        intent = "clarify"

    # "réponds en arabe", "hdar bdarija", "ktb b l7ourouf l3arabiya" alone carry
    # no question: acknowledge the instruction in the requested language instead
    # of sending it to retrieval, which would refuse it.
    if (
        intent == "out_of_scope"
        and pending is None
        and (requested or script)
        and _language_instruction_only(message)
    ):
        intent = "language_switch"

    # "mafhamtch" has no topic of its own: it asks for the previous answer
    # again, in simpler words, even when it answers a clarification.
    if is_not_understood(message):
        intent = "not_understood"

    has_topic = intent not in {
        "out_of_scope",
        "clarify",
        "language_switch",
        "not_understood",
    }
    if intent == "alerts_both":
        base = _canonical({"alerts", "consult", "subscribe"}, language) or message
    elif has_topic:
        base = focus_message
    else:
        previous = next((text for role, text in reversed(history) if role == "user"), "")
        base = f"{previous}\n{focus_message}" if previous else focus_message

    variants = [base]
    segmented_base = segment_message(base)
    if segmented_base != base:
        variants.append(segmented_base)
    expansion = _canonical(
        concepts
        | set(channels)
        | ({"alerts"} if intent == "alerts_both" else set()),
        language,
    )
    if expansion and expansion not in base:
        variants.append(f"{expansion} {base}")
        # The concept-only query is what reaches the section that matches the
        # action ("التنبيهات اشتراك" reaches the subscription section) when the
        # original wording is drowned by the topic word.
        variants.append(expansion)

    tokens: set[str] = set()
    for text_variant in variants:
        tokens |= content_tokens(text_variant)

    return Analysis(
        language=language,
        intent=intent,
        concepts=frozenset(concepts),
        channels=frozenset(channels),
        negated=frozenset(negated),
        pending="alerts_choice" if intent == "alerts_choice" else None,
        confirm=confirm,
        language_request=requested,
        query=base,
        variants=tuple(dict.fromkeys(variants)),
        tokens=frozenset(tokens),
        variant=variant,
    )
