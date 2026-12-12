import React, { useState } from 'react';
import Button from '../../shared/ui/Button';
import DataFeedback from '../../shared/ui/DataFeedback';
import Icon from '../../shared/ui/Icon';
import StatusBadge from '../../shared/ui/StatusBadge';
import useData from '../../shared/hooks/useData';
import { pharmacistSales } from '../collecte/paths';
import { pharmacistShortages } from '../safety/paths';
import { dateLabel, movementLabels, stockPath, unitLabel } from './stockDisplay';
import PharmacistActivity from './PharmacistActivity';

const number = new Intl.NumberFormat('fr-MA');
const day = new Intl.DateTimeFormat('fr-MA', { dateStyle: 'medium', timeZone: 'UTC' });
const availability = [
  ['AVAILABLE', 'Au-dessus du seuil', 'good'],
  ['LOW_STOCK', 'Stock faible', 'warning'],
  ['OUT_OF_STOCK', 'Stock à zéro', 'danger'],
];
const salesStatus = { ACCEPTED: 'Accepté', REJECTED: 'Rejeté', PENDING: 'En attente' };
const stockPage = '/pharmacien/stocks';
const journalPage = '/pharmacien/mouvements';
const dispensePage = '/pharmacien/dispensation';

export default function PharmacistDashboard({ office, token }) {
  const [revision, setRevision] = useState(0);
  const path = stockPath(office);
  const stock = useData(`${path}?revision=${revision}`, token);
  const journal = useData(`${path}/movements?revision=${revision}`, token);
  const shortages = useData(`/shortages?status=REPORTED&limit=100&revision=${revision}`, token, office.code);
  const sales = useData(`/pharmacist/offices/${encodeURIComponent(office.code)}/sales/imports?limit=100&revision=${revision}`, token);
  const tracked = (stock.data || []).filter(item => item.active && item.quantity != null);
  const missing = (stock.data || []).filter(item => item.active && item.quantity == null).length;
  const distribution = availability.map(([status, label, tone]) => ({
    status, label, tone, count: tracked.filter(item => item.status === status).length,
  }));
  const priority = tracked.filter(item => item.status === 'OUT_OF_STOCK' || item.status === 'LOW_STOCK')
    .sort((left, right) => left.quantity - right.quantity || left.name.localeCompare(right.name, 'fr')).slice(0, 5);
  const movements = journal.data?.slice(0, 5);
  const latestSale = sales.data?.[0];
  const refreshing = [stock, journal, shortages, sales].some(state => state.loading);

  return <div className="pharmacist-dashboard">
    <div className="pharmacist-section-heading">
      <h2>Disponibilité du stock</h2>
      <div className="pharmacist-dashboard-actions">
        <Button disabled={refreshing} onClick={() => setRevision(value => value + 1)}><Icon name="restore" /> Actualiser</Button>
        <Button variant="primary" href={dispensePage}><Icon name="pill" /> Délivrer une prescription</Button>
      </div>
    </div>
    {stock.data && <>
      <div className="pharmacist-metrics">
        <Metric label="Références suivies" value={tracked.length} icon="box" href={stockPage} />
        {distribution.map(item => <Metric key={item.status} label={item.label} value={item.count}
          tone={item.tone} icon={item.tone === 'good' ? 'box' : 'warning'}
          href={`${stockPage}?disponibilite=${item.status}`} />)}
      </div>
      {tracked.length > 0 && <div className="pharmacist-stock-distribution" role="img"
        aria-label={distribution.map(({ label, count }) => `${label} : ${number.format(count)}`).join(', ')}>
        {distribution.filter(item => item.count > 0).map(item =>
          <span key={item.status} data-tone={item.tone} style={{ flexGrow: item.count }} />)}
      </div>}
      {missing > 0 && <p className="pharmacist-stock-coverage">
        <a href={`${stockPage}?disponibilite=UNKNOWN`}>{number.format(missing)} référence(s) du catalogue sans stock renseigné</a>
      </p>}
    </>}

    <PharmacistActivity journal={journal} sales={sales} salesHref={pharmacistSales} journalHref={journalPage} />

    <div className="pharmacist-dashboard-grid">
      <section className="registry-card pharmacist-dashboard-card">
        <div className="pharmacist-section-heading"><h2>Stocks à surveiller</h2><Button href={stockPage}>Voir le stock</Button></div>
        <DataFeedback state={stock} />
        {stock.data && (priority.length ? <ul className="pharmacist-dashboard-list">
          {priority.map(item => <li key={item.medicationId}>
            <div><strong>{item.name}</strong><small>{item.code}</small></div>
            <span className="pharmacist-dashboard-value" data-tone={item.status === 'OUT_OF_STOCK' ? 'danger' : 'warning'}>
              {number.format(item.quantity)} {unitLabel(item.unit, item.quantity)}
            </span>
          </li>)}
        </ul> : <p>{tracked.length ? 'Aucune référence au seuil d’alerte ou à zéro.' : 'Aucun stock renseigné.'}</p>)}
        <div className="pharmacist-dashboard-card-footer">
          <DataFeedback state={shortages} />
          {shortages.data && <span>Signalements actifs <strong>{shortages.data.length >= 100 ? '100+' : number.format(shortages.data.length)}</strong></span>}
          <a href={pharmacistShortages}>Voir les ruptures <Icon name="arrow" /></a>
        </div>
      </section>

      <section className="registry-card pharmacist-dashboard-card">
        <div className="pharmacist-section-heading"><h2>Derniers mouvements</h2><Button href={journalPage}>Ouvrir le journal</Button></div>
        <DataFeedback state={journal} />
        {movements && (movements.length ? <ul className="pharmacist-dashboard-list">
          {movements.map(row => <li key={row.id}>
            <div><strong>{row.name}</strong><small>{movementLabels[row.kind]} · {dateLabel(row.occurredAt)}</small></div>
            <span className="pharmacist-dashboard-value" data-tone={row.variation < 0 ? 'danger' : row.variation > 0 ? 'good' : undefined}>
              {row.variation > 0 && '+'}{number.format(row.variation)}
            </span>
          </li>)}
        </ul> : <p>Aucun mouvement enregistré.</p>)}
      </section>

      <section className="registry-card pharmacist-dashboard-card">
        <div className="pharmacist-section-heading"><h2>Dernier import des ventes</h2><Button href={pharmacistSales}>Ouvrir les imports</Button></div>
        <DataFeedback state={sales} />
        {latestSale ? <div className="pharmacist-dashboard-list">
          <div className="pharmacist-summary-row">
            <div><strong>Ventes du {day.format(new Date(latestSale.salesDate + 'T00:00:00Z'))}</strong>
              <small>{number.format(latestSale.recordCount)} ligne(s) · {number.format(latestSale.totalQuantity)} boîte(s)</small></div>
            <StatusBadge enabled={latestSale.status === 'ACCEPTED'} label={salesStatus[latestSale.status] || 'Statut indisponible'} />
          </div>
        </div> : sales.data && <p>Aucun import enregistré.</p>}
      </section>
    </div>
  </div>;
}

function Metric({ label, value, icon, tone, href }) {
  return <a className="registry-card pharmacist-metric" href={href} data-tone={tone}>
    <span className="pharmacist-metric-heading"><Icon name={icon} />{label}</span>
    <strong>{number.format(value)}</strong><Icon name="next" />
  </a>;
}
