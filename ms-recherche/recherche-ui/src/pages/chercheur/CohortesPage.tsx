import { useMemo, useState, type FormEvent } from "react";
import { ApiError } from "../../api/client";
import { getCohortStats, type CohortStats } from "../../api/cohortes";
import AvertissementDonnees from "../../components/ui/AvertissementDonnees";

function errorMessage(error: unknown): string {
  if (error instanceof ApiError) {
    if (error.status === 404) return "Projet introuvable ou accès non autorisé.";
    if (error.status === 409) return "Le périmètre structuré du projet n’est pas encore renseigné.";
    return error.message || `Erreur API (${error.status}).`;
  }
  return "Impossible de charger les données. Réessayez.";
}

function formatEffectif(value: number | null): string {
  if (value === null) return "—";
  return new Intl.NumberFormat("fr-MA").format(value);
}

export default function CohortesPage() {
  const [projectIdInput, setProjectIdInput] = useState("");
  const [stats, setStats] = useState<CohortStats | null>(null);
  const [state, setState] = useState<"idle" | "loading" | "ready" | "error">("idle");
  const [error, setError] = useState("");

  const chartMaximum = useMemo(
    () =>
      Math.max(
        1,
        ...((stats?.byRegion ?? [])
          .map(({ count }) => count)
          .filter((count): count is number => count !== null)),
      ),
    [stats],
  );

  async function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const projectId = Number(projectIdInput);
    if (!Number.isSafeInteger(projectId) || projectId <= 0) return;

    setStats(null);
    setError("");
    setState("loading");
    try {
      setStats(await getCohortStats(projectId));
      setState("ready");
    } catch (cause) {
      setError(errorMessage(cause));
      setState("error");
    }
  }

  return (
    <section className="p3-page">
      <header className="p3-page-header">
        <p className="p3-eyebrow">Espace Chercheur</p>
        <h2>Cohortes et statistiques</h2>
        <p>
          Consultez les effectifs agrégés calculés selon le périmètre structuré
          de votre projet.
        </p>
      </header>

      <form className="p3-toolbar p3-project-form" onSubmit={handleSubmit}>
        <label htmlFor="cohort-project">Identifiant du projet</label>
        <input
          id="cohort-project"
          type="number"
          min="1"
          step="1"
          value={projectIdInput}
          onChange={(event) => setProjectIdInput(event.target.value)}
          placeholder="Saisissez l’identifiant du projet"
          required
        />
        <button
          className="p3-button"
          type="submit"
          disabled={
            state === "loading" ||
            !Number.isSafeInteger(Number(projectIdInput)) ||
            Number(projectIdInput) <= 0
          }
        >
          {state === "loading" ? "Actualisation…" : "Actualiser"}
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
            <strong>Votre aperçu de cohorte apparaîtra ici</strong>
            <p>
              Entrez l’identifiant d’un projet disposant d’un périmètre
              structuré pour consulter les effectifs agrégés.
            </p>
          </div>
        </div>
      )}
      {state === "loading" && (
        <p className="p3-feedback" role="status">
          Chargement des statistiques…
        </p>
      )}
      {state === "error" && (
        <div className="p3-feedback p3-error" role="alert">
          <strong>Statistiques indisponibles</strong>
          <p>{error}</p>
        </div>
      )}

      {state === "ready" && stats && (
        <div className="p3-results">
          <div className="p3-kpi-grid">
            <article className="p3-kpi">
              <span>Effectif patient</span>
              <strong>{formatEffectif(stats.patientCount)}</strong>
              <small>Patients distincts, toutes régions</small>
            </article>
            <article className="p3-kpi">
              <span>Régions</span>
              <strong>{stats.byRegion.length}</strong>
              <small>Répartition disponible</small>
            </article>
            <article className="p3-kpi">
              <span>Indicateurs</span>
              <strong>{stats.aggregates.length}</strong>
              <small>Données agrégées</small>
            </article>
          </div>

          <AvertissementDonnees contexte="cohorte" />

          <section className="p3-panel">
            <div className="p3-panel-heading">
              <div>
                <h3>Répartition des effectifs par région</h3>
              </div>
              {stats.updatedAt && (
                <time dateTime={stats.updatedAt}>
                  Mis à jour le{" "}
                  {new Intl.DateTimeFormat("fr-MA", {
                    dateStyle: "medium",
                    timeStyle: "short",
                  }).format(new Date(stats.updatedAt))}
                </time>
              )}
            </div>
            {stats.byRegion.length === 0 ? (
              <p className="p3-empty">Aucune répartition régionale disponible.</p>
            ) : (
              <ul className="p3-bars">
                {stats.byRegion.map(({ region, count }) => (
                  <li key={region}>
                    <span>{region}</span>
                    <div className="p3-bar-track" aria-hidden="true">
                      {count !== null && (
                        <span
                          className="p3-bar"
                          style={{
                            width: `${Math.max(3, (count / chartMaximum) * 100)}%`,
                          }}
                        />
                      )}
                    </div>
                    <strong>{formatEffectif(count)}</strong>
                  </li>
                ))}
              </ul>
            )}
          </section>

          <section className="p3-panel">
            <h3>Indicateurs agrégés</h3>
            {stats.aggregates.length === 0 ? (
              <p className="p3-empty">Aucun indicateur disponible.</p>
            ) : (
              <dl className="p3-indicator-list">
                {stats.aggregates.map((item) => (
                  <div key={item.label}>
                    <dt>{item.label}</dt>
                    <dd>
                      {formatEffectif(item.value)}
                      {item.unit ? ` ${item.unit}` : ""}
                    </dd>
                  </div>
                ))}
              </dl>
            )}
          </section>
        </div>
      )}
    </section>
  );
}
