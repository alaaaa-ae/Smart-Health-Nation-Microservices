import logging
import math
import re
from dataclasses import dataclass, field, replace

from ..config import Settings
from . import metrics
from .embedder import Embedder
from .groq import GroqProvider
from .privacy import redact
from .rag import DocumentInfo, KnowledgeStore, RetrievedChunk
from .safety import (
    injection_response,
    is_injection_attempt,
    is_safe_answer,
    is_safe_request,
    safety_response,
)
from .text import WORD_RE, normalize
from .understanding import (
    Analysis,
    analyze,
    canonical_terms,
    has_lexical_support,
    looks_like_darija_latin,
    requested_language,
    segment_message,
)

logger = logging.getLogger(__name__)


def _refusal(reason: str, language: str) -> None:
    # Anonymous by design: a reason and a language code, never the message.
    metrics.record_refusal(language, reason)
    logger.info("assistant_refusal reason=%s language=%s", reason, language)

# Topic stems of the indexed corpus, used to tell a real (if poorly worded)
# question from an off-topic one that shares a single lucky word. Prefixes are
# compared against tokens already truncated to five characters.
_DOMAIN_STEMS = (
    "porta",
    "بوابه",
    "pharm",
    "صيدل",
    "alert",
    "تنبي",
    "lang",
    "لغه",
    "لغات",
    "logha",
    "lough",
    "conve",
    "محاد",
    "messa",
    "donne",
    "بيانا",
    "diag",
    "تشخ",
    "limit",
    "حدود",
    "abonn",
    "اشتر",
    "sms",
    "emai",
    "بريد",
    "push",
    "web",
    "sante",
    "smart",
    "health",
    "nation",
    "horaire",
    "garde",
    "ville",
    "mdina",
    "urgence",
    "طوار",
)

_REFUSALS = {
    "fr": (
        "Je ne trouve pas cette fonctionnalité dans la version actuelle du portail. "
        "Je peux vous expliquer comment fonctionne le portail, quelles langues il "
        "propose et comment vous abonner aux alertes."
    ),
    "ar": (
        "لا أجد هذه الوظيفة في النسخة الحالية من البوابة. يمكنني شرح كيفية عمل "
        "البوابة، اللغات المتاحة، وكيفية الاشتراك في التنبيهات."
    ),
    "darija": (
        "ما لقيتش هاد الخاصية فهاد النسخة ديال البوابة. نقدر نشرح ليك كيفاش خدامة "
        "البوابة، اللغات اللي فيها، وكيفاش تشترك فالتنبيهات."
    ),
    "darija-latin": (
        "Ma l9itch had l khassiya f had l version dyal l portail. N9der nchra7 lik "
        "kifach kaykhdem l portail, chno homa les langues li fih, w kifach tchtrek "
        "f les tanbihat."
    ),
    "zgh": (
        "ⵓⵔ ⵓⴼⵉⵖ ⵜⴰⵡⵓⵔⵉ ⴰⴷ ⴳ ⵜⵍⵇⵇⵉⵎⵜ ⴰⴷ ⵏ ⵓⵙⵏⵓⴱⴳ. ⵣⵎⵔⵖ ⴰⴷ ⴽⵯⴰⵡⵙⵖ ⵖⴼ "
        "ⵓⵙⵏⵓⴱⴳ ⴷ ⵉⵙⵎⵓⵜⵜⴳⵏ."
    ),
}

_MISSING_IN_LANGUAGE = {
    "fr": (
        "Cette fiche n'est pas disponible en français. Le portail publie la même "
        "information en arabe, en darija et en amazigh : reposez la question dans "
        "la langue de votre choix."
    ),
    "ar": (
        "هذه الوثيقة غير متوفرة بالعربية. تنشر البوابة المعلومة نفسها بالفرنسية "
        "وبالدارجة وبالأمازيغية: أعد طرح السؤال باللغة التي تختارها."
    ),
    "darija": (
        "هاد الورقة ما كايناش بالدارجة. البوابة كتنشر نفس المعلومة بالفرنسية "
        "وبالعربية وبالأمازيغية: عاود سول باللغة اللي بغيت."
    ),
    "darija-latin": (
        "Had l fiche ma kaynach b darija. L portail kaynchar nafs l ma3loma b "
        "francais, b l 3arbiya w b amazigh : 3awd sewel b lougha li bghit."
    ),
}

_PARALLEL_SUBJECT_INTENTS = frozenset(
    {
        "alerts_subscribe",
        "alerts_channel",
        "alerts_consult",
        "alerts_choice",
        "alerts_both",
        "unsubscribe_denied",
        "pharmacies",
        "privacy",
        "limits",
        "portal_languages",
        "portal_presentation",
    }
)

_CLARIFY = {
    "fr": (
        "Je n'ai pas compris votre question. Pouvez-vous la reformuler en une phrase "
        "simple ? Par exemple : « quelles langues propose le portail ? » ou « comment "
        "s'abonner aux alertes ? »."
    ),
    "ar": (
        "لم أفهم سؤالك. هل يمكنك إعادة صياغته بجملة بسيطة؟ مثلا: «ما اللغات المتاحة "
        "في البوابة؟» أو «كيف أشترك في التنبيهات؟»."
    ),
    "darija": (
        "ما فهمتش سؤالك. واش تقدر تعاودو بصياغة بسيطة؟ مثلا: «شنو اللغات اللي "
        "فالبوابة؟» ولا «كيفاش نشترك فالتنبيهات؟»."
    ),
    "darija-latin": (
        "Ma fhemtch so2alek. Wach t9der t3awdo b jomla sahla? Matalan: «chnowa "
        "les langues li f l portail?» wla «kifach nchtrek f les tanbihat?»."
    ),
    "zgh": (
        "ⵓⵔ ⴼⵀⵎⵖ ⵙⵇⵙⴰ ⵏⵏⴽ. ⵜⵣⵎⵔⵜ ⴰⴷ ⵜⵙⵎⵓⵏⵏⵜ ⵜⴰⵍⵖⴰ ⵜⴰⵙⵓⵍⴰⵏⵜ? ⴰⵎⴷⵢⴰ: "
        "«ⵎⴰⵎⴽ ⴰⴷ ⵙⵙⵓⵜⵜⴳⵖ ⵉⵙⵍⴰⵏ»."
    ),
}

# "mafhamtch" is answered with the two first sentences of the previous reply,
# introduced in the language of that reply: a condensation, never a new claim.
_SIMPLER_PREFIX = {
    "fr": "En plus simple :",
    "ar": "بشكل أبسط:",
    "darija": "بشكل بسيط:",
    "darija-latin": "B tari9a ashal:",
    "zgh": "ⵙ ⵜⴰⵍⵖⴰ ⵜⴰⵙⵓⵍⴰⵏⵜ:",
}

# One targeted question when "les alertes" can mean "read them" or "subscribe".
_CLARIFY_ALERTS = {
    "fr": (
        "Souhaitez-vous consulter les alertes de votre province, ou vous abonner "
        "pour les recevoir ?"
    ),
    "ar": (
        "هل تريد الاطلاع على تنبيهات إقليمك أم الاشتراك لتلقيها؟"
    ),
    "darija": (
        "واش بغيت تشوف التنبيهات ديال إقليمك ولا تشترك باش توصلك؟"
    ),
    "darija-latin": (
        "Wach bghiti tchof les tanbihat dyal iqlimk, wla tchtrek bach toslek?"
    ),
    "zgh": (
        "ⵉⵙ ⵜⴱⵖⵉⵜ ⴰⴷ ⵜⵙⵙⵏⵜ ⵉⵙⵍⴰⵏ ⵏ ⵓⵎⵏⵣⵡⵉ ⵏⵏⴽ ⵏⵖ ⴰⴷ "
        "ⵜⵙⵙⵓⵜⵜⴳⵜ ⴰⴷ ⵜⵏ ⵜⴰⵡⵉⵜ?"
    ),
}

