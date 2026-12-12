import React, { useState } from 'react';
import Button from '../../shared/ui/Button';
import DataFeedback from '../../shared/ui/DataFeedback';

const localDay = new Intl.DateTimeFormat('sv-SE', { timeZone: 'Africa/Casablanca' });
const shortDay = new Intl.DateTimeFormat('fr-MA', { day: 'numeric', month: 'short', timeZone: 'UTC' });
const number = new Intl.NumberFormat('fr-MA');
const periods = [7, 14, 30];

function calendar(count) {
  const today = new Date(localDay.format(new Date()) + 'T12:00:00Z');
  return Array.from({ length: count }, (_, index) => {
    const value = new Date(today);
    value.setUTCDate(value.getUTCDate() - count + 1 + index);
    return { key: value.toISOString().slice(0, 10), label: shortDay.format(value), in: 0, out: 0, flat: 0 };
  });
}

function summarizeMovements(days, rows) {
  const byDay = new Map(days.map(day => [day.key, day]));
  const dispensations = new Set();
  for (const row of rows) {
    const date = new Date(row.occurredAt);
    if (!Number.isFinite(date.getTime())) continue;
    const day = byDay.get(localDay.format(date));
    if (!day) continue;
    const direction = row.variation > 0 ? 'in' : row.variation < 0 ? 'out' : 'flat';
    day[direction]++;
    if (row.kind === 'DISPENSATION' && row.dispensationId) dispensations.add(row.dispensationId);
  }
  const totals = days.reduce((totals, day) => ({
    in: totals.in + day.in, out: totals.out + day.out, flat: totals.flat + day.flat,
  }), { in: 0, out: 0, flat: 0 });
  return { totals, dispensations: dispensations.size };
}

export default function PharmacistActivity({ journal, sales, salesHref, journalHref }) {
  const [period, setPeriod] = useState(7);
  const days = calendar(period);
  const { totals, dispensations } = summarizeMovements(days, journal.data || []);
  const relevantSales = (sales.data || []).filter(batch =>
    batch.salesDate >= days[0].key && batch.salesDate <= days.at(-1).key);
  const accepted = relevantSales.filter(batch => batch.status === 'ACCEPTED');
  const reportedDays = new Set(accepted.map(batch => batch.salesDate)).size;
  const units = accepted.reduce((total, batch) => total + batch.totalQuantity, 0);

  return <section className="pharmacist-activity" aria-labelledby="pharmacist-activity-title">
    <div className="pharmacist-section-heading">
      <div><h2 id="pharmacist-activity-title">Activité de la pharmacie</h2>
        <p>Du {days[0].label} au {days.at(-1).label}, aujourd’hui inclus.</p></div>
      <div className="pharmacist-periods" role="group" aria-label="Période d’activité">
        {periods.map(value => <Button key={value} aria-pressed={period === value}
          variant={period === value ? 'primary' : 'secondary'} onClick={() => setPeriod(value)}>{value} jours</Button>)}
      </div>
    </div>
    <div className="pharmacist-activity-grid">
      <section className="registry-card pharmacist-dashboard-card">
        <div className="pharmacist-section-heading"><h3>Mouvements par jour</h3><Button href={journalHref}>Ouvrir le journal</Button></div>
        <DataFeedback state={journal} />
        {journal.data && <>
          <dl className="pharmacist-activity-totals">
            <div><dt>Entrées</dt><dd>{number.format(totals.in)}</dd></div>
            <div><dt>Sorties</dt><dd>{number.format(totals.out)}</dd></div>
            <div><dt>Dispensations enregistrées</dt><dd>{number.format(dispensations)}</dd></div>
          </dl>
          {totals.in + totals.out + totals.flat > 0 ? <MovementChart days={days} /> : <p>Aucun mouvement sur cette période.</p>}
        </>}
      </section>
      <section className="registry-card pharmacist-dashboard-card">
        <div className="pharmacist-section-heading"><h3>Ventes transmises</h3><Button href={salesHref}>Voir les imports</Button></div>
        <DataFeedback state={sales} />
        {sales.data && <>
          <dl className="pharmacist-activity-totals">
            <div><dt>Jours transmis</dt><dd>{reportedDays} <small>sur {period}</small></dd></div>
            <div><dt>Boîtes déclarées</dt><dd>{number.format(units)}</dd></div>
            <div><dt>Imports rejetés</dt><dd>{number.format(relevantSales.filter(batch => batch.status === 'REJECTED').length)}</dd></div>
          </dl>
          <p>Les volumes correspondent aux imports acceptés sur la période.</p>
          {sales.data.length === 100 && <p>Calcul sur les 100 derniers imports disponibles.</p>}
        </>}
      </section>
    </div>
  </section>;
}

function MovementChart({ days }) {
  const max = Math.max(1, ...days.map(day => day.in + day.out + day.flat));
  return <>
    <ul className="pharmacist-chart-legend" aria-hidden="true">
      <li data-direction="in">Entrées</li><li data-direction="out">Sorties</li><li data-direction="flat">Sans variation</li>
    </ul>
    <div className="pharmacist-movement-chart" aria-hidden="true">
      {days.map((day, index) => <div key={day.key} className="pharmacist-chart-day">
        <div className="pharmacist-chart-track" title={`${day.label} · ${day.in} entrée(s), ${day.out} sortie(s), ${day.flat} sans variation`}>
          {['in', 'out', 'flat'].map(direction => day[direction] > 0 &&
            <span key={direction} data-direction={direction} style={{ height: `${100 * day[direction] / max}%` }} />)}
        </div>
        <small>{index === 0 || index === days.length - 1 || days.length > 7 && index === Math.floor(days.length / 2)
          ? day.label : ''}</small>
      </div>)}
    </div>
    <details className="pharmacist-chart-detail">
      <summary>Voir les valeurs par jour</summary>
      <div className="registry-table-scroll" tabIndex={0} role="region" aria-label="Détail quotidien des mouvements">
        <table className="registry-table registry-table-compact">
          <thead><tr><th scope="col">Date</th><th scope="col">Entrées</th><th scope="col">Sorties</th><th scope="col">Sans variation</th></tr></thead>
          <tbody>{days.map(day => <tr key={day.key}><th scope="row">{day.label}</th>
            <td>{day.in}</td><td>{day.out}</td><td>{day.flat}</td></tr>)}</tbody>
        </table>
      </div>
    </details>
  </>;
}
