import React from 'react';
import SiteLayout from '../shared/layout/SiteLayout';
import renderOfficinesRoute from '../features/officines/routes';

import renderMedicationsRoute from '../features/medications/routes';

const renderRoutes = [renderOfficinesRoute, renderMedicationsRoute];

export default function App() {
  const pathname = window.location.pathname.replace(/\/$/, '');
  for (const render of renderRoutes) {
    const page = render(pathname);
    if (page) return page;
  }
  return <SiteLayout title="Page introuvable" sectionLabel="Pharmacy Sentinel" home="/">
    <a className="button primary" href="/">Retour à l’accueil</a>
  </SiteLayout>;
}