# A question about live data cannot be answered by the portal docs: the feed is
# absent, so an empty page is not a verified empty result. These answers say
# exactly that, in the script the citizen used, and never present the demo as
# real data nor promise a release date.
_LIVE_ALERTS = {
    "fr": (
        "Le portail ne reçoit pas encore de flux d'alertes en direct de Pharmacy "
        "Sentinel. Une page vide ne permet donc pas de conclure qu'il n'y a aucune "
        "alerte : le portail ne peut pas le vérifier aujourd'hui. Seules les alertes "
        "validées et effectivement reçues y seraient affichées."
    ),
    "ar": (
        "لا تتلقى البوابة بعد تدفقا مباشرا للتنبيهات من Pharmacy Sentinel. لذلك لا "
        "تسمح هذه الصفحة الفارغة بالجزم بعدم وجود أي تنبيه: البوابة لا تستطيع التحقق "
        "من ذلك اليوم. لا تُعرض إلا التنبيهات المصادق عليها والتي تصل فعلا."
    ),
    "darija": (
        "البوابة مازال ما كتوصلها حتى تدفق مباشر ديال التنبيهات من Pharmacy "
        "Sentinel. داكشي علاش هاد الصفحة الخاوية ما كتخليناش نحكمو بلي ما كاين حتى "
        "تنبيه: البوابة ما كتقدرش تتحقق من هادشي دابا. غير التنبيهات المصادق عليها "
        "واللي كتوصل بصح هي اللي كتظهر."
    ),
    "darija-latin": (
        "L portail mazal ma kaytoslohch chi flux direct dyal les tanbihat mn Pharmacy "
        "Sentinel. Had page khawya ma kat3nich b darori ma kayn ta tanbih: l portail "
        "ma kay9derch yt7a99a9 mn hadchi daba. Ghir les tanbihat validees w li ktosloh "
        "b s7i7 homa li kaybano."
    ),
    "zgh": (
        "ⴰⵙⵏⵓⴱⴳ ⵓⵔ ⵜⵉⵡⵉⵜ ⵜⴰⵙⵎⵉⵍⵜ ⵜⵓⵙⵔⵉⴷⵜ ⵏ ⵉⵙⵍⴰⵏ ⵙⴳ Pharmacy Sentinel. "
        "ⴰⵎⵢⴰ ⵜⴰⵙⵏⴰ ⵜⴰⵎⵙⵡⴰⵜⵜ ⵓⵔ ⵜⴰⵣⴷⵉⵢ ⴰⴷ ⵏⵉⵏⵉ ⵓⵔ ⵉⵍⵍⴰ ⵓⵙⵍⴰⵏ: "
        "ⴰⵙⵏⵓⴱⴳ ⵓⵔ ⵉⵣⵎⵎⵉⵔ ⴰⴷ ⵉⵙⵙⵏⴼⴰⵙ ⵖⵉⵍⴰ. ⵖⵉⵔ ⵉⵙⵍⴰⵏ "
        "ⵉⵜⵜⵡⴰⵙⵙⵏⵔⴰⵏ ⵉⴷⴷⵔⵏ ⴰⴷ ⵜⵜⵡⴰⵙⵙⵏⴰⵏ."
    ),
}

_LIVE_PHARMACIES = {
    "fr": (
        "Le portail ne reçoit pas de données en direct de Pharmacy Sentinel. La page "
        "Pharmacies est une démonstration : elle ne montre ni pharmacie réelle, ni "
        "horaire, ni disponibilité de médicament. Le portail ne peut donc pas dire si "
        "une pharmacie est ouverte maintenant ni si un médicament est en pénurie."
    ),
    "ar": (
        "لا تتلقى البوابة بيانات مباشرة من Pharmacy Sentinel. صفحة الصيدليات عرض "
        "توضيحي: لا تعرض صيدلية حقيقية ولا توقيتا ولا توفر دواء. لذلك لا يمكن للبوابة "
        "أن تقول هل صيدلية مفتوحة الآن أو هل هناك نقص في دواء."
    ),
    "darija": (
        "البوابة ما كتوصلها حتى معطيات مباشرة من Pharmacy Sentinel. صفحة الصيدليات "
        "عرض توضيحي: ما كتعرضش صيدلية حقيقية، لا توقيت ولا توفر ديال الدواء. داكشي "
        "علاش البوابة ما كتقدرش تقول واش صيدلية محلولة دابا ولا واش كاين نقص فدواء."
    ),
    "darija-latin": (
        "L portail ma kaytoslohch chi ma3lomat direct mn Pharmacy Sentinel. Page dyal "
        "les pharmacies demo: ma kat3redch chi pharmacie h9i9iya, la horaire la "
        "disponibilité dyal dwa. Dakhchi 3lach l portail ma kay9derch ygoul wach "
        "pharmacie mhloula daba wla wach kayn penurie f dwa."
    ),
    "zgh": (
        "ⴰⵙⵏⵓⴱⴳ ⵓⵔ ⵜⵉⵡⵉⵜ ⵜⴰⵙⵎⵉⵍⵜ ⵜⵓⵙⵔⵉⴷⵜ ⵙⴳ Pharmacy Sentinel. ⵜⴰⵙⵏⴰ "
        "ⵏ ⵜⵉⵎⵙⵙⵉⵔⵉⵏ ⵜⴳⴰ ⴰⵙⵏⵉⵎⵍ: ⵓⵔ ⵜⵙⵙⵏ ⵜⴰⵎⵙⵙⵉⵔⵜ ⵜⴰⵙⴰⵢⵢⴰⴷ, ⵓⵔ "
        "ⵜⴰⵣⵎⵉⵔⵜ, ⵓⵔ ⵜⴰⵍⵍⴰ ⵜⵓⵔⴰ. ⴰⵎⵢⴰ ⴰⵙⵏⵓⴱⴳ ⵓⵔ ⵉⵣⵎⵎⵉⵔ ⴰⴷ ⵉⵏⵉ "
        "ⵎⴰⵎⴽ ⵜⵍⵍⴰ ⵜⴰⵎⵙⵙⵉⵔⵜ ⵜⵓⵔⴰ ⵖⵉⵍⴰ ⵏⵖ ⵎⴰⵎⴽ ⵜⵍⵍⴰ ⵜⵎⵙⵙⵉⵔⵜ ⵏ "
        "ⵓⵙⵙⵏⴼ."
    ),
}

_LANGUAGE_SWITCH = {
    "fr": (
        "D'accord, je réponds en français. Posez votre question sur le portail : les "
        "alertes, les langues, les abonnements ou son fonctionnement général."
    ),
    "ar": (
        "حسنا، سأجيب بالعربية. اطرح سؤالك حول البوابة: التنبيهات، اللغات، الاشتراكات "
        "أو طريقة عملها."
    ),
    "darija": (
        "واخا، غادي نجاوبك بالدارجة. سولني على البوابة: التنبيهات، اللغات، "
        "الاشتراكات ولا كيفاش خدامة."
    ),
    "darija-latin": (
        "Wakha, ghadi njawebk b darija. Sowelni 3la l portail: les tanbihat, les "
        "langues, les abonnements wla kifach kaykhdem."
    ),
    "zgh": (
        "ⵡⴰⵅⵅⴰ، ⴰⴷ ⵏⵔⴰⵔ ⵙ ⵜⵎⴰⵣⵉⵖⵜ. ⵙⵇⵙⴰ ⵖⴼ ⵓⵙⵏⵓⴱⴳ: ⵉⵙⵍⴰⵏ، "
        "ⵜⵓⵜⵍⴰⵢⵉⵏ، ⵉⵙⵙⵓⵜⵜⴳⵏ ⵏⵖ ⵎⴰⵎⴽ ⵉⵙⵙⵏ."
    ),
}

# The confirmation of a subscription must state the two facts a citizen needs:
# every channel is active at once, and a matching validated alert creates a
# notification afterwards (still simulated today).
_SUBSCRIBE_NOTE = {
    "fr": (
        "À retenir : un abonnement est actif immédiatement, quel que soit le canal. "
        "Lorsqu'une alerte validée correspond à votre province, une notification est "
        "créée ; les envois restent simulés aujourd'hui."
    ),
    "ar": (
        "للتذكير: الاشتراك يصبح نشطا فورا، أيا كانت القناة. وعندما يصدر تنبيه مصادق عليه يطابق "
        "إقليمك، ينشأ إشعار؛ والإرسال يبقى محاكى حاليا."
    ),
    "darija": (
        "خلّي فبالك: الاشتراك كيولي نشط دغيا، أيا كانت القناة. وملي كيتنشر تنبيه مصادق عليه "
        "كيطابق إقليمك، كيتصاوب إشعار؛ والإرسال مازال محاكى دابا."
    ),
    "darija-latin": (
        "Khelli f balek: l abonnement kaywli actif dghya, aya qana kant. Mli kaytnachar tanbih "
        "valide kaytabe9 iqlimk, kaytsayeb ishar; l irsal mazal simule daba."
    ),
    "zgh": (
        "ⵃⴰⵟⵉ ⴳ ⵓⴱⴰⵍⵉⴽ: ⵓⵙⵙⵓⵜⵜⴳ ⵉⴳⴰ ⴰⵎⵙⵙⵓⴷⵙ ⵖⵉⵍⴰ. ⵎⵉ ⵉⴷⴷⵔ "
        "ⵓⵙⵍⴰⵏ ⵉⵜⵜⵡⴰⵙⵙⵏⵔⴰⵏ ⵉⵎⵙⴰⵙⴰ ⴷ ⵓⵎⵏⵣⵡⵉ ⵏⵏⴽ، ⵜⵜⵜⵡⴰⵙⵙⵏⴰ "
        "ⵜⵎⵙⵙⵉⵔⵜ; ⴰⵣⵏ ⵉⵇⵇⵉⵎ ⴷ ⴰⵎⵙⴽⴰⵏ ⵖⵉⵍⴰ."
    ),
}

