/**
 * Conversion des réponses de S3 vers les types des écrans (src/api.ts).
 *
 * S3 ne conserve que des uid (minimisation, D23) : les noms affichés sont résolus avec la liste des
 * analystes (GET /analystes) et le compte connecté ; à défaut, « uid 1234 » est affiché.
 */
import type {
  Audit,
  DecisionS2Recue,
  EntreeHistorique,
  Evenement,
  Incident,
  Message,
  NotificationM2,
  PieceJointe,
  Recommandation,
  Referent,
  SourceAdmin,
} from "../api";
import type { StatutM2 } from "../domain";

export type Nommer = (uid?: string | null) => string | undefined;

/** Résumé renvoyé par GET /incidents (liste paginée). */
export type IncidentResumeApi = {
  numero: string;
  type: Incident["type"];
  titre: string;
  gravite: Incident["gravite"];
  statut: Incident["statut"];
  etablissement_id: string | null;
  origine: Incident["origine"];
  date_declaration: string;
  echeance_qualification: string;
  en_retard: boolean;
  analyste: string | null;
  notification_m2: StatutM2;
};

type NotificationM2Api = {
  statut: StatutM2;
  tentatives: number;
  reference_s2?: string | null;
  derniere_tentative?: string | null;
  classe_risque?: NotificationM2["classe_risque"];
};

type RecommandationApi = Omit<Recommandation, "groupe" | "service" | "etablissement_id" | "commentaire" | "confirme_par" | "confirme_le" | "contexte"> & {
  groupe: Recommandation["groupe"] | null;
  service: string | null;
  etablissement_id: string | null;
  contexte: string | null;
  commentaire: string | null;
  confirme_par: string | null;
  confirme_le: string | null;
  en_retard?: boolean;
};

/** Détail renvoyé par GET /incidents/{numero} (champs réservés au CERT absents ou null pour le RSSI). */
export type IncidentDetailApi = Omit<IncidentResumeApi, "notification_m2" | "analyste"> & {
  description: string;
  gravite_estimee: Incident["gravite"];
  declarant: string | null;
  date_detection: string;
  date_qualification: string | null;
  analyste: string | null;
  ia_id: string | null;
  certificat_id: string | null;
  perimetre: string | null;
  compte_uid: string | null;
  cible: string | null;
  justification: string | null;
  evenements: string[] | null;
  notification_m2: NotificationM2Api | null;
  decisions_s2: (DecisionS2Recue & { recue_le?: string })[] | null;
  historique: (EntreeHistorique & { automatique: boolean; interne: boolean })[] | null;
  messages: { auteur: string; role: Message["role"]; contenu: string; date: string }[] | null;
  audits: (Omit<Audit, "lance_par"> & { lance_par: string })[] | null;
  pieces_jointes: (Omit<PieceJointe, "ajoutee_par"> & { ajoutee_par: string; type_contenu: string })[] | null;
  recommandations: RecommandationApi[] | null;
  cloture: (Incident["cloture"] & { date_cloture: string }) | null;
};

export type EvenementApi = Omit<Evenement, "references"> & { references: string[] | null; statut_incident?: string };

export type ReferentApi = { uid: string; nom: string | null; groupe: Referent["groupe"]; service: string; suppleant: boolean };

export type SourceApi = SourceAdmin & { types_autorises?: string[] };

const sansNull = <T,>(v: T | null | undefined): T | undefined => (v === null ? undefined : v);

const nomOu = (nommer: Nommer, uid?: string | null) => (uid ? (nommer(uid) ?? `uid ${uid}`) : undefined);

/** Incident de la liste : les tableaux restent vides jusqu'à la lecture du détail. */
export function depuisResume(r: IncidentResumeApi, nommer: Nommer, precedent?: Incident): Incident {
  const base: Incident = precedent ?? {
    numero: r.numero,
    type: r.type,
    titre: r.titre,
    description: "",
    gravite: r.gravite,
    gravite_estimee: r.gravite,
    statut: r.statut,
    etablissement_id: r.etablissement_id,
    origine: r.origine,
    date_detection: r.date_declaration,
    date_declaration: r.date_declaration,
    echeance_qualification: r.echeance_qualification,
    evenements: [],
    notification_m2: { statut: r.notification_m2, tentatives: 0 },
    decisions_s2: [],
    historique: [],
    messages: [],
    audits: [],
    pieces_jointes: [],
  };
  return {
    ...base,
    type: r.type,
    titre: r.titre,
    gravite: r.gravite,
    statut: r.statut,
    etablissement_id: r.etablissement_id,
    echeance_qualification: r.echeance_qualification,
    analyste: nomOu(nommer, r.analyste),
    notification_m2: { ...base.notification_m2, statut: r.notification_m2 ?? base.notification_m2.statut },
  };
}

export function depuisRecommandation(r: RecommandationApi, nommer: Nommer): Recommandation {
  return {
    id: r.id,
    incident_numero: r.incident_numero,
    gravite: r.gravite,
    destinataire_type: r.destinataire_type,
    groupe: sansNull(r.groupe),
    service: sansNull(r.service),
    etablissement_id: sansNull(r.etablissement_id),
    action: r.action,
    contexte: r.contexte ?? "",
    echeance: r.echeance,
    statut: r.statut,
    cree_le: r.cree_le,
    cree_par: nomOu(nommer, r.cree_par) ?? "maCERT-Santé",
    commentaire: sansNull(r.commentaire),
    confirme_par: nomOu(nommer, r.confirme_par),
    confirme_le: sansNull(r.confirme_le),
  };
}

