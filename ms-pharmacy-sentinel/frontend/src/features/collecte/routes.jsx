import React from 'react';
import AdminLayout from '../../shared/layout/PharmacyAdminLayout';
import SessionRequired from '../../shared/auth/SessionRequired';
import { getAccessToken, getTokenClaims } from '../../shared/auth/session';
import StatisticsPage from './pages/StatisticsPage';
import SignalsPage from './pages/SignalsPage';
import SentinelNetworkPage from './pages/SentinelNetworkPage';
import { adminNetwork, adminSignals, adminStatistics } from './paths';
import '../safety/safety.css';

const routes = {
  [adminStatistics]: { title: 'Statistiques', Page: StatisticsPage },
  [adminSignals]: { title: 'Signaux sanitaires', Page: SignalsPage },
  [adminNetwork]: { title: 'Réseau sentinelle', Page: SentinelNetworkPage },
};

export default function renderCollecteRoute(path) {
  const route = routes[path];
  if (!route) return null;
  const token = getAccessToken();
  if (!token) return <AdminLayout compact title={route.title}><SessionRequired roleLabel="Administration pharmacie" /></AdminLayout>;
  if (!(getTokenClaims(token).roles || []).includes('ADMIN_PHARMACIE')) {
    return <AdminLayout compact title={route.title}><section className="safety-notice" role="alert">
      <h2>Accès non autorisé</h2><p>Connectez-vous avec un compte Administrateur pharmacie.</p>
    </section></AdminLayout>;
  }
  const { Page } = route;
  return <Page token={token} />;
}
