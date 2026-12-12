import { useCallback, useEffect, useState } from "react";
import { api, ApiError, compteOf, extraFieldsOf, type AccountItem, type Affectation } from "./api";
import { ErrorBox } from "./ErrorBox";
import { ETABLISSEMENTS, FIELD_LABELS, type RoleDef } from "./roles";

function asError(e: unknown): ApiError {
  return e instanceof ApiError ? e : new ApiError(0, "ERREUR", "Erreur inattendue.");
}

/** One account seen from one role: its fields, its établissements (if the role has them), role removal. */
export function AccountDetail({ role, id, notice, onBack }: { role: RoleDef; id: number; notice: string | null; onBack: () => void }) {
  const [item, setItem] = useState<AccountItem | null>(null);
  const [affectations, setAffectations] = useState<Affectation[]>([]);
  const [error, setError] = useState<ApiError | null>(null);
  const [message, setMessage] = useState<string | null>(notice);
  const [gone, setGone] = useState(false);
  const [busy, setBusy] = useState(false);
  const [newEtab, setNewEtab] = useState<string>(ETABLISSEMENTS[0]);
  const [newService, setNewService] = useState<string>(role.affectations?.serviceOptions?.[0] ?? "");

  const base = `/${role.endpoint}/${id}`;

  const load = useCallback(async () => {
    setError(null);
    try {
      setItem(await api<AccountItem>("GET", base));
      if (role.affectations) setAffectations(await api<Affectation[]>("GET", `${base}/affectations`));
    } catch (e) {
      const err = asError(e);
      if (err.status === 404) setGone(true);
      else setError(err);
    }
  }, [base, role.affectations]);

  useEffect(() => {
    void load();
  }, [load]);

  async function run(action: () => Promise<unknown>, done: string) {
    setBusy(true);
    setError(null);
    setMessage(null);
    try {
      await action();
      await load(); // the message appears with the refreshed data, never before it
      setMessage(done);
    } catch (e) {
      setError(asError(e));
    } finally {
      setBusy(false);
    }
  }

  function removeRole() {
    const c = item ? compteOf(item) : null;
    const last = c ? c.roles.length <= 1 : true;
    const text = last
      ? `C’est le seul rôle de ce compte : le compte sera désactivé et ne pourra plus se connecter. Continuer ?`
      : `Retirer le rôle ${role.role} de ce compte ? Ses autres rôles sont conservés.`;
    if (!window.confirm(text)) return;
    void run(() => api("DELETE", base), last ? "Compte désactivé." : `Rôle ${role.role} retiré.`);
  }

  if (gone) {
    return (
      <section>
        <button type="button" className="link-button" onClick={onBack}>← {role.label}</button>
        <div className="notice notice-ok" role="status">
          <p>{message ?? "Ce compte n’a plus ce rôle."}</p>
        </div>
      </section>
    );
  }

  const compte = item ? compteOf(item) : null;
  const rules = role.affectations;

  return (
    <section aria-labelledby="detail-title">
      <button type="button" className="link-button back-action" onClick={onBack}>← {role.label}</button>
      {message && <div className="notice notice-ok" role="status"><p>{message}</p></div>}
      {error && <ErrorBox error={error} />}
      {!compte && !error && <p className="status-message">Chargement…</p>}

      {compte && item && (
        <>
          <div className="panel-header">
            <div>
              <h1 id="detail-title">{compte.prenom} {compte.nom}</h1>
              <p className="muted">Compte n° {compte.id}</p>
            </div>
            <span className={`badge ${compte.statut_compte === "ACTIF" ? "badge-ok" : "badge-off"}`}>{compte.statut_compte}</span>
          </div>

          <dl className="facts">
            <div><dt>CIN</dt><dd className="mono">{compte.cin ?? "—"}</dd></div>
            <div><dt>E-mail</dt><dd>{compte.email}</dd></div>
            <div><dt>Téléphone</dt><dd>{compte.telephone ?? "—"}</dd></div>
            <div><dt>Rôles</dt><dd>{compte.roles.join(", ")}</dd></div>
            {extraFieldsOf(item).map(([key, value]) => (
              <div key={key}><dt>{FIELD_LABELS[key] ?? key}</dt><dd>{String(value)}</dd></div>
            ))}
          </dl>

          {rules?.mode === "list" || (rules && affectations.length > 0) ? (
            <div className="card">
              <h2>Établissements</h2>
              <table className="accounts-table">
                <thead>
                  <tr>
                    <th scope="col">Établissement</th>
                    <th scope="col">{rules?.serviceLabel}</th>
                    <th scope="col">Statut</th>
                    <th scope="col"><span className="sr-only">Actions</span></th>
                  </tr>
                </thead>
                <tbody>
                  {affectations.map((a) => (
                    <tr key={a.id}>
                      <td className="mono">{a.etablissement_id}</td>
                      <td>{a.service_affectation ?? "—"}</td>
                      <td><span className={`badge ${a.statut === "ACTIVE" ? "badge-ok" : "badge-off"}`}>{a.statut}</span></td>
                      <td className="actions">
                        {a.statut === "ACTIVE" ? (
                          <button type="button" className="button button-secondary" disabled={busy}
                            onClick={() => void run(() => api("DELETE", `${base}/affectations/${a.id}`), `Affectation ${a.etablissement_id} désactivée.`)}>
                            Désactiver
                          </button>
                        ) : (
                          <button type="button" className="button button-secondary" disabled={busy}
                            onClick={() => void run(() => api("PATCH", `${base}/affectations/${a.id}`, { statut: "ACTIVE" }), `Affectation ${a.etablissement_id} réactivée.`)}>
                            Réactiver
                          </button>
                        )}
                      </td>
                    </tr>
                  ))}
                  {affectations.length === 0 && (
                    <tr><td colSpan={4} className="empty">Aucun établissement.</td></tr>
                  )}
                </tbody>
              </table>

              {rules && (
                <form
                  className="inline-form"
                  onSubmit={(e) => {
                    e.preventDefault();
                    void run(
                      () => api("POST", `${base}/affectations`, {
                        etablissement_id: newEtab,
                        service_affectation: newService.trim() || null,
                      }),
                      `Établissement ${newEtab} ajouté.`,
                    );
                  }}
                >
                  <label>
                    Établissement
                    <select value={newEtab} onChange={(e) => setNewEtab(e.target.value)}>
                      {ETABLISSEMENTS.map((code) => <option key={code} value={code}>{code}</option>)}
                    </select>
                  </label>
                  <label>
                    {rules.serviceLabel}
                    {rules.serviceOptions ? (
                      <select value={newService} onChange={(e) => setNewService(e.target.value)}>
                        {rules.serviceOptions.map((o) => <option key={o} value={o}>{o}</option>)}
                      </select>
                    ) : (
                      <input value={newService} required={rules.serviceRequired} onChange={(e) => setNewService(e.target.value)} />
                    )}
                  </label>
                  <button type="submit" className="button" disabled={busy}>Ajouter</button>
                </form>
              )}
            </div>
          ) : null}

          <div className="card danger-zone">
            <h2>Retirer le rôle</h2>
            <p className="muted">
              Retire le rôle {role.role} de ce compte. Si c’est son seul rôle, le compte est désactivé (il n’est jamais supprimé).
            </p>
            <button type="button" className="button button-danger remove-role-action" disabled={busy || compte.statut_compte !== "ACTIF"} onClick={removeRole}>
              Retirer le rôle {role.role}
            </button>
          </div>
        </>
      )}
    </section>
  );
}
