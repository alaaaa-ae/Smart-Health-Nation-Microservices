import { FormEvent, useEffect, useRef, useState } from "react";
import PharmacyMap, { type PharmacyMapItem } from "./components/PharmacyMap";

type Language = "fr" | "ar" | "darija" | "zgh";
type View = "home" | "alerts" | "pharmacies";

type AssistantSource = { document_id: string; title: string; chunk_index: number };
type ChatMessage = { id: number; role: "user" | "assistant"; text: string; sources: AssistantSource[] };

type Copy = {
  home: string; alerts: string; pharmacies: string; heroEyebrow: string; heroTitle: string; heroSubtitle: string;
  viewAlerts: string; talkAssistant: string; featuredEyebrow: string; featuredTitle: string; allAlerts: string;
  featureNearTitle: string; featureNearText: string; featureLanguageTitle: string; featureLanguageText: string;
  featureAssistantTitle: string; featureAssistantText: string; publicInfo: string; alertsTitle: string; alertsLead: string;
  allProvinces: string; regionNorth: string; regionCenter: string; orientation: string; pharmaciesTitle: string;
  pharmaciesLead: string; demoData: string; searchPlaceholder: string; allCities: string; allMedicines: string;
  openNow: string; results: string; sortDistance: string; open: string; closed: string; sourceSoon: string;
  sourceSoonText: string; assistantOnline: string; assistantTitle: string; assistantGreeting: string;
  assistantHelp: string; assistantPlaceholder: string; assistantDisclaimer: string; send: string; help: string;
  sourcesLabel: string;
  footerSources: string; alertsData: { level: string; location: string; title: string; text: string; color: string }[];
};

