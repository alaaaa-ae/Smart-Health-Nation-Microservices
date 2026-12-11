import { useCallback, useEffect, useState } from 'react';
import { Bell, Check, RefreshCw } from 'lucide-react';
import { Link } from 'react-router-dom';
import { useAuth } from '../../../shared/auth/AuthContext';
import { StatusBadge } from '../../../shared/layout/StatusBadge';
import { describeApiError, formatDateTime } from '../../certification/utils/formatters';
import { aiGrcApi, type AiNotification } from '../api/aiGrcApi';

export function AiGrcNotificationsPage() {
  const { token, hasRole } = useAuth();
  const [items, setItems] = useState<AiNotification[]>([]);
  const [unread, setUnread] = useState(true);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [busyId, setBusyId] = useState<string | null>(null);

  const load = useCallback(async () => {
    if (!token) return;
    setLoading(true);
    setError(null);
    try { setItems(await aiGrcApi.notifications(token, unread)); }
    catch (err) { setError(describeApiError(err, 'Impossible de charger les notifications.')); }
    finally { setLoading(false); }
  }, [token, unread]);

  useEffect(() => { void load(); }, [load]);

  async function markRead(item: AiNotification) {
    if (!token) return;
    setBusyId(item.id);
    setError(null);
    try { await aiGrcApi.markNotificationRead(token, item.id); await load(); }
    catch (err) { setError(describeApiError(err, 'La notification n’a pas pu être marquée comme lue.')); }
    finally { setBusyId(null); }
  }

  const isAgent = hasRole('AGENT_AGENCE');
  return (
    <div className="stack">
      <div className="page-header"><div><h1>Notifications AI-GRC</h1><p className="page-subtitle">Les notifications sont personnelles. Seul leur destinataire peut les marquer comme lues.</p></div><button type="button" className="btn" onClick={() => void load()} disabled={loading}><RefreshCw size={15} />Actualiser</button></div>
      <section className="card">
        <div className="toolbar"><button type="button" className={unread ? 'btn btn-primary' : 'btn'} onClick={() => setUnread(true)}>Non lues</button><button type="button" className={!unread ? 'btn btn-primary' : 'btn'} onClick={() => setUnread(false)}>Toutes</button><span className="page-subtitle" style={{ margin: 0 }}>{items.length} notification{items.length === 1 ? '' : 's'}</span></div>
        {error && <div className="error-banner">{error}</div>}
        {loading && !items.length ? <div className="empty-state">Chargement des notifications…</div> : !items.length ? <div className="empty-state"><Bell size={22} style={{ marginBottom: '0.5rem' }} /><br />Aucune notification à afficher.</div> : <div className="stack">{items.map((item) => <article className="ai-grc-notification" key={item.id}><div className="ai-grc-notification-main"><div style={{ display: 'flex', gap: '0.55rem', alignItems: 'center', flexWrap: 'wrap' }}><StatusBadge status={item.type} />{!item.readAt && <span className="badge badge-warning">Non lue</span>}</div><p>{item.message}</p><span className="cell-sub">{formatDateTime(item.createdAt)}{item.aiId ? ` · IA ${item.aiId}` : ''}</span></div><div className="ai-grc-notification-actions">{item.aiId && (isAgent ? <Link className="btn btn-sm" to={`/ai-grc/review/${encodeURIComponent(item.aiId)}`}>Ouvrir le dossier</Link> : <Link className="btn btn-sm" to="/ai-grc/my-ais">Mes déclarations</Link>)}{!item.readAt && <button type="button" className="btn btn-sm" disabled={busyId === item.id} onClick={() => void markRead(item)}><Check size={14} />Marquer comme lue</button>}</div></article>)}</div>}
      </section>
    </div>
  );
}
