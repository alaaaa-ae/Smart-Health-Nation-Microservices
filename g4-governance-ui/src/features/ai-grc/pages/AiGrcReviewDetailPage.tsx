import { useCallback, useEffect, useState, type FormEvent } from 'react';
import { ArrowLeft, Check, CircleAlert, RefreshCw, Send, ShieldCheck, XCircle } from 'lucide-react';
import { Link, useParams } from 'react-router-dom';
import { useAuth } from '../../../shared/auth/AuthContext';
import { StatusBadge } from '../../../shared/layout/StatusBadge';
import { describeApiError, formatDateTime } from '../../certification/utils/formatters';
import { aiGrcApi, type AiSystemLookup, type Classification, type ImpactAnalysis, type Requirement, type RiskClass } from '../api/aiGrcApi';

const REQUIREMENT_LABELS: Record<Requirement['code'], string> = {
  RESPONSIBILITY: 'Responsabilité',
  EXPLAINABILITY: 'Explicabilité',
  HUMAN_OVERSIGHT: 'Supervision humaine',
  PRIOR_CERTIFICATION: 'Certification préalable (risque élevé)',
};

export function AiGrcReviewDetailPage() {
  const { id = '' } = useParams();
  const { token } = useAuth();
  const [system, setSystem] = useState<AiSystemLookup | null>(null);
  const [classification, setClassification] = useState<Classification | null>(null);
  const [requirements, setRequirements] = useState<Requirement[]>([]);
  const [analyses, setAnalyses] = useState<ImpactAnalysis[]>([]);
  const [riskClass, setRiskClass] = useState<RiskClass>('LOW');
  const [justification, setJustification] = useState('');
  const [impactContent, setImpactContent] = useState('');
  const [opinion, setOpinion] = useState('');
  const [rejectionReason, setRejectionReason] = useState('');
  const [loading, setLoading] = useState(true);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);

  const load = useCallback(async () => {
    if (!token || !id) return;
    setLoading(true);
    setError(null);
    try {
      const [profile, classificationResult] = await Promise.all([
        aiGrcApi.lookup(token, id),
        aiGrcApi.classification(token, id),
      ]);
      setSystem(profile);
      setClassification(classificationResult);
      setRiskClass(classificationResult.riskClass ?? classificationResult.autoClass ?? 'LOW');
      if (['CLASSIFIED', 'IMPACT_ANALYSIS', 'REQUIREMENTS_REVIEW'].includes(profile.status)) {
        const [reqs, impactRows] = await Promise.all([
          aiGrcApi.requirements(token, id),
          aiGrcApi.listImpactAnalyses(token, id),
        ]);
        setRequirements(reqs);
        setAnalyses(impactRows);
      } else {
        setRequirements([]);
        setAnalyses([]);
      }
    } catch (err) {
      setError(describeApiError(err, 'Impossible de charger le dossier AI-GRC.'));
    } finally {
      setLoading(false);
    }
  }, [token, id]);

  useEffect(() => { void load(); }, [load]);

  async function perform(action: () => Promise<unknown>, successMessage: string) {
    setBusy(true);
    setError(null);
    setNotice(null);
    try {
      await action();
      setNotice(successMessage);
      await load();
    } catch (err) {
      setError(describeApiError(err, 'L’action n’a pas pu être effectuée.'));
    } finally {
      setBusy(false);
    }
  }

  function validateClass(event: FormEvent) {
    event.preventDefault();
    if (!token) return;
    if (riskClass !== classification?.autoClass && !justification.trim()) {
      setError('Une justification est obligatoire pour modifier la classe proposée.');
      return;
    }
    void perform(() => aiGrcApi.validateClassification(token, id, { riskClass, justification: justification.trim() || undefined }), 'Classe de risque validée.');
  }

  function createImpact(event: FormEvent) {
    event.preventDefault();
    if (!token || !impactContent.trim()) return;
    void perform(() => aiGrcApi.createImpactAnalysis(token, id, impactContent.trim()), 'Analyse d’impact enregistrée.');
    setImpactContent('');
  }

  function recordOpinion(event: FormEvent, analysisId: string) {
    event.preventDefault();
    if (!token || !opinion.trim()) return;
    void perform(() => aiGrcApi.saveCndpOpinion(token, id, analysisId, opinion.trim()), 'Avis CNDP simulé enregistré.');
    setOpinion('');
  }

  function updateRequirement(item: Requirement, status: Requirement['status']) {
    if (!token) return;
    void perform(() => aiGrcApi.updateRequirement(token, id, item.code, status, item.comment ?? undefined), `Exigence « ${REQUIREMENT_LABELS[item.code]} » mise à jour.`);
  }

  const activeAnalysis = analyses.find((analysis) => !analysis.cndpOpinionAt);
  const requirementsReady = requirements.filter((item) => item.code !== 'PRIOR_CERTIFICATION' || classification?.riskClass === 'HIGH')
    .every((item) => item.status === 'COMPLIANT');
  const impactReady = classification?.riskClass !== 'HIGH' || analyses.some((analysis) => Boolean(analysis.cndpOpinionAt));
  const canPublish = system?.status === 'REQUIREMENTS_REVIEW' && requirementsReady && impactReady;

  if (loading && !system) return <div className="card empty-state">Chargement du dossier…</div>;
  if (!system) return <div className="stack"><Link className="back-link" to="/ai-grc/review"><ArrowLeft size={15} />Retour à la file</Link>{error && <div className="error-banner">{error}</div>}</div>;

  return (
    <div className="stack">
      <Link className="back-link" to="/ai-grc/review"><ArrowLeft size={15} />Retour à la file de révision</Link>
      <div className="page-header">
        <div><h1>{system.name || 'Déclaration sans nom'}</h1><p className="page-subtitle">{system.organization || 'Organisation non renseignée'} · Version {system.version || '—'} · Identifiant <code>{system.aiId}</code></p></div>
        <div style={{ display: 'flex', gap: '0.5rem', alignItems: 'center', flexWrap: 'wrap' }}><StatusBadge status={system.status} />{system.riskClass && <StatusBadge status={system.riskClass} />}<button type="button" className="btn btn-sm" onClick={() => void load()} disabled={loading}><RefreshCw size={14} />Actualiser</button></div>
      </div>
      {error && <div className="error-banner" role="alert">{error}</div>}
      {notice && <div className="success-banner" role="status">{notice}</div>}

      <section className="card stack">
        <div className="section-title"><div><h2>Classification du risque</h2><p className="page-subtitle">Le préclassement est une proposition; l’agent enregistre la classe validée.</p></div></div>
        <div className="kv-list"><div><div className="kv-label">Classe automatique</div><div className="kv-value">{classification?.autoClass ? <StatusBadge status={classification.autoClass} /> : '—'}</div></div><div><div className="kv-label">Classe validée</div><div className="kv-value">{classification?.riskClass ? <StatusBadge status={classification.riskClass} /> : 'En attente'}</div></div><div><div className="kv-label">Public / privé</div><div className="kv-value">{system.publicSector ? 'Public' : 'Privé'}</div></div></div>
        {system.status === 'PRE_CLASSIFIED' && <button type="button" className="btn btn-primary" disabled={busy} onClick={() => token && void perform(() => aiGrcApi.claim(token, id), 'Dossier réclamé. Vous pouvez valider sa classification.')}><ShieldCheck size={15} />{busy ? 'Traitement…' : 'Réclamer ce dossier'}</button>}
        {system.status === 'ASSIGNED' && <form className="stack" onSubmit={validateClass}>
          <div className="grid-2"><div className="field"><label htmlFor="validated-class">Classe retenue</label><select id="validated-class" className="select-input" value={riskClass} onChange={(e) => setRiskClass(e.target.value as RiskClass)}><option value="LOW">Faible</option><option value="MEDIUM">Moyen</option><option value="HIGH">Élevé</option></select></div><div className="field"><label htmlFor="class-justification">Justification {riskClass !== classification?.autoClass ? '(obligatoire pour un changement)' : '(facultative)'}</label><textarea id="class-justification" className="textarea-input" value={justification} onChange={(e) => setJustification(e.target.value)} /></div></div>
          <div><button type="submit" className="btn btn-primary" disabled={busy}><Check size={15} />Valider la classe</button></div>
        </form>}
      </section>

      {classification?.riskClass === 'HIGH' && ['CLASSIFIED', 'IMPACT_ANALYSIS', 'REQUIREMENTS_REVIEW'].includes(system.status) && <section className="card stack">
        <div className="section-title"><div><h2>Analyse d’impact et avis CNDP</h2><p className="page-subtitle">Parcours requis pour le risque élevé. L’avis enregistré dans cette application est simulé; aucun échange réel avec la CNDP n’a lieu.</p></div></div>
        {analyses.map((analysis) => <div key={analysis.analysisId} className="info-banner"><strong>Analyse d’impact</strong><p style={{ marginTop: '0.35rem', whiteSpace: 'pre-wrap' }}>{analysis.content}</p>{analysis.cndpOpinionAt ? <p style={{ marginTop: '0.5rem' }}><strong>Avis simulé · {formatDateTime(analysis.cndpOpinionAt)}</strong><br />{analysis.cndpOpinion}</p> : <form className="stack" style={{ marginTop: '0.7rem' }} onSubmit={(e) => recordOpinion(e, analysis.analysisId)}><div className="field"><label htmlFor={`opinion-${analysis.analysisId}`}>Avis CNDP simulé</label><textarea id={`opinion-${analysis.analysisId}`} className="textarea-input" value={opinion} onChange={(e) => setOpinion(e.target.value)} required /></div><button type="submit" className="btn btn-primary" disabled={busy}>Enregistrer l’avis simulé</button></form>}</div>)}
        {!analyses.length && <form className="stack" onSubmit={createImpact}><div className="field"><label htmlFor="impact-content">Contenu de l’analyse d’impact</label><textarea id="impact-content" className="textarea-input" maxLength={20000} value={impactContent} onChange={(e) => setImpactContent(e.target.value)} required /></div><button type="submit" className="btn btn-primary" disabled={busy || !impactContent.trim()}><Send size={14} />Enregistrer l’analyse d’impact</button></form>}
        {activeAnalysis && <p className="page-subtitle">Ajoutez l’avis simulé à l’analyse avant de poursuivre vers les exigences.</p>}
      </section>}

      {requirements.length > 0 && <section className="card stack">
        <div className="section-title"><div><h2>Exigences de conformité</h2><p className="page-subtitle">Sélectionnez l’état vérifié pour chaque exigence applicable.</p></div></div>
        <div className="stack">{requirements.filter((item) => item.code !== 'PRIOR_CERTIFICATION' || classification?.riskClass === 'HIGH').map((item) => <div className="ai-grc-requirement" key={item.code}><div><strong>{REQUIREMENT_LABELS[item.code]}</strong><div className="cell-sub">{item.checkedAt ? `Vérifiée le ${formatDateTime(item.checkedAt)}` : 'Pas encore vérifiée'}{item.comment ? ` · ${item.comment}` : ''}</div></div><div style={{ display: 'flex', gap: '0.4rem', alignItems: 'center', flexWrap: 'wrap' }}><StatusBadge status={item.status} /><select className="select-input" aria-label={`État : ${REQUIREMENT_LABELS[item.code]}`} value={item.status} onChange={(e) => updateRequirement(item, e.target.value as Requirement['status'])}><option value="PENDING">En attente</option><option value="COMPLIANT">Conforme</option><option value="NON_COMPLIANT">Non conforme</option></select></div></div>)}</div>
        {system.status === 'REQUIREMENTS_REVIEW' && <div className="toolbar" style={{ marginBottom: 0 }}>
          <button type="button" className="btn btn-danger" disabled={busy} onClick={() => { if (!token || !rejectionReason.trim()) return; void perform(() => aiGrcApi.reject(token, id, rejectionReason.trim()), 'Déclaration rejetée avec motif.'); }}><XCircle size={15} />Rejeter</button>
          <input aria-label="Motif de rejet" className="text-input" placeholder="Motif obligatoire pour rejeter" value={rejectionReason} onChange={(e) => setRejectionReason(e.target.value)} />
          <button type="button" className="btn btn-primary" disabled={busy || !canPublish} title={!canPublish ? 'Toutes les exigences et étapes applicables doivent être complétées.' : undefined} onClick={() => token && void perform(() => aiGrcApi.publish(token, id), 'Système d’IA publié au registre.')}>Publier au registre</button>
          {!canPublish && <span className="page-subtitle"><CircleAlert size={14} style={{ verticalAlign: 'middle' }} /> Complétez les exigences et, pour le risque élevé, l’avis simulé.</span>}
        </div>}
      </section>}
    </div>
  );
}
