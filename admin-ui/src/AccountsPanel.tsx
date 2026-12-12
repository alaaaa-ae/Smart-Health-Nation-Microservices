import { useCallback, useEffect, useState } from "react";
import { api, ApiError, compteOf, type AccountItem, type Page } from "./api";
import { AccountDetail } from "./AccountDetail";
import { CreateAccountForm } from "./CreateAccountForm";
import { ErrorBox } from "./ErrorBox";
import type { RoleDef } from "./roles";

const PAGE_SIZE = 50;

type View = { kind: "list" } | { kind: "detail"; id: number } | { kind: "create" };

/** One account type: list (search, pages), account detail, creation. */
export function AccountsPanel({ role }: { role: RoleDef }) {
  const [view, setView] = useState<View>({ kind: "list" });
  const [page, setPage] = useState(0);
  const [data, setData] = useState<Page<AccountItem> | null>(null);
  const [error, setError] = useState<ApiError | null>(null);
  const [loading, setLoading] = useState(false);
  const [search, setSearch] = useState("");
  const [notice, setNotice] = useState<string | null>(null);

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      setData(await api<Page<AccountItem>>("GET", `/${role.endpoint}?page=${page}&size=${PAGE_SIZE}`));
    } catch (e) {
      setError(e instanceof ApiError ? e : new ApiError(0, "ERREUR", "Erreur inattendue."));
    } finally {
      setLoading(false);
    }
  }, [role.endpoint, page]);

  useEffect(() => {
    if (view.kind === "list") void load();
  }, [load, view.kind]);

  if (view.kind === "create") {
    return (
      <CreateAccountForm
        role={role}
        onCancel={() => setView({ kind: "list" })}
        onCreated={(id, message) => {
          setNotice(message);
          setView({ kind: "detail", id });
        }}
      />
    );
  }
  if (view.kind === "detail") {
    return (
      <AccountDetail
        role={role}
        id={view.id}
        notice={notice}
        onBack={() => {
          setNotice(null);
          setView({ kind: "list" });
        }}
      />
    );
  }

  const term = search.trim().toLowerCase();
  const rows = (data?.content ?? []).filter((item) => {
    if (!term) return true;
    const c = compteOf(item);
    return [c.cin, c.nom, c.prenom, c.email].some((v) => v?.toLowerCase().includes(term));
  });

  return (
    <section aria-labelledby="panel-title">
      <div className="panel-header">
        <div>
          <h1 id="panel-title">{role.label}</h1>
          <p className="muted">
            {data ? `${data.total_elements} compte${data.total_elements > 1 ? "s" : ""}` : " "}
          </p>
        </div>
        <button type="button" className="button create-action" onClick={() => setView({ kind: "create" })}>
          + Nouveau compte
        </button>
      </div>

      <div className="toolbar">
        <input
          type="search"
          className="search-input"
          placeholder="Filtrer cette page : CIN, nom, e-mail…"
          aria-label="Filtrer par CIN, nom ou e-mail"
          value={search}
          onChange={(e) => setSearch(e.target.value)}
        />
        <button type="button" className="button button-secondary" onClick={() => void load()} disabled={loading}>
          Actualiser
        </button>
      </div>

      {error && <ErrorBox error={error} />}

      <div className="table-wrap">
        <table className="accounts-table">
          <thead>
            <tr>
              <th scope="col">Id</th>
              <th scope="col">Nom</th>
              <th scope="col">CIN</th>
              <th scope="col">E-mail</th>
              <th scope="col">Rôles</th>
              <th scope="col">Statut</th>
            </tr>
          </thead>
          <tbody>
            {rows.map((item) => {
              const c = compteOf(item);
              return (
                <tr key={c.id} className="clickable" onClick={() => setView({ kind: "detail", id: c.id })}>
                  <td>{c.id}</td>
                  <td>
                    <button type="button" className="row-link" onClick={() => setView({ kind: "detail", id: c.id })}>
                      {c.prenom} {c.nom}
                    </button>
                  </td>
                  <td className="mono">{c.cin ?? "—"}</td>
                  <td>{c.email}</td>
                  <td>{c.roles.join(", ")}</td>
                  <td>
                    <span className={`badge ${c.statut_compte === "ACTIF" ? "badge-ok" : "badge-off"}`}>{c.statut_compte}</span>
                  </td>
                </tr>
              );
            })}
            {!loading && rows.length === 0 && (
              <tr>
                <td colSpan={6} className="empty">
                  {term ? "Aucun compte de cette page ne correspond au filtre." : "Aucun compte."}
                </td>
              </tr>
            )}
          </tbody>
        </table>
      </div>

      {data && data.total_pages > 1 && (
        <div className="pager">
          <button type="button" className="button button-secondary" disabled={page === 0} onClick={() => setPage(page - 1)}>
            ← Précédent
          </button>
          <span>
            Page {data.page + 1} / {data.total_pages}
          </span>
          <button
            type="button"
            className="button button-secondary"
            disabled={page + 1 >= data.total_pages}
            onClick={() => setPage(page + 1)}
          >
            Suivant →
          </button>
        </div>
      )}
    </section>
  );
}
