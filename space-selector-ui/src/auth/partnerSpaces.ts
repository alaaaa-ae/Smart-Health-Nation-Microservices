/**
 * Other groups' frontends, shown to the roles they serve. These are PURE LINKS: the selector never
 * gives them its token or session (no postMessage, no URL parameter, no shared storage). Each of
 * those frontends logs in with its own OAuth2 client; while the user's session with ms-identite-ins
 * is still open, that login does not ask for the code again.
 *
 * Kept apart from ROLE_TO_SPACE (the G1 spaces, which do get the session hand-off), so nothing here
 * can change how the G1 spaces behave.
 *
 * Addresses: the shared deployment plan (the return URLs registered for each group's login client),
 * overridable at build time with the VITE_*_URL variables below.
 */
export interface PartnerSpace {
  title: string;
  category: string;
  description: string;
  url: string;
}

const env = import.meta.env;

/** Only plain http(s) addresses become links; anything else (typo, javascript:, …) is dropped. */
function safeUrl(value: string | undefined, fallback: string): string | null {
  try {
    const url = new URL(value?.trim() || fallback);
    return url.protocol === "http:" || url.protocol === "https:" ? url.href : null;
  } catch {
    return null;
  }
}

const PHARMACY_SENTINEL = safeUrl(env.VITE_PHARMACY_SENTINEL_URL, "http://172.16.1.222:5173/");
const SUPERVISION = safeUrl(env.VITE_SUPERVISION_URL, "http://172.16.1.223:5175/");
const MACERT_SOC = safeUrl(env.VITE_MACERT_SOC_URL, "http://172.16.1.224:5176/");
const MDP_PORTAL = safeUrl(env.VITE_MDP_PORTAL_URL, "http://172.16.1.224:5174/");
const G5_PORTAL = safeUrl(env.VITE_G5_PORTAL_URL, "http://172.16.1.225:8013/");

function partner(url: string | null, space: Omit<PartnerSpace, "url">): PartnerSpace | null {
  return url ? { ...space, url } : null;
}

const pharmacySentinel = partner(PHARMACY_SENTINEL, {
  title: "Pharmacy Sentinel",
  category: "Pharmacie",
  description: "Dispensation et suivi des officines.",
});
const supervision = partner(SUPERVISION, {
  title: "Supervision de la plateforme",
  category: "Administration",
  description: "Tableau de bord de supervision des services.",
});
const macertSoc = partner(MACERT_SOC, {
  title: "MaCERT SOC",
  category: "Cybersécurité",
  description: "Signalement et traitement des incidents de sécurité.",
});
const mdpPortal = partner(MDP_PORTAL, {
  title: "Mon dossier médical",
  category: "Espace patient",
  description: "Consultez votre dossier médical partagé.",
});
const g5Portal = partner(G5_PORTAL, {
  title: "Portail hospitalier",
  category: "Établissement de santé",
  description: "Sortie du patient, compte rendu et échange de données.",
});

export const ROLE_TO_PARTNER_SPACES: Record<string, (PartnerSpace | null)[]> = {
  PHARMACIEN: [pharmacySentinel],
  ADMIN_PHARMACIE: [pharmacySentinel],
  SUPER_ADMIN: [supervision],
  ANALYSTE_CERT: [macertSoc],
  AGENT_AGENCE: [macertSoc],
  DECLARANT_HOPITAL: [macertSoc],
  PATIENT: [mdpPortal],
  MEDECIN: [g5Portal],
  RECEPTIONNISTE: [g5Portal],
};

/** The other groups' frontends these roles open, each once. */
export function getPartnerSpaces(roles: string[]): PartnerSpace[] {
  const byUrl = new Map<string, PartnerSpace>();
  for (const role of roles) {
    for (const space of ROLE_TO_PARTNER_SPACES[role] ?? []) {
      if (space) byUrl.set(space.url, space);
    }
  }
  return [...byUrl.values()];
}
