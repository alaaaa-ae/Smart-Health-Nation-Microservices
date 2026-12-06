import { Fragment, type ReactNode, FormEvent, useEffect, useRef, useState } from "react";
import PharmacyMap, { type PharmacyMapItem } from "./components/PharmacyMap";
import brandLogo from "./assets/smart-health-nation-logo.png";

type Language = "fr" | "ar" | "darija" | "zgh";
type View = "home" | "alerts" | "pharmacies";

type AssistantSource = { document_id: string; title: string; chunk_index: number };
type ChatMessage = { id: number; role: "user" | "assistant"; text: string; sources: AssistantSource[]; pending?: string | null; action?: string | null; suggestions?: string[]; question?: string; language?: string | null };
type TranslateTarget = "fr" | "ar" | "darija" | "zgh";
type AlertItem = { alert_id: string; title: string; message: string; language: string; province_code: string; severity: string; published_at: string };
type Zone = { code: string; names: Record<string, string> };
type NewsletterChannel = "sms" | "email";

const MAX_MESSAGE_LENGTH = 2000;
const REQUEST_TIMEOUT_MS = 30000;
const SESSION_TIMEOUT_MS = 15 * 60 * 1000;
const TOKEN_KEY = "citizen-token";

// The portal has no account yet, so each browser keeps one opaque token that
// scopes the subscription it creates. It never leaves the backend except
// through the X-Citizen-Token header.
function getCitizenToken(): string {
  try {
    const existing = window.localStorage.getItem(TOKEN_KEY);
    if (existing) return existing;
    const fresh = crypto.randomUUID?.() ?? `citizen-${Date.now()}-${Math.random().toString(16).slice(2)}`;
    window.localStorage.setItem(TOKEN_KEY, fresh);
    return fresh;
  } catch {
    return `citizen-${Date.now()}-${Math.random().toString(16).slice(2)}`;
  }
}

function zoneName(zones: Zone[], code: string, language: Language): string {
  const zone = zones.find((item) => item.code === code);
  return zone?.names[language] ?? zone?.names.fr ?? code;
}

function channelLabel(channel: string, extras: ExtraCopy): string {
  switch (channel) {
    case "web": return extras.channelWeb;
    case "sms": return extras.channelSms;
    case "email": return extras.channelEmail;
    case "push": return extras.channelPush;
    default: return channel;
  }
}

// Fills the {zone} / {channel} / {code} placeholders of a localized sentence.
function fill(template: string, values: Record<string, string>): string {
  return template.replace(/\{(\w+)\}/g, (_, key: string) => values[key] ?? `{${key}}`);
}

const languageNames: Record<Language, string> = { fr: "Français", ar: "العربية", darija: "Darija", zgh: "ⵜⴰⵎⴰⵣⵉⵖⵜ" };

// Additional UI strings for the subscription/notification flow. Kept apart from
// the historical Copy map so the existing translations stay untouched. The
// Amazigh (zgh) entries are AI drafts and must be reviewed by a native speaker.
type ExtraCopy = {
  subscribeCta: string; subscriptionTitle: string; subscriptionLead: string;
  zone: string; zonePlaceholder: string; languageField: string; channel: string;
  channelLead: string; channelSms: string; channelEmail: string; channelPush: string; channelWeb: string;
  channelSmsShort: string; channelEmailShort: string;
  destinationEmailLabel: string; destinationPhoneLabel: string;
  destinationEmailPlaceholder: string; destinationPhonePlaceholder: string;
  contactNote: string; receiveAlerts: string;
  submitting: string; subscriptionCreated: string;
  subscriptionPending: string; subscriptionActive: string; subscriptionError: string; zoneRequired: string;
  emailInvalid: string; coordinatesInvalid: string; newsletterHint: string;
  unsubscribeCta: string; unsubscribeTitle: string; unsubscribeLead: string;
  unsubscribeSend: string; unsubscribeSending: string; unsubscribeCodeLead: string;
  unsubscribeSimulated: string; unsubscribeConfirmCta: string; unsubscribeConfirming: string;
  unsubscribeBadCode: string; unsubscribeCancelled: string; unsubscribeNothing: string;
  unsubscribeError: string; unsubscribeClose: string; unsubscribeBack: string;
  unsubscribeAftercare: string; unsubscribeCodeLabel: string; unsubscribeCodePlaceholder: string;
  assistantThinking: string;
  retry: string; openSubscriptions: string; openAlerts: string; openPharmacies: string;
  zoneDemoNote: string; choiceConsult: string; choiceSubscribe: string; choiceBoth: string;
  expandAssistant: string; restoreAssistant: string; closeAssistant: string;
  translateLabel: string; translating: string;
  listen: string; stopListening: string; voiceUnavailable: string;
};

