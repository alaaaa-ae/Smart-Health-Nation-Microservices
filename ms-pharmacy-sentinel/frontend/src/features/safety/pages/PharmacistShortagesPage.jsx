import React, { useState } from 'react';
import { request } from '../../../shared/api/request';
import useData from '../../../shared/hooks/useData';
import Button from '../../../shared/ui/Button';
import StatusBadge from '../../../shared/ui/StatusBadge';
import DataTableCard, { useRegistryTable } from '../../../shared/ui/DataTableCard';
import KpiStrip from '../../../shared/ui/KpiStrip';
import { systemLabel } from '../../../shared/utils/referenceLabel';

const base = '/shortages';

export default function PharmacistShortagesPage({ token, office }) {
  const [revision, setRevision] = useState(0);
  const [pending, setPending] = useState(false);
  const [failure, setFailure] = useState('');
  const [notice, setNotice] = useState('');
  const [status, setStatus] = useState('');
  const officeCode = office.code;
  const reports = useData(`${base}?limit=100&revision=${revision}`, token, officeCode);
  const entries = reports.data || [];
  const active = entries.filter(report => report.status === 'REPORTED');
  const rows = status ? entries.filter(report => report.status === status) : entries;
  const table = useRegistryTable(rows);

  async function resolveDeclared(id) {
    setPending(true);
    setFailure('');
    setNotice('');
    try {
      await request(`${base}/${id}/resolve`, { token, method: 'POST', headers: { 'X-Pharmacy-Code': officeCode } });
      setRevision(value => value + 1);
      setNotice('Ancienne déclaration marquée comme résolue.');
    } catch (error) {
      setFailure(error.message);
    } finally {
      setPending(false);
    }
  }

  return <>
    {reports.data && <KpiStrip items={[
      ['Signalements actifs affichés', active.length],
      ['Ruptures actives affichées', active.filter(report => report.availability === 'OUT_OF_STOCK').length],
      ['Signalements résolus affichés', entries.length - active.length],
    ]} />}
    <p className="safety-source-note">Une alerte de stock faible se résout lorsque la quantité repasse au-dessus du seuil.</p>
    {notice && <p className="safety-feedback success" role="status">{notice}</p>}
    {failure && <p className="safety-feedback error" role="alert">{failure}</p>}
    <DataTableCard title="Historique des signalements" note={entries.length === 100 ? '100 derniers signalements' : null}
      loading={reports.loading} error={reports.error} pagination={table.pagination}
      empty={!rows.length && 'Aucun signalement pour ce statut.'}
      toolbar={<div className="pharmacist-table-controls">
        <label>Statut <select value={status} onChange={event => { setStatus(event.target.value); table.pagination.setPage(1); }}>
          <option value="">Tous</option><option value="REPORTED">Actifs</option><option value="RESOLVED">Résolus</option>
        </select></label>
        <Button href="/pharmacien/stocks">Gérer les stocks et les seuils</Button>
      </div>}>
        <table className="registry-table registry-table-compact pharmacist-safety-table">
          <thead><tr><th scope="col">Médicament</th><th scope="col">Signalement</th><th scope="col">Statut</th><th scope="col">Dates</th><th scope="col">Actions</th></tr></thead>
          <tbody>{table.rows.map(report => <tr key={report.id}>
            <td><code>{report.medicationCode}</code><small title={report.medicationSystem}>{systemLabel(report.medicationSystem)}</small></td>
            <td>{report.availability === 'OUT_OF_STOCK' ? 'Stock à zéro' : 'Stock faible'}
              <small>{report.source === 'AUTOMATIC' ? 'Détection automatique' : 'Déclaration manuelle'}</small></td>
            <td><StatusBadge enabled={report.status === 'RESOLVED'} positive="Résolu" negative="Actif" /></td>
            <td>{formatDate(report.reportedAt)}{report.resolvedAt && <small>Résolu le {formatDate(report.resolvedAt)}</small>}</td>
            <td>{report.source !== 'AUTOMATIC' && report.status === 'REPORTED'
              ? <Button variant="text" disabled={pending} onClick={() => resolveDeclared(report.id)}>Marquer résolue</Button>
              : report.source === 'AUTOMATIC' && report.status === 'REPORTED' ? 'Suivi du stock' : '—'}</td>
          </tr>)}</tbody>
        </table>
    </DataTableCard>
  </>;
}

function formatDate(value) {
  return value ? new Date(value).toLocaleString('fr-MA') : '—';
}