const translations: Record<Language, Copy> = {
  fr: {
    home: "Accueil", alerts: "Alertes", pharmacies: "Pharmacies", heroEyebrow: "MULTILINGUAL CITIZEN LAYER",
    heroTitle: "Votre santé, simplement.", heroSubtitle: "Les informations de santé publique utiles, dans votre langue.",
    viewAlerts: "Voir les alertes", talkAssistant: "Parler à l'assistant", featuredEyebrow: "À LA UNE",
    featuredTitle: "Ce qui se passe près de vous", allAlerts: "Toutes les alertes", featureNearTitle: "Une information proche",
    featureNearText: "Choisissez une province pour voir les informations qui vous concernent.", featureLanguageTitle: "Dans votre langue",
    featureLanguageText: "Français, arabe, Darija et Amazigh. Le choix reste toujours réversible.",
    featureAssistantTitle: "Un assistant prudent", featureAssistantText: "Une orientation claire, sans diagnostic ni prescription.",
    publicInfo: "INFORMATIONS PUBLIQUES", alertsTitle: "Alertes par province",
    alertsLead: "Les alertes publiées et validées par les autorités compétentes.", allProvinces: "Toutes les provinces",
    regionNorth: "Tanger-Tétouan-Al Hoceïma", regionCenter: "Fès-Meknès", orientation: "ORIENTATION SANTÉ",
    pharmaciesTitle: "Trouver une pharmacie", pharmaciesLead: "Recherchez une pharmacie, un médicament ou une ville près de vous.",
    demoData: "Données de démonstration", searchPlaceholder: "Ville, quartier ou pharmacie", allCities: "Toutes les villes",
    allMedicines: "Tous les médicaments", openNow: "Ouvert maintenant", results: "pharmacies", sortDistance: "Tri : distance",
    open: "Ouvert maintenant", closed: "Fermé", sourceSoon: "Les sources arrivent bientôt",
    sourceSoonText: "La connexion à Pharmacy Sentinel sera activée lorsque le contrat interservices sera validé.",
    assistantOnline: "● En ligne", assistantTitle: "Assistant citoyen", assistantGreeting: "Bonjour 👋",
    assistantHelp: "Je peux vous aider avec les alertes, les pharmacies et l'orientation générale.",
    assistantPlaceholder: "Posez votre question", assistantDisclaimer: "Information générale uniquement.",
    send: "Envoyer →", help: "Besoin d'aide ?", sourcesLabel: "Sources citées", footerSources: "Information publique · Sources validées",
    alertsData: [
      { level: "Important", location: "Tétouan · Tanger-Tétouan-Al Hoceïma", title: "Rappel de prévention saisonnière", text: "Retrouvez les recommandations officielles et les points de santé proches de chez vous.", color: "amber" },
      { level: "Information", location: "Al Hoceïma · Rif", title: "Information de santé publique", text: "Une nouvelle information validée est disponible pour les citoyens de la province.", color: "blue" },
      { level: "Conseil", location: "Toutes les provinces", title: "Besoin d'une orientation ?", text: "L'assistant citoyen peut vous orienter vers la bonne source ou le bon professionnel.", color: "mint" }
    ]
  },
  ar: {
    home: "الرئيسية", alerts: "التنبيهات", pharmacies: "الصيدليات", heroEyebrow: "بوابة المواطن متعددة اللغات",
    heroTitle: "صحتك بسهولة.", heroSubtitle: "معلومات صحية عمومية مفيدة بلغتك.",
    viewAlerts: "عرض التنبيهات", talkAssistant: "تحدث مع المساعد", featuredEyebrow: "أهم المعلومات",
    featuredTitle: "ما يحدث بالقرب منك", allAlerts: "جميع التنبيهات", featureNearTitle: "معلومة قريبة منك",
    featureNearText: "اختر إقليماً للاطلاع على المعلومات التي تهمك.", featureLanguageTitle: "بلغتك",
    featureLanguageText: "الفرنسية والعربية والدارجة والأمازيغية. يمكنك تغيير اللغة في أي وقت.",
    featureAssistantTitle: "مساعد مسؤول", featureAssistantText: "توجيه واضح، بدون تشخيص أو وصف علاج.",
    publicInfo: "معلومات عمومية", alertsTitle: "التنبيهات حسب الإقليم",
    alertsLead: "تنبيهات منشورة ومصادق عليها من طرف الجهات المختصة.", allProvinces: "جميع الأقاليم",
    regionNorth: "طنجة-تطوان-الحسيمة", regionCenter: "فاس-مكناس", orientation: "التوجيه الصحي",
    pharmaciesTitle: "البحث عن صيدلية", pharmaciesLead: "ابحث عن صيدلية أو دواء أو مدينة بالقرب منك.",
    demoData: "بيانات تجريبية", searchPlaceholder: "مدينة أو حي أو اسم الصيدلية", allCities: "جميع المدن",
    allMedicines: "جميع الأدوية", openNow: "مفتوح الآن", results: "صيدليات", sortDistance: "الترتيب: المسافة",
    open: "مفتوح الآن", closed: "مغلق", sourceSoon: "المصادر ستتوفر قريباً",
    sourceSoonText: "سيتم تفعيل الربط مع شبكة Pharmacy Sentinel بعد المصادقة على العقد بين الخدمات.",
    assistantOnline: "● متصل", assistantTitle: "المساعد المواطن", assistantGreeting: "مرحباً 👋",
    assistantHelp: "يمكنني مساعدتك في التنبيهات والصيدليات والتوجيه العام.",
    assistantPlaceholder: "اكتب سؤالك", assistantDisclaimer: "معلومات عامة فقط.",
    send: "إرسال ←", help: "هل تحتاج إلى مساعدة؟", sourcesLabel: "المصادر", footerSources: "معلومات عمومية · مصادر موثوقة",
    alertsData: [
      { level: "مهم", location: "تطوان · طنجة-تطوان-الحسيمة", title: "تذكير بالوقاية الموسمية", text: "اطلع على التوصيات الرسمية ونقط الصحة القريبة منك.", color: "amber" },
      { level: "معلومة", location: "الحسيمة · الريف", title: "معلومة صحية عمومية", text: "معلومة جديدة مصادق عليها متاحة لسكان الإقليم.", color: "blue" },
      { level: "نصيحة", location: "جميع الأقاليم", title: "هل تحتاج إلى توجيه؟", text: "يمكن للمساعد المواطن توجيهك نحو المصدر أو المهني المناسب.", color: "mint" }
    ]
  },
  darija: {
    home: "الرئيسية", alerts: "التنبيهات", pharmacies: "الصيدليات", heroEyebrow: "بوابة المواطن بلغات مختلفة",
    heroTitle: "صحّتك بسهولة.", heroSubtitle: "معلومات صحية عمومية مفيدة وباللغة اللي كتفهم.",
    viewAlerts: "شوف التنبيهات", talkAssistant: "هضر مع المساعد", featuredEyebrow: "المهم دابا",
    featuredTitle: "شنو كاين قريب ليك", allAlerts: "شوف التنبيهات كاملين", featureNearTitle: "معلومة قريبة ليك",
    featureNearText: "ختار الإقليم باش تشوف المعلومات اللي كتهمك.", featureLanguageTitle: "باللغة اللي كتفضل",
    featureLanguageText: "الفرنسية والعربية والدارجة والأمازيغية. تقدر تبدل اللغة ف أي وقت.",
    featureAssistantTitle: "مساعد مسؤول", featureAssistantText: "توجيه واضح، بلا تشخيص وبلا وصف الدوا.",
    publicInfo: "معلومات عمومية", alertsTitle: "التنبيهات حسب الإقليم",
    alertsLead: "تنبيهات منشورة ومصادق عليها من الجهات المختصة.", allProvinces: "الأقاليم كاملين",
    regionNorth: "طنجة-تطوان-الحسيمة", regionCenter: "فاس-مكناس", orientation: "التوجيه الصحي",
    pharmaciesTitle: "قلب على صيدلية", pharmaciesLead: "قلب على صيدلية ولا دوا ولا مدينة قريبة ليك.",
    demoData: "بيانات تجريبية", searchPlaceholder: "المدينة ولا الحومة ولا اسم الصيدلية", allCities: "المدن كاملين",
    allMedicines: "الأدوية كاملين", openNow: "محلولة دابا", results: "صيدليات", sortDistance: "الترتيب: القرب",
    open: "محلولة دابا", closed: "مسدودة", sourceSoon: "المصادر غادي تكون قريباً",
    sourceSoonText: "الربط مع شبكة Pharmacy Sentinel غادي يتفعل من بعد ما يتصادقو على العقد بين الخدمات.",
    assistantOnline: "● خدام", assistantTitle: "المساعد المواطن", assistantGreeting: "سلام 👋",
    assistantHelp: "نقدر نعاونك فالتنبيهات والصيدليات والتوجيه العام.",
    assistantPlaceholder: "كتب سؤالك", assistantDisclaimer: "غير معلومات عامة.",
    send: "صيفط ←", help: "محتاج المساعدة؟", sourcesLabel: "المصادر", footerSources: "معلومات عمومية · مصادر موثوقة",
    alertsData: [
      { level: "مهم", location: "تطوان · طنجة-تطوان-الحسيمة", title: "تذكير بالوقاية الموسمية", text: "شوف التوصيات الرسمية ونقط الصحة اللي قريبين ليك.", color: "amber" },
      { level: "معلومة", location: "الحسيمة · الريف", title: "معلومة صحية عمومية", text: "كاينة معلومة جديدة ومصادق عليها لسكان الإقليم.", color: "blue" },
      { level: "نصيحة", location: "الأقاليم كاملين", title: "محتاج التوجيه؟", text: "المساعد المواطن يقدر يوجهك للمصدر ولا المهني المناسب.", color: "mint" }
    ]
  },
  zgh: {
    home: "ⴰⵙⵏⵓⴱⴳ", alerts: "ⵉⵙⵍⴰⵏ", pharmacies: "ⵜⵉⵎⵙⵙⵉⵔⵉⵏ", heroEyebrow: "ⴰⵙⵏⵓⴱⴳ ⵏ ⵓⵎⵙⵙⵏ ⵙ ⵜⵏⵉⵍⴰ",
    heroTitle: "ⵜⴰⵏⵎⵎⵉⵔⵜ ⵏ ⵜⵏⵎⵎⵉⵔⵜ.", heroSubtitle: "ⵉⵙⵍⴰⵏ ⵏ ⵜⵏⵎⵎⵉⵔⵜ ⵙ ⵜⵙⵏⵉⵔⵜ ⵏⵏⴽ.",
    viewAlerts: "ⵙⵙⵏ ⵉⵙⵍⴰⵏ", talkAssistant: "ⵎⵙⴰⵡⴰⴹ ⴷ ⵓⵎⵙⵙⵏ", featuredEyebrow: "ⵉⵙⵍⴰⵏ ⵉⵎⵇⵔⴰⵏ",
    featuredTitle: "ⵎⴰ ⵉⵍⵍⴰⵏ ⵙ ⵙⵙⵡⵉⵔ", allAlerts: "ⵉⵙⵍⴰⵏ ⴽⵓⵍⵍⵓ",
    featureNearTitle: "ⵉⵙⵍ ⵉⵇⵔⵉⴱ", featureNearText: "ⴼⵔⵏ ⵉⵎⵏⵣⵡⵉ ⴰⴷ ⵜⵙⵙⵏⴷ ⵉⵙⵍⴰⵏ ⵉⵏⵏⴰ ⴽ ⵉⵜⵜⵉⵏ.",
    featureLanguageTitle: "ⵙ ⵜⵙⵏⵉⵔⵜ ⵏⵏⴽ", featureLanguageText: "ⵜⴼⵔⵏⵙⵉⵙⵜ، ⵜⴰⵄⵔⴰⴱⵜ، ⵜⴰⵔⵉⴼⵉⵜ ⴷ ⵜⵎⴰⵣⵉⵖⵜ. ⵜⵣⵎⵔⴷ ⴰⴷ ⵜⵙⵏⴼⵍⴷ ⵜⵓⵔⴰ.",
    featureAssistantTitle: "ⴰⵎⵙⵙⵏ ⵉⵎⵙⵙⵉ", featureAssistantText: "ⴰⵙⵏⴰⵡ ⵉⵎⵥⵍⵉ، ⵓⵔ ⵉⵍⵍⵉ ⵓⵙⵙⵏ ⵏⵉⵖ ⴰⵙⵙⵔⵙ ⵏ ⵓⵙⵙⵏⴼ.",
    publicInfo: "ⵉⵙⵍⴰⵏ ⵉⵎⴰⵣⵉⵖⵏ", alertsTitle: "ⵉⵙⵍⴰⵏ ⵙ ⵉⵎⵏⵣⵡⴰⵏ",
    alertsLead: "ⵉⵙⵍⴰⵏ ⵉⵜⵜⵡⴰⵙⵏⴼⵍⵏ ⴷ ⵉⵜⵜⵡⴰⵙⵏⵔⴰⵏ ⵙⵙⵏⴰⵜ.", allProvinces: "ⵉⵎⵏⵣⵡⴰⵏ ⴽⵓⵍⵍⵓ",
    regionNorth: "ⵜⴰⵏⵊⴰ-ⵜⵉⵟⵡⴰⵏ-ⵍⵃⵓⵙⵉⵎⴰ", regionCenter: "ⴼⴰⵙ-ⵎⴽⵏⴰⵙ", orientation: "ⴰⵙⵏⴰⵡ ⵏ ⵜⵏⵎⵎⵉⵔⵜ",
    pharmaciesTitle: "ⴰⵔ ⵜⴰⴼⴷ ⵜⵉⵎⵙⵙⵉⵔⵜ", pharmaciesLead: "ⵔⵣⵓ ⵅⴼ ⵜⵎⵙⵙⵉⵔⵜ، ⴰⵙⵙⵏⴼ ⵏⵉⵖ ⵜⵎⴷⵉⵏⵜ ⵉⵇⵔⵉⴱⵏ ⵏⵏⴽ.",
    demoData: "ⵉⵙⴼⴽⴰ ⵏ ⵓⵙⵙⵏ", searchPlaceholder: "ⵜⵎⴷⵉⵏⵜ، ⵜⴰⵎⵔⵜ ⵏⵉⵖ ⵉⵙⵎ ⵏ ⵜⵎⵙⵙⵉⵔⵜ", allCities: "ⵜⵉⵎⴷⵉⵏ ⴽⵓⵍⵍⵓ",
    allMedicines: "ⵉⵙⵙⵏⴼⵏ ⴽⵓⵍⵍⵓ", openNow: "ⵜⵍⵍⴰ ⵜⵓⵔⴰ", results: "ⵜⵉⵎⵙⵙⵉⵔⵉⵏ", sortDistance: "ⴰⵎⵙⵙⵏ: ⵜⴰⵎⵙⵙⵉⵔⵜ",
    open: "ⵜⵍⵍⴰ ⵜⵓⵔⴰ", closed: "ⵜⴰⵔⴰ", sourceSoon: "ⵉⵙⵏⴰⵙⵏ ⴰⴷ ⴷⴷⵔⵏ ⵉⵎⵉⵔ",
    sourceSoonText: "ⴰⵙⵙⵔⵙ ⴷ ⵜⵎⵙⵙⵉⵔⵜ Pharmacy Sentinel ⴰⴷ ⵉⵙⵙⵏⴼ ⵎⵉ ⴰⴷ ⵜⵏⵔⵏⵉ ⵉⵎⵙⴰⵙⴰ ⵏ ⵉⵎⵙⵙⴰⵙⴰ.",
    assistantOnline: "● ⵉⵏⵏⴰ", assistantTitle: "ⴰⵎⵙⵙⵏ ⵏ ⵓⵎⴰⵔⴰ", assistantGreeting: "ⴰⵣⵓⵍ 👋",
    assistantHelp: "ⵣⵎⵔⵖ ⴰⴷ ⴽ ⵙⵙⵏⵖ ⵉⵙⵍⴰⵏ، ⵜⵉⵎⵙⵙⵉⵔⵉⵏ ⴷ ⵓⵙⵏⴰⵡ ⴰⵎⴰⵜⴰ.",
    assistantPlaceholder: "ⴰⵔ ⵙⵙⵏⵇ ⵙⵇⵙⴰ", assistantDisclaimer: "ⵉⵙⵍⴰⵏ ⵉⵎⴰⵜⴰ ⵖⴰⵙ.",
    send: "ⴰⵣⵏ →", help: "ⵜⵃⵡⴰⵊⴷ ⴰⵙⵏⴰⵡ?", sourcesLabel: "ⵉⵙⵏⴰⵙⵏ", footerSources: "ⵉⵙⵍⴰⵏ ⵉⵎⴰⵣⵉⵖⵏ · ⵉⵙⵏⴰⵙⵏ ⵉⵙⵙⵏⵔⴰⵏ",
    alertsData: [
      { level: "ⵉⵎⵇⵔⴰⵏ", location: "ⵜⵉⵟⵡⴰⵏ · ⵜⴰⵏⵊⴰ-ⵜⵉⵟⵡⴰⵏ-ⵍⵃⵓⵙⵉⵎⴰ", title: "ⴰⵙⵎⵏⵉⴷ ⵏ ⵓⵙⵏⴰⵡ ⵏ ⵓⵙⵎⴰⵏ", text: "ⵙⵙⵏ ⵉⵙⵏⴰⵙⵏ ⵉⵎⵣⵡⴰⵔⴰ ⴷ ⵉⵙⵏⴰⵙⵏ ⵉⵇⵔⵉⴱⵏ.", color: "amber" },
      { level: "ⵉⵙⵍ", location: "ⵍⵃⵓⵙⵉⵎⴰ · ⵔⵉⴼ", title: "ⵉⵙⵍ ⵏ ⵜⵏⵎⵎⵉⵔⵜ", text: "ⵉⵍⵍⴰ ⵉⵙⵍ ⴰⵎⴰⵢⵏⵓ ⵉⵜⵜⵡⴰⵙⵏⵔⴰⵏ ⵉ ⵉⵎⵏⵣⵡⴰⵏ.", color: "blue" },
      { level: "ⴰⵙⵏⴰⵡ", location: "ⵉⵎⵏⵣⵡⴰⵏ ⴽⵓⵍⵍⵓ", title: "ⵜⵃⵡⴰⵊⴷ ⴰⵙⵏⴰⵡ?", text: "ⴰⵎⵙⵙⵏ ⵏ ⵓⵎⴰⵔⴰ ⵉⵣⵎⵔ ⴰⴷ ⴽ ⵉⵙⵏ ⴰⵙⵏⴰⵡ ⵉⵎⵥⵍⵉ.", color: "mint" }
    ]
  }
};

