import React from 'react';
import AdminLayout from '../../../shared/layout/PharmacyAdminLayout';
import useData from '../../../shared/hooks/useData';
import Button from '../../../shared/ui/Button';
import Icon from '../../../shared/ui/Icon';
import KpiStrip from '../../../shared/ui/KpiStrip';
import StatusBadge from '../../../shared/ui/StatusBadge';
import PrescriptionBadge from '../../../shared/ui/PrescriptionBadge';
import DataTableCard, { FilterSelect, optionsFrom, RowActions, SearchField, SortHeader, useRegistryTable } from '../../../shared/ui/DataTableCard';
import { api, catalog, detailPath, itemApi } from '../paths';

const number = new Intl.NumberFormat('fr-MA');
const prescriptionOptions = [['true', 'Avec ordonnance'], ['false', 'Sans ordonnance']];
const statusOptions = [['true', 'Actif'], ['false', 'Désactivé']];

export default function CatalogPage({ token, children }) {
  const query = new URLSearchParams(window.location.search);
  const search = query.get('q')?.trim();
  const code = query.get('code')?.trim();
  const filters = new URLSearchParams();
  for (const name of ['productClass', 'ordonnanceRequise', 'active']) {
    if (query.get(name)) filters.set(name, query.get(name));
  }
  const byName = new URLSearchParams(filters);
  const byCode = new URLSearchParams(filters);
  if (search) byName.set('q', search);
  if (code || search) byCode.set('code', code || search);
  if (code && search) byCode.set('q', search);

  const all = useData(api, token);
  const nameResults = useData(!code && byName.size ? api + '?' + byName : null, token);
  const codeResults = useData(code || search ? api + '?' + byCode : null, token);
  const states = code ? [codeResults] : search ? [nameResults, codeResults] : filters.size ? [nameResults] : [all];
  const rows = [...new Map(states.flatMap(state => state.data || []).map(item => [item.id, item])).values()];
  const table = useRegistryTable(rows, 'brandName');
  const active = all.data?.filter(item => item.active);
  const requiresPrescription = active?.filter(item => item.ordonnanceRequise).length;

  const toolbar = <form className="registry-toolbar" action={catalog}>
    <SearchField placeholder="Code exact ou nom du médicament…" value={search || code} />
    <div className="registry-toolbar-actions">
      <FilterSelect name="productClass" label="Classe" value={query.get('productClass')} options={optionsFrom(all.data || rows, 'productClass')} />
      <FilterSelect name="ordonnanceRequise" label="Ordonnance" value={query.get('ordonnanceRequise')} options={prescriptionOptions} />
      <FilterSelect name="active" label="Statut" value={query.get('active')} options={statusOptions} />
      <Button type="submit" aria-label="Rechercher et appliquer les filtres" title="Appliquer les filtres"><Icon name="filter" /></Button>
      <Button href={catalog}>Réinitialiser</Button>
      <Button href={catalog + '/importer' + window.location.search}><Icon name="upload" /> Importer</Button>
      <Button variant="primary" href={catalog + '/nouveau' + window.location.search}>Nouveau médicament</Button>
    </div>
  </form>;

  return <AdminLayout compact title="Catalogue des médicaments" subtitle="Référentiel national des spécialités pharmaceutiques autorisées à la dispensation.">
    {active && <KpiStrip items={[
      ['Références actives', active.length], ['Sur ordonnance', requiresPrescription],
      ['Sans ordonnance', active.length - requiresPrescription], ['Références désactivées', all.data.length - active.length],
    ]} />}
    <DataTableCard title="Référentiel des médicaments"
      note={all.data && `${number.format(all.data.length)} références enregistrées`}
      toolbar={toolbar} loading={states.some(state => state.loading)} error={states.find(state => state.error)?.error}
      empty={!table.rows.length && 'Aucun médicament ne correspond à cette recherche.'} pagination={table.pagination}>
      <table className="registry-table registry-table-compact medication-registry-table">
        <thead><tr>
          <SortHeader field="system" label="Système / Code" table={table} />
          <SortHeader field="brandName" label="Nom" table={table} />
          <th scope="col">Principe actif</th><th scope="col">Dosage</th><th scope="col">Forme</th>
          <th scope="col">Unité</th><th scope="col">Classe</th><th scope="col">Ordonnance requise</th>
          <th scope="col">Statut</th><th scope="col">Actions</th>
        </tr></thead>
        <tbody>{table.rows.map(item => <tr key={item.id} className={item.active ? '' : 'registry-inactive'}>
          <td><small className="registry-reference-system">{item.system}</small><code>{item.code}</code></td>
          <td><a className="registry-record-name" href={detailPath(item.id) + window.location.search}>{item.brandName}</a></td>
          <td>{item.internationalNonproprietaryName}</td><td>{item.strength}</td><td>{item.pharmaceuticalForm}</td>
          <td className="registry-muted">{item.dispensingUnit}</td><td>{item.productClass}</td>
          <td><PrescriptionBadge required={item.ordonnanceRequise} /></td>
          <td><StatusBadge enabled={item.active} positive="Actif" negative="Désactivé" /></td>
          <td><RowActions detail={detailPath(item.id)} active={item.active} token={token} resourcePath={itemApi(item.id)} /></td>
        </tr>)}</tbody>
      </table>
    </DataTableCard>
    {children}
  </AdminLayout>;
}
