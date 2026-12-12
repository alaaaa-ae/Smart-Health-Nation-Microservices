import React, { useState } from 'react';
import AdminLayout from '../../../shared/layout/PharmacyAdminLayout';
import useData from '../../../shared/hooks/useData';
import Button from '../../../shared/ui/Button';
import KpiStrip from '../../../shared/ui/KpiStrip';
import DataTableCard, { useRegistryTable } from '../../../shared/ui/DataTableCard';
import { callApi, errorMessage, regionLabels } from '../api';
import '../collecte.css';

const statusLabels = { ACCEPTED: 'Reçues', REJECTED: 'Rejetées', PENDING: 'En attente' };
const date = new Intl.DateTimeFormat('fr-MA', { dateStyle: 'medium', timeZone: 'UTC' });

function yesterday() {
  const day = new Date();
  day.setDate(day.getDate() - 1);
  return day.toLocaleDateString('sv-SE');
}

/** Which active offices belong to the sentinel network, and which of them sent their sales for a day. */
export default function SentinelNetworkPage({ token }) {
  const [day, setDay] = useState(yesterday);
  const [query, setQuery] = useState('');
  const [revision, setRevision] = useState(0);
  const [pending, setPending] = useState('');
  const [failure, setFailure] = useState('');
  const offices = useData(`/pharmacies?sector=PUBLIC&active=true&r=${revision}`, token);
  const members = useData(`/sentinel-network?r=${revision}`, token);
  const batches = useData(`/sales/imports?date=${day}&r=${revision}`, token);

  const publicCodes = new Set((offices.data || []).map(office => office.code));
  const enrolled = new Set((members.data || []).map(member => member.pharmacyCode).filter(code => publicCodes.has(code)));
  const batchByOffice = Object.fromEntries([...(batches.data || [])]
    .sort((a, b) => (a.status === 'ACCEPTED' ? 1 : 0) - (b.status === 'ACCEPTED' ? 1 : 0))
    .map(batch => [batch.pharmacyCode, batch]));
  const reporting = [...enrolled].filter(code => batchByOffice[code]?.status === 'ACCEPTED').length;
  const search = query.trim().toLocaleLowerCase('fr-MA');
  const visible = (offices.data || []).filter(office =>
    [office.name, office.code, regionLabels[office.regionCode] || office.regionCode]
      .some(value => value.toLocaleLowerCase('fr-MA').includes(search)));
  const table = useRegistryTable(visible, 'name');
  const selectedDate = date.format(new Date(day + 'T00:00:00Z'));

  async function toggle(code) {
    setPending(code); setFailure('');
    try {
      const response = await callApi(`/pharmacies/${encodeURIComponent(code)}/sentinel`,
        { token, method: enrolled.has(code) ? 'DELETE' : 'PUT' });
      if (response.ok) setRevision(value => value + 1);
      else setFailure(errorMessage(response));
    } catch {
      setFailure('Impossible de mettre à jour l’inscription. Réessayez.');
    } finally {
      setPending('');
    }
  }

  return <AdminLayout compact title="Réseau sentinelle"
    subtitle="Suivez l’inscription et les envois de ventes des pharmacies publiques actives.">
    {offices.data && members.data && batches.data && <KpiStrip items={[
      ['Pharmacies publiques actives', offices.data.length],
      ['Pharmacies inscrites', enrolled.size],
      [`Envois reçus le ${selectedDate}`, reporting],
      ['Participation (%)', enrolled.size ? Math.round((100 * reporting) / enrolled.size) : 0],
    ]} />}
    <DataTableCard title="Participation à la collecte" note={`Journée du ${selectedDate}`}
      loading={offices.loading || members.loading} error={offices.error || members.error}
      empty={!table.rows.length && (search ? 'Aucune pharmacie ne correspond à la recherche.' : 'Aucune pharmacie publique active.')}
      pagination={table.pagination}
      toolbar={<div className="admin-table-controls">
        <label>Rechercher une pharmacie<input type="search" value={query} placeholder="Nom, code ou région"
          onChange={event => { setQuery(event.target.value); table.pagination.setPage(1); }} /></label>
        <label>Jour de collecte<input type="date" value={day} onChange={event => {
          if (event.target.value) setDay(event.target.value);
        }} /></label>
        {batches.error && <p className="feedback error" role="alert">Le suivi des envois est indisponible pour cette journée.</p>}
        {failure && <p className="feedback error" role="alert">{failure}</p>}
      </div>}>
        <table className="registry-table registry-table-compact admin-network-table">
          <thead><tr><th scope="col">Pharmacie</th><th scope="col">Région</th><th scope="col">Inscription</th><th scope="col">Envoi des ventes</th><th scope="col">Actions</th></tr></thead>
          <tbody>{table.rows.map(office => {
            const batch = batchByOffice[office.code];
            const member = enrolled.has(office.code);
            return <tr key={office.code}>
              <td><strong>{office.name}</strong><small>{office.code}</small></td>
              <td>{regionLabels[office.regionCode] || office.regionCode}</td>
              <td><span className={`safety-status ${member ? 'accepted' : ''}`}>{member ? 'Inscrite' : 'Non inscrite'}</span></td>
              <td>{batch ? <span className={`safety-status ${batch.status.toLowerCase()}`}>{statusLabels[batch.status]}</span>
                : member && batches.data ? <span className="safety-status rejected">Aucun envoi</span> : '—'}</td>
              <td><Button onClick={() => toggle(office.code)} disabled={Boolean(pending)}>
                {pending === office.code ? 'En cours…' : member ? 'Retirer' : 'Inscrire'}</Button></td>
            </tr>;
          })}</tbody>
        </table>
    </DataTableCard>
  </AdminLayout>;
}
