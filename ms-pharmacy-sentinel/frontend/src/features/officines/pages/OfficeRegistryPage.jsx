import React, { useEffect, useState } from 'react';
import OfficinesLayout from '../components/OfficinesLayout';
import TerritorySelects from '../components/TerritorySelects';
import useData from '../../../shared/hooks/useData';
import { request } from '../../../shared/api/request';
import Button from '../../../shared/ui/Button';
import Icon from '../../../shared/ui/Icon';
import KpiStrip from '../../../shared/ui/KpiStrip';
import StatusBadge from '../../../shared/ui/StatusBadge';
import DataTableCard, { FilterSelect, RowActions, SearchField, SortHeader, useRegistryTable } from '../../../shared/ui/DataTableCard';
import { directory, endpoint, officeApi, officeLink } from '../paths';

const number = new Intl.NumberFormat('fr-MA');
const statuses = [['true', 'Actives'], ['false', 'Désactivées']];

function useAssignmentCounts(rows, token) {
  const key = JSON.stringify(rows.map(({ code }) => code));
  const [counts, setCounts] = useState({});
  useEffect(() => {
    const controller = new AbortController();
    const codes = JSON.parse(key);

    async function load() {
      for (let start = 0; start < codes.length && !controller.signal.aborted; start += 5) {
        const batch = await Promise.all(codes.slice(start, start + 5).map(async code => {
          try {
            const assignments = await request(officeApi(code) + '/assignments', { token, signal: controller.signal });
            return [code, assignments.filter(item => !item.endedAt).length];
          } catch {
            return [code, null];
          }
        }));
        if (!controller.signal.aborted) setCounts(previous => ({ ...previous, ...Object.fromEntries(batch) }));
      }
    }

    load();
    return () => controller.abort();
  }, [key, token]);
  return counts;
}

function exportCsv(rows) {
  const cell = (value) => {
    let text = String(value ?? '');
    if (/^[\s]*[=+\-@]|^[\t\r\n]/.test(text)) text = "'" + text;
    return '"' + text.replaceAll('"', '""') + '"';
  };
  const lines = [
    ['Code pharmacie', 'Nom', 'Secteur', 'Adresse', 'Commune', 'Province', 'Région', 'Statut', 'Latitude', 'Longitude'],
    ...rows.map(office => [office.code, office.name, office.sector, office.address, office.communeCode,
      office.provinceCode, office.regionCode, office.active ? 'Active' : 'Désactivée', office.latitude, office.longitude]),
  ];
  const link = document.createElement('a');
  link.href = URL.createObjectURL(new Blob(['\uFEFF' + lines.map(line => line.map(cell).join(';')).join('\r\n')], { type: 'text/csv;charset=utf-8' }));
  link.download = 'pharmacies-publiques.csv';
  link.click();
  setTimeout(() => URL.revokeObjectURL(link.href), 1000);
}

