import React from 'react';
import useData from '../hooks/useData';
import DataFeedback from './DataFeedback';

const dates = new Intl.DateTimeFormat('fr-MA', {
  dateStyle: 'medium', timeStyle: 'short', timeZone: 'Africa/Casablanca',
});
const operations = {
  CREATED: 'Création', UPDATED: 'Modification', DEACTIVATED: 'Désactivation', REACTIVATED: 'Réactivation',
};
const fields = {
  address: 'Adresse', name: 'Nom', region_code: 'Région', province_code: 'Province', commune_code: 'Commune',
  phone: 'Téléphone', latitude: 'Latitude', longitude: 'Longitude', active: 'Actif',
  brand_name: 'Nom commercial', international_nonproprietary_name: 'Principe actif', strength: 'Dosage',
  pharmaceutical_form: 'Forme', atc_code: 'Code ATC', dispensing_unit: 'Unité',
  product_class: 'Classe', ordonnance_requise: 'Ordonnance requise',
};

function display(value) {
  if (value == null || value === '') return '—';
  if (typeof value === 'boolean') return value ? 'Oui' : 'Non';
  return String(value);
}

export default function RegistryHistory({ path, token }) {
  const state = useData(path, token);
  return <section className="record-section">
    <h3>Historique des modifications</h3>
    <DataFeedback state={state} />
    {state.data && (state.data.length === 0
      ? <p className="registry-muted">Aucune modification enregistrée depuis l’activation de l’historique.</p>
      : <ol className="record-history">{state.data.map(entry => {
        const changes = Object.entries(fields).filter(([key]) => entry.previousValues
          && entry.previousValues[key] !== entry.currentValues[key]);
        return <li key={entry.id}>
          <div><strong>{operations[entry.operation]}</strong> <span className="registry-muted">
            · {dates.format(new Date(entry.occurredAt))} · {entry.actor === 'system' ? 'Système' : `Compte ${entry.actor}`}
          </span></div>
          {changes.length > 0 && <ul>{changes.map(([key, label]) => <li key={key}>
            {label} : <del>{display(entry.previousValues[key])}</del> → <strong>{display(entry.currentValues[key])}</strong>
          </li>)}</ul>}
        </li>;
      })}</ol>)}
  </section>;
}
