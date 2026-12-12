import React from 'react';
import { getAccessToken, getTokenClaims } from '../../shared/auth/session';
import SessionRequired from '../../shared/auth/SessionRequired';
import OfficinesLayout from './components/OfficinesLayout';
import ListPage from './pages/ListPage';
import OfficeRegistryPage from './pages/OfficeRegistryPage';
import OfficeImportPage from './pages/OfficeImportPage';
import DetailPage from './pages/DetailPage';
import FormPage, { EditPage } from './pages/FormPage';
import { directory, privateOfficeImport, publicDirectory } from './paths';
import './officines.css';

export default function renderOfficinesRoute(path) {
  const token = getAccessToken();
  if (path === publicDirectory) return <ListPage publicPage />;
  const importing = path === privateOfficeImport || path === directory + '/importer';
  const office = path.match(/^\/admin\/officines\/fiche\/([A-Za-z0-9_-]+)(\/modifier)?$/);

  if (!importing && !office && path !== directory && path !== directory + '/nouvelle') return null;
  const title = importing ? 'Importer des officines privées' : 'Pharmacies publiques';
  if (!token) return <OfficinesLayout compact title={title}><SessionRequired roleLabel="Administrateur pharmacie" /></OfficinesLayout>;
  if (!(getTokenClaims(token).roles || []).includes('ADMIN_PHARMACIE')) {
    return <OfficinesLayout compact title={title}><section className="panel session" role="alert">
      <h2>Accès non autorisé</h2><p>Connectez-vous avec un compte Administrateur pharmacie.</p>
    </section></OfficinesLayout>;
  }
  if (importing) return <OfficeImportPage token={token} />;
  if (path === directory + '/nouvelle') return <OfficeRegistryPage token={token}><FormPage token={token} /></OfficeRegistryPage>;
  if (office) return office[2] ? <OfficeRegistryPage token={token}><EditPage token={token} code={office[1]} /></OfficeRegistryPage> : <OfficeRegistryPage token={token}><DetailPage token={token} code={office[1]} /></OfficeRegistryPage>;
  return <OfficeRegistryPage token={token} />;
}