const extraCopy: Record<Language, ExtraCopy> = {
  fr: {
    subscribeCta: "M'abonner aux alertes", subscriptionTitle: "S'abonner aux alertes",
    subscriptionLead: "Choisissez votre province et laissez votre e-mail ou votre numéro : vous recevrez les alertes de votre province dès leur publication.",
    zone: "Zone", zonePlaceholder: "Choisir une zone", languageField: "Langue de réception", channel: "Canal",
    channelLead: "Comment souhaitez-vous recevoir les alertes ?",
    channelSms: "SMS sur mon téléphone", channelEmail: "E-mail dans ma boîte", channelSmsShort: "SMS", channelEmailShort: "e-mail", channelPush: "Notification sur l'appareil", channelWeb: "Dans le portail (sans coordonnées)",
    destinationEmailLabel: "Adresse e-mail", destinationPhoneLabel: "Numéro de téléphone",
    destinationEmailPlaceholder: "vous@exemple.ma", destinationPhonePlaceholder: "+212 6 00 00 00 00",
    contactNote: "Ces coordonnées restent sur ce navigateur et servent uniquement aux alertes de démonstration.",
    receiveAlerts: "Recevoir les alertes de ma province",
    submitting: "Envoi en cours…",
    subscriptionCreated: "Abonnement enregistré.", subscriptionPending: "Abonnement en attente de vérification.",
    subscriptionActive: "Abonnement actif.",
    subscriptionError: "L'abonnement n'a pas pu être enregistré. Vos choix sont conservés ; réessayez.",
    zoneRequired: "Choisissez une zone.", emailInvalid: "Saisissez une adresse e-mail valide.",
    coordinatesInvalid: "Saisissez des coordonnées valides (au moins 6 chiffres pour SMS).",
    newsletterHint: "Vous recevrez les alertes de votre province dès leur publication.",
    unsubscribeCta: "Se désabonner",
    unsubscribeTitle: "Se désabonner des alertes",
    unsubscribeLead: "Choisissez la province et le canal de votre abonnement, puis saisissez les mêmes coordonnées que lors de votre inscription. Un code de vérification est demandé avant toute annulation.",
    unsubscribeSend: "Recevoir un code de vérification",
    unsubscribeSending: "Envoi du code…",
    unsubscribeCodeLead: "Saisissez le code à usage unique reçu par {channel} pour {zone}.",
    unsubscribeSimulated: "Environnement de démonstration : aucun e-mail ni SMS réel n'est envoyé. Votre code est {code}.",
    unsubscribeConfirmCta: "Confirmer le désabonnement",
    unsubscribeConfirming: "Vérification…",
    unsubscribeBadCode: "Code incorrect ou expiré. Demandez un nouveau code.",
    unsubscribeCancelled: "Votre abonnement aux alertes de {zone} par {channel} a été annulé.",
    unsubscribeNothing: "Code vérifié, mais aucun abonnement actif ne correspondait à ces coordonnées pour cette province. Aucune donnée n'a été modifiée.",
    unsubscribeError: "La demande n'a pas pu aboutir. Vos choix sont conservés ; réessayez.",
    unsubscribeClose: "Fermer",
    unsubscribeBack: "Modifier la demande",
    unsubscribeAftercare: "Vous pouvez vous réabonner à tout moment avec le formulaire d'abonnement.",
    unsubscribeCodeLabel: "Code de vérification",
    unsubscribeCodePlaceholder: "123456",
    assistantThinking: "L'assistant prépare sa réponse…", retry: "Réessayer", openSubscriptions: "Ouvrir les abonnements",
    openAlerts: "Ouvrir les alertes", openPharmacies: "Ouvrir les pharmacies",
    zoneDemoNote: "Liste de démonstration : six provinces seulement, sans lien avec la liste officielle de Pharmacy Sentinel.",
    choiceConsult: "Consulter les alertes", choiceSubscribe: "M'abonner aux alertes", choiceBoth: "Les deux",
    expandAssistant: "Agrandir la fenêtre", restoreAssistant: "Réduire la fenêtre", closeAssistant: "Fermer l'assistant",
    translateLabel: "Traduire cette réponse", translating: "Traduction…",
    listen: "Écouter la réponse", stopListening: "Arrêter la lecture",
    voiceUnavailable: "Aucune voix n'est installée pour cette langue sur cet appareil."
  },
  ar: {
    subscribeCta: "الاشتراك في التنبيهات", subscriptionTitle: "الاشتراك في التنبيهات",
    subscriptionLead: "اختر إقليمك واترك بريدك الإلكتروني أو رقم هاتفك: ستستقبل تنبيهات إقليمك بمجرد نشرها.",
    zone: "الإقليم", zonePlaceholder: "اختر إقليماً", languageField: "لغة الاستلام", channel: "القناة",
    channelLead: "كيف ترغب في استقبال التنبيهات؟",
    channelSms: "رسالة قصيرة على هاتفي", channelEmail: "بريد إلكتروني في صندوقي", channelSmsShort: "SMS", channelEmailShort: "البريد الإلكتروني", channelPush: "إشعار على الجهاز", channelWeb: "داخل البوابة (دون بيانات اتصال)",
    destinationEmailLabel: "البريد الإلكتروني", destinationPhoneLabel: "رقم الهاتف",
    destinationEmailPlaceholder: "you@example.ma", destinationPhonePlaceholder: "+212 6 00 00 00 00",
    contactNote: "تبقى هذه البيانات على هذا المتصفح وتُستخدم فقط لتنبيهات العرض.",
    receiveAlerts: "استقبل تنبيهات إقليمي",
    submitting: "جارٍ الإرسال…",
    subscriptionCreated: "تم تسجيل الاشتراك.", subscriptionPending: "الاشتراك في انتظار التحقق.",
    subscriptionActive: "الاشتراك نشط.",
    subscriptionError: "تعذر تسجيل الاشتراك. اختياراتك محفوظة، حاول مرة أخرى.",
    zoneRequired: "اختر إقليماً.", emailInvalid: "أدخل بريداً إلكترونياً صالحاً.",
    coordinatesInvalid: "أدخل بيانات اتصال صالحة (6 أرقام على الأقل للرسائل القصيرة).",
    newsletterHint: "ستستقبل تنبيهات إقليمك بمجرد نشرها.",
    unsubscribeCta: "إلغاء الاشتراك",
    unsubscribeTitle: "إلغاء الاشتراك في التنبيهات",
    unsubscribeLead: "اختر الإقليم والقناة الخاصة باشتراكك، ثم أدخل نفس بيانات الاتصال التي استعملتها عند التسجيل. يُطلب رمز تحقق قبل أي إلغاء.",
    unsubscribeSend: "استلام رمز التحقق",
    unsubscribeSending: "جارٍ إرسال الرمز…",
    unsubscribeCodeLead: "أدخل الرمز لمرة واحدة الذي تلقيته عبر {channel} لإقليم {zone}.",
    unsubscribeSimulated: "بيئة تجريبية: لا تُرسل أي رسالة بريد أو SMS حقيقية. رمزك هو {code}.",
    unsubscribeConfirmCta: "تأكيد إلغاء الاشتراك",
    unsubscribeConfirming: "جارٍ التحقق…",
    unsubscribeBadCode: "الرمز غير صحيح أو منتهي الصلاحية. اطلب رمزاً جديداً.",
    unsubscribeCancelled: "تم إلغاء اشتراكك في تنبيهات {zone} عبر {channel}.",
    unsubscribeNothing: "تم التحقق من الرمز، لكن لا يوجد اشتراك نشط مطابق لهذه البيانات في هذا الإقليم. لم يتم تغيير أي بيانات.",
    unsubscribeError: "تعذر إتمام الطلب. اختياراتك محفوظة، حاول مرة أخرى.",
    unsubscribeClose: "إغلاق",
    unsubscribeBack: "تعديل الطلب",
    unsubscribeAftercare: "يمكنك إعادة الاشتراك في أي وقت عبر نموذج الاشتراك.",
    unsubscribeCodeLabel: "رمز التحقق",
    unsubscribeCodePlaceholder: "123456",
    assistantThinking: "المساعد يحضّر إجابته…", retry: "إعادة المحاولة", openSubscriptions: "فتح الاشتراكات",
    openAlerts: "فتح التنبيهات", openPharmacies: "فتح الصيدليات",
    zoneDemoNote: "قائمة تجريبية: ست مقاطعات فقط، وليست القائمة الرسمية لـ Pharmacy Sentinel.",
    choiceConsult: "الاطلاع على التنبيهات", choiceSubscribe: "الاشتراك في التنبيهات", choiceBoth: "الاثنين",
    expandAssistant: "تكبير النافذة", restoreAssistant: "تصغير النافذة", closeAssistant: "إغلاق المساعد",
    translateLabel: "ترجمة هذا الرد", translating: "جار الترجمة…",
    listen: "استمع إلى الرد", stopListening: "إيقاف القراءة",
    voiceUnavailable: "لا يوجد صوت مثبت لهذه اللغة على هذا الجهاز."
  },
  darija: {
    subscribeCta: "اشترك فالتنبيهات", subscriptionTitle: "الاشتراك فالتنبيهات",
    subscriptionLead: "ختار الإقليم ديالك و خلي الإيميل ولا التيليفون: غادي توصلك تنبيهات الإقليم ديالك دغيا من بعد ما يتنشرو.",
    zone: "الإقليم", zonePlaceholder: "ختار إقليم", languageField: "لغة الاستقبال", channel: "القناة",
    channelLead: "كيفاش بغيتي توصلك التنبيهات؟",
    channelSms: "رسالة قصيرة فالتيليفون", channelEmail: "إيميل فالبويت", channelSmsShort: "SMS", channelEmailShort: "الإيميل", channelPush: "إشعار فالجهاز", channelWeb: "فالبوابة (بلا بيانات)",
    destinationEmailLabel: "الإيميل", destinationPhoneLabel: "رقم التيليفون",
    destinationEmailPlaceholder: "you@example.ma", destinationPhonePlaceholder: "+212 6 00 00 00 00",
    contactNote: "هاد البيانات كتبقى فهاد المتصفح و كتخدم غير لتنبيهات العرض.",
    receiveAlerts: "بغيت تنبيهات الإقليم ديالي",
    submitting: "جاري الإرسال…",
    subscriptionCreated: "تسجل الاشتراك.", subscriptionPending: "الاشتراك فانتظار التحقق.",
    subscriptionActive: "الاشتراك نشيط.",
    subscriptionError: "ما قدرناش نسجلو الاشتراك. الاختيارات ديالك محفوظة، عاود جرب.",
    zoneRequired: "ختار إقليم.", emailInvalid: "دخل إيميل صحيح.",
    coordinatesInvalid: "دخل بيانات صحيحة (6 أرقام على الأقل للرسائل).",
    newsletterHint: "غادي توصلك تنبيهات الإقليم ديالك دغيا من بعد ما يتنشرو.",
    unsubscribeCta: "لغّي الاشتراك",
    unsubscribeTitle: "لغّي الاشتراك فالتنبيهات",
    unsubscribeLead: "ختار الإقليم و القناة ديال الاشتراك ديالك، و دخل نفس البيانات اللي دخلتي منين سجلتي. غادي نطلبو منك رمز تحقق قبل أي إلغاء.",
    unsubscribeSend: "توصل برمز التحقق",
    unsubscribeSending: "جاري إرسال الرمز…",
    unsubscribeCodeLead: "دخل الرمز اللي توصلتي بيه عبر {channel} لإقليم {zone}.",
    unsubscribeSimulated: "بيئة تجريبية: ما كاين حتى إيميل ولا SMS حقيقي كيتصيفط. الرمز ديالك هو {code}.",
    unsubscribeConfirmCta: "أكد إلغاء الاشتراك",
    unsubscribeConfirming: "جاري التحقق…",
    unsubscribeBadCode: "الرمز ماشي صحيح ولا فات وقتو. طلب رمز جديد.",
    unsubscribeCancelled: "تلغى الاشتراك ديالك فتنبيهات {zone} عبر {channel}.",
    unsubscribeNothing: "تحققنا من الرمز، ولكن ما كاين حتى اشتراك نشيط مطابق لهاد البيانات فهاد الإقليم. ما تبدل حتى شي حاجة.",
    unsubscribeError: "ما قدرناش نكملو الطلب. الاختيارات ديالك محفوظة، عاود جرب.",
    unsubscribeClose: "سد",
    unsubscribeBack: "بدل الطلب",
    unsubscribeAftercare: "تقدر تعاود تشترك فأي وقت من فورمولير الاشتراك.",
    unsubscribeCodeLabel: "رمز التحقق",
    unsubscribeCodePlaceholder: "123456",
    assistantThinking: "المساعد كيحضر الجواب…", retry: "عاود المحاولة", openSubscriptions: "حل الاشتراكات",
    openAlerts: "حل التنبيهات", openPharmacies: "حل الصيدليات",
    zoneDemoNote: "لائحة تجريبية: ستة أقاليم فقط، ماشي اللائحة الرسمية ديال Pharmacy Sentinel.",
    choiceConsult: "نشوف التنبيهات", choiceSubscribe: "نشترك فالتنبيهات", choiceBoth: "بجوج",
    expandAssistant: "كبر النافذة", restoreAssistant: "صغر النافذة", closeAssistant: "سد المساعد",
    translateLabel: "ترجم هاد الجواب", translating: "كترجم…",
    listen: "سمع الجواب", stopListening: "وقف القراية",
    voiceUnavailable: "ما كاين حتى صوت مثبت لهاد اللغة فهاد الجهاز."
  },
  zgh: {
    subscribeCta: "ⵙⵙⵓⵜⵜⴳ ⵉⵙⵍⴰⵏ", subscriptionTitle: "ⴰⵙⵙⵓⵜⵜⴳ ⵏ ⵉⵙⵍⴰⵏ",
    subscriptionLead: "ⴼⵔⵏ ⴰⵎⵏⵣⵡⵉ ⵏⵏⴽ ⴷ ⵙⵙⵓⴳⵍ ⵉⵎⴰⵢⵍ ⵏⵉⵖ ⵓⵟⵟⵓⵏ: ⴰⴷ ⵜⴰⵎⵥⴷ ⵉⵙⵍⴰⵏ ⵏ ⵓⵎⵏⵣⵡⵉ ⵏⵏⴽ ⵙ ⵓⵣⵎⵣ ⵏ ⵓⵙⵓⴼⵖ.",
    zone: "ⴰⵎⵏⵣⵡⵉ", zonePlaceholder: "ⴼⵔⵏ ⴰⵎⵏⵣⵡⵉ", languageField: "ⵜⵓⵜⵍⴰⵢⵜ ⵏ ⵓⵎⵙⴰⵡⴰⵍ", channel: "ⴰⴳⴰⵍⵉ",
    channelLead: "ⵎⴰⵎⴽ ⵜⵔⵉⵜ ⴰⴷ ⵜⴰⵎⵥⴷ ⵉⵙⵍⴰⵏ?",
    channelSms: "SMS ⴳ ⵜⵉⵍⵉⴼⵓⵏ", channelEmail: "ⵉⵎⴰⵢⵍ ⴳ ⵜⵙⴰⵏⵜ", channelSmsShort: "SMS", channelEmailShort: "ⵉⵎⴰⵢⵍ", channelPush: "ⵉⵙⵙⵓⵜⵜⴳ ⴳ ⵓⵎⵙⵉⵔⵉ", channelWeb: "ⴳ ⵓⵙⵏⵓⴱⴳ (ⴱⵍⴰ ⵜⵉⵏⵏⵉ)",
    destinationEmailLabel: "ⵉⵎⴰⵢⵍ", destinationPhoneLabel: "ⵓⵟⵟⵓⵏ ⵏ ⵜⵉⵍⵉⴼⵓⵏ",
    destinationEmailPlaceholder: "you@example.ma", destinationPhonePlaceholder: "+212 6 00 00 00 00",
    contactNote: "ⵜⵉⵏⵏⵉ ⴰⴷ ⵜⵜⵓⵙⵓⴳⵍⵏⵜ ⴳ ⵓⵎⵙⵉⵔⵉ ⴰⴷ.",
    receiveAlerts: "ⵜⴰⵎⵥⴷ ⵉⵙⵍⴰⵏ ⵏ ⵓⵎⵏⵣⵡⵉ ⵉⵏⵓ",
    submitting: "ⴰⵣⵏ…",
    subscriptionCreated: "ⵉⵜⵜⵡⴰⵙⵙⵓⵜⵜⴳ.", subscriptionPending: "ⴰⵙⵙⵓⵜⵜⴳ ⴳ ⵓⵙⵙⵓⵍⴼ.",
    subscriptionActive: "ⴰⵙⵙⵓⵜⵜⴳ ⵉⵎⵙⵙⵉⵏ.",
    subscriptionError: "ⵓⵔ ⵉⵣⵎⵉⵔ ⴰⴷ ⵉⵜⵜⵡⴰⵙⵙⵓⵜⵜⴳ. ⴰⵍⵙ.",
    zoneRequired: "ⴼⵔⵏ ⴰⵎⵏⵣⵡⵉ.", emailInvalid: "ⵙⵙⴽⵜⵉ ⵉⵎⴰⵢⵍ ⵉⵎⵙⵙⵉ.",
    coordinatesInvalid: "ⵙⵙⴽⵜⵉ ⵜⵉⵏⵏⵉ ⵉⵎⵙⵙⵉⵏ.",
    newsletterHint: "ⴰⴷ ⵜⴰⵎⵥⴷ ⵉⵙⵍⴰⵏ ⵏ ⵓⵎⵏⵣⵡⵉ ⵏⵏⴽ ⵙ ⵓⵣⵎⵣ ⵏ ⵓⵙⵓⴼⵖ.",
    unsubscribeCta: "ⵙⵙⵔⵎ ⴰⵙⵙⵓⵜⵜⴳ",
    unsubscribeTitle: "ⵙⵙⵔⵎ ⴰⵙⵙⵓⵜⵜⴳ ⵏ ⵉⵙⵍⴰⵏ",
    unsubscribeLead: "ⴼⵔⵏ ⴰⵎⵏⵣⵡⵉ ⴷ ⵓⴳⴰⵍⵉ ⵏ ⵓⵙⵙⵓⵜⵜⴳ ⵏⵏⴽ، ⴷ ⵙⵙⴽⵜⵉ ⵜⵉⵏⵏⵉ ⵏⵏⴽ ⵏⵏⴰ ⵜⵙⵙⴽⵜⵉⵜ ⴳ ⵓⵙⵙⵓⵍⴼ. ⴰⴷ ⵏⵙⵙⵓⵎⵔ ⴽ ⴰⵎⵙⵙⵓⴷⵙ ⵏ ⵓⵙⵙⵓⵍⴼ ⵓⵣⵔⵉⴼ.",
    unsubscribeSend: "ⴰⵎⵥ ⴰⵎⵙⵙⵓⴷⵙ ⵏ ⵓⵙⵙⵓⵍⴼ",
    unsubscribeSending: "ⴰⵣⵏ ⵏ ⵓⵎⵙⵙⵓⴷⵙ…",
    unsubscribeCodeLead: "ⵙⵙⴽⵜⵉ ⴰⵎⵙⵙⵓⴷⵙ ⵏⵏⴰ ⵜⴰⵎⵥⵜ ⵙ {channel} ⵉ {zone}.",
    unsubscribeSimulated: "ⵜⴰⵙⵏⵉⵎⵍⵜ: ⵓⵔ ⵜⵜⵓⵣⵏⴰⵏ ⵉⵎⴰⵢⵍⵏ ⵏⵉⵖ SMS ⵉⵎⵙⵙⵉⵏ. ⴰⵎⵙⵙⵓⴷⵙ ⵏⵏⴽ: {code}.",
    unsubscribeConfirmCta: "ⵙⵙⵏⵜⵎ ⴰⵙⵙⵔⵎ ⵏ ⵓⵙⵙⵓⵜⵜⴳ",
    unsubscribeConfirming: "ⴰⵙⵙⵓⴷⵙ…",
    unsubscribeBadCode: "ⴰⵎⵙⵙⵓⴷⵙ ⵓⵔ ⵉⵎⵙⵙⵉ ⵏⵉⵖ ⵉⴽⴽⴰⵜ ⴰⵣⵎⵣ. ⵙⵙⵓⵎⵔ ⴰⵎⵙⵙⵓⴷⵙ ⴰⵎⴰⵢⵏⵓ.",
    unsubscribeCancelled: "ⵉⵜⵜⵡⴰⵙⵔⵎ ⵓⵙⵙⵓⵜⵜⴳ ⵏⵏⴽ ⵉ ⵉⵙⵍⴰⵏ ⵏ {zone} ⵙ {channel}.",
    unsubscribeNothing: "ⵉⵜⵜⵡⴰⵙⵙⵓⴷⵙ ⵓⵎⵙⵙⵓⴷⵙ، ⵎⴰⵛⵛ ⵓⵔ ⵉⵍⵍⴰ ⵓⵙⵙⵓⵜⵜⴳ ⵉⵎⵙⵙⵉⵏ ⵉⵎⵙⴰⵙⴰⵏ ⴷ ⵜⵉⵏⵏⵉ ⴰⴷ ⴳ ⵓⵎⵏⵣⵡⵉ ⴰⴷ. ⵓⵔ ⵉⵜⵜⵡⴰⴱⴷⵍ ⵓⵍⴰ ⴽⵔⴰ.",
    unsubscribeError: "ⵓⵔ ⵉⵣⵎⵉⵔ ⵓⵙⵙⵓⵍⴼ. ⴰⵍⵙ.",
    unsubscribeClose: "ⵔⴳⵍ",
    unsubscribeBack: "ⵙⵙⵏⴼⵍ ⵜⵓⵜⵜⵔⴰ",
    unsubscribeAftercare: "ⵜⵣⵎⵔⴷ ⴰⴷ ⵜⵙⵙⵓⵜⵜⴳⴷ ⴰⵎⴰⵢⵏⵓ ⵙ ⵓⵙⵏⵓⴱⴳ ⵏ ⵓⵙⵙⵓⵜⵜⴳ.",
    unsubscribeCodeLabel: "ⴰⵎⵙⵙⵓⴷⵙ ⵏ ⵓⵙⵙⵓⵍⴼ",
    unsubscribeCodePlaceholder: "123456",
    assistantThinking: "ⴰⵎⵙⵙⵏ ⴰⵔ ⵉⵙⵙⵓⵍⴼ ⵜⴰⵡⴰⵔⵉⵜ…", retry: "ⴰⵍⵙ ⵜⵉⴼⵉⵏ", openSubscriptions: "ⵔⵎⵓ ⵉⵙⵙⵓⵜⵜⴳⵏ",
    openAlerts: "ⵔⵎⵓ ⵉⵙⵍⴰⵏ", openPharmacies: "ⵔⵎⵓ ⵜⵉⵎⵙⵙⵉⵔⵉⵏ",
    zoneDemoNote: "ⵜⴰⵍⴳⴰⵎⵜ ⵏ ⵓⵙⵏⵉⵎⵍ: 6 ⵜⵎⵏⵣⵡⵉⵏ ⵖⴰⵙ، ⵎⴰⵛⵉ ⵜⴰⵍⴳⴰⵎⵜ ⵜⵓⵏⵚⵉⴱⵜ ⵏ Pharmacy Sentinel.",
    choiceConsult: "ⵙⵙⵏⵖ ⵉⵙⵍⴰⵏ", choiceSubscribe: "ⵙⵙⵓⵜⵜⴳ ⵉⵙⵍⴰⵏ", choiceBoth: "ⵙⵏⴰⵜ",
    expandAssistant: "ⵙⵎⵖⵓⵔ ⵜⴰⵙⵎⵉⵍⵜ", restoreAssistant: "ⵙⵎⵥⵥⵉ ⵜⴰⵙⵎⵉⵍⵜ", closeAssistant: "ⵔⴳⵍ ⴰⵎⵙⵙⵏ",
    translateLabel: "ⵙⵙⵓⵏⴼⵓ ⵜⵓⵔⴰ ⴰⴷ", translating: "ⵜⴰⵙⵙⵓⵏⴼⴰ…",
    listen: "ⵙⴼⵍⴷ ⵜⵓⵔⴰ", stopListening: "ⵙⴱⴷ ⵜⵉⵖⵔⵉ",
    voiceUnavailable: "ⵓⵔ ⵉⵍⵍⴰ ⵓⵎⵙⵍⵉ ⵉ ⵜⵓⵜⵍⴰⵢⵜ ⴰⴷ."
  }
};