const pharmacyData: PharmacyMapItem[] = [
  { id: "PH-DEMO-01", name: "Pharmacie Al Amal", city: "Tétouan", area: "Centre-ville", distance: "0,8 km", open: true, medicines: ["Paracétamol", "Amoxicilline"], latitude: 35.5713, longitude: -5.3724 },
  { id: "PH-DEMO-02", name: "Pharmacie La Colombe", city: "Tétouan", area: "Mhannech", distance: "2,1 km", open: true, medicines: ["Paracétamol", "Insuline"], latitude: 35.5942, longitude: -5.3542 },
  { id: "PH-DEMO-03", name: "Pharmacie Rif Santé", city: "Martil", area: "Corniche", distance: "7,4 km", open: false, medicines: ["Amoxicilline", "Vitamine D"], latitude: 35.6169, longitude: -5.2752 },
  { id: "PH-DEMO-04", name: "Pharmacie Ibn Sina", city: "M'diq", area: "Centre", distance: "13,2 km", open: true, medicines: ["Vitamine D", "Paracétamol"], latitude: 35.6852, longitude: -5.3236 }
];

export default function App() {
  const [language, setLanguage] = useState<Language>("fr");
  const [view, setView] = useState<View>("home");
  const [assistantOpen, setAssistantOpen] = useState(false);
  const [message, setMessage] = useState("");
  const [messages, setMessages] = useState<ChatMessage[]>([]);
  const [loading, setLoading] = useState(false);
  const t = translations[language];
  const rtl = language === "ar" || language === "zgh";

  async function submit(event: FormEvent) {
    event.preventDefault();
    const question = message.trim();
    if (!question) return;
    setMessage("");
    setMessages((current) => [...current, { id: Date.now(), role: "user", text: question, sources: [] }]);
    setLoading(true);
    try {
      const response = await fetch("/api/v1/citizen/assistant/chat", { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ message: question, language, history: messages.slice(-8).map(({ role, text }) => ({ role, text })) }) });
      const data = await response.json();
      setMessages((current) => [...current, { id: Date.now() + Math.random(), role: "assistant", text: data.message ?? t.assistantHelp, sources: Array.isArray(data.sources) ? data.sources : [] }]);
    } catch {
      setMessages((current) => [...current, { id: Date.now() + Math.random(), role: "assistant", text: t.sourceSoonText, sources: [] }]);
    } finally { setLoading(false); }
  }
  function navigate(next: View) { setView(next); window.scrollTo({ top: 0, behavior: "smooth" }); }

  return <main className="app" dir={rtl ? "rtl" : "ltr"}>
    <header className="topbar"><button className="brand" onClick={() => navigate("home")} aria-label="Maroc Smart Health Nation accueil"><span className="brand-mark"><svg viewBox="0 0 40 40" aria-hidden="true"><path d="M20 34S7 26 7 16a7 7 0 0 1 13-4 7 7 0 0 1 13 4c0 10-13 18-13 18Z" fill="none" stroke="currentColor" strokeWidth="2.4"/><path d="M20 11v12M14 17h12" stroke="#efb957" strokeWidth="2.4" strokeLinecap="round"/></svg></span><span>MAROC SMART<br /><b>HEALTH NATION</b></span></button><nav className="desktop-nav" aria-label="Navigation principale"><button className={view === "home" ? "active" : ""} aria-current={view === "home" ? "page" : undefined} onClick={() => navigate("home")}>{t.home}</button><button className={view === "alerts" ? "active" : ""} aria-current={view === "alerts" ? "page" : undefined} onClick={() => navigate("alerts")}>{t.alerts}</button><button className={view === "pharmacies" ? "active" : ""} aria-current={view === "pharmacies" ? "page" : undefined} onClick={() => navigate("pharmacies")}>{t.pharmacies}</button></nav><select value={language} onChange={(event) => setLanguage(event.target.value as Language)} aria-label="Choisir la langue"><option value="fr">Français</option><option value="ar">العربية</option><option value="darija">Darija</option><option value="zgh">ⵜⴰⵎⴰⵣⵉⵖⵜ</option></select></header>
    {view === "home" && <Home t={t} navigate={navigate} onOpenAssistant={() => setAssistantOpen(true)} />}
    {view === "alerts" && <Alerts t={t} />}
    {view === "pharmacies" && <Pharmacies t={t} />}
    <AssistantWidget open={assistantOpen} setOpen={setAssistantOpen} t={t} message={message} setMessage={setMessage} messages={messages} loading={loading} submit={submit} />
    <footer><span>MAROC SMART HEALTH NATION</span><span>{t.footerSources}</span></footer>
  </main>;
}

