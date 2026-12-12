import React from 'react';
import PharmacyAdminLayout from '../../shared/layout/PharmacyAdminLayout';
import SessionRequired from '../../shared/auth/SessionRequired';
import { getAccessToken, getTokenClaims } from '../../shared/auth/session';
import Icon from '../../shared/ui/Icon';
import { directory, privateOfficeImport } from '../officines/paths';
import { catalog } from '../medications/paths';
import { adminConsolidation } from '../safety/paths';
import { adminNetwork, adminSignals, adminStatistics } from '../collecte/paths';

const tasks = [
  { scope: 'public', label: 'Secteur public', icon: 'shop', title: 'Pharmacies publiques',
    description: 'Consultez le registre, les fiches et les pharmaciens associés.',
    href: directory, action: 'Ouvrir le registre' },
  { scope: 'private', label: 'Secteur privé', icon: 'upload', title: 'Officines privées',
    description: 'Importez un fichier CSV et vérifiez ses lignes avant l’enregistrement.',
    href: privateOfficeImport, action: 'Ouvrir l’import CSV' },
];

const toolGroups = [
  ['Référentiel commun', [[catalog, 'pill', 'Catalogue des médicaments', 'Références de stock et de dispensation']]],
  ['Suivi et surveillance', [
    [adminNetwork, 'users', 'Réseau sentinelle', 'Participation au réseau et suivi des transmissions'],
    [adminStatistics, 'grid', 'Statistiques', 'Indicateurs de collecte et de surveillance'],
    [adminConsolidation, 'pin', 'Ruptures par territoire', 'Synthèse des signalements de rupture'],
    [adminSignals, 'warning', 'Signaux sanitaires', 'Consulter et traiter les signaux détectés'],
  ]],
];

export default function AdminHome() {
  const token = getAccessToken();
  return <PharmacyAdminLayout compact title="Administration pharmacie"
    subtitle="Accédez aux registres, au catalogue et aux outils de surveillance de Pharmacy Sentinel.">
    {!token ? <SessionRequired roleLabel="Administrateur pharmacie" />
      : !(getTokenClaims(token).roles || []).includes('ADMIN_PHARMACIE') ? <section className="panel session" role="alert">
        <h2>Accès non autorisé</h2><p>Connectez-vous avec un compte Administrateur pharmacie.</p>
      </section> : <>
      <section aria-labelledby="admin-sectors">
        <h2 id="admin-sectors" className="admin-module-heading">Pharmacies et officines</h2>
        <div className="admin-sector-grid">
          {tasks.map(task => <a key={task.href} href={task.href} className="admin-sector-card" data-scope={task.scope}>
            <div className="admin-sector-card-top"><span className="admin-module-icon"><Icon name={task.icon} /></span>
              <span className="admin-scope-label" data-scope={task.scope}>{task.label}</span></div>
            <h3>{task.title}</h3>
            <p>{task.description}</p>
            <span className="admin-sector-action">{task.action}<Icon name="arrow" /></span>
          </a>)}
        </div>
      </section>
      {toolGroups.map(([title, tools]) => <section className="admin-tools-section" key={title}>
        <h2 className="admin-module-heading">{title}</h2>
        <div className="admin-tools-grid">
          {tools.map(([href, icon, title, description]) => <a href={href} key={href} className="admin-tool-link">
            <span className="admin-module-icon"><Icon name={icon} /></span>
            <div><strong>{title}</strong><small>{description}</small></div><Icon name="next" />
          </a>)}
        </div>
      </section>)}
    </>}
  </PharmacyAdminLayout>;
}
