import { useCallback, useEffect, useState } from 'react';
import { RefreshCw, ClipboardCheck, Search } from 'lucide-react';
import { Link } from 'react-router-dom';
import { useAuth } from '../../../shared/auth/AuthContext';
import { StatusBadge } from '../../../shared/layout/StatusBadge';
import { describeApiError, formatDateTime } from '../../certification/utils/formatters';
import { aiGrcApi, type QueueItem } from '../api/aiGrcApi';

export function AiGrcReviewQueuePage() {
  const { token, user } = useAuth();
  const [mine, setMine] = useState(false);
  const [items, setItems] = useState<QueueItem[]>([]);
  const [total, setTotal] = useState(0);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const load = useCallback(async () => {
    if (!token) return;
    setLoading(true);
    setError(null);
    try {
      const page = await aiGrcApi.listQueue(token, mine, 0, 50);
      setItems(page.content);
      setTotal(page.totalElements);
    } catch (err) {
      setError(describeApiError(err, 'Impossible de charger la file de révision AI-GRC.'));
    } finally {
      setLoading(false);
    }
  }, [token, mine]);

  useEffect(() => { void load(); }, [load]);

  return (
    <div className="stack">
      <div className="page-header">
        <div><h1>Révision des déclarations IA</h1><p className="page-subtitle">Examinez le préclassement, réclamez un dossier puis validez sa classe de risque.</p></div>
        <button type="button" className="btn" onClick={() => void load()} disabled={loading}><RefreshCw size={15} />Actualiser</button>
      </div>
      <section className="card">
        <div className="toolbar">
          <button type="button" className={mine ? 'btn' : 'btn btn-primary'} onClick={() => setMine(false)}><Search size={14} />Tous les dossiers</button>
          <button type="button" className={mine ? 'btn btn-primary' : 'btn'} onClick={() => setMine(true)}><ClipboardCheck size={14} />Mes dossiers réclamés</button>
          <span className="page-subtitle" style={{ margin: 0 }}>{total} dossier{total > 1 ? 's' : ''}</span>
        </div>
        {error && <div className="error-banner">{error}</div>}
        {loading && items.length === 0 ? <div className="empty-state">Chargement de la file…</div> : items.length === 0 ? (
          <div className="empty-state">Aucun dossier dans cette file.</div>
        ) : (
          <div className="table-wrap"><table className="table"><thead><tr><th>Système d’IA</th><th>Organisation</th><th>Statut</th><th>Préclassement</th><th>Agent</th><th>Soumis le</th><th></th></tr></thead><tbody>
            {items.map((item) => <tr key={item.aiId}>
              <td><strong>{item.name || 'Nom à compléter'}</strong><div className="cell-sub">{item.aiId}</div></td>
              <td>{item.organization || '—'}</td>
              <td><StatusBadge status={item.status} /></td>
              <td>{item.autoClass ? <StatusBadge status={item.autoClass} /> : '—'}</td>
              <td>{item.assignedAgentUid === user?.uid ? <span className="badge badge-success">Vous</span> : item.assignedAgentUid || 'À réclamer'}</td>
              <td>{formatDateTime(item.submittedAt)}</td>
              <td><Link className="btn btn-sm btn-primary" to={`/ai-grc/review/${encodeURIComponent(item.aiId)}`}>{item.assignedAgentUid === user?.uid ? 'Continuer' : item.status === 'PRE_CLASSIFIED' ? 'Examiner' : 'Consulter'}</Link></td>
            </tr>)}
          </tbody></table></div>
        )}
      </section>
    </div>
  );
}
