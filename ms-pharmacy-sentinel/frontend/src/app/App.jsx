import React from 'react';
import SiteLayout from '../shared/layout/SiteLayout';
import renderOfficinesRoute from '../features/officines/routes';

import renderMedicationsRoute from '../features/medications/routes';
import StocksPage, { isPharmacistPage } from '../features/stocks/StocksPage';
import renderSafetyRoute from '../features/safety/routes';
import renderCollecteRoute from '../features/collecte/routes';
import AuthCallback from '../shared/auth/AuthCallback';
import AdminHome from '../features/admin/AdminHome';
import { adminHome } from '../features/admin/navigation';

const renderRoutes = [renderOfficinesRoute, renderMedicationsRoute, renderSafetyRoute, renderCollecteRoute];

export default function App() {
  const pathname = window.location.pathname.replace(/\/$/, '');
  if (pathname === '/auth/callback') return <AuthCallback />;
  if (pathname === '' || pathname === adminHome) return <AdminHome />;
  if (isPharmacistPage(pathname)) return <StocksPage path={pathname} />;
  for (const render of renderRoutes) {
    const page = render(pathname);
    if (page) return page;
  }
  return <SiteLayout title="Page introuvable" sectionLabel="Pharmacy Sentinel" home="/">
    <a className="button primary" href="/">Retour à l’accueil</a>
  </SiteLayout>;
}