# "How do I read the alerts?" and "how do I subscribe?" have a fixed, verifiable
# answer in the portal documents. Composing it here keeps one consultation
# explanation and one subscription explanation from leaking into each other, and
# lets a "both" reply state the active-at-once rule without quoting an unrelated
# passage. The live-feed caveat prevents an empty page from being read as a
# verified "no alert".
_ALERTS_CONSULT = {
    "fr": (
        "Pour consulter les alertes, ouvrez la page Alertes du portail : elle affiche "
        "les alertes validées reçues pour votre province. Le portail ne reçoit pas "
        "encore de flux direct de Pharmacy Sentinel : une page vide ne prouve donc pas "
        "qu'il n'y a aucune alerte, le portail ne peut pas le vérifier aujourd'hui."
    ),
    "ar": (
        "للاطلاع على التنبيهات، افتح صفحة التنبيهات في البوابة: تعرض التنبيهات "
        "المصادق عليها الواردة لإقليمك. لا تتلقى البوابة بعد تدفقا مباشرا من Pharmacy "
        "Sentinel، لذلك لا تثبت الصفحة الفارغة عدم وجود أي تنبيه، إذ لا يمكن للبوابة "
        "التحقق من ذلك اليوم."
    ),
    "darija": (
        "باش تشوف التنبيهات، حل صفحة التنبيهات فالوابة: كتعرض التنبيهات المصادق عليها "
        "اللي توصلو لإقليمك. البوابة مازال ما كتوصلها حتى تدفق مباشر من Pharmacy "
        "Sentinel، يعني صفحة خاوية ما كتثبتش بلي ما كاين حتى تنبيه، حيت البوابة ما "
        "كتقدرش تتحقق من دابا."
    ),
    "darija-latin": (
        "Bach tchof les tanbihat, 7el safha «les alertes» f l portail: kat3red les "
        "tanbihat validees li twasslo l iqlim dyalek. L portail mazal ma kaytwaslohch "
        "chi flux direct mn Pharmacy Sentinel, ya3ni safha khawya ma katbeyyench belli "
        "ma kayn ta tanbih, 7it l portail ma kay9derch yt7a99a9 mn daba."
    ),
    "zgh": (
        "ⴰⴷ ⵜⵙⵙⵏⴷ ⵉⵙⵍⴰⵏ، ⵕⵥⵎ ⵜⴰⵙⵏⴰ «ⵉⵙⵍⴰⵏ» ⵏ ⵓⵙⵏⵓⴱⴳ: ⵜⵙⵙⵏⴰ ⵉⵙⵍⴰⵏ "
        "ⵉⵜⵜⵡⴰⵙⵙⵏⵔⴰⵏ ⵉ ⵓⵎⵏⵣⵡ ⵏⵏⴽ. ⴰⵙⵏⵓⴱⴳ ⵓⵔ ⵜⵉⵡⵉⵜ ⵜⴰⵙⵎⵉⵍⵜ ⵜⵓⵙⵔⵉⴷⵜ "
        "ⵙⴳ Pharmacy Sentinel، ⴰⵛⴽⵓ ⵜⴰⵙⵏⴰ ⵜⴰⵎⵙⵡⴰⵜⵜ ⵓⵔ ⵜⴰⵣⴷⵉⵢ ⴰⴷ ⵏⵉⵏⵉ ⵓⵔ "
        "ⵉⵍⵍⴰ ⵓⵙⵍⴰ: ⴰⵙⵏⵓⴱⴳ ⵓⵔ ⵉⵣⵎⵎⵉⵔ ⴰⴷ ⵉⵙⵙⵏⴼⴰⵙ ⵖⵉⵍⴰ."
    ),
}

_ALERTS_SUBSCRIBE = {
    "fr": (
        "Pour recevoir les alertes, ouvrez la page Alertes et cliquez sur « M'abonner "
        "aux alertes » : choisissez votre province, la langue de réception et le canal. "
        "L'abonnement est actif immédiatement, quel que soit le canal choisi. "
        "Lorsqu'une alerte validée correspond à votre province, une notification est "
        "créée ; les envois SMS et e-mail restent simulés aujourd'hui."
    ),
    "ar": (
        "لتلقي التنبيهات، افتح صفحة التنبيهات واضغط على «الاشتراك في التنبيهات»: "
        "اختر إقليمك ولغة الاستلام والقناة. الاشتراك يصبح نشطا فورا، أيا كانت القناة. "
        "وعندما يصدر تنبيه مصادق عليه يطابق إقليمك، ينشأ إشعار؛ والإرسال بالرسائل "
        "القصيرة والبريد الإلكتروني يبقى محاكى حاليا."
    ),
    "darija": (
        "باش توصلك التنبيهات، حل صفحة التنبيهات وكليكي على «الاشتراك في التنبيهات»: "
        "ختار إقليمك، لغة الاستقبال والقناة. الاشتراك كيولي نشط دغيا، أيا كانت القناة. وملي "
        "كيتنشر تنبيه مصادق عليه كيطابق إقليمك، كيتصاوب إشعار؛ والإرسال بالرسائل "
        "القصيرة والإيميل مازال محاكى دابا."
    ),
    "darija-latin": (
        "Bach toslek les tanbihat, 7el safha «les alertes» w klik 3la «M'abonner aux "
        "alertes»: khtar iqlimk, lougha dyal l istiqbal w l qana. L abonnement kaywli "
        "actif dghya, aya qana kant. Mli kaytnachar tanbih valide kaytabe9 iqlimk, "
        "kaytsayeb ishar; l irsal b SMS w email mazal simule daba."
    ),
    "zgh": (
        "ⴰⴷ ⵜⴰⵡⴹⵏ ⵉⵙⵍⴰⵏ، ⵕⵥⵎ ⵜⴰⵙⵏⴰ «ⵉⵙⵍⴰⵏ» ⴷ ⵙⵙⵎⵔⵙ ⵜⵉⵔⵎⵜ «ⵙⵙⵓⵜⵜⴳ "
        "ⵉⵙⵍⴰⵏ»: ⴼⵔⵏ ⵓⵎⵏⵣⵡ ⵏⵏⴽ، ⵜⵙⵏⵉⵔⵜ ⵏ ⵓⵎⵙⴰⵡⴰⵍ ⴷ ⵜⵙⴳⵓⵔⵜ. ⴰⵙⵙⵓⵜⵜⴳ "
        "ⵉⴳⴰ ⵉⵎⵙⵙⵓⴷⵙ ⵖⵉⵍⴰ. ⵎⵉ ⵉⴷⴷⵔ ⵓⵙⵍⴰⵏ ⵉⵜⵜⵡⴰⵙⵙⵏⵔⴰⵏ ⵉⵎⵙⴰⵙⴰ ⴷ "
        "ⵓⵎⵏⵣⵡ ⵏⵏⴽ، ⵜⵜⵜⵡⴰⵙⵙⵏⴰ ⵜⵎⵙⵙⵉⵔⵜ; ⴰⵣⵏ ⵏ SMS ⴷ email ⵉⵇⵇⵉⵎ ⴷ "
        "ⴰⵎⵙⴽⴰⵏ ⵖⵉⵍⴰ."
    ),
}

# Only the alert and subscription sheets may back an alert answer: a pharmacy or
# presentation passage would show the wrong content and an off-topic citation.
_ALERT_DOCUMENTS = {
    "fr": frozenset({"portal-03-alertes", "portal-05-abonnements"}),
    "ar": frozenset({"portal-docs-ar"}),
    "darija": frozenset({"portal-docs-darija-ar", "portal-docs-darija-latin"}),
    "zgh": frozenset({"portal-docs-zgh"}),
}
_ALERT_INTENTS = frozenset(
    {
        "alerts_consult",
        "alerts_both",
        "alerts_subscribe",
        "alerts_channel",
        "alerts_choice",
        "unsubscribe",
        "unsubscribe_denied",
    }
)

# A page explanation must describe that page only: a presentation or limits
# passage would add sentences that are not features of the Pharmacies page.
_PHARMACY_DOCUMENTS = {
    "fr": frozenset({"portal-04-pharmacies"}),
    "ar": frozenset({"portal-docs-ar"}),
    "darija": frozenset({"portal-docs-darija-ar", "portal-docs-darija-latin"}),
    "zgh": frozenset({"portal-docs-zgh"}),
}
# "À quoi sert le portail ?" is answered by the presentation sheet alone: the
# other sheets happen to share its vocabulary and used to be cited next to it.
_PRESENTATION_DOCUMENTS = {
    "fr": frozenset({"portal-01-presentation"}),
    "ar": frozenset({"portal-docs-ar"}),
    "darija": frozenset({"portal-docs-darija-ar", "portal-docs-darija-latin"}),
    "zgh": frozenset({"portal-docs-zgh"}),
}

