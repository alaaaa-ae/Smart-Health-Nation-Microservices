import React, { useState } from 'react';
import AdminLayout from '../../../shared/layout/PharmacyAdminLayout';
import { request } from '../../../shared/api/request';
import Button from '../../../shared/ui/Button';
import KpiStrip from '../../../shared/ui/KpiStrip';
import Icon from '../../../shared/ui/Icon';
import DataTableCard, { useRegistryTable } from '../../../shared/ui/DataTableCard';
import { systemLabel } from '../../../shared/utils/referenceLabel';

const levels = { REGION: 'Région', PROVINCE: 'Province', COMMUNE: 'Commune' };
const sectors = [['PUBLIC', 'Pharmacies publiques'], ['PRIVATE', 'Pharmacies privées']];
const number = new Intl.NumberFormat('fr-MA');

export default function ConsolidationPage({ token }) {
  const [level, setLevel] = useState('REGION');
  const [sector, setSector] = useState('PUBLIC');
  const [medicationSystem, setMedicationSystem] = useState('');
  const [medicationCode, setMedicationCode] = useState('');
  const [result, setResult] = useState(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState('');

  async function load(event) {
    event?.preventDefault();
    if (Boolean(medicationSystem.trim()) !== Boolean(medicationCode.trim())) {
      setError('Renseignez ensemble le système et le code médicament, ou laissez les deux vides.');
      return;
    }
    setLoading(true); setError('');
    const params = new URLSearchParams({ level, sector });
    if (medicationSystem.trim()) params.set('medicationSystem', medicationSystem.trim());
    if (medicationCode.trim()) params.set('medicationCode', medicationCode.trim());
    try {
      const data = await request(`/shortages/consolidations?${params}`, { token });
      setResult({ ...data, level, sector });
      table.pagination.setPage(1);
    }
    catch (failure) { setError(failure.message); setResult(null); }
    finally { setLoading(false); }
  }

  const rows = result?.results || [];
  const table = useRegistryTable(rows);

  return <AdminLayout compact title="Consolidation territoriale des ruptures"
    subtitle="Vue agrégée des signalements actifs, selon les territoires rattachés aux officines.">
    <div className="safety-disclaimer"><Icon name="info" /> Les chiffres reflètent les signalements reçus. Une rupture doit être confirmée séparément.</div>
    <form id="shortage-filters" className="admin-table-controls admin-standalone-controls" onSubmit={load}>
      <label>Secteur<select value={sector} onChange={event => setSector(event.target.value)}>
        {sectors.map(([value, label]) => <option key={value} value={value}>{label}</option>)}
      </select></label>
      <label>Niveau territorial<select value={level} onChange={event => setLevel(event.target.value)}>
        {Object.entries(levels).map(([value, label]) => <option key={value} value={value}>{label}</option>)}
      </select></label>
      <label>Système médicament (optionnel)<input value={medicationSystem} onChange={event => setMedicationSystem(event.target.value)} placeholder="urn:..." /></label>
      <label>Code médicament (optionnel)<input value={medicationCode} onChange={event => setMedicationCode(event.target.value)} placeholder="Code exact" /></label>
      <Button type="submit" variant="primary" disabled={loading}><Icon name="filter" />{loading ? 'Recherche…' : 'Afficher les résultats'}</Button>
    </form>
    {error && <p className="safety-feedback error" role="alert">{error}</p>}
    {result && <>
      <KpiStrip items={[
        ['Résultats territoire / médicament', rows.length],
        ['Pharmacies sans territoire renseigné', result.unmappedPharmacyCount],
      ]} />
      <DataTableCard title="Signalements actifs par territoire"
        note={`${sectors.find(([value]) => value === result.sector)?.[1]} · ${levels[result.level]} · Calcul du ${new Date(result.asOf).toLocaleString('fr-MA')}`}
        loading={loading} empty={!rows.length && 'Aucun signalement actif ne correspond à ces filtres.'} pagination={table.pagination}>
          <table className="registry-table registry-table-compact admin-shortages-table">
            <thead><tr><th scope="col">Territoire</th><th scope="col">Médicament</th>
              <th scope="col" className="admin-number">Pharmacies signalantes</th><th scope="col" className="admin-number">Stock faible</th>
              <th scope="col" className="admin-number">Rupture</th></tr></thead>
            <tbody>{table.rows.map(row => <tr key={JSON.stringify([row.territoryCode, row.medicationSystem, row.medicationCode])}>
              <td><strong>{row.territoryName}</strong><small>{[row.territoryCode, row.parentTerritoryCode].filter(Boolean).join(' · ')}</small></td>
              <td><code>{row.medicationCode}</code><small title={row.medicationSystem}>{systemLabel(row.medicationSystem)}</small></td>
              <td className="admin-number">{number.format(row.reportingPharmacyCount)}</td>
              <td className="admin-number">{number.format(row.lowStockPharmacyCount)}</td>
              <td className="admin-number"><strong>{number.format(row.outOfStockPharmacyCount)}</strong></td>
            </tr>)}</tbody>
          </table>
      </DataTableCard>
    </>}
    {!result && !error && <p className="safety-source-note" role="status">
      {loading ? 'Recherche des signalements…' : 'Choisissez un secteur et un territoire, puis affichez les résultats.'}
    </p>}
  </AdminLayout>;
}