type Copy = {
  home: string; alerts: string; pharmacies: string; heroEyebrow: string; brandTagline: string;
  heroTitle: string; heroTitleAccent: string; heroSubtitle: string;
  heroAlertsDesc: string; heroPharmaciesDesc: string; heroAssistantDesc: string;
  viewAlerts: string; talkAssistant: string; featuredEyebrow: string; featuredTitle: string; allAlerts: string;
  featureNearTitle: string; featureNearText: string; featureLanguageTitle: string; featureLanguageText: string;
  featureAssistantTitle: string; featureAssistantText: string; publicInfo: string; alertsTitle: string; alertsLead: string;
  orientation: string; pharmaciesTitle: string;
  pharmaciesLead: string; demoData: string; searchPlaceholder: string; allCities: string; allMedicines: string;
  openNow: string; results: string; sortDistance: string; open: string; closed: string; noResultsTitle: string;
  noResultsText: string; assistantOnline: string; assistantTitle: string; assistantGreeting: string;
  assistantHelp: string; assistantPlaceholder: string; assistantDisclaimer: string; send: string; help: string;
  stepQuestion: string; stepSearch: string; stepAnswer: string;
  editLabel: string; copyMessage: string; cancelEdit: string; resendEdit: string;
  errorEmpty: string; errorTooLong: string; errorUnavailable: string; errorTimeout: string;
  clearConversation: string; sessionExpired: string; alertsEmpty: string; alertsEmptyText: string;
  suggestions: string[];
  footerSources: string;
};

