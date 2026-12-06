import React, { useState } from 'react';
import Button from '../../../shared/ui/Button';
import FormDrawer from '../../../shared/ui/FormDrawer';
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

  return <FormDrawer title="Importer des médicaments" closeHref={success ? catalog : closeHref}>
    <form className="drawer-form" onSubmit={read}>
      <div className="drawer-body">
        {success ? <p role="status">{success} référence(s) importée(s).</p> : <>
          <section className="drawer-section">
            <h3>Fichier CSV</h3>
            <p>Indiquez Oui ou Non dans la colonne ordonnanceRequise, puis vérifiez la prévisualisation.</p>
            <Button href={template} download="modele-medicaments.csv">Télécharger le modèle</Button>
            <label>Fichier à importer<input type="file" name="csv" accept=".csv,text/csv" required disabled={pending}
              onChange={() => { setPreview(null); setRows(null); setError(''); }} /></label>
            <Button type="submit" disabled={pending}>Prévisualiser</Button>
          </section>
          {preview && <section className="drawer-section">
            <h3>Prévisualisation</h3>
            <p role="status">{preview.length - invalid} ligne(s) valide(s), {invalid} à corriger. L’import exige des lignes toutes valides.</p>
            <ol className="record-history">{preview.map(({ row, errors }) => {
              const item = rows[row - 1];
              return <li key={row}><strong>Enregistrement {row}</strong> · {item.system || 'Système manquant'} / {item.code || 'Code manquant'}
                {errors.length ? <ul className="error">{errors.map(issue => <li key={issue}>{issue}</li>)}</ul> : <span> · Valide</span>}
              </li>;
            })}</ol>
          </section>}
        </>}
      </div>
      <footer className="drawer-footer">
        {error && <p className="error" role="alert">{error}</p>}
        <Button href={success ? catalog : closeHref}>{success ? 'Retour au catalogue' : 'Annuler'}</Button>
        {!success && <Button variant="primary" disabled={pending || !preview || invalid > 0} onClick={save}>Importer</Button>}
      </footer>
    </form>
  </FormDrawer>;
}