function Home({ t, navigate, onOpenAssistant }: { t: Copy; navigate: (view: View) => void; onOpenAssistant: () => void }) {
  return <><section className="hero"><div className="hero-copy"><p className="eyebrow">{t.heroEyebrow}</p><h1>{t.heroTitle}</h1><p className="hero-subtitle">{t.heroSubtitle}</p><div className="hero-actions"><button className="primary" onClick={() => navigate("alerts")}>{t.viewAlerts} <span>→</span></button><button className="text-button" onClick={onOpenAssistant}>{t.talkAssistant} <span>↗</span></button></div></div><div className="hero-art" aria-label={t.heroTitle}><img src="/hero-citizen.png" alt="Citoyenne devant une pharmacie au Maroc" /><div className="hero-image-overlay" /><div className="hero-image-badge"><span>✦</span><div><b>Smart Health</b><small>À votre écoute</small></div></div></div></section><section className="section intro"><div><p className="eyebrow">{t.featuredEyebrow}</p><h2>{t.featuredTitle}</h2></div><button className="outline" onClick={() => navigate("alerts")}>{t.allAlerts} →</button></section><section className="alert-grid">{t.alertsData.map((alert) => <article className={`alert-card ${alert.color}`} key={alert.title}><span className="pill">{alert.level}</span><p className="location">{alert.location}</p><h3>{alert.title}</h3><p>{alert.text}</p><button onClick={() => navigate("alerts")}>{t.allAlerts} <span>↗</span></button></article>)}</section><section className="section feature-strip"><div><span className="feature-icon">⌖</span><h3>{t.featureNearTitle}</h3><p>{t.featureNearText}</p></div><div><span className="feature-icon">✦</span><h3>{t.featureLanguageTitle}</h3><p>{t.featureLanguageText}</p></div><div><span className="feature-icon">◌</span><h3>{t.featureAssistantTitle}</h3><p>{t.featureAssistantText}</p></div></section></>;
}