const translations: Record<Language, Copy> = {
  fr: {
    home: "Accueil", alerts: "Alertes", pharmacies: "Pharmacies", heroEyebrow: "MULTILINGUAL CITIZEN LAYER", brandTagline: "Portail citoyen · Maroc 2030",
    heroTitle: "Les services de santé", heroTitleAccent: "dans votre langue.", heroSubtitle: "Consultez les alertes de votre province, trouvez une pharmacie ou posez une question.",
    heroAlertsDesc: "Consulter les alertes de ma province", heroPharmaciesDesc: "Rechercher par ville", heroAssistantDesc: "Poser une question sur le portail",
    viewAlerts: "Voir les alertes", talkAssistant: "Parler à l'assistant", featuredEyebrow: "À LA UNE",
    featuredTitle: "Ce qui se passe près de vous", allAlerts: "Toutes les alertes", featureNearTitle: "Une information proche",
    featureNearText: "Choisissez une province pour voir les informations qui vous concernent.", featureLanguageTitle: "Dans votre langue",
    featureLanguageText: "Français, arabe, Darija et Amazigh. Le choix reste toujours réversible.",
    featureAssistantTitle: "Un assistant prudent", featureAssistantText: "Une orientation claire, sans diagnostic ni prescription.",
    publicInfo: "INFORMATIONS PUBLIQUES", alertsTitle: "Alertes par province",
    alertsLead: "Les alertes publiées et validées par les autorités compétentes.",
    orientation: "ORIENTATION SANTÉ",
    pharmaciesTitle: "Trouver une pharmacie", pharmaciesLead: "Recherchez une pharmacie, un médicament ou une ville près de vous.",
    demoData: "Données de démonstration", searchPlaceholder: "Ville, quartier ou pharmacie", allCities: "Toutes les villes",
    allMedicines: "Tous les médicaments", openNow: "Ouvert maintenant", results: "pharmacies", sortDistance: "Tri : distance",
    open: "Ouvert maintenant", closed: "Fermé", noResultsTitle: "Aucun résultat à afficher",
    noResultsText: "Cette page est une démonstration : elle ne contient aucune pharmacie réelle. Une liste vide ne prouve pas qu'aucune pharmacie n'est ouverte, et le portail ne peut pas vérifier la disponibilité d'un médicament.",
    assistantOnline: "En ligne", assistantTitle: "Assistant citoyen", assistantGreeting: "Bonjour 👋",
    assistantHelp: "Je peux vous aider avec les alertes, les pharmacies et l'orientation générale.",
    assistantPlaceholder: "Posez votre question", assistantDisclaimer: "L'assistant informe, il ne diagnostique pas et ne prescrit pas. Pour un problème de santé, consultez un professionnel.",
    send: "Envoyer →", help: "Besoin d'aide ?",
    editLabel: "Modifier le message", copyMessage: "Copier le message", cancelEdit: "Annuler", resendEdit: "Renvoyer",
    stepQuestion: "Question", stepSearch: "Recherche", stepAnswer: "Réponse",
    errorEmpty: "Écrivez une question avant de l'envoyer.",
    errorTooLong: "Votre message est trop long. 2000 caractères maximum.",
    errorUnavailable: "Le service est momentanément indisponible. Réessayez dans un instant.",
    errorTimeout: "La réponse prend trop de temps. Réessayez dans un instant.",
    clearConversation: "Effacer la conversation", sessionExpired: "Conversation effacée après 15 minutes d'inactivité.",
    alertsEmpty: "Aucune alerte à afficher", alertsEmptyText: "Le portail n'affiche que les alertes validées qu'il a réellement reçues. Il ne reçoit pas encore de flux direct de Pharmacy Sentinel : une page vide ne permet donc pas de conclure qu'il n'y a aucune alerte.",
    suggestions: ["Comment fonctionnent les alertes ?", "Comment m'abonner aux alertes ?", "À quoi sert la page Pharmacies ?"],
    footerSources: "Information publique · Sources validées"
  },
  ar: {
    home: "الرئيسية", alerts: "التنبيهات", pharmacies: "الصيدليات", heroEyebrow: "بوابة المواطن متعددة اللغات", brandTagline: "بوابة المواطن · المغرب 2030",
    heroTitle: "الخدمات الصحية", heroTitleAccent: "بلغتك.", heroSubtitle: "اطّلع على تنبيهات إقليمك، وابحث عن صيدلية أو اطرح سؤالاً.",
    heroAlertsDesc: "الاطلاع على تنبيهات إقليمي", heroPharmaciesDesc: "البحث حسب المدينة", heroAssistantDesc: "طرح سؤال حول البوابة",
    viewAlerts: "عرض التنبيهات", talkAssistant: "تحدث مع المساعد", featuredEyebrow: "أهم المعلومات",
    featuredTitle: "ما يحدث بالقرب منك", allAlerts: "جميع التنبيهات", featureNearTitle: "معلومة قريبة منك",
    featureNearText: "اختر إقليماً للاطلاع على المعلومات التي تهمك.", featureLanguageTitle: "بلغتك",
    featureLanguageText: "الفرنسية والعربية والدارجة والأمازيغية. يمكنك تغيير اللغة في أي وقت.",
    featureAssistantTitle: "مساعد مسؤول", featureAssistantText: "توجيه واضح، بدون تشخيص أو وصف علاج.",
    publicInfo: "معلومات عمومية", alertsTitle: "التنبيهات حسب الإقليم",
    alertsLead: "تنبيهات منشورة ومصادق عليها من طرف الجهات المختصة.",
    orientation: "التوجيه الصحي",
    pharmaciesTitle: "البحث عن صيدلية", pharmaciesLead: "ابحث عن صيدلية أو دواء أو مدينة بالقرب منك.",
    demoData: "بيانات تجريبية", searchPlaceholder: "مدينة أو حي أو اسم الصيدلية", allCities: "جميع المدن",
    allMedicines: "جميع الأدوية", openNow: "مفتوح الآن", results: "صيدليات", sortDistance: "الترتيب: المسافة",
    open: "مفتوح الآن", closed: "مغلق", noResultsTitle: "لا نتائج للعرض",
    noResultsText: "هذه الصفحة عرض توضيحي ولا تحتوي على أي صيدلية حقيقية. القائمة الفارغة لا تثبت عدم وجود صيدلية مفتوحة، ولا يمكن للبوابة التحقق من توفر دواء.",
    assistantOnline: "متصل", assistantTitle: "المساعد المواطن", assistantGreeting: "مرحباً 👋",
    assistantHelp: "يمكنني مساعدتك في التنبيهات والصيدليات والتوجيه العام.",
    assistantPlaceholder: "اكتب سؤالك", assistantDisclaimer: "المساعد يقدّم معلومات فقط، ولا يشخّص ولا يصف علاجًا. لأي مشكلة صحية، استشر مختصًا.",
    send: "إرسال ←", help: "هل تحتاج إلى مساعدة؟",
    editLabel: "تعديل الرسالة", copyMessage: "نسخ الرسالة", cancelEdit: "إلغاء", resendEdit: "إعادة الإرسال",
    stepQuestion: "السؤال", stepSearch: "البحث", stepAnswer: "الإجابة",
    errorEmpty: "اكتب سؤالك قبل الإرسال.",
    errorTooLong: "رسالتك طويلة جدا. 2000 حرف كحد أقصى.",
    errorUnavailable: "الخدمة غير متاحة مؤقتا. حاول مرة أخرى بعد قليل.",
    errorTimeout: "الجواب يستغرق وقتا طويلا. حاول مرة أخرى بعد قليل.",
    clearConversation: "مسح المحادثة", sessionExpired: "تم مسح المحادثة بعد 15 دقيقة من عدم النشاط.",
    alertsEmpty: "لا توجد تنبيهات للعرض", alertsEmptyText: "لا تعرض البوابة إلا التنبيهات المصادق عليها والتي وصلتها فعلا. لا تتلقى البوابة بعد تدفقا مباشرا من Pharmacy Sentinel: الصفحة الفارغة لا تثبت عدم وجود أي تنبيه.",
    suggestions: ["كيف تعمل التنبيهات؟", "كيف أشترك في التنبيهات؟", "ما فائدة صفحة الصيدليات؟"],
    footerSources: "معلومات عمومية · مصادر موثوقة"
  },
  darija: {
    home: "الرئيسية", alerts: "التنبيهات", pharmacies: "الصيدليات", heroEyebrow: "بوابة المواطن بلغات مختلفة", brandTagline: "بوابة المواطن · المغرب 2030",
    heroTitle: "الخدمات الصحية", heroTitleAccent: "باللغة اللي كتفهم.", heroSubtitle: "شوف تنبيهات الإقليم ديالك، قلب على صيدلية ولا سول سؤال.",
    heroAlertsDesc: "شوف تنبيهات الإقليم ديالك", heroPharmaciesDesc: "قلب حسب المدينة", heroAssistantDesc: "سول سؤال على البوابة",
    viewAlerts: "شوف التنبيهات", talkAssistant: "هضر مع المساعد", featuredEyebrow: "المهم دابا",
    featuredTitle: "شنو كاين قريب ليك", allAlerts: "شوف التنبيهات كاملين", featureNearTitle: "معلومة قريبة ليك",
    featureNearText: "ختار الإقليم باش تشوف المعلومات اللي كتهمك.", featureLanguageTitle: "باللغة اللي كتفضل",
    featureLanguageText: "الفرنسية والعربية والدارجة والأمازيغية. تقدر تبدل اللغة ف أي وقت.",
    featureAssistantTitle: "مساعد مسؤول", featureAssistantText: "توجيه واضح، بلا تشخيص وبلا وصف الدوا.",
    publicInfo: "معلومات عمومية", alertsTitle: "التنبيهات حسب الإقليم",
    alertsLead: "تنبيهات منشورة ومصادق عليها من الجهات المختصة.",
    orientation: "التوجيه الصحي",
    pharmaciesTitle: "قلب على صيدلية", pharmaciesLead: "قلب على صيدلية ولا دوا ولا مدينة قريبة ليك.",
    demoData: "بيانات تجريبية", searchPlaceholder: "المدينة ولا الحومة ولا اسم الصيدلية", allCities: "المدن كاملين",
    allMedicines: "الأدوية كاملين", openNow: "محلولة دابا", results: "صيدليات", sortDistance: "الترتيب: القرب",
    open: "محلولة دابا", closed: "مسدودة", noResultsTitle: "ما كاين حتى نتيجة",
    noResultsText: "هاد الصفحة عرض توضيحي وما فيهاش حتى صيدلية حقيقية. اللائحة الخاوية ما كتثبتش بلي ما كايناش صيدلية محلولة، والبوابة ما كتقدرش تتحقق من توفر الدواء.",
    assistantOnline: "خدام", assistantTitle: "المساعد المواطن", assistantGreeting: "سلام 👋",
    assistantHelp: "نقدر نعاونك فالتنبيهات والصيدليات والتوجيه العام.",
    assistantPlaceholder: "كتب سؤالك", assistantDisclaimer: "المساعد كيعطي غير معلومات، ما كيشخّصش وما كيكتبش الدوا. إلا عندك مشكل صحي، سير عند الطبيب.",
    send: "صيفط ←", help: "محتاج المساعدة؟",
    editLabel: "بدّل الرسالة", copyMessage: "نسخ الرسالة", cancelEdit: "إلغاء", resendEdit: "عاود صيفط",
    stepQuestion: "السؤال", stepSearch: "البحث", stepAnswer: "الجواب",
    errorEmpty: "كتب سؤالك قبل ما تصيفطو.",
    errorTooLong: "الرسالة طويلة بزاف. 2000 حرف كحد أقصى.",
    errorUnavailable: "الخدمة ما خداماش دابا. عاود المحاولة من بعد شوية.",
    errorTimeout: "الجواب كياخد وقت طويل. عاود المحاولة من بعد شوية.",
    clearConversation: "مسح المحادثة", sessionExpired: "تمسحات المحادثة من بعد 15 دقيقة بلا نشاط.",
    alertsEmpty: "ما كايناش تنبيهات للعرض", alertsEmptyText: "البوابة كتعرض غير التنبيهات المصادق عليها واللي توصلتها بصح. مازال ما كتوصلها حتى تدفق مباشر من Pharmacy Sentinel: الصفحة الخاوية ما كتثبتش بلي ما كاين حتى تنبيه.",
    suggestions: ["كيفاش خدامين التنبيهات؟", "كيفاش نشترك فالتنبيهات؟", "شنو فايدة صفحة الصيدليات؟"],
    footerSources: "معلومات عمومية · مصادر موثوقة"
  },
  zgh: {
    home: "ⴰⵙⵏⵓⴱⴳ", alerts: "ⵉⵙⵍⴰⵏ", pharmacies: "ⵜⵉⵎⵙⵙⵉⵔⵉⵏ", heroEyebrow: "ⴰⵙⵏⵓⴱⴳ ⵏ ⵓⵎⵙⵙⵏ ⵙ ⵜⵏⵉⵍⴰ", brandTagline: "Portail citoyen · Maroc 2030",
    heroTitle: "ⵉⵙⵍⴰⵏ ⵏ ⵜⵏⵎⵎⵉⵔⵜ", heroTitleAccent: "ⵙ ⵜⵙⵏⵉⵔⵜ ⵏⵏⴽ.", heroSubtitle: "ⵙⵙⵏ ⵉⵙⵍⴰⵏ ⵏ ⵉⵎⵏⵣⵡⵉ ⵏⵏⴽ، ⵔⵣⵓ ⵅⴼ ⵜⵎⵙⵙⵉⵔⵜ ⵏⵉⵖ ⵙⵇⵙⴰ.",
    heroAlertsDesc: "ⵙⵙⵏ ⵉⵙⵍⴰⵏ ⵏ ⵉⵎⵏⵣⵡⵉ ⵏⵏⴽ", heroPharmaciesDesc: "ⵔⵣⵓ ⵙ ⵜⵎⴷⵉⵏⵜ", heroAssistantDesc: "ⵙⵇⵙⴰ ⵅⴼ ⵓⵙⵏⵓⴱⴳ",
    viewAlerts: "ⵙⵙⵏ ⵉⵙⵍⴰⵏ", talkAssistant: "ⵎⵙⴰⵡⴰⴹ ⴷ ⵓⵎⵙⵙⵏ", featuredEyebrow: "ⵉⵙⵍⴰⵏ ⵉⵎⵇⵔⴰⵏ",
    featuredTitle: "ⵎⴰ ⵉⵍⵍⴰⵏ ⵙ ⵙⵙⵡⵉⵔ", allAlerts: "ⵉⵙⵍⴰⵏ ⴽⵓⵍⵍⵓ",
    featureNearTitle: "ⵉⵙⵍ ⵉⵇⵔⵉⴱ", featureNearText: "ⴼⵔⵏ ⵉⵎⵏⵣⵡⵉ ⴰⴷ ⵜⵙⵙⵏⴷ ⵉⵙⵍⴰⵏ ⵉⵏⵏⴰ ⴽ ⵉⵜⵜⵉⵏ.",
    featureLanguageTitle: "ⵙ ⵜⵙⵏⵉⵔⵜ ⵏⵏⴽ", featureLanguageText: "ⵜⴼⵔⵏⵙⵉⵙⵜ، ⵜⴰⵄⵔⴰⴱⵜ، ⵜⴰⵔⵉⴼⵉⵜ ⴷ ⵜⵎⴰⵣⵉⵖⵜ. ⵜⵣⵎⵔⴷ ⴰⴷ ⵜⵙⵏⴼⵍⴷ ⵜⵓⵔⴰ.",
    featureAssistantTitle: "ⴰⵎⵙⵙⵏ ⵉⵎⵙⵙⵉ", featureAssistantText: "ⴰⵙⵏⴰⵡ ⵉⵎⵥⵍⵉ، ⵓⵔ ⵉⵍⵍⵉ ⵓⵙⵙⵏ ⵏⵉⵖ ⴰⵙⵙⵔⵙ ⵏ ⵓⵙⵙⵏⴼ.",
    publicInfo: "ⵉⵙⵍⴰⵏ ⵉⵎⴰⵣⵉⵖⵏ", alertsTitle: "ⵉⵙⵍⴰⵏ ⵙ ⵉⵎⵏⵣⵡⴰⵏ",
    alertsLead: "ⵉⵙⵍⴰⵏ ⵉⵜⵜⵡⴰⵙⵏⴼⵍⵏ ⴷ ⵉⵜⵜⵡⴰⵙⵏⵔⴰⵏ ⵙⵙⵏⴰⵜ.",
    orientation: "ⴰⵙⵏⴰⵡ ⵏ ⵜⵏⵎⵎⵉⵔⵜ",
    pharmaciesTitle: "ⴰⵔ ⵜⴰⴼⴷ ⵜⵉⵎⵙⵙⵉⵔⵜ", pharmaciesLead: "ⵔⵣⵓ ⵅⴼ ⵜⵎⵙⵙⵉⵔⵜ، ⴰⵙⵙⵏⴼ ⵏⵉⵖ ⵜⵎⴷⵉⵏⵜ ⵉⵇⵔⵉⴱⵏ ⵏⵏⴽ.",
    demoData: "ⵉⵙⴼⴽⴰ ⵏ ⵓⵙⵙⵏ", searchPlaceholder: "ⵜⵎⴷⵉⵏⵜ، ⵜⴰⵎⵔⵜ ⵏⵉⵖ ⵉⵙⵎ ⵏ ⵜⵎⵙⵙⵉⵔⵜ", allCities: "ⵜⵉⵎⴷⵉⵏ ⴽⵓⵍⵍⵓ",
    allMedicines: "ⵉⵙⵙⵏⴼⵏ ⴽⵓⵍⵍⵓ", openNow: "ⵜⵍⵍⴰ ⵜⵓⵔⴰ", results: "ⵜⵉⵎⵙⵙⵉⵔⵉⵏ", sortDistance: "ⴰⵎⵙⵙⵏ: ⵜⴰⵎⵙⵙⵉⵔⵜ",
    open: "ⵜⵍⵍⴰ ⵜⵓⵔⴰ", closed: "ⵜⴰⵔⴰ", noResultsTitle: "ⵓⵔ ⵉⵍⵍⴰ ⵓⵎⵢⴰⴳ",
    noResultsText: "ⵜⴰⵙⵏⴰ ⴰⴷ ⵜⴳⴰ ⴰⵙⵏⵉⵎⵍ: ⵓⵔ ⵜⵍⵍⴰ ⵜⴰⵎⵙⵙⵉⵔⵜ ⵜⴰⵙⴰⵢⵢⴰⴷ. ⵜⴰⵍⴳⴰⵎⵜ ⵜⴰⵎⵙⵡⴰⵜⵜ ⵓⵔ ⵜⵙⵙⵏⴼⴰⵙ ⴽⵔⴰ ⵜⴰⵎⵙⵙⵉⵔⵜ ⵜⵓⵔⴰ.",
    assistantOnline: "ⵉⵏⵏⴰ", assistantTitle: "ⴰⵎⵙⵙⵏ ⵏ ⵓⵎⴰⵔⴰ", assistantGreeting: "ⴰⵣⵓⵍ 👋",
    assistantHelp: "ⵣⵎⵔⵖ ⴰⴷ ⴽ ⵙⵙⵏⵖ ⵉⵙⵍⴰⵏ، ⵜⵉⵎⵙⵙⵉⵔⵉⵏ ⴷ ⵓⵙⵏⴰⵡ ⴰⵎⴰⵜⴰ.",
    assistantPlaceholder: "ⴰⵔ ⵙⵙⵏⵇ ⵙⵇⵙⴰ", assistantDisclaimer: "ⴰⵎⵙⵙⵏ ⴰⴷ ⵉⵙⵙⵏ ⵖⴰⵙ ⵉⵙⵍⴰⵏ، ⵓⵔ ⵉⵙⵙⵏⴼ ⵓⵔ ⵉⵙⵙⵔⵙ. ⵎⴽ ⵜⵍⵍⴰ ⵜⵎⴽⴽⵉⵜ ⵏ ⵜⵏⵎⵎⵉⵔⵜ، ⵎⵙⴰⵡⴰⵍ ⴷ ⵓⵎⵙⵙⵏⴰⵏ.",
    send: "ⴰⵣⵏ →", help: "ⵜⵃⵡⴰⵊⴷ ⴰⵙⵏⴰⵡ?",
    editLabel: "ⵙⵏⴼⵍ ⵜⴰⴱⵔⴰⵜ", copyMessage: "ⵙⵙⵉⵏⵖ ⵜⴰⴱⵔⴰⵜ", cancelEdit: "ⵙⵔ", resendEdit: "ⴰⵣⵏ ⴰⵍⵙ",
    stepQuestion: "ⴰⵙⵇⵙⴰ", stepSearch: "ⴰⴱⵔⵛⵛ", stepAnswer: "ⵜⴰⵡⴰⵔⵉⵜ",
    errorEmpty: "ⴰⵔ ⵙⵙⵏⵇ ⵙⵇⵙⴰ ⵉⵏⵏⴽ ⵙⵡⴰⵢⴰⴷ.",
    errorTooLong: "ⵜⴰⴱⵔⴰⵜ ⵏⵏⴽ ⵜⴳⵣⵣⵉⴼⵜ ⵙ ⵡⴰⵜⵜⴰⵙ. 2000 ⵉⵙⴽⴽⵉⵍⵏ ⴰⴽⴽ.",
    errorUnavailable: "ⵜⴰⵎⵙⵙⵉⵔⵜ ⵓⵔ ⵜⴽⵜⵜⵉ ⴷⴰ. ⴰⵍⵙ ⵜⵉⴼⵉⵏ ⵙ ⴷⴷⴰⵡ.",
    errorTimeout: "ⵜⴰⵡⴰⵔⵉⵜ ⵜⴽⵜⵜⵉ ⵙ ⵡⴰⴽⴽⵓⴷ. ⴰⵍⵙ ⵜⵉⴼⵉⵏ ⵙ ⴷⴷⴰⵡ.",
    clearConversation: "ⵙⴼⴽ ⴰⵎⵙⴰⵡⴰⵍ", sessionExpired: "ⵉⵜⵜⵡⴰⵙⴼⴽ ⵓⵎⵙⴰⵡⴰⵍ ⴷⴼⴼⵉⵔ 15 ⵜⵉⵙⵉⵏⵉⵏ ⴷⴷⴰⵡⵏ.",
    alertsEmpty: "ⵓⵔ ⵍⵍⵉⵏ ⵉⵙⵍⴰⵏ ⵉⵜⵜⵡⴰⵙⵙⵏⴰⵏ", alertsEmptyText: "ⴰⵙⵏⵓⴱⴳ ⵉⵙⵙⵏ ⵖⴰⵙ ⵉⵙⵍⴰⵏ ⵉⵜⵜⵡⴰⵙⵙⵏⵔⴰⵏ ⵉⴷⴷⵔⵏ. ⵓⵔ ⵜⵉⵡⵉⵜ ⵜⴰⵙⵎⵉⵍⵜ ⵜⵓⵙⵔⵉⴷⵜ ⵙⴳ Pharmacy Sentinel: ⵜⴰⵙⵏⴰ ⵜⴰⵎⵙⵡⴰⵜⵜ ⵓⵔ ⵜⵙⵙⵏⴼⴰⵙ ⴽⵔⴰ ⵓⵙⵍⴰⵏ.",
    suggestions: ["ⵎⴰⵎⴽ ⴷⴷⵔⵏ ⵉⵙⵍⴰⵏ?", "ⵎⴰⵎⴽ ⴰⴷ ⵙⵙⵓⵜⵜⴳⵖ ⵉⵙⵍⴰⵏ?", "ⵎⴰⵎⴽ ⴰⴷ ⵙⵙⵏⵖ ⵜⵉⵎⵙⵙⵉⵔⵉⵏ?"],
    footerSources: "ⵉⵙⵍⴰⵏ ⵉⵎⴰⵣⵉⵖⵏ · ⵉⵙⵏⴰⵙⵏ ⵉⵙⵙⵏⵔⴰⵏ"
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
  const [translatingId, setTranslatingId] = useState<number | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [alerts, setAlerts] = useState<AlertItem[] | null>(null);
  const [token] = useState(getCitizenToken);
  const [zones, setZones] = useState<Zone[]>([]);
  const [subscriptionFocus, setSubscriptionFocus] = useState(0);
  const [failedTurn, setFailedTurn] = useState<{ question: string; history: ChatMessage[]; pending: string | null } | null>(null);
  const sendingRef = useRef(false);
  const topbarRef = useRef<HTMLElement | null>(null);
  const t = translations[language];
  const extras = extraCopy[language];
  // Arabic-script languages read right-to-left; Latin and Tifinagh read left-to-right.
  const rtl = language === "ar" || language === "darija";

  useEffect(() => {
    document.documentElement.lang = language === "darija" ? "ar-MA" : language;
    document.documentElement.dir = rtl ? "rtl" : "ltr";
  }, [language, rtl]);

  useEffect(() => {
    const el = topbarRef.current;
    if (!el) return;
    const sync = () => document.documentElement.style.setProperty("--topbar-h", `${el.offsetHeight}px`);
    sync();
    if (typeof ResizeObserver === "undefined") return;
    const observer = new ResizeObserver(sync);
    observer.observe(el);
    return () => observer.disconnect();
  }, []);

  useEffect(() => {
    let cancelled = false;
    setAlerts(null);
    fetch(`/api/v1/citizen/alerts?language=${language}`)
      .then((response) => (response.ok ? response.json() : Promise.reject(new Error("http"))))
      .then((data) => { if (!cancelled) setAlerts(Array.isArray(data) ? data : []); })
      .catch(() => { if (!cancelled) setAlerts([]); });
    return () => { cancelled = true; };
  }, [language]);

  useEffect(() => {
    let cancelled = false;
    fetch("/api/v1/citizen/zones")
      .then((response) => (response.ok ? response.json() : []))
      .then((data) => { if (!cancelled) setZones(Array.isArray(data) ? data : []); })
      .catch(() => { if (!cancelled) setZones([]); });
    return () => { cancelled = true; };
  }, []);

  useEffect(() => {
    if (messages.length === 0) return;
    const timer = window.setTimeout(() => { setMessages([]); setError(t.sessionExpired); }, SESSION_TIMEOUT_MS);
    return () => window.clearTimeout(timer);
  }, [messages, loading, t.sessionExpired]);

  function clearConversation() { setMessages([]); setError(null); setFailedTurn(null); }

  function describeFailure(cause: unknown) {
    return cause instanceof DOMException && cause.name === "AbortError" ? t.errorTimeout : t.errorUnavailable;
  }

  async function ask(question: string, history: ChatMessage[], pending: string | null) {
    const controller = new AbortController();
    const timer = window.setTimeout(() => controller.abort(), REQUEST_TIMEOUT_MS);
    try {
      const response = await fetch("/api/v1/citizen/assistant/chat", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({
          message: question,
          language,
          history: history.slice(-8).map(({ role, text }) => ({ role, text })),
          pending,
        }),
        signal: controller.signal,
      });
      if (!response.ok) throw new Error("http");
      const data = await response.json();
      return {
        text: typeof data.message === "string" && data.message.trim() ? data.message : t.assistantHelp,
        sources: (Array.isArray(data.sources) ? data.sources : []) as AssistantSource[],
        pending: typeof data.pending === "string" ? data.pending : null,
        action: typeof data.action === "string" ? data.action : null,
        suggestions: (Array.isArray(data.suggestions) ? data.suggestions : []).filter((item: unknown): item is string => typeof item === "string" && item.trim() !== ""),
        language: typeof data.language === "string" ? data.language : null,
      };
    } finally {
      window.clearTimeout(timer);
    }
  }

  function pendingOf(history: ChatMessage[]) {
    const last = history[history.length - 1];
    return last?.role === "assistant" ? last.pending ?? null : null;
  }

  async function sendQuestion(question: string) {
    // A ref, not the state, blocks the second click of a double-click (or a
    // repeated Enter) before React has re-rendered the disabled button.
    if (sendingRef.current) return;
    const trimmed = question.trim();
    if (!trimmed) { setError(t.errorEmpty); return; }
    if (trimmed.length > MAX_MESSAGE_LENGTH) { setError(t.errorTooLong); return; }
    setError(null);
    setFailedTurn(null);
    const history = messages;
    const userMessage: ChatMessage = { id: Date.now(), role: "user", text: trimmed, sources: [] };
    setMessage("");
    setMessages([...history, userMessage]);
    setLoading(true);
    sendingRef.current = true;
    try {
      const reply = await ask(trimmed, history, pendingOf(history));
      setMessages((current) => [...current, { id: Date.now() + Math.random(), role: "assistant", ...reply, question: trimmed }]);
    } catch (cause) {
      // Keep the sent bubble visible and remember the turn so "Réessayer" can
      // retry it without creating a duplicate, and leave any new draft intact.
      setFailedTurn({ question: trimmed, history, pending: pendingOf(history) });
      setError(describeFailure(cause));
    } finally { setLoading(false); sendingRef.current = false; }
  }

  function submit(event: FormEvent) {
    event.preventDefault();
    void sendQuestion(message);
  }

  async function retry() {
    if (sendingRef.current || !failedTurn) return;
    setError(null);
    setLoading(true);
    sendingRef.current = true;
    try {
      const reply = await ask(failedTurn.question, failedTurn.history, failedTurn.pending);
      setMessages((current) => [...current, { id: Date.now() + Math.random(), role: "assistant", ...reply, question: failedTurn.question }]);
      setFailedTurn(null);
    } catch (cause) {
      setError(describeFailure(cause));
    } finally { setLoading(false); sendingRef.current = false; }
  }

  // A correction replaces the message and everything after it; the request only
  // sees the turns that precede the edited message.
  async function resendEdited(entryId: number, question: string) {
    if (sendingRef.current) return false;
    const index = messages.findIndex((entry) => entry.id === entryId);
    if (index < 0) return false;
    const trimmed = question.trim();
    if (!trimmed) { setError(t.errorEmpty); return false; }
    if (trimmed.length > MAX_MESSAGE_LENGTH) { setError(t.errorTooLong); return false; }
    const original = messages;
    const prefix = original.slice(0, index);
    const edited: ChatMessage = { id: entryId, role: "user", text: trimmed, sources: [] };
    setError(null);
    setMessages([...prefix, edited]);
    setLoading(true);
    sendingRef.current = true;
    try {
      const reply = await ask(trimmed, prefix, pendingOf(prefix));
      setMessages([...prefix, edited, { id: Date.now() + Math.random(), role: "assistant", ...reply, question: trimmed }]);
      return true;
    } catch (cause) {
      setMessages(original);
      setError(describeFailure(cause));
      return false;
    } finally { setLoading(false); sendingRef.current = false; }
  }
  // A mini-click replaces the reply it belongs to: no new user bubble, no
  // duplicate assistant bubble, and the question that produced it is re-asked
  // in the target language and script.
  async function translateReply(entryId: number, target: TranslateTarget) {
    if (sendingRef.current || translatingId !== null) return;
    const index = messages.findIndex((entry) => entry.id === entryId);
    const entry = index >= 0 ? messages[index] : null;
    if (!entry || !entry.question) return;
    setError(null);
    setTranslatingId(entryId);
    sendingRef.current = true;
    try {
      const reply = await ask(TRANSLATE_INSTRUCTIONS[target], messages.slice(0, index), null);
      setMessages((current) => current.map((item) => (item.id === entryId ? { ...item, ...reply } : item)));
    } catch (cause) {
      setError(describeFailure(cause));
    } finally {
      setTranslatingId(null);
      sendingRef.current = false;
    }
  }

  function navigate(next: View) { setView(next); window.scrollTo({ top: 0, behavior: "smooth" }); }
  function openAction(action: string) {
    // The open assistant would overlay the page on narrow screens: close it so
    // the destination (list or form) stays reachable.
    setAssistantOpen(false);
    if (action === "open_subscriptions") {
      setView("alerts");
      setSubscriptionFocus((value) => value + 1);
      return;
    }
    navigate(action === "open_pharmacies" ? "pharmacies" : "alerts");
  }

  return <main className="app" dir={rtl ? "rtl" : "ltr"}>
    <header className="topbar" ref={topbarRef}><button className="brand" onClick={() => navigate("home")} aria-label="Maroc Smart Health Nation accueil"><img className="brand-logo" src={brandLogo} alt="Maroc Smart Health Nation" /><span className="brand-divider" aria-hidden="true" /><span className="brand-copy">{t.brandTagline}</span></button><nav className="desktop-nav" aria-label="Navigation principale"><button className={view === "home" ? "active" : ""} aria-current={view === "home" ? "page" : undefined} onClick={() => navigate("home")}>{t.home}</button><button className={view === "alerts" ? "active" : ""} aria-current={view === "alerts" ? "page" : undefined} onClick={() => navigate("alerts")}>{t.alerts}</button><button className={view === "pharmacies" ? "active" : ""} aria-current={view === "pharmacies" ? "page" : undefined} onClick={() => navigate("pharmacies")}>{t.pharmacies}</button></nav><select value={language} onChange={(event) => setLanguage(event.target.value as Language)} aria-label="Choisir la langue"><option value="fr">Français</option><option value="ar">العربية</option><option value="darija">Darija</option><option value="zgh">ⵜⴰⵎⴰⵣⵉⵖⵜ</option></select></header>
    {view === "home" && <Home t={t} navigate={navigate} alerts={alerts} onOpenAssistant={() => setAssistantOpen(true)} />}
    {view === "alerts" && <Alerts t={t} language={language} alerts={alerts} token={token} zones={zones} focusSignal={subscriptionFocus} />}
    {view === "pharmacies" && <Pharmacies t={t} />}
    <AssistantWidget open={assistantOpen} setOpen={setAssistantOpen} t={t} extras={extras} message={message} setMessage={setMessage} messages={messages} loading={loading} error={error} clear={clearConversation} submit={submit} onEdit={resendEdited} onRetry={retry} canRetry={failedTurn !== null && !loading} onAction={openAction} onQuickReply={(text) => void sendQuestion(text)} onTranslate={translateReply} translatingId={translatingId} />
    <footer><span>MAROC SMART HEALTH NATION</span><span>{t.footerSources}</span></footer>
  </main>;
}

