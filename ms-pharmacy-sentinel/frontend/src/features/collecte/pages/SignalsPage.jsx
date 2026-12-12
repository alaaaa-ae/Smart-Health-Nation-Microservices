import React, { useState } from 'react';
import AdminLayout from '../../../shared/layout/PharmacyAdminLayout';
import useData from '../../../shared/hooks/useData';
import Button from '../../../shared/ui/Button';
import DataTableCard, { useRegistryTable } from '../../../shared/ui/DataTableCard';
import Icon from '../../../shared/ui/Icon';
import { callApi, errorMessage, regionLabels } from '../api';
import '../collecte.css';

const number = new Intl.NumberFormat('fr-MA', { maximumFractionDigits: 2 });
const date = new Intl.DateTimeFormat('fr-MA', { dateStyle: 'short', timeZone: 'UTC' });
const types = {
  SALES_SPIKE: ['Pic de ventes', 'Ventes de la semaine (boîtes)'],
  SHORTAGE_CLUSTER: ['Ruptures groupées', 'Officines en rupture'],
  MISSING_REPORTS: ['Collecte manquante', 'Participation (%)'],
};
const statuses = { NEW: 'Nouveau', DISMISSED: 'Classé sans suite', ESCALATED: 'Transmis aux alertes' };

export default function SignalsPage({ token }) {
  const [status, setStatus] = useState('NEW');
  const [region, setRegion] = useState('');
  const [revision, setRevision] = useState(0);
  const [pending, setPending] = useState(false);
  const [message, setMessage] = useState(null);
  const params = new URLSearchParams({ limit: '200', r: String(revision) });
  if (status) params.set('status', status);
  if (region) params.set('region', region);
  const signals = useData(`/surveillance/signals?${params}`, token);
  const table = useRegistryTable(signals.data || []);

  async function act(path, data, success) {
    setPending(true); setMessage(null);
    try {
      const response = await callApi(path, { token, method: 'POST', data });
      setMessage(response.ok ? ['success', success(response.body)] : ['error', errorMessage(response)]);
      if (response.ok) setRevision(value => value + 1);
    } catch {
      setMessage(['error', 'Impossible de terminer cette opération. Réessayez.']);
    } finally {
      setPending(false);
    }
  }

  function runDetection() {
    act('/surveillance/run', undefined, body =>
      `Détection lancée pour le ${body.referenceDay} : ${body.created} nouveau(x) signal(aux), ${body.candidates - body.created} déjà connu(s).`);
  }

  function dismiss(signal) {
    const note = window.prompt('Motif du classement sans suite (obligatoire) :');
    if (note === null) return;
    act(`/surveillance/signals/${signal.id}/dismiss`, { note }, () => 'Signal classé sans suite.');
  }

  function escalate(signal) {
    const note = window.prompt('Commentaire pour le module d’alertes (optionnel) :', '');
    if (note === null) return;
    act(`/surveillance/signals/${signal.id}/escalate`, { note }, () => 'Signal transmis au module d’alertes pour validation.');
  }

  return <AdminLayout compact title="Signaux sanitaires"
    subtitle="Écarts statistiques détectés sur les ventes, les ruptures et la collecte. À examiner avant toute alerte."
    action={<Button variant="primary" onClick={runDetection} disabled={pending}><Icon name="warning" />Lancer la détection</Button>}>
    <div className="safety-disclaimer"><Icon name="warning" /> Un signal n’est pas une épidémie confirmée : il ne devient une alerte qu’après validation humaine.</div>
    {message && <p className={`safety-feedback ${message[0]}`} role={message[0] === 'error' ? 'alert' : 'status'}>{message[1]}</p>}
    <DataTableCard title="Signaux détectés"
      note={signals.data && `${number.format(signals.data.length)} signal(aux)${signals.data.length === 200 ? ' · limite de 200 par recherche' : ''}`}
      loading={signals.loading} error={signals.error} empty={!table.rows.length && 'Aucun signal pour ces filtres.'}
      pagination={table.pagination} toolbar={<div className="admin-table-controls">
      <label>Statut<select value={status} onChange={event => { setStatus(event.target.value); table.pagination.setPage(1); }}>
        <option value="">Tous</option>
        {Object.entries(statuses).map(([value, label]) => <option key={value} value={value}>{label}</option>)}
      </select></label>
      <label>Région<select value={region} onChange={event => { setRegion(event.target.value); table.pagination.setPage(1); }}>
        <option value="">Toutes</option>
        {Object.entries(regionLabels).map(([value, label]) => <option key={value} value={value}>{label}</option>)}
      </select></label>
    </div>}>
        <table className="registry-table registry-table-compact admin-signals-table">
          <thead><tr><th scope="col">Signal</th><th scope="col">Région et période</th><th scope="col" className="admin-number">Observé</th>
            <th scope="col" className="admin-number">Attendu</th><th scope="col" className="admin-number">Score</th>
            <th scope="col">Statut</th><th scope="col">Actions</th></tr></thead>
          <tbody>{table.rows.map(signal => {
            const [label, measure] = types[signal.type] || [signal.type, ''];
            return <tr key={signal.id}>
              <td><strong>{label}</strong>{signal.subject && <small>{signal.subject.split('|').pop()}</small>}<small>{measure}</small></td>
              <td><strong>{signal.regionLabel}</strong><small>{date.formatRange(new Date(signal.periodStart), new Date(signal.periodEnd))}</small></td>
              <td className="admin-number">{number.format(signal.observed)}</td>
              <td className="admin-number">{number.format(signal.expected)}</td>
              <td className="admin-number">{number.format(signal.score)}</td>
              <td><span className={`safety-status ${signal.status === 'ESCALATED' ? 'accepted' : signal.status === 'DISMISSED' ? 'rejected' : ''}`}>
                {statuses[signal.status]}</span>{signal.reviewNote && <small>{signal.reviewNote}</small>}</td>
              <td>{signal.status === 'NEW' && <div className="collecte-row-actions">
                <Button onClick={() => escalate(signal)} disabled={pending}>Transmettre</Button>
                <Button onClick={() => dismiss(signal)} disabled={pending}>Classer</Button>
              </div>}</td>
            </tr>;
          })}</tbody>
        </table>
    </DataTableCard>
  </AdminLayout>;
}