export function depuisDetail(d: IncidentDetailApi, nommer: Nommer): { incident: Incident; recommandations: Recommandation[] } {
  const m2 = d.notification_m2;
  const incident: Incident = {
    numero: d.numero,
    type: d.type,
    titre: d.titre,
    description: d.description,
    gravite: d.gravite,
    gravite_estimee: d.gravite_estimee,
    statut: d.statut,
    etablissement_id: d.etablissement_id,
    origine: d.origine,
    declarant: nomOu(nommer, d.declarant),
    date_detection: d.date_detection,
    date_declaration: d.date_declaration,
    echeance_qualification: d.echeance_qualification,
    date_qualification: sansNull(d.date_qualification),
    analyste: nomOu(nommer, d.analyste),
    ia_id: sansNull(d.ia_id),
    certificat_id: sansNull(d.certificat_id),
    perimetre: sansNull(d.perimetre),
    compte_uid: sansNull(d.compte_uid),
    cible: sansNull(d.cible),
    justification: sansNull(d.justification),
    evenements: d.evenements ?? [],
    notification_m2: m2
      ? {
          statut: m2.statut,
          tentatives: m2.tentatives,
          reference_s2: sansNull(m2.reference_s2),
          derniere_tentative: sansNull(m2.derniere_tentative),
          classe_risque: m2.classe_risque ?? null,
        }
      : { statut: "NON_APPLICABLE", tentatives: 0 },
    decisions_s2: [...(d.decisions_s2 ?? [])].reverse().map((x) => ({ // S3 liste la plus récente d'abord, les écrans lisent la dernière
      reference_s2: x.reference_s2,
      decision: x.decision,
      date_decision: x.date_decision,
      commentaire: x.commentaire ?? "",
    })),
    historique: (d.historique ?? []).map((h) => ({
      date: h.date,
      auteur: /^\d+$/.test(h.auteur) ? (nomOu(nommer, h.auteur) ?? h.auteur) : h.auteur,
      libelle: h.libelle,
      automatique: h.automatique || undefined,
      interne: h.interne || undefined,
    })),
    messages: (d.messages ?? []).map((m) => ({ auteur: nomOu(nommer, m.auteur) ?? m.auteur, role: m.role, contenu: m.contenu, date: m.date })),
    audits: (d.audits ?? []).map((a) => ({ ...a, lance_par: nomOu(nommer, a.lance_par) ?? a.lance_par })),
    pieces_jointes: (d.pieces_jointes ?? []).map((p) => ({
      id: p.id,
      nom: p.nom,
      taille_ko: p.taille_ko,
      ajoutee_par: nomOu(nommer, p.ajoutee_par) ?? p.ajoutee_par,
      ajoutee_le: p.ajoutee_le,
      sha256: p.sha256,
    })),
    cloture: d.cloture
      ? {
          cause_racine: d.cloture.cause_racine,
          mesures: d.cloture.mesures,
          lecons: d.cloture.lecons ?? "",
          notification_cndp: Boolean(d.cloture.notification_cndp),
          signalement_macert_national: Boolean(d.cloture.signalement_macert_national),
        }
      : undefined,
  };
  return { incident, recommandations: (d.recommandations ?? []).map((r) => depuisRecommandation(r, nommer)) };
}

export const depuisEvenement = (e: EvenementApi): Evenement => ({
  evenement_id: e.evenement_id,
  source: e.source,
  type: e.type,
  gravite_estimee: e.gravite_estimee,
  date_detection: e.date_detection,
  recu_le: e.recu_le,
  compte_uid: e.compte_uid ?? null,
  etablissement_id: e.etablissement_id ?? null,
  cible: e.cible,
  description: e.description,
  references: e.references ?? [],
  incident_id: e.incident_id,
  regroupe: e.regroupe,
});

export const depuisReferent = (r: ReferentApi, nommer: Nommer): Referent => ({
  uid: r.uid,
  nom: r.nom ?? nommer(r.uid) ?? `uid ${r.uid}`,
  groupe: r.groupe,
  service: r.service,
  suppleant: r.suppleant,
});

export const depuisSource = (s: SourceApi): SourceAdmin => ({
  service: s.service,
  groupe: s.groupe,
  active: s.active,
  derniere_alerte: s.derniere_alerte ?? null,
});

/**
 * Fusionne une liste fraîche avec les détails déjà lus (les tableaux du détail sont conservés).
 * L'incident ouvert (`garder`) reste disponible même s'il n'est pas dans la liste (au-delà de 500).
 */
export function fusionnerIncidents(resumes: IncidentResumeApi[], existants: Incident[], nommer: Nommer, garder?: string) {
  const parNumero = new Map(existants.map((i) => [i.numero, i]));
  const liste = resumes.map((r) => depuisResume(r, nommer, parNumero.get(r.numero)));
  const ouvert = garder ? parNumero.get(garder) : undefined;
  return ouvert && !liste.some((i) => i.numero === garder) ? [...liste, ouvert] : liste;
}

/** Remplace (ou ajoute) les éléments ayant le même identifiant. */
export function remplacerPar<T>(liste: T[], nouveaux: T[], cle: (x: T) => string) {
  const ids = new Set(nouveaux.map(cle));
  return [...nouveaux, ...liste.filter((x) => !ids.has(cle(x)))];
}