function Home({ t, navigate, alerts, onOpenAssistant }: { t: Copy; navigate: (view: View) => void; alerts: AlertItem[] | null; onOpenAssistant: () => void }) {
  return <><section className="hero">
    <div className="hero-copy">
      <h1><span>{t.heroTitle}</span><span className="hero-title-accent">{t.heroTitleAccent}</span></h1>
      <p className="hero-subtitle">{t.heroSubtitle}</p>
      <div className="hero-action-card">
        <button className="hero-action" onClick={() => navigate("alerts")}>
          <span className="hero-action-icon" aria-hidden="true"><svg viewBox="0 0 24 24" width="26" height="26" fill="none" stroke="currentColor" strokeWidth="1.6" strokeLinecap="round" strokeLinejoin="round"><path d="M18 8a6 6 0 0 0-12 0c0 7-3 8-3 8h18s-3-1-3-8" /><path d="M13.7 20a2 2 0 0 1-3.4 0" /></svg></span>
          <span className="hero-action-text"><b>{t.viewAlerts}</b><small>{t.heroAlertsDesc}</small></span>
          <span className="hero-action-arrow" aria-hidden="true">→</span>
        </button>
        <button className="hero-action" onClick={() => navigate("pharmacies")}>
          <span className="hero-action-icon" aria-hidden="true"><svg viewBox="0 0 24 24" width="26" height="26" fill="none" stroke="currentColor" strokeWidth="1.6" strokeLinecap="round" strokeLinejoin="round"><path d="M10 3h4v7h7v4h-7v7h-4v-7H3v-4h7z" /></svg></span>
          <span className="hero-action-text"><b>{t.pharmaciesTitle}</b><small>{t.heroPharmaciesDesc}</small></span>
          <span className="hero-action-arrow" aria-hidden="true">→</span>
        </button>
        <button className="hero-action" onClick={onOpenAssistant}>
          <span className="hero-action-icon" aria-hidden="true"><svg viewBox="0 0 24 24" width="26" height="26" fill="none" stroke="currentColor" strokeWidth="1.6" strokeLinecap="round" strokeLinejoin="round"><path d="M21 11.5a8 8 0 0 1-8 8H7l-4 3v-6.2A8 8 0 0 1 8 3.5h5a8 8 0 0 1 8 8Z" /><circle cx="9" cy="11.5" r="1" fill="currentColor" stroke="none" /><circle cx="13" cy="11.5" r="1" fill="currentColor" stroke="none" /><circle cx="17" cy="11.5" r="1" fill="currentColor" stroke="none" /></svg></span>
          <span className="hero-action-text"><b>{t.talkAssistant}</b><small>{t.heroAssistantDesc}</small></span>
          <span className="hero-action-arrow" aria-hidden="true">→</span>
        </button>
      </div>
    </div>
    <div className="hero-visual">
      <div className="hero-art"><img src="/hero-citizen.png" alt="" /></div>
      <div className="hero-chat-mock" aria-hidden="true">
        <div className="hero-chat-head"><span><svg viewBox="0 0 24 24" width="18" height="18" fill="none" stroke="currentColor" strokeWidth="1.7" strokeLinecap="round" strokeLinejoin="round"><path d="M21 11.5a8 8 0 0 1-8 8H7l-4 3v-6.2A8 8 0 0 1 8 3.5h5a8 8 0 0 1 8 8Z" /></svg></span><b>{t.assistantTitle}</b></div>
        <p className="hero-chat-bubble">{t.suggestions[0]}</p>
      </div>
      <div className="hero-dots" aria-hidden="true" />
    </div>
  </section><section className="section intro"><div><p className="eyebrow">{t.featuredEyebrow}</p><h2>{t.featuredTitle}</h2></div><button className="outline" onClick={() => navigate("alerts")}>{t.allAlerts} →</button></section><AlertCards t={t} alerts={alerts} /><section className="section feature-strip"><div><span className="feature-icon">⌖</span><h3>{t.featureNearTitle}</h3><p>{t.featureNearText}</p></div><div><span className="feature-icon">✦</span><h3>{t.featureLanguageTitle}</h3><p>{t.featureLanguageText}</p></div><div><span className="feature-icon">◌</span><h3>{t.featureAssistantTitle}</h3><p>{t.featureAssistantText}</p></div></section></>;
}

