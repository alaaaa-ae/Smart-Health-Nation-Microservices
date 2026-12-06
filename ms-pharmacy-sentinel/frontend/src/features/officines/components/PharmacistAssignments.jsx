import React, { useState } from 'react';
import { request } from '../../../shared/api/request';
import useData from '../../../shared/hooks/useData';
import DataFeedback from '../../../shared/ui/DataFeedback';
import { officeApi } from '../paths';

const dates = new Intl.DateTimeFormat('fr-MA', { dateStyle: 'short', timeStyle: 'short' });

export default function PharmacistAssignments({ office, token }) {
  const path = officeApi(office.code) + '/assignments';
  const initial = useData(path, token);
  const [assignments, setAssignments] = useState(null);
  const [directory, setDirectory] = useState(null);
  const [lookupPending, setLookupPending] = useState(false);
  const [lookupError, setLookupError] = useState('');
  const [pending, setPending] = useState(false);
  const [error, setError] = useState('');
  const [selected, setSelected] = useState('');
  const [ending, setEnding] = useState(null);
  const rows = assignments || initial.data;

  async function loadPharmacists(page) {
    setLookupPending(true);
    setLookupError('');
    setSelected('');
    try {
      setDirectory(await request('/pharmacists?page=' + page, { token }));
    } catch (failure) {
      setLookupError(failure.message);
    } finally {
      setLookupPending(false);
    }
  }

  async function assign(event) {
    event.preventDefault();
    if (!selected) return;
    setPending(true);
    setError('');
    try {
      const saved = await request(path, { token, method: 'POST', data: { pharmacistUid: selected } });
      setAssignments((current) => [saved, ...(current || initial.data || [])]);
      setSelected('');
    } catch (failure) {
      setError(failure.message);
    } finally {
      setPending(false);
    }
  }

  async function end() {
    setPending(true);
    setError('');
    try {
      const ended = await request(path + '/' + ending + '/end', { token, method: 'PUT' });
      setAssignments((current) => (current || initial.data || []).map((row) => row.id === ended.id ? ended : row));
      setEnding(null);
    } catch (failure) {
      setError(failure.message);
    } finally {
      setPending(false);
    }
  }

  return <section className="panel assignment-panel">
    <div className="panel-heading"><h2>Affectations des pharmaciens</h2></div>
    <DataFeedback state={initial} />
    {office.active && rows && <div className="assignment-content">
      {!directory && <button className="button secondary" onClick={() => loadPharmacists(0)} disabled={lookupPending || pending}>
        {lookupPending ? 'Chargement…' : 'Consulter les pharmaciens G1'}
      </button>}
      {lookupError && <p className="error" role="alert">{lookupError}</p>}
      {directory && <form className="assignment-form" onSubmit={assign}>
        <label>Pharmacien G1
          <select value={selected} onChange={(event) => setSelected(event.target.value)} disabled={lookupPending || pending} required>
            <option value="">Sélectionner un pharmacien</option>
            {directory.content.map(({ uid, prenom, nom, inpe }) =>
              <option key={uid} value={uid}>{prenom} {nom} · {inpe}</option>)}
          </select>
        </label>
        <button className="button primary" disabled={!selected || lookupPending || pending}>Affecter</button>
        {!directory.content.length && <p>Aucun pharmacien actif sur cette page.</p>}
        {directory.totalPages > 1 && <div className="actions">
          <button type="button" className="button secondary" disabled={lookupPending || pending || directory.page === 0}
            onClick={() => loadPharmacists(directory.page - 1)}>Précédent</button>
          <span>Page {directory.page + 1} sur {directory.totalPages}</span>
          <button type="button" className="button secondary" disabled={lookupPending || pending || directory.page + 1 >= directory.totalPages}
            onClick={() => loadPharmacists(directory.page + 1)}>Suivant</button>
        </div>}
      </form>}
    </div>}
    {error && <p className="feedback error" role="alert">{error}</p>}
    {rows && (!rows.length ? <p className="feedback">Aucune affectation enregistrée.</p> : <div className="table-scroll">
      <table>
        <thead><tr><th>Compte G1</th><th>INPE</th><th>Début</th><th>Fin</th><th>Actions</th></tr></thead>
        <tbody>{rows.map((row) => <tr key={row.id}>
          <td>{row.pharmacistUid}</td><td>{row.inpe}</td>
          <td>{dates.format(new Date(row.startedAt))}</td>
          <td>{row.endedAt ? dates.format(new Date(row.endedAt)) : 'En cours'}</td>
          <td>{!row.endedAt && (ending === row.id ? <div className="actions">
            <button className="button danger" disabled={pending} onClick={end}>Confirmer la fin</button>
            <button className="button secondary" disabled={pending} onClick={() => setEnding(null)}>Annuler</button>
          </div> : <button className="button secondary" disabled={pending} onClick={() => setEnding(row.id)}>Mettre fin</button>)}</td>
        </tr>)}</tbody>
      </table>
    </div>)}
  </section>;
}