function Alerts({ t }: { t: Copy }) { return <section className="page"><p className="eyebrow">{t.publicInfo}</p><h1>{t.alertsTitle}</h1><p className="lead">{t.alertsLead}</p><div className="filters"><button className="filter-active">{t.allProvinces}</button><button>{t.regionNorth}</button><button>{t.regionCenter}</button></div><div className="alert-list">{t.alertsData.map((alert) => <article className={`list-card ${alert.color}`} key={alert.title}><div className="list-icon">!</div><div><span className="pill">{alert.level}</span><p className="location">{alert.location}</p><h2>{alert.title}</h2><p>{alert.text}</p></div><span className="arrow">↗</span></article>)}</div></section>; }

function Pharmacies({ t }: { t: Copy }) {
  const [query, setQuery] = useState(""); const [city, setCity] = useState(t.allCities); const [medicine, setMedicine] = useState(t.allMedicines); const [openOnly, setOpenOnly] = useState(false); const [selectedId, setSelectedId] = useState(pharmacyData[0].id);
  useEffect(() => { setCity(t.allCities); setMedicine(t.allMedicines); }, [t]);
  const pharmacies = pharmacyData.filter((pharmacy) => { const search = query.toLowerCase(); return (!search || `${pharmacy.name} ${pharmacy.city} ${pharmacy.area}`.toLowerCase().includes(search)) && (city === t.allCities || pharmacy.city === city) && (medicine === t.allMedicines || pharmacy.medicines.includes(medicine)) && (!openOnly || pharmacy.open); });
  const selected = pharmacyData.find((pharmacy) => pharmacy.id === selectedId) ?? pharmacies[0];
  return <section className="map-page"><div className="map-heading"><div><p className="eyebrow">{t.orientation}</p><h1>{t.pharmaciesTitle}</h1><p>{t.pharmaciesLead}</p></div><span className="demo-badge">{t.demoData}</span></div><div className="map-search"><span className="search-icon">⌕</span><input value={query} onChange={(event) => setQuery(event.target.value)} placeholder={t.searchPlaceholder} /><span className="search-divider" /><select value={city} onChange={(event) => setCity(event.target.value)}><option>{t.allCities}</option><option>Tétouan</option><option>Martil</option><option>M'diq</option></select><select value={medicine} onChange={(event) => setMedicine(event.target.value)}><option>{t.allMedicines}</option><option>Paracétamol</option><option>Amoxicilline</option><option>Insuline</option><option>Vitamine D</option></select><button className={openOnly ? "filter-toggle selected" : "filter-toggle"} onClick={() => setOpenOnly(!openOnly)}>{t.openNow}</button></div><div className="map-layout"><aside className="pharmacy-results"><div className="results-header"><b>{pharmacies.length} {t.results}</b><span>{t.sortDistance}</span></div>{pharmacies.map((pharmacy) => <button className={selected?.id === pharmacy.id ? "pharmacy-result selected" : "pharmacy-result"} key={pharmacy.id} onClick={() => setSelectedId(pharmacy.id)}><div className="pharmacy-photo">✚</div><div className="pharmacy-content"><div className="result-top"><b>{pharmacy.name}</b><span>{pharmacy.distance}</span></div><p>{pharmacy.area}, {pharmacy.city}</p><span className={pharmacy.open ? "open-status" : "closed-status"}>{pharmacy.open ? t.open : t.closed}</span><small>{pharmacy.medicines.slice(0, 2).join(" · ")}</small></div></button>)}{pharmacies.length === 0 && <div className="no-results"><span>⌖</span><b>{t.sourceSoon}</b><p>{t.sourceSoonText}</p></div>}</aside><PharmacyMap pharmacies={pharmacies} selectedId={selected?.id} onSelect={setSelectedId} openLabel={t.open} closedLabel={t.closed} /><div className="map-visual" aria-hidden="true"><div className="map-grid-lines" /></div></div></section>;
}