function severityTone(severity: string) { return /crit|high|urgent|important/i.test(severity) ? "amber" : "blue"; }

function AlertCards({ t, alerts }: { t: Copy; alerts: AlertItem[] | null }) {
  if (!alerts || alerts.length === 0) {
    return <section className="alert-grid"><div className="no-results"><span>⌖</span><b>{t.alertsEmpty}</b><p>{t.alertsEmptyText}</p></div></section>;
  }
  return <section className="alert-grid">{alerts.map((alert) => <article className={`alert-card ${severityTone(alert.severity)}`} key={alert.alert_id}><span className="pill">{alert.severity}</span><p className="location">{alert.province_code}</p><h3>{alert.title}</h3><p>{alert.message}</p></article>)}</section>;
}

function Alerts({ t, language, alerts, token, zones, focusSignal }: { t: Copy; language: Language; alerts: AlertItem[] | null; token: string; zones: Zone[]; focusSignal: number }) {
  const extras = extraCopy[language];
  function scrollToForm() { document.getElementById("subscription-form")?.scrollIntoView({ behavior: "smooth", block: "start" }); }
  return (
    <section className="page">
      <p className="eyebrow">{t.publicInfo}</p>
      <h1>{t.alertsTitle}</h1>
      <p className="lead">{t.alertsLead}</p>
      <div className="alerts-toolbar"><button className="primary" type="button" onClick={scrollToForm}>{extras.subscribeCta}</button></div>
      {!alerts || alerts.length === 0
        ? <div className="no-results"><span>⌖</span><b>{t.alertsEmpty}</b><p>{t.alertsEmptyText}</p></div>
        : <div className="alert-list">{alerts.map((alert) => <article className={`list-card ${severityTone(alert.severity)}`} key={alert.alert_id}><div className="list-icon">!</div><div><span className="pill">{alert.severity}</span><p className="location">{alert.province_code}</p><h2>{alert.title}</h2><p>{alert.message}</p></div></article>)}</div>}
      <SubscriptionPanel language={language} token={token} zones={zones} focusSignal={focusSignal} />
    </section>
  );
}

let chimeContext: AudioContext | null = null;

// Short two-note chime played once the server confirms the subscription. The
// sound is decorative: if the browser blocks audio, the confirmation still shows.
function playConfirmationChime() {
  const Context = window.AudioContext;
  if (!Context) return;
  try {
    chimeContext ??= new Context();
    if (chimeContext.state === "suspended") void chimeContext.resume();
    const start = chimeContext.currentTime;
    [659.25, 880].forEach((frequency, index) => {
      const oscillator = chimeContext!.createOscillator();
      const gain = chimeContext!.createGain();
      const at = start + index * 0.13;
      oscillator.type = "sine";
      oscillator.frequency.setValueAtTime(frequency, at);
      gain.gain.setValueAtTime(0.0001, at);
      gain.gain.linearRampToValueAtTime(0.09, at + 0.02);
      gain.gain.exponentialRampToValueAtTime(0.0001, at + 0.6);
      oscillator.connect(gain).connect(chimeContext!.destination);
      oscillator.start(at);
      oscillator.stop(at + 0.65);
    });
  } catch {
    /* sound is optional */
  }
}

function SubscriptionPanel({ language, token, zones, focusSignal }: { language: Language; token: string; zones: Zone[]; focusSignal: number }) {
  const extras = extraCopy[language];
  const [zone, setZone] = useState("");
  const [lang, setLang] = useState<Language>(language);
  const [channel, setChannel] = useState<NewsletterChannel>("email");
  const [destination, setDestination] = useState("");
  const [unsubOpen, setUnsubOpen] = useState(false);
  const [busy, setBusy] = useState(false);
  const [errorText, setErrorText] = useState<string | null>(null);
  const [created, setCreated] = useState<{ status: string; zone: string; language: Language; channel: NewsletterChannel } | null>(null);
  const busyRef = useRef(false);
  const sectionRef = useRef<HTMLElement>(null);
  const zoneRef = useRef<HTMLSelectElement>(null);
  const unsubLinkRef = useRef<HTMLButtonElement>(null);

  function closeUnsub() {
    setUnsubOpen(false);
    // The card unmounts on the next render; hand the focus back to the link so
    // keyboard users are not dropped back at the top of the document.
    window.setTimeout(() => unsubLinkRef.current?.focus(), 0);
  }

  useEffect(() => { setLang(language); }, [language]);
  useEffect(() => {
    if (focusSignal <= 0) return;
    sectionRef.current?.scrollIntoView({ behavior: "smooth", block: "start" });
    zoneRef.current?.focus();
  }, [focusSignal]);

  // Only the two newsletter channels: e-mail and SMS.
  const channelOptions: { value: NewsletterChannel; label: string }[] = [
    { value: "email", label: extras.channelEmail },
    { value: "sms", label: extras.channelSms },
  ];

  // The status shown to the citizen always comes from the server response.
  const statusLabel = (status: string) =>
    status === "ACTIVE" ? extras.subscriptionActive
      : status === "PENDING_VERIFICATION" ? extras.subscriptionPending
        : status;

  async function onSubmit(event: FormEvent) {
    event.preventDefault();
    if (busyRef.current) return;
    setErrorText(null);
    if (!zone) { setErrorText(extras.zoneRequired); return; }
    const dest = destination.trim();
    if (channel === "email" && !/^[^@\s]+@[^@\s]+\.[^@\s]+$/.test(dest)) { setErrorText(extras.emailInvalid); return; }
    if (channel === "sms" && dest.replace(/\D/g, "").length < 6) { setErrorText(extras.coordinatesInvalid); return; }
    if (dest.length < 3 || dest.length > 255) { setErrorText(extras.coordinatesInvalid); return; }
    busyRef.current = true; setBusy(true);
    try {
      const response = await fetch("/api/v1/citizen/subscriptions", {
        method: "POST",
        headers: { "Content-Type": "application/json", "X-Citizen-Token": token },
        body: JSON.stringify({ language: lang, province_code: zone, channel, destination: dest }),
      });
      if (!response.ok) throw new Error("http");
      const data = await response.json();
      setCreated({ status: typeof data.status === "string" ? data.status : "", zone, language: lang, channel });
      setDestination("");
      playConfirmationChime();
    } catch {
      // The zone/language/channel choices stay in place so the citizen can retry.
      setErrorText(extras.subscriptionError);
    } finally {
      busyRef.current = false; setBusy(false);
    }
  }

  return (
    <div className="subscription-stack">
      <section className="sub-card" id="subscription-form" ref={sectionRef} aria-labelledby="sub-title">
        <div className="sub-head">
          <h2 id="sub-title">{extras.subscriptionTitle}</h2>
          <button
            ref={unsubLinkRef}
            type="button"
            className="sub-link"
            aria-expanded={unsubOpen}
            aria-controls="unsubscribe-form"
            onClick={() => setUnsubOpen((open) => !open)}
          >
            {extras.unsubscribeCta}
          </button>
        </div>
        <p className="sub-lead">{extras.subscriptionLead}</p>
        <form className="sub-form" onSubmit={onSubmit}>
          <fieldset className="sub-wide channel-fieldset">
            <legend>{extras.channelLead}</legend>
            <div className="channel-grid">
              {channelOptions.map((option) => (
                <label className={`channel-card${channel === option.value ? " selected" : ""}`} key={option.value}>
                  <input type="radio" name="channel" value={option.value} checked={channel === option.value} onChange={() => setChannel(option.value)} />
                  <span className="channel-dot" aria-hidden="true" />
                  <span>{option.label}</span>
                </label>
              ))}
            </div>
          </fieldset>
          <label>{extras.zone}
            <select ref={zoneRef} value={zone} onChange={(event) => setZone(event.target.value)}>
              <option value="">{extras.zonePlaceholder}</option>
              {zones.map((item) => <option value={item.code} key={item.code}>{item.names[lang] ?? item.names.fr ?? item.code}</option>)}
            </select>
            <small className="field-note">{extras.zoneDemoNote}</small>
          </label>
          <label>{extras.languageField}
            <select value={lang} onChange={(event) => setLang(event.target.value as Language)}>
              {(Object.keys(languageNames) as Language[]).map((code) => <option value={code} key={code}>{languageNames[code]}</option>)}
            </select>
          </label>
          <label>{channel === "email" ? extras.destinationEmailLabel : extras.destinationPhoneLabel}
            <input
              type={channel === "email" ? "email" : "tel"}
              inputMode={channel === "email" ? "email" : "tel"}
              autoComplete={channel === "email" ? "email" : "tel"}
              value={destination}
              onChange={(event) => setDestination(event.target.value)}
              placeholder={channel === "email" ? extras.destinationEmailPlaceholder : extras.destinationPhonePlaceholder}
            />
          </label>
          <p className="sub-hint sub-wide">{extras.contactNote}</p>
          <div className="sub-actions sub-wide">
            <button className="primary" type="submit" disabled={busy}>{busy ? extras.submitting : extras.receiveAlerts}</button>
          </div>
          {errorText && <p className="sub-error sub-wide" role="alert">{errorText}</p>}
          {created && (
            <div className="sub-confirm sub-wide" role="status">
              <b>{extras.subscriptionCreated}</b>
              <span>{statusLabel(created.status)}</span>
              <span>{zoneName(zones, created.zone, created.language)} · {languageNames[created.language]} · {channelLabel(created.channel, extras)}</span>
              <span>{extras.newsletterHint}</span>
            </div>
          )}
        </form>
      </section>

      {unsubOpen && <UnsubscribePanel language={language} zones={zones} onClose={closeUnsub} />}

    </div>
  );
}

