/**
 * Limites des données de l'entrepôt OMOP, à rappeler partout où le chercheur lit des effectifs ou des lignes
 * (consignes de l'équipe Entrepôt OMOP : périmètre et limites statistiques).
 */
type Contexte = "cohorte" | "registre" | "extraction";

const CONSENTEMENT =
  "Données limitées aux patients ayant consenti à la réutilisation de leur dossier : " +
  "les effectifs ne sont pas représentatifs de la population générale.";

const REGIONS =
  "Un patient suivi dans plusieurs régions compte dans chacune d’elles : n’additionnez pas " +
  "les effectifs régionaux, utilisez l’effectif total (patients distincts).";

const MESSAGES: Record<Contexte, string[]> = {
  cohorte: [
    CONSENTEMENT,
    REGIONS,
    "Les tranches d’âge sont recalculées à chaque consultation : les effectifs par tranche " +
      "peuvent varier légèrement d’une année à l’autre.",
  ],
  registre: [CONSENTEMENT, REGIONS],
  extraction: [
    CONSENTEMENT,
    "Les dates sont des dates locales du Maroc, sans heure.",
    "Médicaments : un médicament prescrit puis délivré figure sur deux lignes " +
      "(drug_type_concept_id 32838 = prescrit, 32825 = délivré en pharmacie).",
    "Les identifiants (person_id, visit_occurrence_id…) ne valent que pour cette extraction : " +
      "ne les conservez pas pour les comparer d’une extraction à l’autre.",
  ],
};

export default function AvertissementDonnees({ contexte }: { contexte: Contexte }) {
  return (
    <aside className="p3-feedback p3-guidance p3-avertissement" aria-label="Limites des données">
      <span className="p3-guidance-icon" aria-hidden="true">
        <svg viewBox="0 0 24 24">
          <path d="M12 8v.01M12 11v5m9-4a9 9 0 1 1-18 0 9 9 0 0 1 18 0Z" />
        </svg>
      </span>
      <div>
        <strong>À savoir sur ces données</strong>
        <ul>
          {MESSAGES[contexte].map((message) => (
            <li key={message}>{message}</li>
          ))}
        </ul>
      </div>
    </aside>
  );
}
