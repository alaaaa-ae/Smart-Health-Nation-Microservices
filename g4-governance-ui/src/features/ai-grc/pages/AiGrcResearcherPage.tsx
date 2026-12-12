import { useCallback, useEffect, useState, type FormEvent } from 'react';
import { ArrowRight, FilePlus2, RefreshCw, Save, Send, X } from 'lucide-react';
import { Link } from 'react-router-dom';
import { useAuth } from '../../../shared/auth/AuthContext';
import { StatusBadge, statusLabel } from '../../../shared/layout/StatusBadge';
import { describeApiError, formatDateTime } from '../../certification/utils/formatters';
import { aiGrcApi, type DeclarationItem, type DeclarationPayload, type DeclarationWriteResponse } from '../api/aiGrcApi';

const PAGE_SIZE = 10;

interface FormState {
  name: string;
  version: string;
  organization: string;
  publicSector: '' | 'true' | 'false';
  intendedUse: string;
  trainingDataSource: string;
  influencesClinicalDecision: '' | 'true' | 'false';
  humanOversight: '' | 'true' | 'false';
  patientImpact: '' | 'NONE' | 'LOW' | 'SERIOUS';
}

const emptyForm: FormState = {
  name: '', version: '', organization: '', publicSector: '', intendedUse: '', trainingDataSource: '',
  influencesClinicalDecision: '', humanOversight: '', patientImpact: '',
};

function booleanValue(value: FormState['publicSector']): boolean | undefined {
  if (value === 'true') return true;
  if (value === 'false') return false;
  return undefined;
}

function payloadFrom(form: FormState, requireSector: boolean): DeclarationPayload {
  const body: DeclarationPayload = {};
  if (form.name.trim()) body.name = form.name.trim();
  if (form.version.trim()) body.version = form.version.trim();
  if (form.organization.trim()) body.organization = form.organization.trim();
  const publicSector = booleanValue(form.publicSector);
  if (publicSector !== undefined) body.publicSector = publicSector;
  else if (requireSector) throw new Error('Indiquez si l’organisation relève du secteur public ou privé.');
  if (form.intendedUse.trim()) body.intendedUse = form.intendedUse.trim();
  if (form.trainingDataSource.trim()) body.trainingDataSource = form.trainingDataSource.trim();

  const questionnaire: NonNullable<DeclarationPayload['questionnaire']> = {};
  const clinical = booleanValue(form.influencesClinicalDecision);
  const oversight = booleanValue(form.humanOversight);
  if (clinical !== undefined) questionnaire.influencesClinicalDecision = clinical;
  if (oversight !== undefined) questionnaire.humanOversight = oversight;
  if (form.patientImpact) questionnaire.patientImpact = form.patientImpact;
  if (Object.keys(questionnaire).length) body.questionnaire = questionnaire;
  return body;
}

function missingFieldLabel(field: string): string {
  const labels: Record<string, string> = {
    name: 'Nom du système',
    version: 'Version',
    organization: 'Organisation',
    intendedUse: 'Usage prévu',
    trainingDataSource: 'Source des données d’entraînement',
    'questionnaire.influencesClinicalDecision': 'Influence sur une décision clinique',
    'questionnaire.humanOversight': 'Supervision humaine',
    'questionnaire.patientImpact': 'Impact sur le patient',
  };
  return labels[field] ?? field;
}

