import React, { useState } from 'react';
import AdminLayout from '../../../shared/layout/PharmacyAdminLayout';
import useData from '../../../shared/hooks/useData';
import Button from '../../../shared/ui/Button';
import DataFeedback from '../../../shared/ui/DataFeedback';
import Icon from '../../../shared/ui/Icon';
import RegionalSituationCard from '../components/RegionalSituationCard';
import '../collecte.css';

const number = new Intl.NumberFormat('fr-MA');
const units = { nombre: '', '%': '%', boites: 'boîtes' };
const topics = [
  ['reseau', 'Réseau et participation', [
    'pharmacies_enregistrees', 'pharmacies_sentinelles', 'pharmaciens_actifs', 'taux_participation', 'pharmacies_par_region',
  ]],
  ['disponibilite', 'Médicaments et ruptures', [
    'medicaments_references', 'disponibilite_medicaments', 'ruptures_par_region', 'medicaments_en_rupture', 'evolution_ruptures',
  ]],
  ['collecte', 'Ventes et collecte', [
    'ventes_par_region', 'consommation_par_classe', 'evolution_consommation', 'importations_par_statut',
  ]],
  ['veille', 'Surveillance sanitaire', [
    'anomalies_detectees', 'anomalies_par_region', 'alertes_actives', 'alertes_par_statut', 'alertes_par_region',
    'alertes_par_gravite', 'signalements_pharmacovigilance',
  ]],
];
const knownCodes = new Set(topics.flatMap(([, , codes]) => codes));

export default function StatisticsPage({ token }) {
  const [revision, setRevision] = useState(0);
  const stats = useData(`/stats?r=${revision}`, token);
  const elements = stats.data?.elements || [];
  const regionalShortages = elements.find(item => item.code === 'ruptures_par_region')?.donnees;
  const groups = topics.map(([id, label, codes]) => ({
    id, label, items: elements.filter(element => codes.includes(element.code)),
  }));
  groups.push({ id: 'autres', label: 'Autres indicateurs', items: elements.filter(item => !knownCodes.has(item.code)) });
  const visible = groups.filter(group => group.items.length);

  return <AdminLayout compact title="Statistiques"
    subtitle="Consultez les indicateurs de collecte et de surveillance du réseau."
    action={<Button disabled={stats.loading} onClick={() => setRevision(value => value + 1)}><Icon name="restore" />Actualiser</Button>}>
    <DataFeedback state={stats} />
    {stats.data && <>
      <p className="safety-source-note">Mis à jour le {new Date(stats.data.genere_le).toLocaleString('fr-MA')}</p>
      {regionalShortages && <RegionalSituationCard data={regionalShortages} />}
      {visible.length ? <>
        <nav className="stats-topic-nav" aria-label="Thèmes des statistiques">
          {visible.map(({ id, label }) => <Button key={id} href={`#stats-${id}`}>{label}</Button>)}
        </nav>
        {visible.map(group => <StatsGroup key={group.id} {...group} />)}
      </> : <p className="feedback">Aucun indicateur disponible.</p>}
    </>}
  </AdminLayout>;
}

function StatsGroup({ id, label, items }) {
  const kpis = items.filter(item => item.affichage === 'kpi');
  const details = items.filter(item => item.affichage !== 'kpi');
  return <section className="stats-topic" id={`stats-${id}`} aria-labelledby={`stats-${id}-title`}>
    <h2 className="admin-module-heading" id={`stats-${id}-title`}>{label}</h2>
    {kpis.length > 0 && <div className="stats-kpis">{kpis.map(item => <Kpi key={item.code} element={item} />)}</div>}
    {details.length > 0 && <div className="stats-grid">{details.map(item => <section className="registry-card stats-card" key={item.code}>
      <header><h3>{item.libelle}</h3><Period data={item.donnees} /></header>
      {item.affichage === 'barres' ? <Bars data={item.donnees} />
        : item.affichage === 'courbe' ? <Curve data={item.donnees} />
        : <Table data={item.donnees} label={item.libelle} />}
    </section>)}</div>}
  </section>;
}

function Period({ data }) {
  const value = data.periode || data.date;
  return value ? <small>{data.periode ? 'Période' : 'Jour'} {value}</small> : null;
}

function Kpi({ element }) {
  const { valeur, unite, numerateur, denominateur } = element.donnees;
  return <div className="registry-card stats-kpi">
    <span>{element.libelle}</span>
    <strong>{number.format(valeur)}{unite === '%' ? ' %' : ''}</strong>
    {denominateur !== undefined && <small>{number.format(numerateur)} sur {number.format(denominateur)}</small>}
    <Period data={element.donnees} />
  </div>;
}

function Bars({ data }) {
  const max = Math.max(1, ...data.valeurs);
  const rows = data.categories.map((label, index) => [label, data.valeurs[index]]);
  if (!rows.length) return <p className="feedback">Aucune donnée pour cette période.</p>;
  return <ul className="stats-bars">{rows.map(([label, value]) => <li key={label} className={value ? undefined : 'empty'}>
    <span>{label}</span>
    <div><i style={{ width: `${(100 * value) / max}%` }} /></div>
    <b>{number.format(value)}{data.unite ? ` ${units[data.unite] ?? data.unite}` : ''}</b>
  </li>)}</ul>;
}

function Curve({ data }) {
  const points = data.points || [];
  if (!points.length) return <p className="feedback">Aucune donnée.</p>;
  const width = 480, height = 160, pad = 28;
  const max = Math.max(1, ...points.map(point => point.valeur));
  const x = index => pad + (index * (width - 2 * pad)) / Math.max(1, points.length - 1);
  const y = value => height - pad - (value * (height - 2 * pad)) / max;
  const line = points.map((point, index) => `${x(index)},${y(point.valeur)}`).join(' ');
  return <svg className="stats-curve" viewBox={`0 0 ${width} ${height}`} role="img"
    aria-label={points.map(point => `${point.date} : ${point.valeur}`).join(', ')}>
    <line x1={pad} x2={width - pad} y1={height - pad} y2={height - pad} />
    <polyline points={line} />
    {points.map((point, index) => <g key={point.date}>
      <circle cx={x(index)} cy={y(point.valeur)} r="3.5" />
      <text x={x(index)} y={y(point.valeur) - 8} textAnchor="middle">{number.format(point.valeur)}</text>
      <text x={x(index)} y={height - 8} textAnchor="middle" className="axis">{point.date}</text>
    </g>)}
  </svg>;
}

function Table({ data, label }) {
  if (!data.lignes?.length) return <p className="feedback">Aucune donnée.</p>;
  return <div className="registry-table-scroll stats-table-scroll" role="region" aria-label={label} tabIndex={0}>
    <table className="registry-table registry-table-compact">
    <thead><tr>{data.colonnes.map(column => <th scope="col" key={column}>{column}</th>)}</tr></thead>
    <tbody>{data.lignes.map((row, index) => <tr key={index}>
      {row.map((cell, cellIndex) => <td key={cellIndex} className={typeof cell === 'number' ? 'admin-number' : undefined}>
        {typeof cell === 'number' ? number.format(cell) : cell}</td>)}
    </tr>)}</tbody>
    </table>
  </div>;
}
