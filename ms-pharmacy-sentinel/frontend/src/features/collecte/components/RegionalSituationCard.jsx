import React, { useId, useState } from 'react';
import Icon from '../../../shared/ui/Icon';
import { adminConsolidation } from '../../safety/paths';
import { regionLabels } from '../api';
import './regional-situation.css';

// Schematic tiles drawn for this card. Shapes do not encode boundaries or area.
const tiles = {
  'TANGER-TETOUAN-AL-HOCEIMA': '99,26 125,13 136,19 154,16 174,27 158,47 128,51',
  ORIENTAL: '174,27 195,25 207,44 197,70 206,96 185,119 161,91 158,47',
  'FES-MEKNES': '128,51 158,47 161,91 135,108 108,87',
  'RABAT-SALE-KENITRA': '99,26 128,51 108,87 77,84 84,59',
  'CASABLANCA-SETTAT': '77,84 108,87 135,108 108,130 74,121 58,106',
  'BENI-MELLAL-KHENIFRA': '161,91 185,119 150,143 108,130 135,108',
  'MARRAKECH-SAFI': '58,106 74,121 108,130 112,154 72,169 45,144',
  'DRAA-TAFILALET': '185,119 170,153 142,172 112,154 108,130 150,143',
  'SOUSS-MASSA': '45,144 72,169 112,154 142,172 110,197 66,195 32,179',
  'GUELMIM-OUED-NOUN': '32,179 66,195 110,197 93,222 52,232 20,215',
  'LAAYOUNE-SAKIA-EL-HAMRA': '20,215 52,232 93,222 77,256 56,272 24,266 9,248',
  'DAKHLA-OUED-ED-DAHAB': '24,266 56,272 77,256 61,284 40,309 25,322 7,305 4,290',
};

const levels = [
  { id: 'ten', label: '10 ou plus', matches: count => count >= 10 },
  { id: 'five', label: '5 à 9', matches: count => count >= 5 },
  { id: 'one', label: '1 à 4', matches: count => count >= 1 },
  { id: 'zero', label: 'Aucun signalement', matches: count => count === 0 },
  { id: 'unknown', label: 'Donnée indisponible', matches: () => true },
];
const number = new Intl.NumberFormat('fr-MA');
const normalize = value => String(value).normalize('NFD').replace(/[\u0300-\u036f]/g, '').toLowerCase().replace(/[^a-z0-9]/g, '');
const regionNames = new Map(Object.entries(regionLabels).flatMap(([code, label]) =>
  [[normalize(code), code], [normalize(label), code]]));

export default function RegionalSituationCard({ data }) {
  const heading = useId();
  const [selected, setSelected] = useState(null);
  const counts = new Map((data.categories || []).map((label, index) =>
    [regionNames.get(normalize(label)), data.valeurs?.[index]]));
  const regions = Object.entries(tiles).map(([code, points]) => {
    const count = counts.get(code);
    const level = levels.find(item => item.matches(count));
    return { code, points, count, level: level.id, label: regionLabels[code] };
  });
  const current = regions.find(region => region.code === selected);
  const legend = levels.map(level => ({
    ...level, count: regions.filter(region => region.level === level.id).length,
  })).filter(level => level.id !== 'unknown' || level.count > 0);

  return <section className="registry-card regional-situation" aria-labelledby={heading}>
    <header className="regional-situation-header">
      <div><h2 id={heading}>Situation par région</h2>
        <p>Signalements de rupture{data.periode && <> · {data.periode}</>}</p></div>
      <Icon name="pin" />
    </header>
    <div className="regional-situation-body">
      <figure className="regional-figure">
        <svg className="regional-map" viewBox="0 0 214 330" aria-label="Carte schématique des régions" role="group">
          {regions.map(region => <polygon key={region.code} points={region.points} data-level={region.level}
            role="button" tabIndex={0} aria-pressed={selected === region.code}
            aria-label={`${region.label}, ${region.count == null ? 'donnée indisponible' : number.format(region.count) + ' signalement(s)'}`}
            onClick={() => setSelected(region.code)} onKeyDown={event => {
              if (event.key === 'Enter' || event.key === ' ') {
                event.preventDefault();
                setSelected(region.code);
              }
            }}>
            <title>{region.count == null ? region.label : `${region.label} · ${number.format(region.count)}`}</title>
          </polygon>)}
        </svg>
        <figcaption>Carte schématique</figcaption>
      </figure>
      <div className="regional-map-summary">
        <h3>Répartition des régions</h3>
        <ul className="regional-legend">{legend.map(level => <li key={level.id}>
          <span className="regional-swatch" data-level={level.id} aria-hidden="true" />
          <span>{level.label}</span><strong>{number.format(level.count)} <span className="visually-hidden">régions</span></strong>
        </li>)}</ul>
        <div className="regional-map-selection" role="status">
          {current ? <><strong>{current.label}</strong><span>{current.count == null ? 'Donnée indisponible'
            : `${number.format(current.count)} signalement(s)`}</span></> : 'Sélectionnez une région pour voir son total.'}
        </div>
      </div>
    </div>
    <footer><a href={adminConsolidation}>Voir l’analyse territoriale <Icon name="arrow" /></a></footer>
  </section>;
}
