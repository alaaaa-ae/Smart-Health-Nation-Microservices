import React from 'react';
import { getAccessToken } from '../../shared/auth/session';
import SessionRequired from '../../shared/auth/SessionRequired';
import OfficinesLayout from './components/OfficinesLayout';
import ListPage from './pages/ListPage';
import OfficeRegistryPage from './pages/OfficeRegistryPage';
import DetailPage from './pages/DetailPage';
import FormPage, { EditPage } from './pages/FormPage';
import { directory, publicDirectory } from './paths';
import './officines.css';

export default function renderOfficinesRoute(path) {
  const token = getAccessToken();
  if (path === publicDirectory) return <ListPage publicPage />;
  const office = path.match(/^\/admin\/officines\/fiche\/([A-Za-z0-9_-]+)(\/modifier)?$/);

  if (!['', '/admin', directory, directory + '/nouvelle'].includes(path) && !office) {
    return null;
  }
  if (!token) return <OfficinesLayout title="Gestion des officines" subtitle="Espace Administration pharmacie"><SessionRequired roleLabel="Administrateur pharmacie" /></OfficinesLayout>;
  if (path === directory + '/nouvelle') return <OfficeRegistryPage token={token}><FormPage token={token} /></OfficeRegistryPage>;
  if (office) return office[2] ? <OfficeRegistryPage token={token}><EditPage token={token} code={office[1]} /></OfficeRegistryPage> : <OfficeRegistryPage token={token}><DetailPage token={token} code={office[1]} /></OfficeRegistryPage>;
  return <OfficeRegistryPage token={token} />;
}
