import { useState, type FormEvent } from "react";
import { ApiError } from "../../api/client";
import { searchRegistry, type RegistryResult } from "../../api/cohortes";
import AvertissementDonnees from "../../components/ui/AvertissementDonnees";

export default function RegistresPage() {
  const [query, setQuery] = useState("");
  const [result, setResult] = useState<RegistryResult | null>(null);
  const [state, setState] = useState<"idle" | "loading" | "ready" | "empty" | "error">("idle");
  const [error, setError] = useState("");

  async function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const pathology = query.trim();
    if (!pathology) return;

    setResult(null);
    setError("");
    setState("loading");
    try {
      setResult(await searchRegistry(pathology));
      setState("ready");
    } catch (cause) {
      if (cause instanceof ApiError && cause.status === 404) {
        setState("empty");
        return;
      }
      setError(
        cause instanceof ApiError
          ? cause.message || `Erreur API (${cause.status}).`
          : "Impossible de consulter le registre. Réessayez.",
      );
      setState("error");
    }
  }

  return (
    <section className="p3-page">
      <header className="p3-page-header">
        <p className="p3-eyebrow">Espace Chercheur</p>
        <h2>Registres de pathologies</h2>
        <p>
          Consultez les effectifs agrégés par région pour un code de pathologie
          présent dans l’entrepôt.
        </p>
      </header>

      <form className="p3-toolbar p3-search-form" onSubmit={handleSubmit}>
        <label htmlFor="registry-query">Code SNOMED CT</label>
        <input
          id="registry-query"
          type="search"
          value={query}
          onChange={(event) => setQuery(event.target.value)}
          placeholder="http://snomed.info/sct|44054006"
          autoComplete="off"
          required
        />
        <button
          className="p3-button"
          type="submit"
          disabled={!query.trim() || state === "loading"}
        >
          {state === "loading" ? "Recherche…" : "Rechercher"}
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
            <strong>Recherchez un registre de pathologie</strong>
            <p>
              Saisissez un code au format système|code pour consulter les
              effectifs agrégés correspondants.
            </p>
          </div>
        </div>
      )}
      {state === "loading" && (
        <p className="p3-feedback" role="status">Recherche dans les registres…</p>
      )}
      {state === "empty" && (
        <div className="p3-feedback" role="status">
          Aucun registre trouvé pour « {query.trim()} ».
        </div>
      )}
      {state === "error" && (
        <div className="p3-feedback p3-error" role="alert">
          <strong>Recherche indisponible</strong>
          <p>{error}</p>
        </div>
      )}
      {state === "ready" && result && (
        <article className="p3-panel p3-registry-result">
          <p className="p3-eyebrow">Registre de pathologie</p>
          <h3>{result.libelle}</h3>
          <p className="p3-muted">{result.pathologie}</p>
          {result.description && <p>{result.description}</p>}

          <h4>Indicateurs agrégés</h4>
          {result.indicators.length === 0 ? (
            <p className="p3-empty">Aucun indicateur agrégé n’est disponible pour ce registre.</p>
          ) : (
            <dl className="p3-indicator-list">
              {result.indicators.map((item) => (
                <div key={item.label}>
                  <dt>{item.label}</dt>
                  <dd>
                    {item.value === null
                      ? "—"
                      : new Intl.NumberFormat("fr-MA").format(item.value)}
                    {item.unit ? ` ${item.unit}` : ""}
                  </dd>
                </div>
              ))}
            </dl>
          )}
        </article>
      )}
      {state === "ready" && result && <AvertissementDonnees contexte="registre" />}
    </section>
  );
}
