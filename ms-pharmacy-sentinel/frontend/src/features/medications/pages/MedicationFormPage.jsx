import React, { useState } from 'react';
import DataFeedback from '../../../shared/ui/DataFeedback';
import FormDrawer from '../../../shared/ui/FormDrawer';
import Button from '../../../shared/ui/Button';
import useData from '../../../shared/hooks/useData';
import { request } from '../../../shared/api/request';
import { api, catalog, detailPath, itemApi } from '../paths';

const reference = [
  ['system', 'Système de référence', 255, 'Ex. AMM'],
  ['code', 'Code produit', 128, 'Ex. MA-000000'],
  ['brandName', 'Nom commercial', 160, 'Nom du médicament', true],
];
const presentation = [
  ['internationalNonproprietaryName', 'Principe actif', 160, '', true],
  ['strength', 'Dosage', 80, 'Ex. 500 mg'],
  ['pharmaceuticalForm', 'Forme', 80, 'Ex. Comprimé'],
  ['dispensingUnit', 'Unité / conditionnement', 64, 'Ex. Boîte de 16'],
  ['productClass', 'Classe thérapeutique', 120, 'Saisir la classe'],
  ['atcCode', 'Code ATC (facultatif)', 32, ''],
];

function MedicationFields({ fields, item }) {
  return <div className="drawer-grid">{fields.map(([name, label, maxLength, placeholder, wide]) => <label key={name} className={wide ? 'drawer-wide' : undefined}>{label}
    {name !== 'atcCode' && <span className="drawer-required"> *</span>}
    <input name={name} maxLength={maxLength} placeholder={placeholder} defaultValue={item?.[name]}
      required={name !== 'atcCode'} readOnly={Boolean(item) && ['code', 'system'].includes(name)} />
  </label>)}</div>;
}

function MedicationForm({ token, item, cancel }) {
  const [pending, setPending] = useState(false);
  const [error, setError] = useState('');
  async function submit(event) {
    event.preventDefault();
    const form = Object.fromEntries(new FormData(event.currentTarget));
    setPending(true);
    setError('');
    try {
      const saved = await request(item ? itemApi(item.id) : api, {
        token, method: item ? 'PUT' : 'POST',
        data: { ...form, ordonnanceRequise: form.ordonnanceRequise === 'true' },
      });
      window.location.assign(detailPath(saved.id));
    } catch (failure) {
      setError(failure.message);
      setPending(false);
    }
  }

  return <form className="drawer-form" onSubmit={submit}>
    <div className="drawer-body">
      <fieldset className="drawer-section" disabled={pending} aria-labelledby="medication-reference">
        <h3 id="medication-reference">Référence</h3>
        <MedicationFields fields={reference} item={item} />
      </fieldset>
      <fieldset className="drawer-section" disabled={pending} aria-labelledby="medication-presentation">
        <h3 id="medication-presentation">Composition et présentation</h3>
        <MedicationFields fields={presentation} item={item} />
      </fieldset>
      <div className="drawer-section">
        <h3>Dispensation</h3>
        <fieldset className="drawer-prescription" disabled={pending}>
          <legend>Ordonnance requise <span className="drawer-required">*</span></legend>
          <label><input type="radio" name="ordonnanceRequise" value="true" defaultChecked={item?.ordonnanceRequise === true} required /> Oui</label>
          <label><input type="radio" name="ordonnanceRequise" value="false" defaultChecked={item?.ordonnanceRequise === false} required /> Non</label>
        </fieldset>
      </div>
    </div>
    <div className="drawer-footer">
      {error && <p className="error" role="alert">{error}</p>}
      <Button href={cancel}>Annuler</Button>
      <Button type="submit" variant="primary" disabled={pending}>{pending ? 'Enregistrement…' : item ? 'Enregistrer les modifications' : 'Créer le médicament'}</Button>
    </div>
  </form>;
}

export default function MedicationFormPage({ token, state }) {
  const item = state?.data;
  const closeHref = catalog + window.location.search;
  return <FormDrawer title={state ? 'Modifier un médicament' : 'Créer un médicament'}
    description={item?.brandName || 'Ajoutez une référence au catalogue national.'} closeHref={closeHref}>
    {state && <DataFeedback state={state} />}
    {(!state || item) && <MedicationForm token={token} item={item} cancel={closeHref} />}
  </FormDrawer>;
}

export function MedicationEditPage({ token, id }) {
  const state = useData(itemApi(id), token);
  return <MedicationFormPage token={token} state={state} />;
}
