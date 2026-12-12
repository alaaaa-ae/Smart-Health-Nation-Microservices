import React from 'react';
import AdminLayout from '../../shared/layout/PharmacyAdminLayout';
import SessionRequired from '../../shared/auth/SessionRequired';
import { getAccessToken, getTokenClaims } from '../../shared/auth/session';
import ConsolidationPage from './pages/ConsolidationPage';
import { adminConsolidation } from './paths';
import './safety.css';

export default function renderSafetyRoute(path) {
  const routes = {
    [adminConsolidation]: { role: 'ADMIN_PHARMACIE', label: 'Administration pharmacie', title: 'Consolidation territoriale des ruptures' },
  };
  const route = routes[path];
  if (!route) return null;
  const token = getAccessToken();
  const Page = ConsolidationPage;
  if (!token) return <AdminLayout compact title={route.title}><SessionRequired roleLabel={route.label} /></AdminLayout>;
  if (!(getTokenClaims(token).roles || []).includes(route.role)) {
    return <AdminLayout compact title={route.title}><section className="safety-notice" role="alert">
      <h2>Accès non autorisé</h2><p>Connectez-vous avec un compte Administrateur pharmacie.</p>
    </section></AdminLayout>;
  }
  return <Page token={token} />;
}