# Follow-up questions are prepared per topic and translated per variant: the
# citizen gets them without another model call, and they can never suggest a
# feature the portal does not offer. Each text is phrased with the wording the
# understanding module already maps to the intended intent.
_TOPIC_QUESTIONS = {
    "fr": {
        "consult": "Où voir les alertes ?",
        "subscribe": "Comment m'abonner aux alertes ?",
        "pharmacies": "À quoi sert la page Pharmacies ?",
        "languages": "Quelles langues propose le portail ?",
    },
    "ar": {
        "consult": "كيف أطلع على التنبيهات؟",
        "subscribe": "كيف أشترك في التنبيهات؟",
        "pharmacies": "ما فائدة صفحة الصيدليات؟",
        "languages": "ما اللغات المتاحة في البوابة؟",
    },
    "darija": {
        "consult": "فين نشوف التنبيهات؟",
        "subscribe": "كيفاش نشترك فالتنبيهات؟",
        "pharmacies": "شنو فايدة صفحة الصيدليات؟",
        "languages": "شنو اللغات اللي فالبوابة؟",
    },
    "darija-latin": {
        "consult": "fin nchof les alertes ?",
        "subscribe": "kifach ntsajel f les alertes ?",
        "pharmacies": "chno l fayda dyal page pharmacie ?",
        "languages": "chno les langues li f l portail ?",
    },
    "zgh": {
        "consult": "ⵎⴰⵎⴽ ⴰⴷ ⵙⵙⵏⵖ ⵉⵙⵍⴰⵏ?",
        "subscribe": "ⵎⴰⵎⴽ ⴰⴷ ⵙⵙⵓⵜⵜⴳⵖ ⵉⵙⵍⴰⵏ?",
        "pharmacies": "ⵎⴰⵎⴽ ⴰⴷ ⵙⵙⵏⵖ ⵜⵉⵎⵙⵙⵉⵔⵉⵏ?",
        "languages": "ⵎⴰⵎⴽ ⵜⵏⵉⵍⴰ ⵉⵍⵍⴰⵏ ⴳ ⵓⵙⵏⵓⴱⴳ?",
    },
}
_FOLLOW_UP_TOPICS = {
    "alerts_consult": ("subscribe", "pharmacies"),
    "alerts_current": ("subscribe", "pharmacies"),
    "alerts_subscribe": ("consult", "pharmacies"),
    "alerts_channel": ("consult", "pharmacies"),
    "alerts_both": ("pharmacies", "languages"),
    "unsubscribe": ("consult", "subscribe"),
    "unsubscribe_denied": ("consult", "subscribe"),
    "pharmacies": ("subscribe", "languages"),
    "pharmacies_current": ("subscribe", "languages"),
    "portal_languages": ("consult", "pharmacies"),
    "portal_presentation": ("consult", "pharmacies"),
    "privacy": ("consult", "pharmacies"),
    "limits": ("consult", "pharmacies"),
}


def _follow_up_suggestions(intent: str, variant: str) -> tuple[str, ...]:
    """Two next questions in the answer's language and script, or none."""
    topics = _FOLLOW_UP_TOPICS.get(intent)
    if not topics:
        return ()
    questions = _TOPIC_QUESTIONS.get(variant, _TOPIC_QUESTIONS["fr"])
    return tuple(questions[topic] for topic in topics)


# The frontend renders one navigation shortcut per action string.
_ACTION_BY_INTENT = {
    "alerts_consult": "open_alerts",
    "alerts_both": "open_alerts",
    "alerts_choice": "open_alerts",
    "alerts_current": "open_alerts",
    "alerts_subscribe": "open_subscriptions",
    "alerts_channel": "open_subscriptions",
    "unsubscribe": "open_subscriptions",
    "pharmacies": "open_pharmacies",
    "pharmacies_current": "open_pharmacies",
}

# Technical catalogue entries describe the service to developers; their labels
# must not appear as citizen-facing citations.
_INTERNAL_CITATION_IDS = frozenset({"endpoint-catalog", "chatbot-scope"})


def _answer_variant(
    language: str, message: str, history: list[tuple[str, str]] | None = None
) -> str:
    """Darija has two scripts; the answer must use the script of the question.

    An arabizi question gets a Latin-letter answer even when the retrieved
    passage is written in Arabic letters: the provider reformulates it.
    """
    if language != "darija":
        return language
    if looks_like_darija_latin(message):
        return "darija-latin"
    if _ARABIC_CHAR_RE.search(message):
        return "darija"
    # A short Latin-script follow-up with no darija marker of its own ("iye")
    # keeps the script of the previous user turn.
    for role, text in reversed(history or []):
        if role == "user":
            return "darija-latin" if looks_like_darija_latin(text) else "darija"
    return "darija"


def _provider_language(copy_language: str) -> str:
    if copy_language == "darija-latin":
        # Groq slipped Arabic suffixes ("kay3tiش") into otherwise Latin answers:
        # ask for Latin letters only, arabizi digits (3, 7, 9) included.
        return "darija en arabizi : uniquement des lettres latines, aucun caractère arabe"
    return copy_language


# Darija is indexed twice, in Arabic letters and in Latin letters. A question
# written in one script must be answered from the passage in the same script,
# so the extractive fallback does not hand a Latin question an Arabic body.
_DARIJA_SCRIPT_DOCUMENT = {
    "darija": "portal-docs-darija-ar",
    "darija-latin": "portal-docs-darija-latin",
}


_GREETING_TOKENS = frozenset(
    """
    bonjour bonsoir salut hello hi hey hy howdy coucou cc salam salem salamo
    alaykom alaikum ahlan ahlen marhaba marhaban mrhba azul ⴰⵣⵓⵍ fellawen
    ⴼⵍⵍⴰⵡⵏ sbah lkhir msa labas labes labass ca va comment vas tu allez vous
    how are you akhuya akhouya khoya khouya khuya akhi khi ya
    sadi9 sadiq ssadi9 ssadiq sadi9o ssadi9o sadiqi ssadiqi sa7bi sahbi
    kif tina kidayr dayr 3lik
    """.split()
)
_THANKS_TOKENS = frozenset(
    """
    merci beaucoup bcp chokran choukran shukran saha thanks thank you thx tanemmirt
    bezaf bzaf شكرا شكر جزيلا بزاف ⵜⴰⵏⵎⵎⵉⵔⵜ
    """.split()
)
_GREETING_PHRASES = (
    "السلام عليكم", "سلام", "مرحبا", "أهلا", "اهلا", "صباح الخير", "مساء الخير", "لاباس",
    "khuya", "kif tina labass", "kif tina labas", "kif dayr", "kidayr",
    "labass 3lik", "labas 3lik", "كيف داير", "كيفاش نتينا", "لاباس عليك",
)
_CAPABILITY_HINTS = (
    "que peux tu faire", "qu est ce que tu peux faire", "que sais tu faire",
    "qu est ce que tu sais faire", "tu sais faire quoi",
    "tu peux faire quoi", "tu sers a quoi", "qui es tu", "what can you do",
    "aide moi", "aidez moi", "j ai besoin d aide",
    "peux tu m aider", "tu peux m aider", "pouvez vous m aider",
    "t3awni", "t3awnouni", "t3aweni", "t3awen", "3awni", "a3awni",
    "ماذا يمكنك", "شنو تقدر", "كيفاش تقدر", "من انت",
    "chno t9der", "chnowa t9der", "ach t9der", "t9der dir", "t9der tdir",
    "بغيت تعاوني", "عاوني", "ساعدني", "بغيت مساعدة",
    "ⵜⵣⵎⵔⴷ", "ⴰⴷ ⵜⵙⵙⵏⴷ",
)

