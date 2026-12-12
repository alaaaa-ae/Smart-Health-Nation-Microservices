/**
 * The account types the super admin manages, as ms-identite-ins exposes them under
 * /api/v1/ins/comptes/<endpoint>. Patients (created from an INS identity) are not managed here.
 */

/** G3's établissement codes (identity.etablissements.codes): the server refuses any other code. */
export const ETABLISSEMENTS = [
  "CHU-RAB-01", "HOP-RAB-02", "HOP-RAB-03",
  "CHU-FES-01", "HOP-FES-02", "HOP-FES-03",
  "HOP-TNG-01", "HOP-TNG-02", "HOP-TNG-03",
] as const;

export type FieldType = "text" | "date" | "select" | "password";

export interface FieldDef {
  /** JSON name in the request. */
  name: string;
  label: string;
  type: FieldType;
  required?: boolean;
  options?: readonly string[];
  hint?: string;
}

/**
 * - "simple": the request is the account itself ({nom, prenom, cin, email, telephone});
 * - "nested": the request is {compte: {...}, ...role fields};
 * - "superadmin": its own request (e-mail + password, CIN optional).
 */
export type RequestShape = "simple" | "nested" | "superadmin";

/** How the role's établissement affectations work (only for the roles that have them). */
export interface AffectationRules {
  /** "list": affectations[] at creation and managed afterwards; "single": one établissement field at creation. */
  mode: "list" | "single";
  serviceLabel: string;
  serviceRequired: boolean;
  serviceOptions?: readonly string[];
}

export interface RoleDef {
  role: string;
  label: string;
  group: string;
  endpoint: string;
  shape: RequestShape;
  fields: FieldDef[];
  affectations?: AffectationRules;
}

const matricule = (name: string, label: string): FieldDef => ({ name, label, type: "text", required: true });

export const ROLES: RoleDef[] = [
  {
    role: "MEDECIN", label: "Médecins", group: "Établissements de santé", endpoint: "medecins", shape: "nested",
    fields: [
      { name: "specialite", label: "Spécialité", type: "text", required: true },
      { name: "numero_ordre", label: "N° d’Ordre", type: "text" },
    ],
    affectations: { mode: "list", serviceLabel: "Service", serviceRequired: true },
  },
  {
    role: "RECEPTIONNISTE", label: "Réceptionnistes", group: "Établissements de santé", endpoint: "receptionnistes",
    shape: "nested", fields: [],
    affectations: { mode: "single", serviceLabel: "Service", serviceRequired: false },
  },
  {
    role: "DECLARANT_HOPITAL", label: "Déclarants hôpital", group: "Établissements de santé",
    endpoint: "declarants-hopital", shape: "nested",
    fields: [matricule("matricule_professionnel", "Matricule professionnel")],
    affectations: { mode: "list", serviceLabel: "Fonction", serviceRequired: true, serviceOptions: ["DSI", "RSSI", "SOC_LOCAL"] },
  },
  { role: "PHARMACIEN", label: "Pharmaciens", group: "Pharmacie", endpoint: "pharmaciens", shape: "simple", fields: [] },
  { role: "ADMIN_PHARMACIE", label: "Administrateurs pharmacie", group: "Pharmacie", endpoint: "admins-pharmacie", shape: "simple", fields: [] },
  { role: "AGENT_AMO", label: "Inspecteurs AMO", group: "Assurance maladie", endpoint: "agents-amo", shape: "simple", fields: [] },
  { role: "ANALYSTE_FRAUDE", label: "Analystes fraude", group: "Assurance maladie", endpoint: "analystes-fraude", shape: "simple", fields: [] },
  { role: "CHERCHEUR", label: "Chercheurs", group: "Recherche", endpoint: "chercheurs", shape: "simple", fields: [] },
  { role: "COMITE_RECHERCHE", label: "Comité de recherche", group: "Recherche", endpoint: "membres-comite-recherche", shape: "simple", fields: [] },
  {
    role: "ANALYSTE_CERT", label: "Analystes CERT", group: "Cybersécurité", endpoint: "analystes-cert", shape: "nested",
    fields: [
      matricule("matricule_cert", "Matricule CERT"),
      { name: "equipe_affectation", label: "Équipe", type: "select", required: true, options: ["TRIAGE", "FORENSIC", "SUPERVISION_SOC"] },
    ],
  },
  {
    role: "AGENT_AGENCE", label: "Agents de l’agence", group: "Cybersécurité", endpoint: "agents-agence", shape: "nested",
    fields: [
      matricule("matricule_agence", "Matricule agence"),
      { name: "unite_affectation", label: "Unité", type: "select", required: true, options: ["AI_GRC", "CERTIFICATION_DM_IA"] },
    ],
  },
  {
    role: "MEMBRE_COMITE_CERT", label: "Comité de certification", group: "Cybersécurité",
    endpoint: "membres-comite-certification", shape: "nested",
    fields: [
      matricule("matricule_agence", "Matricule agence"),
      { name: "qualite", label: "Qualité", type: "text", required: true },
      { name: "date_debut_mandat", label: "Début du mandat", type: "date", required: true },
      { name: "date_fin_mandat", label: "Fin du mandat", type: "date" },
    ],
  },
  {
    role: "SUPER_ADMIN", label: "Super administrateurs", group: "Administration", endpoint: "super-admins", shape: "superadmin",
    fields: [
      { name: "password", label: "Mot de passe", type: "password", required: true, hint: "12 caractères minimum. Connexion par e-mail + mot de passe." },
    ],
  },
];

export const GROUPS = [...new Set(ROLES.map((r) => r.group))];

/** Readable labels for the role-specific fields shown on an account. */
export const FIELD_LABELS: Record<string, string> = {
  inpe: "INPE",
  specialite: "Spécialité",
  numero_ordre: "N° d’Ordre",
  matricule_professionnel: "Matricule professionnel",
  matricule_cert: "Matricule CERT",
  equipe_affectation: "Équipe",
  matricule_agence: "Matricule agence",
  unite_affectation: "Unité",
  statut_affectation: "Statut de l’affectation",
  qualite: "Qualité",
  date_debut_mandat: "Début du mandat",
  date_fin_mandat: "Fin du mandat",
  statut_nomination: "Statut de la nomination",
  etablissement_id: "Établissement",
  service_affectation: "Service",
};
