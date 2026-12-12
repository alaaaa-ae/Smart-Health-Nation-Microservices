import React, { useState } from 'react';
import Button from '../../../shared/ui/Button';
import FormDrawer from '../../../shared/ui/FormDrawer';
import Icon from '../../../shared/ui/Icon';
import ImportFileField, { ImportSummary } from '../../../shared/ui/ImportFileField';
import StatusBadge from '../../../shared/ui/StatusBadge';
import { request } from '../../../shared/api/request';
import { api, catalog } from '../paths';
import { medicationColumns, parseMedicationCsv } from '../csvImport';

const template = 'data:text/csv;charset=utf-8,' + encodeURIComponent(medicationColumns.join(';') + '\r\n');

export default function MedicationImportPage({ token }) {
  const [rows, setRows] = useState(null);
  const [preview, setPreview] = useState(null);
  const [pending, setPending] = useState(false);
  const [error, setError] = useState('');
  const [success, setSuccess] = useState(null);
  const closeHref = catalog + window.location.search;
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
      const data = parseMedicationCsv(await file.text());
      setPreview(await request(api + '/imports/preview', { token, method: 'POST', data }));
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
      const result = await request(api + '/imports', { token, method: 'POST', data: rows });
      setSuccess(result.imported);
    } catch (failure) {
      setError(failure.message);
      setPreview(null);
    } finally {
      setPending(false);
    }
  }

  const complete = success !== null;
  return <FormDrawer title="Importer des médicaments" context="Catalogue des médicaments" closeHref={complete ? catalog : closeHref}>
    <form className="drawer-form" onSubmit={read} aria-busy={pending}>
      <div className="drawer-body">
        {complete ? <section className="drawer-section">
          <h3>Bilan de l’import</h3>
          <ImportSummary items={[[ 'Références importées', success, 'good' ]]} />
        </section> : <>
          <section className="drawer-section">
            <div className="import-section-heading"><h3>Préparer le fichier</h3>
              <Button href={template} download="modele-medicaments.csv"><Icon name="download" /> Télécharger le modèle</Button>
            </div>
            <p>Indiquez Oui ou Non dans la colonne « ordonnanceRequise ».</p>
            <ImportFileField hint="Jusqu’à 500 médicaments · 1 Mo maximum" name="csv" required disabled={pending}
              onChange={() => { setPreview(null); setRows(null); setError(''); }} />
            <Button type="submit" variant={preview ? 'secondary' : 'primary'} disabled={pending}><Icon name="eye" /> Prévisualiser</Button>
          </section>
          {preview && <section className="drawer-section">
            <h3>Prévisualisation</h3>
            <ImportSummary items={[[ 'Valides', preview.length - invalid, 'good' ], ['À corriger', invalid, invalid ? 'attention' : undefined]]} />
            {invalid > 0 && <p>Corrigez les lignes signalées dans le fichier, puis prévisualisez-le à nouveau.</p>}
            <div className="registry-table-scroll import-preview" role="region" aria-label="Lignes du fichier" tabIndex={0}>
              <table className="registry-table registry-table-compact">
                <thead><tr><th scope="col">Ligne</th><th scope="col">Médicament</th><th scope="col">Résultat</th></tr></thead>
                <tbody>{preview.map(({ row, errors }) => {
                  const item = rows[row - 1];
                  return <tr key={row}><td>{row}</td><td><strong>{item.brandName || 'Nom manquant'}</strong>
                    <small>{item.system || 'Système manquant'} · {item.code || 'Code manquant'}</small>
                  </td><td><StatusBadge enabled={!errors.length} positive="Valide" negative="À corriger" />
                    {errors.length > 0 && <ul className="import-preview-errors">{errors.map(issue => <li key={issue}>{issue}</li>)}</ul>}
                  </td></tr>;
                })}</tbody>
              </table>
            </div>
          </section>}
        </>}
      </div>
      <footer className="drawer-footer">
        {error && <p className="error" role="alert">{error}</p>}
        <Button href={closeHref}>{complete ? 'Retour au catalogue' : 'Annuler'}</Button>
        {preview && !complete && <Button variant="primary" disabled={pending || invalid > 0} onClick={save}>
          <Icon name="upload" /> Importer les médicaments
        </Button>}
      </footer>
    </form>
  </FormDrawer>;
}