_SMALL_TALK = {
    "fr": {
        "greeting": (
            "Bonjour ! Je suis l'assistant du portail Smart Health Nation. Je peux vous "
            "expliquer comment fonctionne le portail, quelles langues il propose et "
            "comment vous abonner aux alertes. Comment puis-je vous aider ?"
        ),
        "thanks": (
            "Avec plaisir ! Si vous avez une autre question sur le portail, les langues "
            "ou les abonnements, je suis là."
        ),
        "capabilities": (
            "Je peux expliquer comment consulter les alertes, comment s'abonner, quelles "
            "langues propose le portail et comment accéder à son espace. La page "
            "Pharmacies est une démonstration avec des données fictives : la liaison "
            "réelle avec Pharmacy Sentinel n'est pas encore active. Je ne donne ni "
            "diagnostic ni prescription."
        ),
    },
    "ar": {
        "greeting": (
            "مرحبا! أنا مساعد بوابة Smart Health Nation. يمكنني شرح كيفية عمل البوابة، "
            "اللغات المتاحة، وكيفية الاشتراك في التنبيهات. كيف يمكنني مساعدتك؟"
        ),
        "thanks": (
            "على الرحب والسعة! إذا كان لديك سؤال آخر حول البوابة أو اللغات أو "
            "الاشتراكات، فأنا هنا."
        ),
        "capabilities": (
            "يمكنني شرح كيفية الاطلاع على التنبيهات، كيفية الاشتراك، اللغات المتاحة في "
            "البوابة، وكيفية الوصول إلى فضائك. صفحة الصيدليات عرض توضيحي بمعطيات "
            "وهمية: الربط الفعلي مع Pharmacy Sentinel غير مفعّل بعد. لا أقدم تشخيصا "
            "ولا وصفة طبية."
        ),
    },
    "darija": {
        "greeting": (
            "سلام! أنا المساعد ديال بوابة Smart Health Nation. نقدر نشرح ليك كيفاش "
            "خدامة البوابة، اللغات اللي فيها، وكيفاش تشترك فالتنبيهات. كيفاش نعاونك؟"
        ),
        "thanks": (
            "بلا جميل! إلا عندك سؤال آخر على البوابة، اللغات ولا الاشتراكات، أنا هنا."
        ),
        "capabilities": (
            "نقدر نشرح ليك كيفاش تشوف التنبيهات، كيفاش تشترك، اللغات اللي فالبوابة، "
            "وكيفاش توصل لفضائك. صفحة الصيدليات عرض توضيحي بمعطيات غير حقيقية: الربط "
            "الحقيقي مع Pharmacy Sentinel مازال ما تفعّلش. ما كنعطيش تشخيص ولا وصفة."
        ),
    },
    "darija-latin": {
        "greeting": (
            "Salam! Ana l assistant dyal portail Smart Health Nation. N9der nchra7 "
            "lik kifach kaykhdem l portail, chno homa les langues li fih, w kifach "
            "tchtrek f les tanbihat. Kifach n3awnek?"
        ),
        "thanks": (
            "Bla jmil! Ila 3andek so2al akhor 3la l portail, les langues wla les "
            "abonnements, ana hna."
        ),
        "capabilities": (
            "N9der nchra7 lik kifach tchof les tanbihat, kifach tchtrek, les langues "
            "li f l portail, w kifach tos l espace dyalek. Page dyal les pharmacies "
            "howa démo b données fictives : l liaison m3a Pharmacy Sentinel mazal ma "
            "khdama. Ma kan3tikch tachkhis wla prescription."
        ),
    },
    "zgh": {
        "greeting": (
            "ⴰⵣⵓⵍ! ⵏⴽⴽⵉ ⴰⵎⵙⵙⵏ ⵏ ⵓⵙⵏⵓⴱⴳ Smart Health Nation. ⵣⵎⵔⵖ ⴰⴷ ⴽⵯⴰⵡⵙⵖ ⵖⴼ "
            "ⵓⵙⵏⵓⴱⴳ ⴷ ⵉⵙⵎⵓⵜⵜⴳⵏ. ⵎⴰⵎⴽ ⵣⵎⵔⵖ ⴰⴷ ⴽⵯⴰⵡⵙⵖ?"
        ),
        "thanks": (
            "ⵜⴰⵏⵎⵎⵉⵔⵜ! ⵎⴽ ⵜⵍⵍⴰ ⵜⵎⵙⵙⵉⵔⵜ ⵢⴰⴹⵏⵉⵏ، ⵏⴽⴽⵉ ⴷⴰ ⵖⵓⵔⴽ."
        ),
        "capabilities": (
            "ⵣⵎⵔⵖ ⴰⴷ ⴽⵯⴰⵡⵙⵖ ⵖⴼ ⵓⵙⵏⵓⴱⴳ ⴷ ⵉⵙⵎⵓⵜⵜⴳⵏ. ⵓⵔ ⵜⵜⴰⴽⵖ ⵜⴰⵙⵙⵉⵏⵜ "
            "ⵏⵖ ⵜⴰⵡⵓⵔⵉ ⵏ ⵓⵎⵙⵙⴰⵏ."
        ),
    },
}


def _contains_phrase(text: str, phrase: str) -> bool:
    """Whole-word phrase match: "ach t9der" must not read "wach t9der"."""
    return re.search(rf"(?<![a-z0-9]){re.escape(phrase)}(?![a-z0-9])", text) is not None


def _small_talk_intent(message: str) -> str | None:
    normalized = normalize(message)
    if not normalized:
        return None
    padded = f" {normalized} "
    if any(phrase in normalized for phrase in _GREETING_PHRASES):
        return "greeting"
    tokens = set(normalized.split())
    if len(tokens) <= 6 and tokens <= _GREETING_TOKENS:
        return "greeting"
    if tokens <= _THANKS_TOKENS:
        return "thanks"
    if any(_contains_phrase(padded, hint) for hint in _CAPABILITY_HINTS):
        return "capabilities"
    return None


def _simpler_answer(history: list[tuple[str, str]], variant: str) -> str:
    """Condense the previous reply instead of inventing a new explanation."""
    previous = next(
        (
            text.strip()
            for role, text in reversed(history)
            if role == "assistant" and text.strip()
        ),
        "",
    )
    sentences = [
        sentence.strip()
        for sentence in re.split(r"(?<=[.!?؟؛])\s+|\n+", previous)
        if sentence.strip()
    ]
    if not sentences:
        return _CLARIFY.get(variant, _CLARIFY["fr"])
    body = " ".join(sentences[:2])
    if not is_safe_answer(body):
        return _CLARIFY.get(variant, _CLARIFY["fr"])
    prefix = _SIMPLER_PREFIX.get(variant, _SIMPLER_PREFIX["fr"])
    return f"{prefix} {body}"


_ASCII_TOKEN_RE = re.compile(r"^[a-z]+$")
_VOWELS = frozenset("aeiouy")


def _looks_unintelligible(message: str) -> bool:
    normalized = normalize(message)
    if not normalized:
        return True
    tokens = normalized.split()
    if all(len(token) <= 2 for token in tokens):
        return True
    if len(tokens) == 1 and _ASCII_TOKEN_RE.match(tokens[0]) and not (_VOWELS & set(tokens[0])):
        return True
    return False


def _search_query(message: str, history: list[tuple[str, str]]) -> str:
    # A follow-up that names its own topic ("et pour les pharmacies ?") must not
    # inherit the previous subject's words: they would pull in passages about
    # that subject and hide the new one.
    if _words(message):
        return message
    previous = next((text for role, text in reversed(history) if role == "user"), "")
    return f"{previous}\n{message}" if previous else message


def _alert_facts(intent: str, variant: str) -> str:
    consult = _ALERTS_CONSULT.get(variant, _ALERTS_CONSULT["fr"])
    if intent != "alerts_both":
        return consult
    subscribe = _ALERTS_SUBSCRIBE.get(variant, _ALERTS_SUBSCRIBE["fr"])
    return f"{consult}\n\n{subscribe}"


@dataclass(frozen=True)
class AnswerSource:
    document_id: str
    title: str
    chunk_index: int


@dataclass(frozen=True)
class AssistantReply:
    message: str
    provider: str
    grounded: bool
    safety_notice: bool = False
    sources: tuple[AnswerSource, ...] = field(default=())
    pending: str | None = None
    action: str | None = None
    suggestions: tuple[str, ...] = ()
    # Variant the reply is written in (fr, ar, darija, darija-latin, zgh). The
    # frontend needs it to pick a text-to-speech voice; it is not inferred from
    # the UI language.
    language: str | None = None


class LocalFallbackProvider:
    """Extractive provider used when Groq is absent or unavailable."""

    name = "local-fallback"

    def generate(
        self,
        question: str,
        passages: list[str],
        language: str,
        history: list[tuple[str, str]] | None = None,
    ) -> str:
        selected = _relevant_sentences(_search_query(question, history or []), passages)
        if not selected:
            # No sentence in the retrieved passages answers the question. Dumping
            # one anyway would ground a refusal or an off-topic paragraph; let the
            # caller answer that nothing was found instead.
            return ""
        body = (
            "\n".join(f"- {sentence}" for sentence in selected)
            if len(selected) > 1
            else selected[0]
        )
        return body


_SENTENCE_RE = re.compile(r"\n+|(?<=[.!?])\s+")
_STOPWORDS = frozenset(
    "le la les de des du un une et en a au aux pour par avec sans sur dans que qui "
    "quoi comment ou est sont ce cette ces mon ma mes votre vos nos notre je tu il "
    "elle on nous vous ils elles plus pas ne se sa son ses the of to and is are "
    # Latin darija function words: without them "kayna" or "ch7al" matches a
    # generic sentence and pulls it above the one that answers the question.
    "ch7al chhal kayn kayna fin mn dyal bghit brit bghitch n3raf mazal daba ghi "
    "ghir wach chno ach kifach kifash homa 3la had hada hadi "
    # Emphasis adverbs match many unrelated sentences ("uniquement par l'API"):
    # they must not outscore the topic word that the question is about.
    "uniquement seulement plutot vraiment reellement juste surtout".split()
)
# Arabic and Darija function words. Without them, any sentence sharing "ما" or
# "في" with the question scores as relevant and can pull in an unrelated one.
_ARABIC_STOPWORDS = frozenset(
    "ما في من على الى عن مع هذا هذه هاد هو هي هم ان لا لم لن قد ثم او كل بعض غير "
    "حتى ولا لكن و كان كانت يكون كاين كاينة ديال ف ب ل الا شنو اشني كيفاش واش "
    "كيوقع يوقع كي كت شي كيف الذي التي ابدا".split()
)

_ARABIC_PREFIX_RE = re.compile(r"^(?:[وفبلك]?ال|لل)")
_ARABIC_VERB_PREFIX_RE = re.compile(r"[تيناي]")
_ARABIC_CHAR_RE = re.compile(r"[\u0600-\u06ff]")


def _words(text: str) -> list[str]:
    return [
        word
        for word in WORD_RE.findall(normalize(text))
        if len(word) > 2 and word not in _STOPWORDS and word not in _ARABIC_STOPWORDS
    ]


def _stem(word: str) -> str:
    # "الاشتراك" and "اشترك" must share a stem, and so must "فالتنبيهات" and
    # "التنبيهات": strip the Arabic article and its prepositions first. The
    # imperfect prefix ("تشترك", "كيديرش") is then dropped too, otherwise the
    # question's verb never matches the document's conjugated form.
    word = _ARABIC_PREFIX_RE.sub("", word)
    if len(word) >= 6 and _ARABIC_CHAR_RE.match(word):
        word = _ARABIC_VERB_PREFIX_RE.sub("", word, count=1)
    return word[:5] if len(word) >= 5 else word


