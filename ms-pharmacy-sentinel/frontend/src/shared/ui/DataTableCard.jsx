import React, { useId, useState } from 'react';
import Icon from './Icon';
import Button from './Button';
import Pagination from './Pagination';
import { request } from '../api/request';

const collator = new Intl.Collator('fr-MA', { numeric: true, sensitivity: 'base' });

export function useRegistryTable(rows, initialSort) {
  const [sort, setSort] = useState({ key: initialSort, descending: false });
  const [size, setSize] = useState(25);
  const [page, setPage] = useState(1);
  const sorted = [...rows].sort((left, right) => {
    if (!sort.key) return 0;
    const comparison = collator.compare(left[sort.key] ?? '', right[sort.key] ?? '')
      || collator.compare(left.code || '', right.code || '');
    return comparison * (sort.descending ? -1 : 1);
  });
  const current = Math.min(page, Math.max(1, Math.ceil(rows.length / size)));
  return {
    rows: sorted.slice((current - 1) * size, current * size), sorted, sort,
    orderBy(key) {
      setSort(previous => ({ key, descending: previous.key === key && !previous.descending }));
      setPage(1);
    },
    pagination: { page: current, size, total: rows.length, setPage, setSize(n) { setSize(n); setPage(1); } },
  };
}

export function SortHeader({ field, label, table }) {
  const selected = table.sort.key === field;
  return <th scope="col" aria-sort={selected ? (table.sort.descending ? 'descending' : 'ascending') : 'none'}>
    <button className="registry-sort" type="button" onClick={() => table.orderBy(field)}>{label}
      <span aria-hidden="true">{selected ? (table.sort.descending ? '↓' : '↑') : '↕'}</span>
    </button>
  </th>;
}

export function RowActions({ detail, active, token, resourcePath }) {
  const [confirm, setConfirm] = useState(false);
  const [pending, setPending] = useState(false);
  const [error, setError] = useState('');
  const action = active ? "Désactiver" : "Réactiver";
  async function changeStatus() {
    setPending(true);
    setError('');
    try {
      await request(resourcePath + (active ? '/deactivation' : '/reactivation'), { token, method: 'PUT' });
      window.location.reload();
    } catch (failure) {
      setError(failure.message);
      setPending(false);
    }
  }

  return <div className="registry-row-actions">
    <Button href={detail + window.location.search} className="registry-icon-action" aria-label="Consulter" title="Consulter"><Icon name="eye" /></Button>
    <Button href={detail + '/modifier' + window.location.search} className="registry-icon-action" aria-label="Modifier" title="Modifier"><Icon name="edit" /></Button>
    <Button variant={active ? "danger-link" : "secondary"} className="registry-icon-action" aria-label={action} title={action} onClick={() => setConfirm(true)}><Icon name={active ? "power" : "restore"} /></Button>
    {confirm && <div className="registry-confirm">
      <span>Confirmer : {action.toLowerCase()} ?</span>
      <Button variant={active ? "danger-link" : "primary"} disabled={pending} onClick={changeStatus}>{pending ? 'En cours…' : 'Confirmer'}</Button>
      <Button variant="text" disabled={pending} onClick={() => { setConfirm(false); setError(''); }}>Annuler</Button>
    </div>}
    {error && <p className="error" role="alert">{error}</p>}
  </div>;
}

export function SearchField({ name = 'q', placeholder, value, children }) {
  return <label className="registry-search">
    <Icon name="search" /><span className="visually-hidden">{placeholder}</span>
    <input type="search" name={name} defaultValue={value || ''} placeholder={placeholder} />{children}
  </label>;
}

export function FilterSelect({ name, label, value, options, onChange }) {
  const available = value && !options.some(([key]) => key === value) ? [[value, value], ...options] : options;
  return <label className="registry-filter"><span className="visually-hidden">{label}</span>
    <select name={name} defaultValue={value || ''} onChange={onChange}>
      <option value="">{label}</option>
      {available.map(([key, text]) => <option key={key} value={key}>{text}</option>)}
    </select>
  </label>;
}

export function optionsFrom(rows, field) {
  return [...new Set(rows.map(row => row[field]).filter(Boolean))].sort(collator.compare)
    .map(value => [value, value]);
}

export default function DataTableCard({ title, note, toolbar, loading, error, empty, pagination, children }) {
  const heading = useId();
  return <section className="registry-section" aria-labelledby={heading}>
    <div className="registry-section-title"><h2 id={heading}>{title}</h2>{note && <span>{note}</span>}</div>
    <div className="registry-card">
      {toolbar}
      {loading ? <div className="registry-skeleton" role="status"><span className="visually-hidden">Chargement…</span>
        {Array.from({ length: 5 }, (_, index) => <div aria-hidden="true" key={index} />)}
      </div> : error ? <p className="feedback error" role="alert">{error}</p>
        : empty ? <p className="feedback">{empty}</p> : <div className="registry-table-scroll" role="region" aria-labelledby={heading} tabIndex={0}>{children}</div>}
      {pagination && !loading && !error && <Pagination {...pagination} />}
    </div>
  </section>;
}