export default function OfficeRegistryPage({ token, children }) {
  const [params, setParams] = useState(() => new URLSearchParams(window.location.search));
  const filters = new URLSearchParams();
  for (const field of ['q', 'provinceCode', 'regionCode', 'active']) {
    if (params.get(field)) filters.set(field, params.get(field));
  }
  const all = useData(endpoint + '?sector=PUBLIC', token);
  if (filters.size) filters.set('sector', 'PUBLIC');
  const filtered = useData(filters.size ? endpoint + '?' + filters : null, token);
  const state = filters.size ? filtered : all;
  const table = useRegistryTable(state.data || [], 'code');
  const [selected, setSelected] = useState(new Set());
  const counts = useAssignmentCounts(table.rows, token);
  const pageSelected = table.rows.length > 0 && table.rows.every(row => selected.has(row.code));

  function applyFilters(form, overrides = {}) {
    const values = { ...Object.fromEntries(new FormData(form)), ...overrides };
    const next = new URLSearchParams();
    for (const [field, value] of Object.entries(values)) {
      if (value.trim()) next.set(field, value.trim());
    }
    window.history.replaceState(null, "", next.size ? directory + "?" + next : directory);
    setParams(next);
    setSelected(new Set());
    table.pagination.setPage(1);
  }

  function select(codes, checked) {
    setSelected(previous => {
      const next = new Set(previous);
      codes.forEach(code => checked ? next.add(code) : next.delete(code));
      return next;
    });
  }

  const toolbar = <form className="registry-toolbar" action={directory} onSubmit={event => {
    event.preventDefault();
    applyFilters(event.currentTarget);
  }}>
    <SearchField placeholder="Rechercher par nom ou code…" value={params.get('q')} />
    <div className="registry-toolbar-actions">
      <TerritorySelects token={token} filter initialRegion={params.get("regionCode") || ""} initialProvince={params.get("provinceCode") || ""} onFilterChange={applyFilters} />
      <FilterSelect name="active" label="Statut" value={params.get('active')} options={statuses}
        onChange={event => applyFilters(event.currentTarget.form, { active: event.currentTarget.value })} />
      <Button type="submit"><Icon name="filter" /> Rechercher</Button>
      {filters.size > 0 && <Button href={directory}>Réinitialiser</Button>}
      <Button disabled={!table.sorted.length} onClick={() => exportCsv(selected.size ? table.sorted.filter(row => selected.has(row.code)) : table.sorted)}>
        <Icon name="download" /> {selected.size ? `Exporter (${selected.size})` : 'Exporter CSV'}
      </Button>
    </div>
  </form>;

  const active = all.data?.filter(office => office.active).length;
  const applied = [params.get("regionCode"), params.get("provinceCode"),
    statuses.find(([value]) => value === params.get("active"))?.[1], params.get("q")].filter(Boolean);
  const note = applied.length ? <span role="status">Filtres appliqués : {applied.join(" · ")}
    {state.data && <>{" · "}{state.data.length} résultat(s)</>}
  </span> : all.data && `${number.format(all.data.length)} pharmacie(s) référencée(s)`;
  return <OfficinesLayout compact title="Pharmacies publiques" subtitle="Consultez les fiches, la localisation et les pharmaciens associés."
    action={<Button variant="primary" href={directory + '/nouvelle' + window.location.search}><Icon name="plus" /> Ajouter une pharmacie</Button>}>
    {all.data && <KpiStrip items={[
      ['Pharmacies référencées', all.data.length], ['Actives', active],
      ['Désactivées', all.data.length - active],
    ]} />}
    <DataTableCard title="Registre des pharmacies" note={note}
      toolbar={toolbar} loading={state.loading} error={state.error}
      empty={!table.rows.length && (applied.length ? 'Aucune pharmacie publique ne correspond aux filtres.' : 'Aucune pharmacie publique enregistrée.')} pagination={table.pagination}>
      <table className="registry-table registry-table-compact office-registry-table">
        <thead><tr>
          <th scope="col"><input type="checkbox" aria-label="Sélectionner toutes les pharmacies de la page" checked={pageSelected}
            onChange={event => select(table.rows.map(row => row.code), event.target.checked)} /></th>
          <SortHeader field="code" label="Code pharmacie" table={table} />
          <SortHeader field="name" label="Nom" table={table} />
          <SortHeader field="provinceCode" label="Localisation" table={table} />
          <th scope="col">Statut</th>
          <th scope="col">Pharmaciens associés</th><th scope="col">Actions</th>
        </tr></thead>
        <tbody>{table.rows.map(office => <tr key={office.code} className={office.active ? '' : 'registry-inactive'}>
          <td><input type="checkbox" aria-label={`Sélectionner ${office.name}`} checked={selected.has(office.code)}
            onChange={event => select([office.code], event.target.checked)} /></td>
          <td><code>{office.code}</code></td>
          <td><a className="registry-record-name" href={officeLink(office.code) + window.location.search}>{office.name}</a><small>{office.address}</small></td>
          <td><strong>{[office.communeCode, office.provinceCode].filter(Boolean).join(' · ')}</strong><small>{office.regionCode}</small></td>
          <td><StatusBadge enabled={office.active} positive="Active" negative="Désactivée" /></td>
          <td><span className="registry-assignment-count"><Icon name="users" />{counts[office.code] ?? '—'}</span></td>
          <td><RowActions detail={officeLink(office.code)} active={office.active} token={token} resourcePath={officeApi(office.code)} /></td>
        </tr>)}</tbody>
      </table>
    </DataTableCard>
    {children}
  </OfficinesLayout>;
}
