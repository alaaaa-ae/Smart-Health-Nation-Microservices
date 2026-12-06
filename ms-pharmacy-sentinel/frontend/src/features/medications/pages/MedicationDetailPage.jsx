import React, { useState } from 'react';
import useData from '../../../shared/hooks/useData';
import PrescriptionBadge from '../../../shared/ui/PrescriptionBadge';
import RecordDetailDrawer, { DetailSection } from '../../../shared/ui/RecordDetailDrawer';
import { catalog, detailPath, itemApi } from '../paths';

export default function MedicationDetailPage({ token, id }) {
  const state = useData(itemApi(id), token);
  const [updated, setUpdated] = useState(null);
  const item = updated || state.data;
  const search = window.location.search;

  return <RecordDetailDrawer title="Fiche médicament" state={state} record={updated} setRecord={setUpdated}
    icon="pill" name={item?.brandName} reference={item?.code} statusLabel={['Actif', 'Désactivé']}
    token={token} closeHref={catalog + search} editHref={detailPath(id) + '/modifier' + search}
    resourcePath={itemApi(id)}
    reactivateDescription="La référence sera de nouveau active avec le même système et le même code."
    deactivateDescription="La référence restera consultable dans le catalogue et dans l’historique.">
    {item && <>
      <DetailSection title="Référence" fields={[
        ['Système de référence', item.system], ['Code ATC', item.atcCode || null],
      ]} />
      <DetailSection title="Composition et présentation" fields={[
        ['Principe actif', item.internationalNonproprietaryName], ['Dosage', item.strength],
        ['Forme pharmaceutique', item.pharmaceuticalForm], ['Unité de délivrance', item.dispensingUnit],
        ['Classe', item.productClass, true],
      ]} />
      <DetailSection title="Dispensation" fields={[
        ['Ordonnance requise', <PrescriptionBadge required={item.ordonnanceRequise} />],
      ]} />
    </>}
  </RecordDetailDrawer>;
}
