import { useState, type FormEvent } from "react";
import { ApiError, MODE_DEMO } from "../../api/client";
import { extraireCsv, extraireJson, type ExtractionResult } from "../../api/cohortes";
import { LIBELLES_DOMAINE, type Domaine } from "../../types/perimetre";
import AvertissementDonnees from "../../components/ui/AvertissementDonnees";

const DOMAINES: Domaine[] = ["PERSON", "VISIT", "CONDITION", "MEASUREMENT", "DRUG"];

function errorMessage(error: unknown): string {
  if (error instanceof ApiError) {
    if (error.status === 404) return "Projet introuvable ou accès non autorisé.";
    if (error.status === 409) {
      return "Le projet doit être accepté et le domaine doit faire partie du périmètre validé.";
    }
    return error.message || `Erreur API (${error.status}).`;
  }
  return "Impossible de réaliser l’extraction. Réessayez.";
}

function valeurCellule(value: unknown): string {
  if (value === null || value === undefined) return "—";
  if (typeof value === "object") return JSON.stringify(value);
  return String(value);
}

function nombre(value: number): string {
  return new Intl.NumberFormat("fr-MA").format(value);
}

export default function ExtractionPage() {
  const [projectIdInput, setProjectIdInput] = useState("");
  const [domaine, setDomaine] = useState<Domaine>(MODE_DEMO ? "PERSON" : "CONDITION");
  const [format, setFormat] = useState<"JSON" | "CSV">("JSON");
  const [error, setError] = useState("");
  const [message, setMessage] = useState("");
  const [result, setResult] = useState<ExtractionResult | null>(null);
  const [state, setState] = useState<"idle" | "loading" | "ready" | "downloaded" | "error">("idle");

  async function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const projectId = Number(projectIdInput);
    if (!Number.isSafeInteger(projectId) || projectId <= 0) {
      setError("Saisissez un identifiant de projet valide.");
      setState("error");
      return;
    }

    setResult(null);
    setError("");
    setMessage("");
    setState("loading");
    try {
      if (format === "CSV") {
        const csv = await extraireCsv(projectId, domaine);
        const url = URL.createObjectURL(csv.blob);
        const link = document.createElement("a");
        link.href = url;
        link.download = csv.filename;
        document.body.appendChild(link);
        link.click();
        link.remove();
        window.setTimeout(() => URL.revokeObjectURL(url), 1000);
        setMessage(csv.tronquee
          ? "Le fichier CSV a été téléchargé. La limite de lignes a été atteinte."
          : "Le fichier CSV a été téléchargé.");
        setState("downloaded");
      } else {
        setResult(await extraireJson(projectId, domaine));
        setState("ready");
      }
    } catch (cause) {
      setError(errorMessage(cause));
      setState("error");
    }
  }

  return (
    <section className="p3-page">
      <header className="p3-page-header">
        <p className="p3-eyebrow">Espace Chercheur</p>
        <h2>Extraction de données</h2>
        <p>
          Extrayez les données d’un projet accepté. Le périmètre validé par le
          comité est appliqué automatiquement.
        </p>
      </header>

      <form className="p3-toolbar p3-project-form" onSubmit={handleSubmit}>
        <div className="p3-form-field">
          <label htmlFor="extract-project">Identifiant du projet accepté</label>
          <input
            id="extract-project"
            type="number"
            min="1"
            step="1"
            value={projectIdInput}
            onChange={(event) => setProjectIdInput(event.target.value)}
            placeholder="Saisissez l’identifiant du projet"
            required
          />
        </div>
        <div className="p3-form-field">
          <label htmlFor="extract-domain">Domaine</label>
          <select
            id="extract-domain"
            value={domaine}
            onChange={(event) => {
              const selected = DOMAINES.find((domain) => domain === event.target.value);
              if (selected) setDomaine(selected);
            }}
          >
            {DOMAINES.map((domain) => (
              <option key={domain} value={domain}>{LIBELLES_DOMAINE[domain]}</option>
            ))}
          </select>
        </div>
        <div className="p3-form-field">
          <label htmlFor="extract-format">Format</label>
          <select
            id="extract-format"
            value={format}
            onChange={(event) => setFormat(event.target.value === "CSV" ? "CSV" : "JSON")}
          >
            <option value="JSON">JSON</option>
            <option value="CSV">CSV</option>
          </select>
        </div>
        <button
          className="p3-button"
          type="submit"
          disabled={
            state === "loading" ||
            !Number.isSafeInteger(Number(projectIdInput)) ||
            Number(projectIdInput) <= 0
          }
        >
          {state === "loading"
            ? "Extraction…"
            : format === "CSV"
              ? "Télécharger le CSV"
              : "Lancer l’extraction"}
        </button>
      </form>

      {state === "idle" && (
        <div className="p3-feedback p3-guidance" role="status">
          <span className="p3-guidance-icon" aria-hidden="true">
            <svg viewBox="0 0 24 24">
              <path d="M12 8v.01M12 11v5m9-4a9 9 0 1 1-18 0 9 9 0 0 1 18 0Z" />
            </svg>
          </span>
          <div>
            <strong>Prêt à extraire vos données ?</strong>
            <p>Le serveur vérifie vos droits, le statut du projet et le domaine demandé.</p>
          </div>
        </div>
      )}
      {state === "loading" && (
        <p className="p3-feedback" role="status">
          Vérification du périmètre et extraction des données…
        </p>
      )}
      {state === "error" && (
        <div className="p3-feedback p3-error" role="alert">
          <strong>Extraction impossible</strong>
          <p>{error}</p>
        </div>
      )}
      {state === "downloaded" && (
        <>
          <div className="p3-feedback" role="status">
            <strong>Téléchargement terminé</strong>
            <p>{message}</p>
          </div>
          <AvertissementDonnees contexte="extraction" />
        </>
      )}

      {state === "ready" && result && (
        <section className="p3-panel" aria-live="polite">
          <div className="p3-panel-heading">
            <div>
              <p className="p3-eyebrow">Projet #{result.projetId}</p>
              <h3>Extraction · {LIBELLES_DOMAINE[result.domaine]}</h3>
            </div>
            <div className="p3-result-count">
              <span>Lignes extraites</span>
              <strong>{nombre(result.nbLignes)}</strong>
            </div>
          </div>
          <p className="p3-muted">
            Extraite le{" "}
            {new Intl.DateTimeFormat("fr-MA", {
              dateStyle: "medium",
              timeStyle: "short",
            }).format(new Date(result.dateExtraction))}
            {result.tronquee && ` · Limite de ${result.limiteLignes} lignes atteinte`}
          </p>
          <AvertissementDonnees contexte="extraction" />
          {result.lignes.length === 0 ? (
            <p className="p3-empty">Aucune donnée ne correspond au périmètre autorisé.</p>
          ) : (
            <div className="table-wrapper p3-data-wrapper">
              <table className="data-table">
                <thead>
                  <tr>{result.colonnes.map((colonne) => <th key={colonne}>{colonne}</th>)}</tr>
                </thead>
                <tbody>
                  {result.lignes.map((ligne, index) => (
                    <tr key={`${result.extractionId}-${index}`}>
                      {result.colonnes.map((colonne) => (
                        <td key={colonne}>{valeurCellule(ligne[colonne])}</td>
                      ))}
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
        </section>
      )}
    </section>
  );
}
