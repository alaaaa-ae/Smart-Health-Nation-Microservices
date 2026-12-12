import { useState, type FormEvent } from "react";
import { api, ApiError, compteOf, type AccountItem } from "./api";
import { ErrorBox } from "./ErrorBox";
import { ETABLISSEMENTS, type FieldDef, type RoleDef } from "./roles";

interface AffectationRow {
  etablissement_id: string;
  service_affectation: string;
}

const COMPTE_FIELDS: FieldDef[] = [
  { name: "nom", label: "Nom", type: "text", required: true },
  { name: "prenom", label: "Prénom", type: "text", required: true },
  { name: "cin", label: "CIN", type: "text", required: true, hint: "Ex. AB123456" },
  { name: "email", label: "E-mail", type: "text", required: true, hint: "Le code de connexion est envoyé à cette adresse." },
  { name: "telephone", label: "Téléphone", type: "text", hint: "Optionnel, ex. +212612345678" },
];

/** Empty strings become null, so optional fields are simply left out of the server's checks. */
function clean(values: Record<string, string>, names: string[]): Record<string, string | null> {
  return Object.fromEntries(names.map((n) => [n, values[n]?.trim() ? values[n].trim() : null]));
}

/** New account for this role, or this role added to the existing account of the CIN (same e-mail). */
export function CreateAccountForm({ role, onCancel, onCreated }: {
  role: RoleDef;
  onCancel: () => void;
  onCreated: (id: number, message: string) => void;
}) {
  const superAdmin = role.shape === "superadmin";
  const compteFields = superAdmin
    ? COMPTE_FIELDS.map((f) => (f.name === "cin" ? { ...f, required: false, hint: "Optionnel pour un super administrateur." } : f))
    : COMPTE_FIELDS;
  const rules = role.affectations;
  const defaultService = rules?.serviceOptions?.[0] ?? "";

  const [values, setValues] = useState<Record<string, string>>(() =>
    Object.fromEntries(role.fields.filter((f) => f.type === "select").map((f) => [f.name, f.options?.[0] ?? ""])),
  );
  const [rows, setRows] = useState<AffectationRow[]>([{ etablissement_id: ETABLISSEMENTS[0], service_affectation: defaultService }]);
  const [error, setError] = useState<ApiError | null>(null);
  const [busy, setBusy] = useState(false);

  const set = (name: string, value: string) => setValues((v) => ({ ...v, [name]: value }));

  function body(): unknown {
    const compte = clean(values, compteFields.map((f) => f.name));
    const own = clean(values, role.fields.map((f) => f.name));
    if (role.shape === "simple") return compte;
    if (role.shape === "superadmin") return { ...compte, password: values.password ?? "" };
    const request: Record<string, unknown> = { compte, ...own };
    if (rules?.mode === "list") {
      request.affectations = rows.map((r) => ({
        etablissement_id: r.etablissement_id,
        service_affectation: r.service_affectation.trim() || null,
      }));
    }
    if (rules?.mode === "single") {
      request.etablissement_id = values.etablissement_id || ETABLISSEMENTS[0];
      request.service_affectation = values.service_affectation?.trim() || null;
    }
    return request;
  }

  async function submit(event: FormEvent) {
    event.preventDefault();
    setBusy(true);
    setError(null);
    try {
      const created = await api<AccountItem>("POST", `/${role.endpoint}`, body());
      const c = compteOf(created);
      const inpe = "inpe" in created && typeof created.inpe === "string" ? ` INPE ${created.inpe}.` : "";
      const added = c.roles.length > 1;
      onCreated(c.id, added
        ? `Rôle ${role.role} ajouté au compte existant n° ${c.id} (même CIN, même e-mail).${inpe}`
        : `Compte n° ${c.id} créé.${inpe} La personne se connecte avec son CIN et un code reçu par e-mail.`);
    } catch (e) {
      setError(e instanceof ApiError ? e : new ApiError(0, "ERREUR", "Erreur inattendue."));
    } finally {
      setBusy(false);
    }
  }

  const input = (f: FieldDef) => (
    <label key={f.name} className="field">
      <span>{f.label}{f.required && <abbr title="obligatoire"> *</abbr>}</span>
      {f.type === "select" ? (
        <select name={f.name} value={values[f.name] ?? ""} onChange={(e) => set(f.name, e.target.value)}>
          {f.options?.map((o) => <option key={o} value={o}>{o}</option>)}
        </select>
      ) : (
        <input
          name={f.name}
          type={f.type === "password" ? "password" : f.type === "date" ? "date" : f.name === "email" ? "email" : "text"}
          required={f.required}
          minLength={f.type === "password" ? 12 : undefined}
          autoComplete={f.type === "password" ? "new-password" : "off"}
          value={values[f.name] ?? ""}
          onChange={(e) => set(f.name, e.target.value)}
        />
      )}
      {f.hint && <small className="muted">{f.hint}</small>}
    </label>
  );

  return (
    <section aria-labelledby="create-title">
      <button type="button" className="link-button" onClick={onCancel}>← {role.label}</button>
      <h1 id="create-title">Nouveau compte : {role.label}</h1>
      {!superAdmin && (
        <p className="muted">
          Si ce CIN a déjà un compte, le rôle {role.role} lui est ajouté (l’e-mail doit être le même).
        </p>
      )}
      {error && <ErrorBox error={error} />}

      <form className="form" onSubmit={(e) => void submit(e)}>
        <fieldset>
          <legend>Identité</legend>
          <div className="grid">{compteFields.map(input)}</div>
        </fieldset>

        {role.fields.length > 0 && (
          <fieldset>
            <legend>{superAdmin ? "Connexion" : "Informations du rôle"}</legend>
            <div className="grid">{role.fields.map(input)}</div>
          </fieldset>
        )}

        {rules?.mode === "single" && (
          <fieldset>
            <legend>Établissement</legend>
            <div className="grid">
              <label className="field">
                <span>Établissement<abbr title="obligatoire"> *</abbr></span>
                <select name="etablissement_id" value={values.etablissement_id ?? ETABLISSEMENTS[0]} onChange={(e) => set("etablissement_id", e.target.value)}>
                  {ETABLISSEMENTS.map((code) => <option key={code} value={code}>{code}</option>)}
                </select>
              </label>
              <label className="field">
                <span>{rules.serviceLabel}</span>
                <input name="service_affectation" value={values.service_affectation ?? ""} onChange={(e) => set("service_affectation", e.target.value)} />
              </label>
            </div>
          </fieldset>
        )}

        {rules?.mode === "list" && (
          <fieldset>
            <legend>Établissements</legend>
            {rows.map((row, i) => (
              <div className="grid affectation-row" key={i}>
                <label className="field">
                  <span>Établissement</span>
                  <select value={row.etablissement_id}
                    onChange={(e) => setRows(rows.map((r, j) => (j === i ? { ...r, etablissement_id: e.target.value } : r)))}>
                    {ETABLISSEMENTS.map((code) => <option key={code} value={code}>{code}</option>)}
                  </select>
                </label>
                <label className="field">
                  <span>{rules.serviceLabel}{rules.serviceRequired && <abbr title="obligatoire"> *</abbr>}</span>
                  {rules.serviceOptions ? (
                    <select value={row.service_affectation}
                      onChange={(e) => setRows(rows.map((r, j) => (j === i ? { ...r, service_affectation: e.target.value } : r)))}>
                      {rules.serviceOptions.map((o) => <option key={o} value={o}>{o}</option>)}
                    </select>
                  ) : (
                    <input value={row.service_affectation} required={rules.serviceRequired}
                      onChange={(e) => setRows(rows.map((r, j) => (j === i ? { ...r, service_affectation: e.target.value } : r)))} />
                  )}
                </label>
                {rows.length > 1 && (
                  <button type="button" className="link-button" onClick={() => setRows(rows.filter((_, j) => j !== i))}>Retirer</button>
                )}
              </div>
            ))}
            <button type="button" className="button button-secondary"
              onClick={() => setRows([...rows, { etablissement_id: ETABLISSEMENTS[0], service_affectation: defaultService }])}>
              + Ajouter un établissement
            </button>
          </fieldset>
        )}

        <div className="form-actions">
          <button type="button" className="button button-secondary" onClick={onCancel}>Annuler</button>
          <button type="submit" className="button submit-action" disabled={busy}>
            {busy ? "Enregistrement…" : "Créer le compte"}
          </button>
        </div>
      </form>
    </section>
  );
}
