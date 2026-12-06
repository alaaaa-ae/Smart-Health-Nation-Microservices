import React from 'react';
import { getAccessToken } from '../../shared/auth/session';
import SessionRequired from '../../shared/auth/SessionRequired';
import AdminLayout from '../../shared/layout/PharmacyAdminLayout';
import CatalogPage from './pages/CatalogPage';
import MedicationImportPage from './pages/MedicationImportPage';
import MedicationFormPage, { MedicationEditPage } from './pages/MedicationFormPage';
import MedicationDetailPage from './pages/MedicationDetailPage';
import { catalog } from './paths';
import './medications.css';

export default function renderMedicationsRoute(path) {
  const item = path.match(/^\/admin\/medicaments\/([0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12})(\/modifier)?$/i);
  if (path !== catalog && path !== catalog + '/nouveau' && path !== catalog + '/importer' && !item) return null;
  const token = getAccessToken();
  if (!token) return <AdminLayout title="Catalogue des médicaments"><SessionRequired roleLabel="Administrateur pharmacie" /></AdminLayout>;
  if (path === catalog) return <CatalogPage token={token} />;
  if (path === catalog + '/importer') return <CatalogPage token={token}><MedicationImportPage token={token} /></CatalogPage>;
  if (!item) return <CatalogPage token={token}><MedicationFormPage token={token} /></CatalogPage>;
  return item[2] ? <CatalogPage token={token}><MedicationEditPage token={token} id={item[1]} /></CatalogPage> : <CatalogPage token={token}><MedicationDetailPage token={token} id={item[1]} /></CatalogPage>;
}
