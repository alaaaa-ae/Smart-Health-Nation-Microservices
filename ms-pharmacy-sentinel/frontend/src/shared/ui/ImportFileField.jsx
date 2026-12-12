import React, { useId } from 'react';
import Icon from './Icon';
import '../styles/file-import.css';

export default function ImportFileField({ hint, ...inputProps }) {
  const hintId = useId();
  return <label className="import-file-field">
    <span className="import-file-icon"><Icon name="upload" /></span>
    <span className="import-file-content">
      <strong>Fichier CSV</strong>
      <small id={hintId}>{hint}</small>
      <input type="file" accept=".csv,text/csv" aria-describedby={hintId} {...inputProps} />
    </span>
  </label>;
}

export function ImportSummary({ items }) {
  return <dl className="import-summary" aria-live="polite">
    {items.map(([label, value, tone]) => <div key={label} data-tone={tone}>
      <dt>{label}</dt><dd>{value}</dd>
    </div>)}
  </dl>;
}
