import React from 'react';
import { directory, publicDirectory } from '../paths';
import Icon from '../../../shared/ui/Icon';

export default function Filters({ publicPage, params }) {
  const root = publicPage ? publicDirectory : directory;
  return <form className="filters" action={root}>
    <label>Nom ou code<input type="search" name="q" defaultValue={params.get('q') || ''} placeholder="Rechercher une officine" /></label>
    <label>Code province<input name={publicPage ? 'province_code' : 'provinceCode'} defaultValue={params.get(publicPage ? 'province_code' : 'provinceCode') || ''} placeholder="Ex. RAB" /></label>
    {!publicPage && <>
      <label>Code région<input name="regionCode" defaultValue={params.get('regionCode') || ''} placeholder="Ex. RABAT-SALE-KENITRA" /></label>
      <label>Statut<select name="active" defaultValue={params.get('active') || ''}><option value="">Tous les statuts</option><option value="true">Actives</option><option value="false">Désactivées</option></select></label>
    </>}
    <div className="filter-actions">
      <button className="button primary"><Icon name="search" /> Rechercher</button>
      {Array.from(params.values()).some(Boolean) && <a className="reset" href={root}>Effacer les filtres</a>}
    </div>
  </form>;
}
