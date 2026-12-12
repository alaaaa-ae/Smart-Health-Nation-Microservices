import React, { useState } from 'react';
import Button from '../../../shared/ui/Button';
import Icon from '../../../shared/ui/Icon';
import StatusBadge from '../../../shared/ui/StatusBadge';
import ImportFileField, { ImportSummary } from '../../../shared/ui/ImportFileField';
import OfficinesLayout from '../components/OfficinesLayout';
import { adminHome } from '../../admin/navigation';
import { request } from '../../../shared/api/request';
import { endpoint, privateOfficeImport } from '../paths';
import { officeColumns, parseOfficeCsv } from '../csvImport';

const template = 'data:text/csv;charset=utf-8,' + encodeURIComponent(officeColumns.join(';') + '\r\n');

export default function OfficeImportPage({ token }) {
  const [rows, setRows] = useState(null);
  const [preview, setPreview] = useState(null);
  const [pending, setPending] = useState(false);
  const [error, setError] = useState('');
  const [success, setSuccess] = useState(null);
  const invalid = preview?.filter(row => row.errors.length).length ?? 0;

  async function read(event) {
    event.preventDefault();
    const file = new FormData(event.currentTarget).get('csv');
    setRows(null);
    setPreview(null);
    setError('');
    setPending(true);
    try {
      if (!file?.size || file.size > 1_000_000) throw new Error('Choisissez un CSV de 1 Mo maximum.');
      const data = parseOfficeCsv(await file.text());
      setPreview(await request(endpoint + '/imports/preview', { token, method: 'POST', data }));
      setRows(data);
    } catch (failure) {
      setError(failure.message);
    } finally {
      setPending(false);
    }
  }

  async function save() {
    setPending(true);
    setError('');
    try {
      const approved = preview.filter(line => !line.errors.length);
      const result = await request(endpoint + '/imports', {
        token, method: 'POST', data: approved.map(line => rows[line.row - 1]),
      });
      const skipped = [
        ...preview.filter(line => line.errors.length),
        ...result.skipped.map(line => ({ ...line, row: approved[line.row - 1].row })),
      ].sort((left, right) => left.row - right.row);
      setSuccess({ imported: result.imported, skipped });
    } catch (failure) {
      setError(failure.message);
      setPreview(null);
    } finally {
      setPending(false);
    }
  }

  return <OfficinesLayout compact title="Importer des officines privées"
    subtitle="Ajoutez au référentiel des officines existantes à partir d’un fichier CSV.">
    <div className="admin-import-layout">
      <form className="admin-import-form" onSubmit={read} aria-busy={pending}>
        {success ? <section className="admin-import-panel" aria-labelledby="import-result">
          <h2 id="import-result">Bilan de l’import</h2>
          <ImportSummary items={[[ 'Importées', success.imported, 'good' ], ['Ignorées', success.skipped.length]]} />
          {success.skipped.length > 0 && <ol className="record-history">{success.skipped.map(({ row, errors }) =>
            <li key={row}><strong>Enregistrement {row}</strong> · {errors.join(' • ')}</li>
          )}</ol>}
          <Button href={privateOfficeImport}><Icon name="upload" /> Nouvel import</Button>
        </section> : <>
          <section className="admin-import-panel" aria-labelledby="import-file">
            <h2 id="import-file">Choisir un fichier CSV</h2>
            <ImportFileField hint="Jusqu’à 500 officines · 1 Mo maximum" name="csv" required disabled={pending}
              onChange={() => { setPreview(null); setRows(null); setError(''); }} />
            <Button type="submit" variant={preview ? 'secondary' : 'primary'} disabled={pending}>
              <Icon name="eye" /> Prévisualiser
            </Button>
          </section>
          {preview && <section className="admin-import-panel">
            <h2>Prévisualisation</h2>
            <ImportSummary items={[[ 'Valides', preview.length - invalid, 'good' ], ['À corriger', invalid, invalid ? 'attention' : undefined]]} />
            <p>Seules les lignes valides seront importées.</p>
            <div className="registry-table-scroll import-preview" role="region" aria-label="Lignes du fichier" tabIndex={0}>
              <table className="registry-table registry-table-compact">
                <thead><tr><th scope="col">Ligne</th><th scope="col">Officine</th><th scope="col">Résultat</th></tr></thead>
                <tbody>{preview.map(({ row, errors }) => {
              const item = rows[row - 1];
              return <tr key={row}><td className="admin-number">{row}</td><td>
                <strong>{item.office.name || 'Nom manquant'}</strong><small>{item.office.code || 'Code manquant'}</small>
              </td><td><StatusBadge enabled={!errors.length} positive="Valide" negative="À corriger" />
                {errors.length > 0 && <ul className="import-preview-errors">{errors.map(issue => <li key={issue}>{issue}</li>)}</ul>}
              </td></tr>;
            })}</tbody>
              </table>
            </div>
          </section>}
        </>}
        {error && <p className="error" role="alert">{error}</p>}
        <div className="admin-import-actions">
          <Button href={adminHome}>Retour à la vue d’ensemble</Button>
          {preview && !success && <Button variant="primary" disabled={pending || invalid === preview.length} onClick={save}>
            <Icon name="upload" /> Importer les lignes valides
          </Button>}
        </div>
      </form>
      <aside className="admin-import-panel admin-import-help" aria-labelledby="import-guide">
        <h2 id="import-guide">Préparer le fichier</h2>
        <ul>
          <li>Utilisez les codes de région et de province du référentiel territorial.</li>
          <li>Indiquez la date d’autorisation au format AAAA-MM-JJ.</li>
          <li>Laissez les deux coordonnées GPS vides si elles sont inconnues.</li>
        </ul>
        <Button href={template} download="modele-officines.csv"><Icon name="download" /> Télécharger le modèle</Button>
      </aside>
    </div>
  </OfficinesLayout>;
}
