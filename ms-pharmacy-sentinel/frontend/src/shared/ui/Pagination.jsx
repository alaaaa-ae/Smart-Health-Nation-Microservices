import React from 'react';
import Icon from './Icon';

const format = new Intl.NumberFormat('fr-MA');
export default function Pagination({ page, size, total, setPage, setSize }) {
  const last = Math.max(1, Math.ceil(total / size));
  const current = Math.min(page, last);
  const visible = [...new Set([1, current - 1, current, current + 1, last].filter(n => n >= 1 && n <= last))].sort((a, b) => a - b);
  return <div className="registry-pagination">
    <label>Lignes par page<select value={size} onChange={event => setSize(Number(event.target.value))}>
      {[10, 25, 50].map(n => <option key={n} value={n}>{n}</option>)}
    </select></label>
    <div className="registry-page-controls">
      <span>{total ? format.format((current - 1) * size + 1) + '–' + format.format(Math.min(current * size, total)) : '0'} sur <strong>{format.format(total)}</strong></span>
      <nav aria-label="Pagination">
        <button type="button" disabled={current <= 1} onClick={() => setPage(current - 1)} aria-label="Page précédente"><Icon name="previous" /></button>
        {visible.map((n, index) => <React.Fragment key={n}>
          {index > 0 && n - visible[index - 1] > 1 && <span aria-hidden="true">…</span>}
          <button type="button" aria-current={n === current ? 'page' : undefined} onClick={() => setPage(n)} aria-label={`Page ${n}`}>{n}</button>
        </React.Fragment>)}
        <button type="button" disabled={current >= last} onClick={() => setPage(current + 1)} aria-label="Page suivante"><Icon name="next" /></button>
      </nav>
    </div>
  </div>;
}
