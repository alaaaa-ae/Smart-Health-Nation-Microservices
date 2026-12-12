import React, { useState } from 'react';
import useData from '../../../shared/hooks/useData';
import Button from '../../../shared/ui/Button';
import DataFeedback from '../../../shared/ui/DataFeedback';
import Icon from '../../../shared/ui/Icon';
import ImportFileField, { ImportSummary } from '../../../shared/ui/ImportFileField';
import StatusBadge from '../../../shared/ui/StatusBadge';
import { callApi, errorMessage } from '../api';
import { parseSalesCsv } from '../salesCsv';
import '../collecte.css';

const number = new Intl.NumberFormat('fr-MA');
const statusLabels = { ACCEPTED: 'Acceptée', REJECTED: 'Rejetée', PENDING: 'En attente' };
const example = 'system;code;quantite\nhttp://www.whocc.no/atc;N02BE01;42\nhttp://www.whocc.no/atc;J01CA04;7\n';

function yesterday() {
  const day = new Date();
  day.setDate(day.getDate() - 1);
  return day.toLocaleDateString('sv-SE');
}

export default function SalesImportPage({ token, office }) {
  const base = `/pharmacist/offices/${encodeURIComponent(office.code)}/sales/imports`;
  const [salesDate, setSalesDate] = useState(yesterday);
  const [fileName, setFileName] = useState('');
  const [lines, setLines] = useState(null);
  const [preview, setPreview] = useState(null);
  const [pending, setPending] = useState(false);
  const [failure, setFailure] = useState('');
  const [notice, setNotice] = useState('');
  const [revision, setRevision] = useState(0);
  const [openBatch, setOpenBatch] = useState(null);
  const history = useData(`/pharmacist/offices/${encodeURIComponent(office.code)}/sales/imports?limit=30&r=${revision}`, token);
  const batchLines = useData(openBatch ? `${base}/${openBatch}/lines` : null, token);

  function reset() {
    setPreview(null); setFailure(''); setNotice('');
  }

  async function readFile(event) {
    reset();
    const file = event.target.files?.[0];
    setFileName(file?.name || '');
    setLines(null);
    if (!file) return;
    try {
      setLines(parseSalesCsv(await file.text()));
    } catch (error) {
      setFailure(error.message);
    }
  }

  function payload() {
    return { salesDate, lines: lines.map(({ system, code, quantity }) => ({ system, code, quantity })) };
  }

  async function check() {
    if (!lines || pending) return;
    setPending(true); reset();
    const response = await callApi(`${base}/preview`, { token, method: 'POST', data: payload() });
    setPending(false);
    if (!response.ok) { setFailure(errorMessage(response)); return; }
    setPreview(response.body);
  }

  async function commit() {
    if (!lines || pending) return;
    setPending(true); setFailure(''); setNotice('');
    const response = await callApi(base, { token, method: 'POST', data: payload() });
    setPending(false);
    const outcome = response.body?.outcome;
    if (outcome === 'ACCEPTED') {
      setNotice(`Ventes du ${salesDate} importées : ${number.format(response.body.batch.recordCount)} lignes, ${number.format(response.body.batch.totalQuantity)} boîtes.`);
      setLines(null); setPreview(null); setFileName('');
    } else if (outcome === 'ALREADY_IMPORTED') {
      setNotice('Ce fichier a déjà été importé pour cette date : aucun doublon n’a été créé.');
    } else if (outcome === 'REJECTED') {
      setPreview({ valid: false, dateErrors: [], rows: response.body.rows });
      setFailure(`Import rejeté : ${response.body.batch.rejectionReason}`);
    } else {
      setFailure(errorMessage(response));
    }
    setRevision(value => value + 1);
  }

  const errorsByRow = Object.fromEntries((preview?.rows || []).map(row => [row.row, row.errors]));
  const total = lines?.reduce((sum, line) => sum + (line.quantity || 0), 0) || 0;

  return <>
    <section className="safety-panel" aria-busy={pending}>
      <div className="safety-panel-heading import-section-heading"><div>
        <h2>Importer les ventes du jour</h2>
        <p>Ventes agrégées par médicament, sans aucune donnée patient. L’officine est celle sélectionnée ci-dessus.</p>
      </div>
        <Button href={`data:text/csv;charset=utf-8,${encodeURIComponent(example)}`} download="modele-ventes.csv">
          <Icon name="download" /> Télécharger le modèle</Button>
      </div>
      <div className="import-sales-fields">
        <label>Date des ventes<input type="date" value={salesDate} max={yesterday()} required
          onChange={event => { setSalesDate(event.target.value); reset(); }} /></label>
        <ImportFileField hint="Système de référence, code médicament et quantité" onChange={readFile} disabled={pending} />
      </div>
      <div className="import-sales-actions">
        <Button onClick={check} disabled={!lines || pending}><Icon name="eye" /> Vérifier le fichier</Button>
        <Button variant="primary" onClick={commit} disabled={!lines || pending || (preview && !preview.valid)}>
          <Icon name="upload" />{pending ? 'Traitement…' : 'Importer les ventes'}</Button>
      </div>
    </section>

    {failure && <p className="safety-feedback error" role="alert">{failure}</p>}
    {notice && <p className="safety-feedback success" role="status">{notice}</p>}
    {preview?.dateErrors?.map(error => <p className="safety-feedback error" key={error}>{error}</p>)}
    {preview?.valid && <p className="safety-feedback success">Toutes les lignes sont valides. Vous pouvez importer.</p>}

    {lines && <section className="registry-section">
      <div className="registry-section-title"><h2>Prévisualisation</h2><span className="import-filename">{fileName}</span></div>
      <ImportSummary items={[[ 'Lignes', number.format(lines.length) ], ['Boîtes', number.format(total)]]} />
      <div className="registry-card"><div className="registry-table-scroll import-preview" role="region" aria-label="Lignes de vente" tabIndex={0}>
        <table className="registry-table registry-table-compact">
          <thead><tr><th>Ligne</th><th>Système</th><th>Code</th><th>Quantité</th><th>Contrôle</th></tr></thead>
          <tbody>{lines.map((line, index) => {
            const errors = errorsByRow[index + 1];
            return <tr key={index} className={errors?.length ? 'collecte-row-error' : undefined}>
              <td>{index + 1}</td><td><small>{line.system}</small></td><td><code>{line.code}</code></td>
              <td>{line.quantity ?? line.rawQuantity}</td>
              <td>{!preview ? 'À vérifier' : <><StatusBadge enabled={!errors?.length} positive="Valide" negative="À corriger" />
                {errors?.length > 0 && <ul className="import-preview-errors">{errors.map(issue => <li key={issue}>{issue}</li>)}</ul>}
              </>}</td>
            </tr>;
          })}</tbody>
        </table>
      </div></div>
    </section>}

    <section className="registry-section">
      <div className="registry-section-title"><h2>Historique des imports</h2>
        {history.data && <span>{history.data.length === 30 ? '30 derniers imports' : `${number.format(history.data.length)} import(s)`}</span>}
      </div>
      <div className="registry-card">
        <DataFeedback state={history} />
        {history.data && (history.data.length ? <div className="registry-table-scroll" role="region" aria-label="Historique des imports" tabIndex={0}>
          <table className="registry-table registry-table-compact pharmacist-safety-table">
            <thead><tr><th scope="col">Date des ventes</th><th scope="col">Statut</th><th scope="col">Lignes</th><th scope="col">Boîtes</th>
              <th scope="col">Reçu le</th><th scope="col">Actions</th></tr></thead>
            <tbody>{history.data.map(batch => <React.Fragment key={batch.id}>
              <tr>
                <td>{batch.salesDate}</td>
                <td><span className={`safety-status ${batch.status.toLowerCase()}`}>{statusLabels[batch.status] || batch.status}</span>
                  {batch.rejectionReason && <small>{batch.rejectionReason}</small>}</td>
                <td>{number.format(batch.recordCount)}</td><td>{number.format(batch.totalQuantity)}</td>
                <td>{new Date(batch.receivedAt).toLocaleString('fr-MA')}</td>
                <td>{batch.status === 'ACCEPTED' && <Button onClick={() => setOpenBatch(openBatch === batch.id ? null : batch.id)}>
                  {openBatch === batch.id ? 'Masquer' : 'Détail'}</Button>}</td>
              </tr>
              {openBatch === batch.id && <tr><td colSpan={6}>
                <DataFeedback state={batchLines} />
                {batchLines.data && <ul className="collecte-lines">{batchLines.data.map(line =>
                  <li key={`${line.system}|${line.code}`}><code>{line.code}</code> {line.brandName} ({line.internationalNonproprietaryName}) · {number.format(line.quantity)} boîtes</li>)}</ul>}
              </td></tr>}
            </React.Fragment>)}</tbody>
          </table></div> : <p className="feedback">Aucun import pour cette officine.</p>)}
      </div>
    </section>
  </>;
}