def _clean_passage(passage: str) -> str:
    # A heading labels its section; it is not a sentence that answers the
    # question. Section chunks repeat the heading, so quoting it would add a
    # duplicate bullet ("- Ce que montre la page…") ahead of the real answer.
    text = re.sub(r"^#{1,6}\s+.*$", "", passage, flags=re.MULTILINE)
    return re.sub(r"\n{3,}", "\n\n", text).strip()


def _has_body(chunk: RetrievedChunk) -> bool:
    """False for a chunk that only repeats a heading: it cannot answer anything."""
    return any(
        line.strip() and not line.lstrip().startswith(("#", ">", "|"))
        for line in chunk.content.splitlines()
    )


def _relevant_sentences(question: str, passages: list[str], limit: int = 3) -> list[str]:
    query = {_stem(word) for word in _words(question)}
    if not query:
        return []
    candidates: list[tuple[str, set[str]]] = []
    seen: set[str] = set()
    for passage in passages:
        for line in passage.splitlines():
            stripped_line = line.lstrip()
            # A heading is a label, not an answer: after stopword removal it is
            # short, so it would outscore the sentence that actually carries the
            # information. Check the whole line: "## 4. Title" splits on the
            # "4." punctuation and the title alone no longer starts with "#".
            # A blockquote carries editorial notes about the document, not a
            # fact for the citizen.
            if stripped_line.startswith("#") or stripped_line.startswith(">"):
                continue
            for raw in _SENTENCE_RE.split(line):
                stripped = raw.lstrip()
                if stripped.startswith("#") or stripped.startswith(">"):
                    continue
                # Table rows are never prose; quoting one shows the citizen a raw
                # "| Endpoint | Statut |" line.
                if "|" in raw:
                    continue
                sentence = _clean_passage(raw).strip(" \t-•*")
                # Editorial notes are written as "-> ...": after the bullet strip
                # they start with ">", which the check above could not see.
                if sentence.startswith(">"):
                    continue
                # 15 characters keeps a short bullet ("ما كيديرش أي تشخيص.") while
                # dropping list labels and stray fragments.
                if len(sentence) < 15 or sentence.endswith(":"):
                    continue
                key = sentence.casefold()
                if key in seen:
                    continue
                seen.add(key)
                words = {_stem(word) for word in _words(sentence)}
                if not words:
                    continue
                # The final guard checks the whole answer; skipping an unsafe sentence
                # here keeps the rest of the answer instead of losing all of it.
                if not is_safe_answer(sentence):
                    continue
                candidates.append((sentence, words))
    if not candidates:
        return []
    # A word shared by most sentences ("portail", "البوابة") is the topic, not
    # the answer: weight each shared stem by inverse sentence frequency so the
    # sentence carrying "conversations" beats a generic presentation sentence.
    document_frequency: dict[str, int] = {}
    for _, words in candidates:
        for stem in query & words:
            document_frequency[stem] = document_frequency.get(stem, 0) + 1
    total = len(candidates)
    scored: list[tuple[float, str]] = []
    for sentence, words in candidates:
        overlap = query & words
        if not overlap:
            continue
        weight = sum(
            math.log((total + 1) / (document_frequency[stem] + 0.5))
            for stem in overlap
        )
        score = weight / len(words) ** 0.5
        if sentence.endswith("?"):
            score *= 0.5
        scored.append((score, sentence))
    if not scored:
        return []
    scored.sort(key=lambda item: item[0], reverse=True)
    floor = scored[0][0] * 0.35
    return [sentence for score, sentence in scored if score >= floor][:limit]


def reciprocal_rank_fusion(
    *rankings: list[RetrievedChunk],
    k: int = 60,
    weights: tuple[float, ...] | None = None,
) -> list[RetrievedChunk]:
    """Fuse rankings by rank position only (weight/(k+rank)).

    Cosine scores and ts_rank/BM25 scores are not comparable, so only the
    position each passage holds in its own ranking is used. A passage listed by
    both rankers outranks one listed by a single ranker. Weights let the vector
    ranking keep its authority when the lexical ranking promotes a passage that
    merely shares the question wording.
    """
    if weights is None:
        weights = tuple(1.0 for _ in rankings)
    scores: dict[tuple[str, int], float] = {}
    chunks: dict[tuple[str, int], RetrievedChunk] = {}
    for weight, ranking in zip(weights, rankings):
        if weight <= 0:
            continue
        for rank, hit in enumerate(ranking, start=1):
            key = (hit.document_id, hit.chunk_index)
            scores[key] = scores.get(key, 0.0) + weight / (k + rank)
            chunks.setdefault(key, hit)
    ordered = sorted(scores, key=lambda key: scores[key], reverse=True)
    return [replace(chunks[key], score=scores[key]) for key in ordered]