export function AiGrcResearcherPage() {
  const { token } = useAuth();
  const [data, setData] = useState<{ content: DeclarationItem[]; totalElements: number } | null>(null);
  const [form, setForm] = useState<FormState>(emptyForm);
  const [editingId, setEditingId] = useState<string | null>(null);
  const [formOpen, setFormOpen] = useState(false);
  const [writeResult, setWriteResult] = useState<DeclarationWriteResponse | null>(null);
  const [page, setPage] = useState(0);
  const [loading, setLoading] = useState(true);
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [formError, setFormError] = useState<string | null>(null);

  const load = useCallback(async () => {
    if (!token) return;
    setLoading(true);
    setError(null);
    try {
      setData(await aiGrcApi.listMine(token, page, PAGE_SIZE));
    } catch (err) {
      setError(describeApiError(err, 'Impossible de charger vos déclarations AI-GRC.'));
    } finally {
      setLoading(false);
    }
  }, [token, page]);

  useEffect(() => { void load(); }, [load]);

  function setField<K extends keyof FormState>(key: K, value: FormState[K]) {
    setForm((current) => ({ ...current, [key]: value }));
  }

  function startNew() {
    setFormOpen(true);
    setEditingId(null);
    setForm(emptyForm);
    setWriteResult(null);
    setFormError(null);
  }

  function startCompletion(declaration: DeclarationItem) {
    setFormOpen(true);
    setEditingId(declaration.aiId);
    setForm(emptyForm);
    setWriteResult(null);
    setFormError(null);
  }

  async function saveDeclaration(event: FormEvent) {
    event.preventDefault();
    if (!token) return;
    setSaving(true);
    setFormError(null);
    setWriteResult(null);
    try {
      const body = payloadFrom(form, !editingId);
      const result = editingId
        ? await aiGrcApi.patchDeclaration(token, editingId, body)
        : await aiGrcApi.createDeclaration(token, body);
      if (!editingId) setEditingId(result.aiId);
      setWriteResult(result);
      await load();
    } catch (err) {
      setFormError(describeApiError(err, 'La déclaration n’a pas pu être enregistrée.'));
    } finally {
      setSaving(false);
    }
  }

  async function resubmit() {
    if (!token || !editingId) return;
    setSaving(true);
    setFormError(null);
    try {
      setWriteResult(await aiGrcApi.resubmit(token, editingId));
      await load();
    } catch (err) {
      setFormError(describeApiError(err, 'La déclaration n’a pas pu être resoumise.'));
    } finally {
      setSaving(false);
    }
  }

  const rows = data?.content ?? [];
  const total = data?.totalElements ?? 0;
  const totalPages = Math.max(1, Math.ceil(total / PAGE_SIZE));

  return (
    <div className="stack">
      <div className="page-header">
        <div>
          <h1>Mes systèmes d’IA</h1>
          <p className="page-subtitle">Déposez une déclaration, complétez un dossier incomplet et suivez son avancement dans le registre de gouvernance.</p>
        </div>
        <div style={{ display: 'flex', gap: '0.5rem', flexWrap: 'wrap' }}>
          <button type="button" className="btn" onClick={() => void load()} disabled={loading}><RefreshCw size={15} />Actualiser</button>
          <button type="button" className="btn btn-primary" onClick={startNew}><FilePlus2 size={15} />Nouvelle déclaration</button>
        </div>
      </div>

      {error && <div className="error-banner">{error}</div>}

      {formOpen ? (
        <section className="card stack" aria-labelledby="ai-grc-form-title">
          <div className="section-title">
            <div>
              <h2 id="ai-grc-form-title">{editingId ? 'Déclaration et compléments' : 'Nouvelle déclaration'}</h2>
              {editingId && <p className="page-subtitle">Identifiant conservé : <code>{editingId}</code></p>}
            </div>
            <button type="button" className="btn btn-sm" onClick={() => { setFormOpen(false); setWriteResult(null); }} aria-label="Fermer le formulaire"><X size={15} />Fermer</button>
          </div>

          {editingId && !writeResult && (
            <div className="info-banner">Le service ne renvoie pas le contenu complet d’une déclaration existante. Saisissez les champs à ajouter ou corriger; les champs laissés vides ne seront pas remplacés.</div>
          )}

          {formError && <div className="error-banner" role="alert">{formError}</div>}
          {writeResult && (
            <div className={writeResult.complete ? 'success-banner' : 'warning-banner'} role="status">
              <strong>{writeResult.complete ? 'Déclaration complète.' : 'Déclaration incomplète.'}</strong>{' '}
              {writeResult.status === 'PRE_CLASSIFIED'
                ? 'Elle est transmise à la file de révision de l’Agence.'
                : writeResult.complete
                  ? 'Enregistrez les compléments puis resoumettez pour transmettre le dossier.'
                  : 'Ajoutez les champs manquants ci-dessous.'}
              {writeResult.missingFields.length > 0 && (
                <ul style={{ margin: '0.5rem 0 0 1.2rem' }}>{writeResult.missingFields.map((field) => <li key={field}>{missingFieldLabel(field)}</li>)}</ul>
              )}
              {writeResult.incompleteDeadline && <div style={{ marginTop: '0.45rem' }}>Échéance de complétion : {formatDateTime(writeResult.incompleteDeadline)}</div>}
              {writeResult.complete && writeResult.status === 'INCOMPLETE' && (
                <button type="button" className="btn btn-sm btn-primary" style={{ marginTop: '0.7rem' }} disabled={saving} onClick={() => void resubmit()}><Send size={14} />{saving ? 'Envoi…' : 'Resoumettre la même déclaration'}</button>
              )}
            </div>
          )}

          {writeResult?.status !== 'PRE_CLASSIFIED' && <form className="stack" onSubmit={(e) => void saveDeclaration(e)}>
            <div className="grid-2">
              <div className="field"><label htmlFor="ai-name">Nom du système d’IA</label><input id="ai-name" className="text-input" maxLength={200} value={form.name} onChange={(e) => setField('name', e.target.value)} /></div>
              <div className="field"><label htmlFor="ai-version">Version</label><input id="ai-version" className="text-input" maxLength={200} value={form.version} onChange={(e) => setField('version', e.target.value)} /></div>
              <div className="field"><label htmlFor="ai-org">Organisation</label><input id="ai-org" className="text-input" maxLength={200} value={form.organization} onChange={(e) => setField('organization', e.target.value)} /></div>
              <div className="field"><label htmlFor="ai-sector">Secteur</label><select id="ai-sector" className="select-input" value={form.publicSector} onChange={(e) => setField('publicSector', e.target.value as FormState['publicSector'])}><option value="">{editingId ? 'Ne pas modifier' : 'Choisir'}</option><option value="true">Public</option><option value="false">Privé</option></select></div>
              <div className="field"><label htmlFor="ai-use">Usage prévu</label><textarea id="ai-use" className="textarea-input" value={form.intendedUse} onChange={(e) => setField('intendedUse', e.target.value)} /></div>
              <div className="field"><label htmlFor="ai-training">Source des données d’entraînement</label><textarea id="ai-training" className="textarea-input" value={form.trainingDataSource} onChange={(e) => setField('trainingDataSource', e.target.value)} /></div>
            </div>
            <div className="card stack" style={{ background: 'var(--surface-sunken)' }}>
              <h3>Questionnaire de risque</h3>
              <div className="grid-3">
                <div className="field"><label htmlFor="ai-clinical">Influence une décision clinique ?</label><select id="ai-clinical" className="select-input" value={form.influencesClinicalDecision} onChange={(e) => setField('influencesClinicalDecision', e.target.value as FormState['influencesClinicalDecision'])}><option value="">Non renseigné</option><option value="true">Oui</option><option value="false">Non</option></select></div>
                <div className="field"><label htmlFor="ai-oversight">Supervision humaine ?</label><select id="ai-oversight" className="select-input" value={form.humanOversight} onChange={(e) => setField('humanOversight', e.target.value as FormState['humanOversight'])}><option value="">Non renseignée</option><option value="true">Oui</option><option value="false">Non</option></select></div>
                <div className="field"><label htmlFor="ai-impact">Impact potentiel sur le patient</label><select id="ai-impact" className="select-input" value={form.patientImpact} onChange={(e) => setField('patientImpact', e.target.value as FormState['patientImpact'])}><option value="">Non renseigné</option><option value="NONE">Aucun</option><option value="LOW">Faible</option><option value="SERIOUS">Sérieux</option></select></div>
              </div>
              <p className="page-subtitle" style={{ marginTop: 0 }}>Le préclassement est généré par S1 après complétion. La classe proposée est examinée par un agent de l’Agence.</p>
            </div>
            <div style={{ display: 'flex', gap: '0.5rem', flexWrap: 'wrap' }}>
              <button type="submit" className="btn btn-primary" disabled={saving}><Save size={15} />{saving ? 'Enregistrement…' : editingId ? 'Enregistrer les compléments' : 'Créer la déclaration'}</button>
            </div>
          </form>}
        </section>
      ) : (
        <section className="card">
          <div className="section-title"><div><h2>Vos déclarations</h2><p className="page-subtitle">Les déclarations incomplètes gardent le même identifiant pendant les corrections.</p></div></div>
          {loading && !data ? <div className="empty-state">Chargement des déclarations…</div> : rows.length === 0 ? (
            <div className="empty-state">Vous n’avez pas encore de déclaration. Créez-en une pour commencer.</div>
          ) : (
            <>
              <div className="table-wrap"><table className="table"><thead><tr><th>Système d’IA</th><th>Organisation</th><th>Statut</th><th>Échéance</th><th>Déclaré le</th><th>Actions</th></tr></thead><tbody>
                {rows.map((row) => <tr key={row.aiId}>
                  <td><strong>{row.name || 'Nom à compléter'}</strong><div className="cell-sub">{row.version ? `Version ${row.version}` : row.aiId}</div></td>
                  <td>{row.organization || '—'}</td>
                  <td><StatusBadge status={row.status} /></td>
                  <td>{row.incompleteDeadline ? formatDateTime(row.incompleteDeadline) : '—'}</td>
                  <td>{formatDateTime(row.declaredAt)}</td>
                  <td><div style={{ display: 'flex', gap: '0.4rem', flexWrap: 'wrap' }}>
                    {row.status === 'INCOMPLETE' && <button type="button" className="btn btn-sm btn-primary" onClick={() => startCompletion(row)}>Compléter</button>}
                    {row.status === 'REGISTERED' && <Link className="btn btn-sm" to={`/certification/dossiers/mine?aiId=${encodeURIComponent(row.aiId)}#nouveau`}>Ouvrir dans S2 <ArrowRight size={13} /></Link>}
                  </div></td>
                </tr>)}
              </tbody></table></div>
              <div className="pagination"><span>{total} déclaration{total > 1 ? 's' : ''} · Page {page + 1} / {totalPages}</span><div style={{ display: 'flex', gap: '0.5rem' }}><button type="button" className="btn btn-sm" disabled={page === 0 || loading} onClick={() => setPage((v) => Math.max(0, v - 1))}>Précédent</button><button type="button" className="btn btn-sm" disabled={page + 1 >= totalPages || loading} onClick={() => setPage((v) => v + 1)}>Suivant</button></div></div>
            </>
          )}
        </section>
      )}
      <p className="cell-sub">États possibles : {['INCOMPLETE', 'PRE_CLASSIFIED', 'ASSIGNED', 'REQUIREMENTS_REVIEW', 'REGISTERED', 'REJECTED', 'ABANDONED'].map((s, i) => <span key={s}>{i ? ' · ' : ''}{statusLabel(s)}</span>)}</p>
    </div>
  );
}
