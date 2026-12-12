import React, { useState } from 'react';
import PharmacistAssignments from '../components/PharmacistAssignments';
import MapLink from '../components/MapLink';
import useData from '../../../shared/hooks/useData';
import RecordDetailDrawer, { DetailSection } from '../../../shared/ui/RecordDetailDrawer';
import { directory, officeApi, officeLink } from '../paths';

export default function DetailPage({ code, token }) {
  const state = useData(officeApi(code), token);
  const authorization = useData(officeApi(code) + '/authorization', token);
  const [updated, setUpdated] = useState(null);
  const office = updated || state.data;
  const search = window.location.search;
  const coordinates = office?.latitude != null && office?.longitude != null
    ? `${office.latitude}, ${office.longitude}` : null;

  return <RecordDetailDrawer title="Fiche pharmacie publique" state={state} record={updated} setRecord={setUpdated}
    icon="shop" name={office?.name} reference={office?.code} statusLabel={['Active', 'Désactivée']}
    token={token} closeHref={directory + search} editHref={officeLink(code) + '/modifier' + search}
    resourcePath={officeApi(code)}
    assignmentPanel={office && <PharmacistAssignments office={office} token={token} />}
    reactivateDescription="L’officine réapparaîtra dans l’annuaire. Ses affectations encore en cours redeviendront utilisables."
    deactivateDescription="L’officine restera consultable dans le registre et disparaîtra de l’annuaire public.">
    {office && <>
      {authorization.data && <DetailSection title="Autorisation administrative" fields={[
        ['Numéro', authorization.data.number], ['Date', authorization.data.date], ['Autorité', authorization.data.authority],
      ]} />}
      <DetailSection title="Adresse et contact" fields={[
        ['Secteur', office.sector === 'PUBLIC' ? 'Public' : 'Privé'], ['Adresse', office.address], ['Téléphone', office.phone || null],
      ]} />
      <DetailSection title="Territoire et géolocalisation" fields={[
        ['Région', office.regionCode], ['Province', office.provinceCode],
        ['Commune', office.communeCode || null], ['Coordonnées GPS', coordinates],
      ]}>{coordinates && <MapLink office={office} />}</DetailSection>
    </>}
  </RecordDetailDrawer>;
}
