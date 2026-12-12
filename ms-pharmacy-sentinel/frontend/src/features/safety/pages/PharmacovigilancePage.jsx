import React, { useEffect, useState } from 'react';
import { request } from '../../../shared/api/request';
import Button from '../../../shared/ui/Button';
import Icon from '../../../shared/ui/Icon';
import DataTableCard, { useRegistryTable } from '../../../shared/ui/DataTableCard';

const endpoint = '/pharmacovigilance/reports';
const submissionLabels = {
  NOT_SUBMITTED: 'Non transmise', ACCEPTED: 'Acceptée par le simulateur',
  REJECTED: 'Rejetée par le simulateur', FAILED: 'Échec simulé',
};

export default function PharmacovigilancePage({ token, office }) {
  const [reports, setReports] = useState([]);
  const officeCode = office?.code || '';
  const [form, setForm] = useState({
    medicationSystem: 'urn:demo:medications', medicationCode: '', suspectedProductName: '', dosageAndRoute: '',
    treatmentStartedOn: '', treatmentEndedOn: '', reactionOnsetDate: '', reactionDescription: '',
    reporterAssessedSeverity: 'UNKNOWN', reporterReportedOutcome: 'UNKNOWN', correctiveAction: '', destination: 'AMMPS',
  });
  const [loading, setLoading] = useState(true);
  const [pending, setPending] = useState(false);
  const [error, setError] = useState('');
  const [historyError, setHistoryError] = useState('');
  const [notice, setNotice] = useState('');
  const table = useRegistryTable(reports);

  useEffect(() => {
    let active = true;
    async function load() {
      if (!officeCode) { setReports([]); setLoading(false); return; }
      setLoading(true);
      try {
        const result = await request(`${endpoint}?limit=100`, { token, extraHeaders: { 'X-Pharmacy-Code': officeCode } });
        if (active) { setReports(result); setHistoryError(''); }
      } catch (failure) {
        if (active) setHistoryError(failure.message);
      } finally {
        if (active) setLoading(false);
      }
    }
    load();
    return () => { active = false; };
  }, [token, officeCode]);

  function update(event) { setForm(current => ({ ...current, [event.target.name]: event.target.value })); }
  async function submit(event) {
    event.preventDefault(); setPending(true); setError(''); setNotice('');
    const data = { ...form };
    for (const key of ['treatmentStartedOn', 'treatmentEndedOn']) if (!data[key]) data[key] = null;
    for (const key of ['dosageAndRoute', 'correctiveAction']) if (!data[key]) data[key] = null;
    try {
      const report = await request(endpoint, { token, method: 'POST', data, extraHeaders: { 'X-Pharmacy-Code': officeCode } });
      setReports(current => [report, ...current]);
      table.pagination.setPage(1);
      setNotice(`Réponse de démonstration ${report.destination} : ${submissionLabels[report.submissionStatus]}. Référence ${report.authorityReference || 'indisponible'}.`);
      setForm(current => ({ ...current, medicationCode: '', suspectedProductName: '', dosageAndRoute: '',
        treatmentStartedOn: '', treatmentEndedOn: '', reactionOnsetDate: '', reactionDescription: '', correctiveAction: '' }));
    } catch (failure) { setError(failure.message); }
    finally { setPending(false); }
  }

  async function retry(id) {
    setPending(true); setError(''); setNotice('');
    try {
      const updated = await request(`${endpoint}/${id}/retry`, { token, method: 'POST', extraHeaders: { 'X-Pharmacy-Code': officeCode } });
      setReports(current => current.map(report => report.id === id ? updated : report));
      setNotice(`Nouvelle tentative : ${submissionLabels[updated.submissionStatus]}.`);
    } catch (failure) { setError(failure.message); }
    finally { setPending(false); }
  }

  return <>
    <div className="safety-disclaimer"><Icon name="bell" /> Les statuts et références affichés sont simulés. Aucune déclaration réelle n’est envoyée aux organismes.</div>
    <section className="safety-panel">
      <div className="safety-panel-heading"><div><h2>Nouvelle déclaration</h2><p>N’incluez aucune donnée directement identifiante du patient dans les champs de texte.</p></div></div>
      <form className="pharmacist-report-form" onSubmit={submit} aria-busy={pending}>
        <fieldset className="safety-form-grid">
          <legend>Produit et traitement</legend>
          <label>Nom du produit suspecté<input name="suspectedProductName" required maxLength="200" value={form.suspectedProductName} onChange={update} /></label>
          <label>Système de référence<input name="medicationSystem" required maxLength="255" value={form.medicationSystem} onChange={update} /></label>
        <label>Code médicament<input name="medicationCode" required maxLength="128" value={form.medicationCode} onChange={update} /></label>
        <label>Posologie et voie d’administration<input name="dosageAndRoute" maxLength="200" value={form.dosageAndRoute} onChange={update} /></label>
        <label>Début du traitement<input type="date" name="treatmentStartedOn" value={form.treatmentStartedOn} onChange={update} /></label>
        <label>Fin du traitement<input type="date" name="treatmentEndedOn" value={form.treatmentEndedOn} onChange={update} /></label>
        </fieldset>
        <fieldset className="safety-form-grid">
          <legend>Effet indésirable</legend>
        <label>Date de survenue<input type="date" name="reactionOnsetDate" required value={form.reactionOnsetDate} onChange={update} /></label>
        <label>Gravité rapportée<select name="reporterAssessedSeverity" value={form.reporterAssessedSeverity} onChange={update}>
          <option value="UNKNOWN">Non précisée</option><option value="SERIOUS">Grave</option><option value="NON_SERIOUS">Non grave</option>
        </select></label>
        <label>Évolution rapportée<select name="reporterReportedOutcome" value={form.reporterReportedOutcome} onChange={update}>
          <option value="UNKNOWN">Non précisée</option><option value="RECOVERED">Rétabli</option><option value="RECOVERING">En cours de rétablissement</option>
          <option value="NOT_RECOVERED">Non rétabli</option><option value="FATAL">Décès rapporté</option>
        </select></label>
        <label className="safety-field-wide">Description de l’effet<textarea name="reactionDescription" required maxLength="4000" rows="4" value={form.reactionDescription} onChange={update} /></label>
        <label className="safety-field-wide">Action corrective<input name="correctiveAction" maxLength="1000" value={form.correctiveAction} onChange={update} /></label>
        </fieldset>
        <div className="pharmacist-report-actions safety-form-grid">
          <label>Organisme destinataire<select name="destination" value={form.destination} onChange={update}>
            <option value="AMMPS">AMMPS</option><option value="CAPM">CAPM</option>
          </select></label>
          <Button type="submit" variant="primary" disabled={pending || !officeCode}><Icon name="upload" />{pending ? 'Transmission simulée…' : 'Enregistrer et simuler l’envoi'}</Button>
        </div>
      </form>
    </section>

    {notice && <p className="safety-feedback success" role="status">{notice}</p>}
    {error && <p className="safety-feedback error" role="alert">{error}</p>}
    <DataTableCard title="Mes déclarations" note={!loading && !historyError && `${reports.length} dossier(s) affichable(s)`}
      loading={loading} error={historyError} empty={!reports.length && 'Aucune déclaration enregistrée.'} pagination={table.pagination}>
        <table className="registry-table registry-table-compact pharmacist-safety-table">
          <thead><tr><th scope="col">Produit suspecté</th><th scope="col">Effet rapporté</th><th scope="col">Transmission</th><th scope="col">Référence / action</th></tr></thead>
          <tbody>{table.rows.map(report => <tr key={report.id}>
            <td><strong>{report.suspectedProductName}</strong><small>{report.medicationCode}</small><small>{formatDate(report.reportedAt)}</small></td>
            <td>{report.reactionDescription}</td>
            <td><span className={`safety-status ${report.submissionStatus?.toLowerCase()}`}>{submissionLabels[report.submissionStatus] || report.submissionStatus}</span>
              {report.destination && <small>{report.destination}</small>}
              {report.submissionMessage && <small>{report.submissionMessage}</small>}</td>
            <td>{report.authorityReference || '—'}{report.submissionStatus === 'FAILED' && <Button variant="text" disabled={pending} onClick={() => retry(report.id)}>Relancer</Button>}</td>
          </tr>)}</tbody>
        </table>
    </DataTableCard>
    <p className="safety-contract-note">Le formulaire affiché est le modèle Sentinel actuel. Il ne contient pas toutes les rubriques attendues dans le formulaire CAPM et ne constitue pas une déclaration réglementaire complète.</p>
  </>;
}

function formatDate(value) {
  return value ? new Date(value).toLocaleString('fr-MA') : '—';
}
