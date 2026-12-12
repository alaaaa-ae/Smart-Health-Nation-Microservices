import { useCallback, useEffect, useState, type FormEvent } from 'react';
import { ArrowRight, BarChart3, RefreshCw, Search } from 'lucide-react';
import { Link } from 'react-router-dom';
import { useAuth } from '../../../shared/auth/AuthContext';
import { StatusBadge } from '../../../shared/layout/StatusBadge';
import { describeApiError, formatDateTime } from '../../certification/utils/formatters';
import { aiGrcApi, type RegistryItem, type RegistryStats, type RiskClass } from '../api/aiGrcApi';

const PAGE_SIZE = 20;

export function AiGrcRegistryPage() {
  const { token, hasRole } = useAuth();
  const [items, setItems] = useState<RegistryItem[]>([]);
  const [stats, setStats] = useState<RegistryStats | null>(null);
  const [queryInput, setQueryInput] = useState('');
  const [query, setQuery] = useState('');
  const [riskClass, setRiskClass] = useState<RiskClass | ''>('');
  const [page, setPage] = useState(0);
  const [total, setTotal] = useState(0);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const load = useCallback(async () => {
    if (!token) return;
    setLoading(true);
    setError(null);
    try {
      const response = await aiGrcApi.searchRegistry(token, query, riskClass || undefined, page, PAGE_SIZE);
      setItems(response.content);
      setTotal(response.totalElements);
      if (hasRole('AGENT_AGENCE')) {
        try { setStats(await aiGrcApi.registryStats(token)); } catch { setStats(null); }
      } else setStats(null);
    } catch (err) {
      setError(describeApiError(err, 'Impossible de charger le registre AI-GRC.'));
    } finally {
      setLoading(false);
    }
  }, [token, query, riskClass, page, hasRole]);

  useEffect(() => { void load(); }, [load]);

  function search(event: FormEvent) {
    event.preventDefault();
    setPage(0);
    setQuery(queryInput.trim());
  }

  const totalPages = Math.max(1, Math.ceil(total / PAGE_SIZE));

  return (
    <div className="stack">
      <div className="page-header"><div><h1>Registre des systèmes d’IA</h1><p className="page-subtitle">Le registre présente uniquement les systèmes publiés après la procédure de revue.</p></div><button type="button" className="btn" onClick={() => void load()} disabled={loading}><RefreshCw size={15} />Actualiser</button></div>
      {stats && <section className="grid-3" aria-label="Statistiques du registre"><div className="card"><span className="kpi-label">IA enregistrées</span><strong className="kpi-value">{stats.registeredAis}</strong></div><div className="card"><span className="kpi-label">Répartition des risques</span><strong className="kpi-value"><StatusBadge status="LOW" /> {stats.lowRisk} · <StatusBadge status="MEDIUM" /> {stats.mediumRisk} · <StatusBadge status="HIGH" /> {stats.highRisk}</strong></div><div className="card"><span className="kpi-label"><BarChart3 size={13} /> Secteur public</span><strong className="kpi-value">{stats.publicSectorAis}</strong></div></section>}
      <section className="card">
        <form className="toolbar" onSubmit={search}>
          <div className="field" style={{ flex: '1 1 260px' }}><label htmlFor="ai-registry-q">Nom ou organisation</label><input id="ai-registry-q" className="text-input" value={queryInput} onChange={(e) => setQueryInput(e.target.value)} placeholder="Rechercher dans le registre" /></div>
          <div className="field"><label htmlFor="ai-registry-risk">Classe de risque</label><select id="ai-registry-risk" className="select-input" value={riskClass} onChange={(e) => { setPage(0); setRiskClass(e.target.value as RiskClass | ''); }}><option value="">Toutes</option><option value="LOW">Faible</option><option value="MEDIUM">Moyen</option><option value="HIGH">Élevé</option></select></div>
          <button type="submit" className="btn btn-primary"><Search size={15} />Rechercher</button>
        </form>
        {error && <div className="error-banner">{error}</div>}
        {loading && !items.length ? <div className="empty-state">Chargement du registre…</div> : !items.length ? <div className="empty-state">Aucun système enregistré ne correspond à cette recherche.</div> : <div className="table-wrap"><table className="table"><thead><tr><th>Système d’IA</th><th>Organisation</th><th>Secteur</th><th>Classe validée</th><th>Enregistré le</th><th>Certification</th></tr></thead><tbody>{items.map((item) => <tr key={item.aiId}><td><strong>{item.name || '—'}</strong><div className="cell-sub">Version {item.version || '—'} · {item.aiId}</div></td><td>{item.organization || '—'}</td><td>{item.publicSector ? 'Public' : 'Privé'}</td><td>{item.riskClass ? <StatusBadge status={item.riskClass} /> : '—'}</td><td>{formatDateTime(item.registeredAt)}</td><td><Link className="btn btn-sm" to={`/certification/dossiers/mine?aiId=${encodeURIComponent(item.aiId)}#nouveau`}>Ouvrir dans S2 <ArrowRight size={13} /></Link></td></tr>)}</tbody></table></div>}
        <div className="pagination"><span>{total} système{total > 1 ? 's' : ''} · Page {page + 1} / {totalPages}</span><div style={{ display: 'flex', gap: '0.5rem' }}><button type="button" className="btn btn-sm" disabled={page <= 0 || loading} onClick={() => setPage((v) => Math.max(0, v - 1))}>Précédent</button><button type="button" className="btn btn-sm" disabled={page + 1 >= totalPages || loading} onClick={() => setPage((v) => v + 1)}>Suivant</button></div></div>
      </section>
    </div>
  );
}
