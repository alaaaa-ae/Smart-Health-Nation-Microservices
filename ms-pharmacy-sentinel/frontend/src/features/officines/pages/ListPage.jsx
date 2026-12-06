import React from 'react';
import Filters from '../components/Filters';
import Status from '../components/Status';
import MapLink from '../components/MapLink';
import DataFeedback from '../../../shared/ui/DataFeedback';
import Icon from '../../../shared/ui/Icon';
import useData from '../../../shared/hooks/useData';
import { directory, endpoint, officeLink } from '../paths';
import OfficinesLayout from '../components/OfficinesLayout';

export default function ListPage({ token, publicPage = false }) {
  const params = new URLSearchParams(window.location.search);
  const filters = new URLSearchParams();
  const keys = publicPage ? ['q', 'province_code'] : ['q', 'provinceCode', 'regionCode', 'active'];
  keys.forEach((key) => { if (params.get(key)) filters.set(key, params.get(key)); });
  const state = useData(`${publicPage ? '/public/pharmacies' : endpoint}?${filters}`, token);
  const offices = state.data;
  return <OfficinesLayout title={publicPage ? 'Annuaire des officines' : 'Gestion des officines'}
    subtitle={publicPage ? 'Retrouvez les officines actives et leur adresse.' : 'Gérez les fiches, les coordonnées et le statut des officines du réseau.'}
    publicPage={publicPage}
    action={!publicPage && <a className="button primary hero-action" href={directory + '/nouvelle'}><Icon name="plus" /> Nouvelle officine</a>}>
    <section className="panel">
      <div className="panel-heading">
        <h2>{publicPage ? 'Officines actives' : 'Répertoire des officines'}</h2>
      </div>
      <Filters publicPage={publicPage} params={params} />
      <DataFeedback state={state} />
      {offices && (offices.length ? <div className="table-scroll">
        <table>
          <caption>{offices.length} officine{offices.length > 1 ? 's' : ''}</caption>
          <thead><tr><th>Officine</th><th>Adresse</th><th>Province</th>{!publicPage && <><th>Région</th><th>Statut</th></>}<th>Action</th></tr></thead>
          <tbody>{offices.map((office) => <tr key={office.code || office.pharmacy_id}>
            <td><strong>{office.name}</strong><small>{office.code || office.pharmacy_id}</small></td>
            <td>{office.address}</td><td>{office.provinceCode || office.province_code}</td>
            {!publicPage && <><td>{office.regionCode}</td><td><Status active={office.active} /></td></>}
            <td>{publicPage ? <MapLink office={office} /> : <a className="row-link" href={officeLink(office.code)}>Voir la fiche <Icon name="arrow" /></a>}</td>
          </tr>)}</tbody>
        </table>
      </div> : <p className="feedback">Aucune officine ne correspond à cette recherche.</p>)}
    </section>
  </OfficinesLayout>;
}