function UnsubscribePanel({ language, zones, onClose }: { language: Language; zones: Zone[]; onClose: () => void }) {
  const extras = extraCopy[language];
  const [zone, setZone] = useState("");
  const [channel, setChannel] = useState<NewsletterChannel>("email");
  const [contact, setContact] = useState("");
  const [step, setStep] = useState<"request" | "confirm" | "done">("request");
  const [requestId, setRequestId] = useState<string | null>(null);
  const [demoCode, setDemoCode] = useState<string | null>(null);
  const [code, setCode] = useState("");
  const [busy, setBusy] = useState(false);
  const [errorText, setErrorText] = useState<string | null>(null);
  const [result, setResult] = useState<{ cancelled: number; zone: string; channel: NewsletterChannel } | null>(null);
  const busyRef = useRef(false);
  const zoneRef = useRef<HTMLSelectElement>(null);
  const sectionRef = useRef<HTMLElement>(null);
  const confirmationRef = useRef<HTMLDivElement>(null);

  // Opening the journey must land on the form, not merely render it below the
  // signup card: scroll to it, then focus the first field.
  useEffect(() => {
    const section = sectionRef.current;
    if (!section) return;
    const top = Math.max(0, section.getBoundingClientRect().top + window.scrollY - 12);
    window.scrollTo({ top, behavior: "smooth" });
    // Smooth scrolling is skipped in background tabs and under reduced motion;
    // make sure the form is really on screen in that case.
    const fallback = window.setTimeout(() => {
      if (Math.abs(window.scrollY - top) > 8) window.scrollTo({ top, behavior: "auto" });
    }, 350);
    zoneRef.current?.focus({ preventScroll: true });
    return () => window.clearTimeout(fallback);
  }, []);

  useEffect(() => {
    if (step === "done") confirmationRef.current?.focus();
  }, [step]);

  const channelOptions: { value: NewsletterChannel; label: string }[] = [
    { value: "email", label: extras.channelEmail },
    { value: "sms", label: extras.channelSms },
  ];

  function validateContact(): boolean {
    setErrorText(null);
    if (!zone) { setErrorText(extras.zoneRequired); return false; }
    const value = contact.trim();
    if (channel === "email" && !/^[^@\s]+@[^@\s]+\.[^@\s]+$/.test(value)) { setErrorText(extras.emailInvalid); return false; }
    if (channel === "sms" && value.replace(/\D/g, "").length < 6) { setErrorText(extras.coordinatesInvalid); return false; }
    if (value.length < 3 || value.length > 255) { setErrorText(extras.coordinatesInvalid); return false; }
    return true;
  }

  async function onRequest(event: FormEvent) {
    event.preventDefault();
    if (busyRef.current || !validateContact()) return;
    busyRef.current = true; setBusy(true);
    try {
      const response = await fetch("/api/v1/citizen/subscriptions/unsubscribe", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ province_code: zone, channel, destination: contact.trim() }),
      });
      if (!response.ok) throw new Error("http");
      const data = await response.json();
      setRequestId(typeof data.request_id === "string" ? data.request_id : null);
      setDemoCode(typeof data.demo_code === "string" ? data.demo_code : null);
      setCode("");
      setStep("confirm");
    } catch {
      setErrorText(extras.unsubscribeError);
    } finally {
      busyRef.current = false; setBusy(false);
    }
  }

  async function onConfirm(event: FormEvent) {
    event.preventDefault();
    if (busyRef.current) return;
    setErrorText(null);
    if (!requestId || code.trim().length < 4) { setErrorText(extras.unsubscribeBadCode); return; }
    busyRef.current = true; setBusy(true);
    try {
      const response = await fetch("/api/v1/citizen/subscriptions/unsubscribe/confirm", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ request_id: requestId, code: code.trim() }),
      });
      if (response.status === 400) { setErrorText(extras.unsubscribeBadCode); return; }
      if (!response.ok) throw new Error("http");
      const data = await response.json();
      setResult({
        cancelled: typeof data.cancelled === "number" ? data.cancelled : 0,
        zone: typeof data.province_code === "string" ? data.province_code : zone,
        channel: data.channel === "sms" ? "sms" : "email",
      });
      setStep("done");
      playConfirmationChime();
    } catch {
      setErrorText(extras.unsubscribeError);
    } finally {
      busyRef.current = false; setBusy(false);
    }
  }

  function restart() {
    setStep("request"); setRequestId(null); setDemoCode(null); setCode(""); setErrorText(null); setResult(null);
    window.setTimeout(() => zoneRef.current?.focus(), 0);
  }

  return (
    <section ref={sectionRef} className="sub-card unsub-card" id="unsubscribe-form" aria-labelledby="unsub-title">
      <h2 id="unsub-title">{extras.unsubscribeTitle}</h2>
      <p className="sub-lead">{extras.unsubscribeLead}</p>

      {step === "request" && (
        <form className="sub-form" onSubmit={onRequest}>
          <fieldset className="sub-wide channel-fieldset">
            <legend>{extras.channelLead}</legend>
            <div className="channel-grid">
              {channelOptions.map((option) => (
                <label className={`channel-card${channel === option.value ? " selected" : ""}`} key={option.value}>
                  <input type="radio" name="unsub-channel" value={option.value} checked={channel === option.value} onChange={() => setChannel(option.value)} />
                  <span className="channel-dot" aria-hidden="true" />
                  <span>{option.label}</span>
                </label>
              ))}
            </div>
          </fieldset>
          <label>{extras.zone}
            <select ref={zoneRef} value={zone} onChange={(event) => setZone(event.target.value)}>
              <option value="">{extras.zonePlaceholder}</option>
              {zones.map((item) => <option value={item.code} key={item.code}>{item.names[language] ?? item.names.fr ?? item.code}</option>)}
            </select>
          </label>
          <label>{channel === "email" ? extras.destinationEmailLabel : extras.destinationPhoneLabel}
            <input
              type={channel === "email" ? "email" : "tel"}
              inputMode={channel === "email" ? "email" : "tel"}
              autoComplete={channel === "email" ? "email" : "tel"}
              value={contact}
              onChange={(event) => setContact(event.target.value)}
              placeholder={channel === "email" ? extras.destinationEmailPlaceholder : extras.destinationPhonePlaceholder}
            />
          </label>
          <p className="sub-hint sub-wide">{extras.contactNote}</p>
          <div className="sub-actions sub-wide">
            <button className="sub-secondary" type="button" onClick={onClose}>{extras.unsubscribeClose}</button>
            <button className="primary" type="submit" disabled={busy}>{busy ? extras.unsubscribeSending : extras.unsubscribeSend}</button>
          </div>
          {errorText && <p className="sub-error sub-wide" role="alert">{errorText}</p>}
        </form>
      )}

      {step === "confirm" && (
        <form className="sub-form" onSubmit={onConfirm}>
          <p className="sub-hint sub-wide">
            {fill(extras.unsubscribeCodeLead, { channel: channel === "sms" ? extras.channelSmsShort : extras.channelEmailShort, zone: zoneName(zones, zone, language) })}
          </p>
          {demoCode && <p className="unsub-demo sub-wide" role="note">{fill(extras.unsubscribeSimulated, { code: demoCode })}</p>}
          <label>{extras.unsubscribeCodeLabel}
            <input
              value={code}
              onChange={(event) => setCode(event.target.value.replace(/\D/g, "").slice(0, 6))}
              inputMode="numeric"
              autoComplete="one-time-code"
              maxLength={6}
              placeholder={extras.unsubscribeCodePlaceholder}
              autoFocus
            />
          </label>
          <div className="sub-actions sub-wide">
            <button className="sub-secondary" type="button" onClick={restart} disabled={busy}>{extras.unsubscribeBack}</button>
            <button className="primary" type="submit" disabled={busy}>{busy ? extras.unsubscribeConfirming : extras.unsubscribeConfirmCta}</button>
          </div>
          {errorText && <p className="sub-error sub-wide" role="alert">{errorText}</p>}
        </form>
      )}

      {step === "done" && result && (
        <div className="sub-confirm sub-wide" role="status" tabIndex={-1} ref={confirmationRef}>
          <b>
            {result.cancelled > 0
              ? fill(extras.unsubscribeCancelled, {
                  zone: zoneName(zones, result.zone, language),
                  channel: result.channel === "sms" ? extras.channelSmsShort : extras.channelEmailShort,
                })
              : extras.unsubscribeNothing}
          </b>
          <span>{extras.unsubscribeAftercare}</span>
          <div className="sub-actions">
            <button className="sub-secondary" type="button" onClick={restart}>{extras.unsubscribeBack}</button>
            <button className="sub-secondary" type="button" onClick={onClose}>{extras.unsubscribeClose}</button>
          </div>
        </div>
      )}
    </section>
  );
}

function Pharmacies({ t }: { t: Copy }) {
  const [query, setQuery] = useState(""); const [city, setCity] = useState(t.allCities); const [medicine, setMedicine] = useState(t.allMedicines); const [openOnly, setOpenOnly] = useState(false); const [selectedId, setSelectedId] = useState(pharmacyData[0].id);
  useEffect(() => { setCity(t.allCities); setMedicine(t.allMedicines); }, [t]);
  const pharmacies = pharmacyData.filter((pharmacy) => { const search = query.toLowerCase(); return (!search || `${pharmacy.name} ${pharmacy.city} ${pharmacy.area}`.toLowerCase().includes(search)) && (city === t.allCities || pharmacy.city === city) && (medicine === t.allMedicines || pharmacy.medicines.includes(medicine)) && (!openOnly || pharmacy.open); });
  const selected = pharmacyData.find((pharmacy) => pharmacy.id === selectedId) ?? pharmacies[0];
  return <section className="map-page"><div className="map-heading"><div><p className="eyebrow">{t.orientation}</p><h1>{t.pharmaciesTitle}</h1><p>{t.pharmaciesLead}</p></div><span className="demo-badge">{t.demoData}</span></div><div className="map-search"><span className="search-icon">⌕</span><input value={query} onChange={(event) => setQuery(event.target.value)} placeholder={t.searchPlaceholder} /><span className="search-divider" /><select value={city} onChange={(event) => setCity(event.target.value)}><option>{t.allCities}</option><option>Tétouan</option><option>Martil</option><option>M'diq</option></select><select value={medicine} onChange={(event) => setMedicine(event.target.value)}><option>{t.allMedicines}</option><option>Paracétamol</option><option>Amoxicilline</option><option>Insuline</option><option>Vitamine D</option></select><button className={openOnly ? "filter-toggle selected" : "filter-toggle"} onClick={() => setOpenOnly(!openOnly)}>{t.openNow}</button></div><div className="map-layout"><aside className="pharmacy-results"><div className="results-header"><b>{pharmacies.length} {t.results}</b><span>{t.sortDistance}</span></div>{pharmacies.map((pharmacy) => <button className={selected?.id === pharmacy.id ? "pharmacy-result selected" : "pharmacy-result"} key={pharmacy.id} onClick={() => setSelectedId(pharmacy.id)}><div className="pharmacy-photo">✚</div><div className="pharmacy-content"><div className="result-top"><b>{pharmacy.name}</b><span>{pharmacy.distance}</span></div><p>{pharmacy.area}, {pharmacy.city}</p><span className={pharmacy.open ? "open-status" : "closed-status"}>{pharmacy.open ? t.open : t.closed}</span><small>{pharmacy.medicines.slice(0, 2).join(" · ")}</small></div></button>)}{pharmacies.length === 0 && <div className="no-results"><span>⌖</span><b>{t.noResultsTitle}</b><p>{t.noResultsText}</p></div>}</aside><PharmacyMap pharmacies={pharmacies} selectedId={selected?.id} onSelect={setSelectedId} openLabel={t.open} closedLabel={t.closed} /><div className="map-visual" aria-hidden="true"><div className="map-grid-lines" /></div></div></section>;
}

function renderInline(text: string): ReactNode[] {
  return text.split(/(\*\*[^*]+\*\*|__[^_]+__)/g).filter(Boolean).map((part, index) =>
    part.startsWith("**") || part.startsWith("__") ? <b key={index}>{part.slice(2, -2)}</b> : <Fragment key={index}>{part}</Fragment>
  );
}

function renderMessage(text: string): ReactNode {
  const lines = text.split("\n").map((line) => line.trim()).filter(Boolean);
  const blocks: ReactNode[] = [];
  let bullets: string[] = [];
  let numbered: string[] = [];
  const flush = (key: number) => {
    if (bullets.length) {
      blocks.push(<ul key={`ul-${key}`}>{bullets.map((item, index) => <li key={index}>{renderInline(item)}</li>)}</ul>);
      bullets = [];
    }
    if (numbered.length) {
      blocks.push(<ol key={`ol-${key}`}>{numbered.map((item, index) => <li key={index}>{renderInline(item)}</li>)}</ol>);
      numbered = [];
    }
  };
  lines.forEach((line, index) => {
    const bullet = line.match(/^[-*•]\s+(.*)$/);
    if (bullet) { bullets.push(bullet[1]); return; }
    const ordered = line.match(/^\d{1,2}[.)]\s+(.*)$/);
    if (ordered) { numbered.push(ordered[1]); return; }
    flush(index);
    const heading = line.match(/^#{1,6}\s+(.*)$/);
    if (heading) { blocks.push(<p className="message-heading" key={index}>{renderInline(heading[1])}</p>); return; }
    blocks.push(<p key={index}>{renderInline(line)}</p>);
  });
  flush(lines.length);
  return blocks;
}