class CitizenAssistant:
    """Safety gate -> interpretation -> retrieval -> grounded answer -> sources."""

    def __init__(self, settings: Settings, embedder: Embedder, knowledge: KnowledgeStore) -> None:
        self._settings = settings
        self._embedder = embedder
        self._knowledge = knowledge
        self._fallback = LocalFallbackProvider()
        if settings.ai_provider == "groq" and settings.groq_api_key:
            self._provider = GroqProvider(
                api_key=settings.groq_api_key,
                model=settings.groq_model,
                timeout_seconds=settings.groq_timeout_seconds,
            )
        else:
            self._provider = self._fallback

    @property
    def documents(self) -> list[DocumentInfo]:
        return self._knowledge.documents()

    @property
    def _min_score(self) -> float:
        # A trained model and the hashing fallback do not share a score scale:
        # 0.7 on E5 is a clear match, while hashing needs 0.15 to return
        # anything. The threshold follows the embedder actually in use, so a
        # failed fastembed load cannot leave E5 thresholds on hashing vectors.
        if self._embedder.provider == "fastembed":
            return self._settings.rag_min_score_fastembed
        return self._settings.rag_min_score

    def _search_variants(
        self,
        variants: tuple[str, ...],
        tokens: frozenset[str],
        language: str,
        min_score: float | None = None,
        limit: int | None = None,
        document_id: str | None = None,
    ) -> list[RetrievedChunk]:
        floor = self._min_score if min_score is None else min_score
        top = self._settings.rag_top_k if limit is None else limit
        # Restricting to one document means the top-k cut must not be spent on
        # the other document: darija has two full documents (Arabic and Latin
        # letters) and the Arabic one otherwise fills every slot.
        k = 100 if document_id else max(top, self._settings.rag_top_k)
        merged: dict[tuple[str, int], RetrievedChunk] = {}
        for variant in variants:
            embedding = self._embedder.embed_query(variant)
            for hit in self._knowledge.search(
                embedding,
                k=k,
                min_score=floor,
                language=language,
            ):
                if document_id is not None and hit.document_id != document_id:
                    continue
                if not _has_body(hit):
                    continue
                if not has_lexical_support(f"{hit.title} {hit.content}", set(tokens)):
                    continue
                key = (hit.document_id, hit.chunk_index)
                if key not in merged or hit.score > merged[key].score:
                    merged[key] = hit
        return sorted(merged.values(), key=lambda hit: hit.score, reverse=True)[:top]

    def _hybrid_search(
        self,
        analysis: Analysis,
        language: str,
        limit: int | None = None,
        document_id: str | None = None,
    ) -> list[RetrievedChunk]:
        top = self._settings.rag_top_k if limit is None else limit
        tokens = set(analysis.tokens)
        vector_hits = self._search_variants(
            analysis.variants,
            analysis.tokens,
            language,
            limit=top,
            document_id=document_id,
        )
        lexical_hits = [
            hit
            for hit in self._knowledge.lexical_search(
                analysis.variants,
                language,
                k=100 if document_id else max(top * 3, 20),
            )
            if (document_id is None or hit.document_id == document_id)
            and _has_body(hit)
            and has_lexical_support(f"{hit.title} {hit.content}", tokens)
        ]
        return reciprocal_rank_fusion(
            vector_hits,
            lexical_hits,
            k=self._settings.rag_rrf_k,
            weights=(1.0, self._settings.rag_lexical_weight),
        )[:top]

    def _primary_search(
        self,
        analysis: Analysis,
        language: str,
        limit: int | None = None,
        document_id: str | None = None,
    ) -> list[RetrievedChunk]:
        if self._settings.rag_hybrid_enabled:
            return self._hybrid_search(
                analysis, language, limit, document_id=document_id
            )
        return self._search_variants(
            analysis.variants,
            analysis.tokens,
            language,
            limit=limit,
            document_id=document_id,
        )

    def _lexical_rescue(
        self, analysis: Analysis, language: str
    ) -> list[RetrievedChunk]:
        """Find a passage that shares at least two question words.

        Used only when vector search found nothing quotable: a technical bullet
        far from the question's embedding ("avec repli en mémoire si la base est
        absente") still carries the answer, and two shared rare words are
        specific enough to ground it.
        """
        tokens = set(analysis.tokens)
        if len(tokens) < 2:
            return []
        pool = self._search_variants(
            analysis.variants,
            analysis.tokens,
            language,
            min_score=0.0,
            limit=100,
        )
        scored: list[tuple[int, RetrievedChunk]] = []
        for hit in pool:
            content = normalize(f"{hit.title} {hit.content}")
            matched = sum(
                1
                for token in tokens
                if (token[:5] if len(token) >= 5 else token) in content
            )
            if matched >= 2:
                scored.append((matched, hit))
        if not scored:
            return []
        scored.sort(key=lambda item: (item[0], item[1].score), reverse=True)
        best = scored[0][0]
        return [hit for matched, hit in scored if matched == best][:2]

    def _retrieve(
        self, analysis: Analysis, language: str, variant: str | None = None
    ) -> list[RetrievedChunk]:
        # Darija is indexed twice. Searching both scripts at once lets the
        # Arabic-letter document fill the top-k, so a Latin-letter question can
        # end up with only a title chunk of the Latin document and no body.
        document_id = (
            _DARIJA_SCRIPT_DOCUMENT.get(variant) if language == "darija" else None
        )
        hits = self._primary_search(analysis, language, document_id=document_id)
        if not hits and document_id:
            # A short follow-up ("n3am") carries no topic of its own: its words
            # live in the previous turn, which may be written in the other
            # script's document. Restrict only when the restricted search can
            # actually answer.
            hits = self._primary_search(analysis, language)
        if hits:
            return hits
        # Never fall back to another language's sheets: restituting them would
        # translate an unvalidated source into this language. The answer says
        # the sheet is missing and proposes re-asking in another language.
        # Darija scores low on the hashing embedder. When the message carries a
        # recognised concept, accept a passage below the usual floor only if the
        # passage itself states that concept: the probe keeps a hash collision
        # from grounding an unrelated chunk.
        probes = [
            term
            for term in normalize(canonical_terms(analysis.concepts, language)).split()
            if len(term) >= 4
        ]
        if probes:
            relaxed = self._search_variants(
                analysis.variants,
                analysis.tokens,
                language,
                min_score=max(0.05, self._min_score / 3),
                document_id=document_id,
            )
            if not relaxed and document_id:
                relaxed = self._search_variants(
                    analysis.variants,
                    analysis.tokens,
                    language,
                    min_score=max(0.05, self._min_score / 3),
                )
            matched = [
                hit
                for hit in relaxed
                if any(
                    probe[:5] in normalize(f"{hit.title} {hit.content}")
                    for probe in probes
                )
            ]
            if matched:
                return matched
        return []

    @staticmethod
    def _fallback_question(
        analysis: Analysis, message: str, language: str
    ) -> str:
        expansion = canonical_terms(analysis.concepts | set(analysis.channels), language)
        # analysis.query already carries the previous turn when the message has
        # no topic of its own ("ma bghitch nلغيه" after a question about
        # unsubscribing); a message with its own topic stays alone.
        segmented = segment_message(analysis.query)
        return f"{expansion} {segmented}".strip() if expansion else segmented

    def _both_answer(
        self,
        analysis: Analysis,
        passages: list[str],
        language: str,
        copy_language: str | None = None,
    ) -> str:
        """Answer a bare "yes" to "read or subscribe?" with both, not a guess."""
        copy_language = copy_language or language
        selected: list[str] = []
        for concepts in ({"alerts", "consult"}, {"alerts", "subscribe"}):
            query = canonical_terms(concepts, language)
            for sentence in _relevant_sentences(query, passages, limit=2):
                if sentence not in selected:
                    selected.append(sentence)
        if not selected:
            return ""
        body = (
            "\n".join(f"- {sentence}" for sentence in selected[:4])
            if len(selected) > 1
            else selected[0]
        )
        return body

    def _generate(
        self,
        analysis: Analysis,
        message: str,
        language: str,
        hits: list[RetrievedChunk],
        history: list[tuple[str, str]],
        copy_language: str | None = None,
    ) -> tuple[str, str]:
        copy_language = copy_language or language
        passages = [hit.content for hit in hits]
        if analysis.intent == "alerts_both" and self._provider is self._fallback:
            return (
                self._both_answer(analysis, passages, language, copy_language),
                self._fallback.name,
            )
        provider = self._provider
        if analysis.intent == "alerts_both":
            question = {
                "fr": "Comment consulter les alertes et comment s'abonner pour les recevoir ?",
                "ar": "كيف أطلع على التنبيهات وكيف أشترك لتلقيها؟",
                "darija": "كيفاش نشوف التنبيهات وكيفاش نشترك باش توصلني؟",
                "darija-latin": (
                    "Kifach nchof les tanbihat w kifach nchtrek bach toslni?"
                ),
                "zgh": "ⵎⴰⵎⴽ ⴰⴷ ⵙⵙⵏⵖ ⵉⵙⵍⴰⵏ ⴷ ⵎⴰⵎⴽ ⴰⴷ ⵙⵙⵓⵜⵜⴳⵖ?",
            }.get(copy_language, analysis.query)
        else:
            question = message
        extractive = provider is self._fallback
        if extractive:
            # The extractive provider cannot match a glued word against a
            # passage: give it the segmented question plus the canonical terms
            # that made retrieval succeed. The context is already in
            # analysis.query, so history must not be prepended twice.
            question = self._fallback_question(analysis, message, language)
        try:
            text = provider.generate(
                question,
                passages,
                copy_language if extractive else _provider_language(copy_language),
                None if extractive else history,
            )
        except Exception as exc:
            # A quota error or a network blip must not surface as a raw 500, but
            # it must be visible: without this line a silent local answer looks
            # like a Groq answer in the logs and in the evaluation.
            logger.warning(
                "provider %s failed (%s: %s); answering with local fallback",
                provider.name,
                type(exc).__name__,
                exc,
            )
            provider = self._fallback
            if analysis.intent == "alerts_both":
                text = self._both_answer(analysis, passages, language, copy_language)
            else:
                text = self._fallback.generate(
                    self._fallback_question(analysis, message, language),
                    passages,
                    copy_language,
                    None,
                )
        else:
            if not text.strip() and provider is not self._fallback:
                # A reasoning model can spend the whole token budget before
                # writing: an empty completion is a failed call, not an empty
                # answer, so quote the passages locally instead of refusing.
                logger.warning(
                    "provider %s returned an empty answer; answering with local fallback",
                    provider.name,
                )
                provider = self._fallback
                if analysis.intent == "alerts_both":
                    text = self._both_answer(analysis, passages, language, copy_language)
                else:
                    text = self._fallback.generate(
                        self._fallback_question(analysis, message, language),
                        passages,
                        copy_language,
                        None,
                    )
        return text, provider.name

    @staticmethod
    def _matched_tokens(analysis: Analysis, hits: list[RetrievedChunk]) -> set[str]:
        content = normalize(" ".join(f"{hit.title} {hit.content}" for hit in hits))
        return {
            token
            for token in analysis.tokens
            if (token[:5] if len(token) >= 5 else token) in content
        }

    @staticmethod
    def _grounds_off_topic(matched: set[str]) -> bool:
        """Two shared words, or one that is a domain word, mean it is on-topic.

        An off-topic question can still share a single generic word with a
        passage ("فريق" in a meta note): that is a hash coincidence, not a
        topic. A single shared *domain* word ("portail", "صيدلية", "alertes")
        is a real signal, because those words are what the corpus is about.
        """
        if len(matched) >= 2:
            return True
        if not matched:
            return False
        probe = next(iter(matched))
        probe = probe[:5] if len(probe) >= 5 else probe
        return any(probe.startswith(stem) for stem in _DOMAIN_STEMS)

    @staticmethod
    def _prefer_script(
        hits: list[RetrievedChunk], variant: str
    ) -> list[RetrievedChunk]:
        preferred = _DARIJA_SCRIPT_DOCUMENT.get(variant)
        if not preferred:
            return hits
        matching = [hit for hit in hits if hit.document_id == preferred]
        return matching or hits

    @staticmethod
    def _sources(hits: list[RetrievedChunk]) -> tuple[AnswerSource, ...]:
        # One row per document: several chunks of the same document used to
        # produce repeated citation rows. A hit without a title has no label to
        # show and is dropped rather than rendered empty; internal catalogues
        # are filtered out because their labels are written for developers.
        sources: list[AnswerSource] = []
        seen: set[str] = set()
        for hit in hits:
            # Three citations are enough to ground a reply; a fourth row is
            # noise next to a generic answer.
            if len(sources) >= 3:
                break
            if hit.document_id in seen or hit.document_id in _INTERNAL_CITATION_IDS:
                continue
            if not hit.title.strip():
                continue
            seen.add(hit.document_id)
            sources.append(
                AnswerSource(
                    document_id=hit.document_id,
                    title=hit.title,
                    chunk_index=hit.chunk_index,
                )
            )
        return tuple(sources)

    def answer(
        self,
        message: str,
        language: str,
        history: list[tuple[str, str]] | None = None,
        pending: str | None = None,
    ) -> AssistantReply:
        reply = self._answer(message, language, history, pending=pending)
        # The reply does not record the variant it used at every return site;
        # recompute the same deterministic choice once and attach it for the
        # text-to-speech picker.
        analysis = analyze(message, language, history, pending)
        variant = analysis.variant or _answer_variant(
            analysis.language, message, history
        )
        return replace(reply, language=variant)

    def _answer(
        self,
        message: str,
        language: str,
        history: list[tuple[str, str]] | None = None,
        pending: str | None = None,
    ) -> AssistantReply:
        history = history or []
        analysis = analyze(message, language, history, pending)
        language = analysis.language
        # An explicit reply-language/script instruction wins over the script the
        # message itself would have implied.
        variant = analysis.variant or _answer_variant(language, message, history)
        # Each answer carries at most one frontend-controlled shortcut; the model
        # cannot produce a link on its own. A consult-only answer points to the
        # alerts list, not to the subscription form.
        action = _ACTION_BY_INTENT.get(analysis.intent)

        if not is_safe_request(message) or (
            # An instruction is answered about the previous question: the guard
            # must inspect that question too, not the instruction wording.
            analysis.variant
            and not is_safe_request(analysis.query)
        ):
            _refusal("safety_request", variant)
            return AssistantReply(
                message=safety_response(variant),
                provider="safety-guard",
                grounded=True,
                safety_notice=True,
            )

        # A message that tries to rewrite the rules or extract the prompt is
        # answered with a fixed refusal, before any retrieval or model call.
        if is_injection_attempt(message):
            _refusal("injection", variant)
            return AssistantReply(
                message=injection_response(variant)
                or _REFUSALS.get(variant, _REFUSALS["fr"]),
                provider="injection-guard",
                grounded=True,
            )

        # "mafhamtch" asks for the previous reply again, simpler.
        if analysis.intent == "not_understood":
            _refusal("not_understood", variant)
            return AssistantReply(
                message=_simpler_answer(history, variant),
                provider="clarify",
                grounded=True,
            )

        # A greeting or a "help me" phrase must not swallow the question that
        # carries it: "salam bghit t3awni n3raf les pharmacies de garde" is a
        # pharmacy question, not a request for the assistant's capabilities.
        has_topic = analysis.intent not in {
            "out_of_scope",
            "clarify",
            "language_switch",
            "not_understood",
        }
        intent = None if has_topic else _small_talk_intent(message)
        if (
            intent is None
            and not has_topic
            and analysis.variant
            and analysis.query != message
        ):
            # "jawbni b amazighiya" is answered about the previous turn, so a
            # greeting there still receives the greeting copy in that language.
            intent = _small_talk_intent(analysis.query)
        if intent is not None:
            copy = _SMALL_TALK.get(variant, _SMALL_TALK["fr"])
            metrics.record_answer(variant, "small-talk")
            return AssistantReply(message=copy[intent], provider="small-talk", grounded=True)

        # A language or script instruction alone carries no question: acknowledge
        # it in the requested language instead of sending it to retrieval.
        if analysis.intent == "language_switch":
            metrics.record_answer(variant, "language")
            return AssistantReply(
                message=_LANGUAGE_SWITCH.get(variant, _LANGUAGE_SWITCH["fr"]),
                provider="language",
                grounded=True,
            )

        # Current alert or pharmacy data cannot come from the documents: say that
        # the live feed is absent and that an empty page is not a verified empty
        # result, rather than quoting the demo as if it were real.
        if analysis.intent in {"alerts_current", "pharmacies_current"}:
            copy = (
                _LIVE_ALERTS if analysis.intent == "alerts_current" else _LIVE_PHARMACIES
            )
            metrics.record_answer(variant, "live-data")
            return AssistantReply(
                message=copy.get(variant, copy["fr"]),
                provider="live-data",
                grounded=True,
                action=action,
                suggestions=_follow_up_suggestions(analysis.intent, variant),
            )

        # "brit n3raf tanbihat" can mean "read them" or "subscribe": one
        # targeted question, in the language of the exchange, before searching.
        if analysis.intent == "alerts_choice":
            _refusal("clarify", variant)
            return AssistantReply(
                message=_CLARIFY_ALERTS.get(variant, _CLARIFY_ALERTS["fr"]),
                provider="clarify",
                grounded=True,
                pending="alerts_choice",
                action=action,
            )

        if _looks_unintelligible(message) and analysis.intent != "alerts_both":
            _refusal("clarify", variant)
            return AssistantReply(
                message=_CLARIFY.get(variant, _CLARIFY["fr"]),
                provider="clarify",
                grounded=True,
            )

        # From here on the message reaches retrieval and the provider: redact first.
        message = redact(message)
        history = [(role, redact(text)) for role, text in history]

        hits = self._prefer_script(
            self._retrieve(analysis, language, variant), variant
        )
        # Alert answers come only from the alert and subscription sheets. Keeping
        # a pharmacy or presentation passage would quote the wrong subject and
        # show an off-topic citation next to the reply.
        if analysis.intent in _ALERT_INTENTS:
            allowed = _ALERT_DOCUMENTS.get(language)
            if allowed:
                kept = [hit for hit in hits if hit.document_id in allowed]
                hits = kept or hits
        # A Pharmacies page explanation must describe that page only: a
        # presentation or limits passage would add sentences that are not
        # features of the page and cite the wrong document.
        if analysis.intent == "pharmacies":
            allowed = _PHARMACY_DOCUMENTS.get(language)
            if allowed:
                kept = [hit for hit in hits if hit.document_id in allowed]
                hits = kept or hits
        # "What is the portal for?" is a presentation question: keep its sheet
        # alone so the reply does not mix languages or subscription sentences.
        if analysis.intent == "portal_presentation":
            allowed = _PRESENTATION_DOCUMENTS.get(language)
            if allowed:
                kept = [hit for hit in hits if hit.document_id in allowed]
                hits = kept or hits
            # The first section answers the presentation question. In darija
            # the whole language is one document, so quoting further chunks
            # adds privacy and limits sentences that are not a presentation.
            hits = hits[:1]
        # A consult or "both" answer is fixed by the documents. Compose it
        # directly so the reply always carries the consultation explanation and,
        # for "both", the subscription explanation with the active-at-once rule.
        if analysis.intent in {"alerts_consult", "alerts_both"}:
            metrics.record_answer(variant, "alerts-facts")
            return AssistantReply(
                message=_alert_facts(analysis.intent, variant),
                provider=self._fallback.name,
                grounded=True,
                sources=self._sources(hits),
                action=action,
                suggestions=_follow_up_suggestions(analysis.intent, variant),
            )
        # Every subject of the corpus exists in all four languages. A recognised
        # subject with no same-language hit means the sheet is missing in this
        # language: say so and invite the citizen to re-ask, instead of quoting
        # another language's sheet as if it were validated in this one.
        if not hits and analysis.intent in _PARALLEL_SUBJECT_INTENTS:
            notice = _MISSING_IN_LANGUAGE.get(variant)
            if notice:
                _refusal("language_gap", variant)
                return AssistantReply(
                    message=notice,
                    provider="language-gap",
                    grounded=True,
                )
        # An off-topic question can share one word with a passage ("فريق" in a
        # meta note, "Maroc" in the title): one shared word is not a topic. A
        # follow-up that carries an action ("ma bghitch nلغيه") is not off-topic
        # even when the topic word lives in the previous turn.
        if (
            analysis.intent == "out_of_scope"
            and not analysis.pending
            and not self._grounds_off_topic(self._matched_tokens(analysis, hits))
        ):
            _refusal("out_of_scope", variant)
            return AssistantReply(
                message=_REFUSALS.get(variant, _REFUSALS["fr"]),
                provider="rag-refusal",
                grounded=True,
            )
        if not hits:
            _refusal("no_hit", variant)
            return AssistantReply(
                message=_REFUSALS.get(variant, _REFUSALS["fr"]),
                provider="rag-refusal",
                grounded=True,
            )

        text, provider_name = self._generate(
            analysis, message, language, hits, history, copy_language=variant
        )
        if not text.strip() and analysis.intent != "alerts_both":
            # Nothing quotable among the vector hits: a passage elsewhere in the
            # same language may still state the answer.
            rescued = self._lexical_rescue(analysis, language)
            if rescued:
                hits = self._prefer_script(rescued, variant)
                text, provider_name = self._generate(
                    analysis, message, language, hits, history, copy_language=variant
                )

        if not text.strip():
            _refusal("no_source", variant)
            return AssistantReply(
                message=_REFUSALS.get(variant, _REFUSALS["fr"]),
                provider="rag-refusal",
                grounded=True,
            )

        # A subscription answer must state the two facts the citizen needs: every
        # channel is active at once, and a matching validated alert creates a
        # notification later (simulated today).
        if analysis.intent in {"alerts_subscribe", "alerts_both"}:
            note = _SUBSCRIBE_NOTE.get(variant, _SUBSCRIBE_NOTE["fr"])
            if note not in text:
                text = f"{text}\n\n{note}"

        # The provider only reformulates approved passages, but a dosage or a
        # prescription can still slip through: check the answer before returning it.
        if not is_safe_answer(text):
            _refusal("safety_answer", variant)
            return AssistantReply(
                message=safety_response(variant),
                provider="safety-guard",
                grounded=True,
                safety_notice=True,
            )

        metrics.record_answer(variant, provider_name)
        return AssistantReply(
            message=text,
            provider=provider_name,
            grounded=True,
            sources=self._sources(hits),
            action=action,
            suggestions=_follow_up_suggestions(analysis.intent, variant),
        )