function AssistantWidget({ open, setOpen, t, message, setMessage, messages, loading, submit }: { open: boolean; setOpen: (value: boolean) => void; t: Copy; message: string; setMessage: (value: string) => void; messages: ChatMessage[]; loading: boolean; submit: (event: FormEvent) => void }) {
  const [expanded, setExpanded] = useState(false);
  const threadRef = useRef<HTMLDivElement>(null);
  useEffect(() => {
    if (!open) return;
    const thread = threadRef.current;
    if (thread) thread.scrollTop = thread.scrollHeight;
  }, [messages, open]);
  return <div className="assistant-widget">{open && <section className={expanded ? "assistant-panel expanded" : "assistant-panel"} aria-label={t.assistantTitle}><div className="assistant-panel-header"><div><span className="assistant-status">{t.assistantOnline}</span><h2>{t.assistantTitle}</h2></div><div className="assistant-panel-actions"><button className="expand-assistant" onClick={() => setExpanded(!expanded)} aria-label={expanded ? "Réduire la fenêtre" : "Agrandir la fenêtre"}>{expanded ? "⤡" : "⤢"}</button><button className="close-assistant" onClick={() => setOpen(false)} aria-label="×">×</button></div></div><div className="assistant-thread" ref={threadRef}><div className="chat-welcome"><span className="avatar">✦</span><div><b>{t.assistantGreeting}</b><p>{t.assistantHelp}</p></div></div>{messages.map((entry) => { const cited = Array.from(new Map(entry.sources.map((source) => [source.document_id, source])).values()); return <div className={`chat-message ${entry.role}`} key={entry.id}><p>{entry.text}</p>{entry.role === "assistant" && cited.length > 0 && <div className="assistant-sources"><span>{t.sourcesLabel}</span><ul>{cited.map((source) => <li key={source.document_id}>{source.title || source.document_id}</li>)}</ul></div>}<div className="message-actions"><button type="button" className="message-action" onClick={() => { navigator.clipboard?.writeText(entry.text).catch(() => {}); }} aria-label="Copier le message" title="Copier">⧉</button>{entry.role === "user" && <button type="button" className="message-action" onClick={() => setMessage(entry.text)} aria-label="Modifier le message" title="Modifier">✎</button>}</div></div>; })}</div><form className="assistant-form" onSubmit={submit}><textarea value={message} onChange={(event) => setMessage(event.target.value)} onKeyDown={(event) => { if (event.key === "Enter" && !event.shiftKey) { event.preventDefault(); event.currentTarget.form?.requestSubmit(); } }} placeholder={t.assistantPlaceholder} rows={3} /><div className="chat-footer"><span>{t.assistantDisclaimer}</span><button className="primary" disabled={loading}>{loading ? "..." : t.send}</button></div></form></section>}<button className={open ? "assistant-fab open" : "assistant-fab"} onClick={() => setOpen(!open)} aria-label={open ? t.assistantTitle : t.help}><span>{open ? "×" : "✦"}</span>{!open && <b>{t.help}</b>}</button></div>;
}