function actionLabel(action: string, extras: ExtraCopy): string {
  if (action === "open_subscriptions") return extras.openSubscriptions;
  if (action === "open_pharmacies") return extras.openPharmacies;
  return extras.openAlerts;
}

// The four mini-clicks under a reply re-ask the question that produced it in
// another language. The backend rebuilds the answer from the validated sheets
// of that language, so nothing is machine-translated without a source.
const TRANSLATE_TARGETS: { key: TranslateTarget; label: string }[] = [
  { key: "fr", label: "FR" },
  { key: "ar", label: "العربية" },
  { key: "darija", label: "الدارجة" },
  { key: "zgh", label: "ⵜⴰⵎⴰⵣⵉⵖⵜ" },
];
const TRANSLATE_INSTRUCTIONS: Record<TranslateTarget, string> = {
  fr: "Réponds en français.",
  ar: "Réponds en arabe.",
  darija: "Réponds en darija en lettres arabes.",
  zgh: "Réponds en amazigh.",
};

// Text-to-speech runs entirely in the browser: the reply never leaves the
// page. Only variants with a matching system voice are offered; darija written
// in Latin letters and Tamazight are hidden because a French/Arabic voice would
// read them wrongly, which is worse than no audio at all.
function speechLocale(language: string | null | undefined): string | null {
  switch (language) {
    case "fr": return "fr-FR";
    case "ar": return "ar-SA";
    case "darija": return "ar-MA";
    default: return null;
  }
}

function pickVoice(voices: SpeechSynthesisVoice[], locale: string): SpeechSynthesisVoice | null {
  const exact = voices.find((voice) => voice.lang.toLowerCase() === locale.toLowerCase());
  if (exact) return exact;
  const prefix = locale.slice(0, 2).toLowerCase();
  return voices.find((voice) => voice.lang.toLowerCase().startsWith(prefix)) ?? null;
}

// Markdown markers are read aloud as noise ("étoile étoile"), so the utterance
// uses the plain text while the bubble keeps its formatting.
function spokenText(text: string): string {
  return text
    .replace(/^\s*#{1,6}\s+/gm, "")
    .replace(/^\s*[-*•]\s+/gm, "")
    .replace(/^\s*\d{1,2}[.)]\s+/gm, "")
    .replace(/\*\*|__/g, "")
    .trim();
}

function AssistantWidget({ open, setOpen, t, extras, message, setMessage, messages, loading, error, clear, submit, onEdit, onRetry, canRetry, onAction, onQuickReply, onTranslate, translatingId }: { open: boolean; setOpen: (value: boolean) => void; t: Copy; extras: ExtraCopy; message: string; setMessage: (value: string) => void; messages: ChatMessage[]; loading: boolean; error: string | null; clear: () => void; submit: (event: FormEvent) => void; onEdit: (entryId: number, question: string) => Promise<boolean>; onRetry: () => void; canRetry: boolean; onAction: (action: string) => void; onQuickReply: (text: string) => void; onTranslate: (entryId: number, target: TranslateTarget) => void; translatingId: number | null }) {
  const [expanded, setExpanded] = useState(false);
  const [editingId, setEditingId] = useState<number | null>(null);
  const [editDraft, setEditDraft] = useState("");
  const [voices, setVoices] = useState<SpeechSynthesisVoice[]>([]);
  const [speakingId, setSpeakingId] = useState<number | null>(null);
  const threadRef = useRef<HTMLDivElement>(null);
  const inputRef = useRef<HTMLTextAreaElement>(null);
  const editRef = useRef<HTMLTextAreaElement>(null);
  // Chrome populates the voice list asynchronously, so the list is read once
  // and again on every "voiceschanged" event.
  useEffect(() => {
    if (typeof window === "undefined" || !("speechSynthesis" in window)) return;
    const load = () => setVoices(window.speechSynthesis.getVoices());
    load();
    window.speechSynthesis.addEventListener("voiceschanged", load);
    return () => {
      window.speechSynthesis.removeEventListener("voiceschanged", load);
      window.speechSynthesis.cancel();
    };
  }, []);
  useEffect(() => {
    if (!open) return;
    const thread = threadRef.current;
    if (thread) thread.scrollTop = thread.scrollHeight;
  }, [messages, loading, open]);
  useEffect(() => { if (open) inputRef.current?.focus(); }, [open]);
  useEffect(() => {
    const node = inputRef.current;
    if (!node) return;
    node.style.height = "auto";
    node.style.height = `${Math.min(node.scrollHeight, 150)}px`;
  }, [message, open]);
  useEffect(() => { if (editingId !== null) editRef.current?.focus(); }, [editingId]);
  const steps = [t.stepQuestion, t.stepSearch, t.stepAnswer];
  // Quick replies belong to the pending turn only: an older assistant message
  // keeps its stored pending flag after the citizen has already answered it.
  const lastId = messages[messages.length - 1]?.id;

  function stopEdit() { setEditingId(null); setEditDraft(""); }

  function toggleSpeak(entry: ChatMessage) {
    if (typeof window === "undefined" || !("speechSynthesis" in window)) return;
    const synth = window.speechSynthesis;
    if (speakingId === entry.id) { synth.cancel(); setSpeakingId(null); return; }
    const locale = speechLocale(entry.language);
    if (!locale) return;
    const voice = pickVoice(synth.getVoices(), locale);
    if (!voice) return;
    synth.cancel();
    const utterance = new SpeechSynthesisUtterance(spokenText(entry.text));
    utterance.voice = voice;
    utterance.lang = voice.lang || locale;
    const stop = () => setSpeakingId((current) => (current === entry.id ? null : current));
    utterance.onend = stop;
    utterance.onerror = stop;
    setSpeakingId(entry.id);
    synth.speak(utterance);
  }
  async function resend(entryId: number) {
    const ok = await onEdit(entryId, editDraft);
    if (ok) stopEdit();
  }

  return (
    <div className="assistant-widget">
      {open && (
        <section className={expanded ? "assistant-panel expanded" : "assistant-panel"} aria-label={t.assistantTitle}>
          <header className="assistant-panel-header">
            <div className="assistant-identity">
              <span className="status-dot" aria-hidden="true" />
              <div>
                <span className="assistant-status">{t.assistantOnline}</span>
                <h2>{t.assistantTitle}</h2>
              </div>
            </div>
            <div className="assistant-panel-actions">
              <button type="button" className="clear-assistant" onClick={clear} aria-label={t.clearConversation} title={t.clearConversation}>⌫</button>
              <button type="button" className="expand-assistant" onClick={() => setExpanded(!expanded)} aria-label={expanded ? extras.restoreAssistant : extras.expandAssistant} title={expanded ? extras.restoreAssistant : extras.expandAssistant}>{expanded ? "⤡" : "⤢"}</button>
              <button type="button" className="close-assistant" onClick={() => setOpen(false)} aria-label={extras.closeAssistant} title={extras.closeAssistant}>×</button>
            </div>
          </header>
          <div className="assistant-thread" ref={threadRef} aria-live="polite">
            <div className="chat-welcome">
              <span className="avatar" aria-hidden="true">✦</span>
              <div><b>{t.assistantGreeting}</b><p>{t.assistantHelp}</p></div>
            </div>
            {messages.length === 0 && (
              <div className="chat-suggestions">
                {t.suggestions.map((suggestion) => <button type="button" key={suggestion} onClick={() => onQuickReply(suggestion)}>{suggestion}</button>)}
              </div>
            )}
            {messages.map((entry) => {
              const editing = editingId === entry.id;
              const speech = entry.role === "assistant" ? speechLocale(entry.language) : null;
              const voice = speech ? pickVoice(voices, speech) : null;
              const speakTitle = voice
                ? (speakingId === entry.id ? extras.stopListening : extras.listen)
                : extras.voiceUnavailable;
              return (
                <div className={`chat-message ${entry.role}`} key={entry.id}>
                  {entry.role === "user" && editing ? (
                    <div className="message-edit">
                      <textarea
                        ref={editRef}
                        value={editDraft}
                        onChange={(event) => setEditDraft(event.target.value)}
                        onKeyDown={(event) => {
                          if (event.key === "Enter" && !event.shiftKey && !event.nativeEvent.isComposing) { event.preventDefault(); void resend(entry.id); }
                          if (event.key === "Escape") stopEdit();
                        }}
                        rows={2}
                        aria-label={t.editLabel}
                      />
                      <div className="message-edit-actions">
                        <button type="button" className="message-action" onClick={stopEdit}>{t.cancelEdit}</button>
                        <button type="button" className="message-action resend" disabled={loading || !editDraft.trim()} onClick={() => void resend(entry.id)}>{t.resendEdit}</button>
                      </div>
                    </div>
                  ) : (
                    <div className="message-body">{renderMessage(entry.text)}</div>
                  )}
                  {entry.role === "assistant" && entry.action && entry.pending !== "alerts_choice" && (
                    <button type="button" className="chat-subscriptions" onClick={() => onAction(entry.action!)}>{actionLabel(entry.action, extras)}</button>
                  )}
                  {entry.role === "assistant" && entry.id === lastId && entry.pending !== "alerts_choice" && (entry.suggestions?.length ?? 0) > 0 && (
                    <div className="chat-follow-ups">
                      {entry.suggestions!.map((suggestion) => (
                        <button type="button" key={suggestion} disabled={loading} onClick={() => onQuickReply(suggestion)}>{suggestion}</button>
                      ))}
                    </div>
                  )}
                  {entry.role === "assistant" && entry.pending === "alerts_choice" && entry.id === lastId && (
                    <div className="chat-quick-replies">
                      <button type="button" disabled={loading} onClick={() => onQuickReply(extras.choiceConsult)}>{extras.choiceConsult}</button>
                      <button type="button" disabled={loading} onClick={() => onQuickReply(extras.choiceSubscribe)}>{extras.choiceSubscribe}</button>
                      <button type="button" disabled={loading} onClick={() => onQuickReply(extras.choiceBoth)}>{extras.choiceBoth}</button>
                    </div>
                  )}
                  {entry.role === "assistant" && entry.question && (
                    <div className="chat-translate" role="group" aria-label={extras.translateLabel}>
                      {TRANSLATE_TARGETS.map((target) => (
                        <button type="button" key={target.key} disabled={loading || translatingId !== null} title={`${extras.translateLabel} — ${target.label}`} onClick={() => onTranslate(entry.id, target.key)}>{target.label}</button>
                      ))}
                      {translatingId === entry.id && <span className="chat-translate-busy" role="status">{extras.translating}</span>}
                    </div>
                  )}
                  {!editing && (
                    <div className="message-actions">
                      <button type="button" className="message-action" onClick={() => { navigator.clipboard?.writeText(entry.text).catch(() => {}); }} aria-label={t.copyMessage} title={t.copyMessage}>⧉</button>
                      {entry.role === "assistant" && speech && (
                        <button type="button" className="message-action" disabled={!voice} onClick={() => toggleSpeak(entry)} aria-label={speakTitle} title={speakTitle}>{speakingId === entry.id ? "⏹" : "🔊"}</button>
                      )}
                      {entry.role === "user" && <button type="button" className="message-action" onClick={() => { setEditingId(entry.id); setEditDraft(entry.text); }} aria-label={t.editLabel} title={t.editLabel}>✎</button>}
                    </div>
                  )}
                </div>
              );
            })}
            {loading && (
              <div className="chat-analysis" role="status" aria-live="polite">
                <p className="chat-thinking">{extras.assistantThinking}</p>
                <ol>{steps.map((step, index) => <li key={step} style={{ animationDelay: `${index * 0.8}s` }}>{step}</li>)}</ol>
                <span className="analysis-bar" aria-hidden="true" />
              </div>
            )}
            {error && (
              <div className="chat-error" role="alert">
                <span>{error}</span>
                {canRetry && <button type="button" className="chat-retry" onClick={onRetry}>{extras.retry}</button>}
              </div>
            )}
          </div>
          <form className="assistant-form" onSubmit={submit}>
            <textarea ref={inputRef} value={message} onChange={(event) => setMessage(event.target.value)} onKeyDown={(event) => { if (event.key === "Enter" && !event.shiftKey && !event.nativeEvent.isComposing) { event.preventDefault(); event.currentTarget.form?.requestSubmit(); } }} placeholder={t.assistantPlaceholder} rows={1} />
            <div className="chat-footer">
              <span>{t.assistantDisclaimer}</span>
              <button className="primary" disabled={loading || !message.trim()}>{loading ? "…" : t.send}</button>
            </div>
          </form>
        </section>
      )}
      <button className={open ? "assistant-fab open" : "assistant-fab"} onClick={() => setOpen(!open)} aria-label={open ? t.assistantTitle : t.help}>
        <span aria-hidden="true">{open ? "×" : "✦"}</span>
        {!open && <b>{t.help}</b>}
      </button>
    </div>
  );
}

