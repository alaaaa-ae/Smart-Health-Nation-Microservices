import React from 'react';
import OfficeForm from '../components/OfficeForm';
import DataFeedback from '../../../shared/ui/DataFeedback';
import FormDrawer from '../../../shared/ui/FormDrawer';
import useData from '../../../shared/hooks/useData';
import { directory, officeApi } from '../paths';

export default function FormPage({ token, office, state }) {
  const editing = Boolean(state);
  const closeHref = directory + window.location.search;
  return <FormDrawer title={editing ? 'Modifier une officine' : 'Créer une officine'}
    description={office?.name || 'Renseignez les informations administratives et géographiques.'} closeHref={closeHref}>
    {state && <DataFeedback state={state} />}
    {(!editing || office) && <OfficeForm token={token} office={office} cancel={closeHref} />}
  </FormDrawer>;
}

export function EditPage({ code, token }) {
  const state = useData(officeApi(code), token);
  return <FormPage token={token} office={state.data} state={state} />;
}
