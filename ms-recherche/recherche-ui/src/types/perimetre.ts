// Périmètre structuré d'un projet — miroir de com.g3.msrecherche.dto.perimetre.PerimetreRecherche.
// Partagé entre l'espace Chercheur (saisie au dépôt) et l'espace Comité (affichage).

export type Region =
  | "TANGER_TETOUAN_AL_HOCEIMA"
  | "FES_MEKNES"
  | "RABAT_SALE_KENITRA";
export type Sexe = "HOMME" | "FEMME";
export type Domaine = "PERSON" | "VISIT" | "CONDITION" | "MEASUREMENT" | "DRUG";

export interface Periode {
  /** Date ISO (AAAA-MM-JJ), incluse. */
  debut: string;
  /** Date ISO (AAAA-MM-JJ), incluse. */
  fin: string;
}

/** Listes facultatives vides = pas de filtre. Codes au format de l'entrepôt : « système|code ». */
export interface PerimetreRecherche {
  regions: Region[];
  periode: Periode;
  sexes: Sexe[];
  /** "0-4", "5-9", … "80-84", "85+" */
  tranchesAge: string[];
  /** SNOMED : http://snomed.info/sct|<code> */
  diagnostics: string[];
  /** LOINC : http://loinc.org|<code> */
  mesures: string[];
  /** RxNorm : http://www.nlm.nih.gov/research/umls/rxnorm|<code> */
  medicaments: string[];
  domaines: Domaine[];
}

export const LIBELLES_REGION: Record<Region, string> = {
  TANGER_TETOUAN_AL_HOCEIMA: "Tanger-Tétouan-Al Hoceïma",
  FES_MEKNES:                "Fès-Meknès",
  RABAT_SALE_KENITRA:        "Rabat-Salé-Kénitra",
};

export const LIBELLES_SEXE: Record<Sexe, string> = {
  HOMME: "Hommes",
  FEMME: "Femmes",
};

export const LIBELLES_DOMAINE: Record<Domaine, string> = {
  PERSON: "Patients",
  VISIT: "Séjours et consultations",
  CONDITION: "Diagnostics",
  MEASUREMENT: "Mesures et analyses",
  DRUG: "Médicaments",
};

/** Systèmes de codes de l'entrepôt, avec leur nom lisible. */
const SYSTEMES_CODES: Record<string, string> = {
  "http://snomed.info/sct": "SNOMED",
  "http://loinc.org": "LOINC",
  "http://www.nlm.nih.gov/research/umls/rxnorm": "RxNorm",
};

/** "http://snomed.info/sct|44054006" → "SNOMED 44054006". */
export function formaterCode(code: string): string {
  const separateur = code.lastIndexOf("|");
  if (separateur < 0) return code;
  const systeme = code.slice(0, separateur);
  return `${SYSTEMES_CODES[systeme] ?? systeme} ${code.slice(separateur + 1)}`;
}
