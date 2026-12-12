import { directory, privateOfficeImport } from '../officines/paths';
import { catalog } from '../medications/paths';
import { adminConsolidation } from '../safety/paths';
import { adminNetwork, adminSignals, adminStatistics } from '../collecte/paths';

export const adminHome = '/admin';

export const adminNavigation = [
  ['Administration', [
    { href: adminHome, label: 'Vue d’ensemble', icon: 'grid', exact: true },
  ]],
  ['Secteur public', [
    { href: directory, label: 'Pharmacies publiques', icon: 'shop', scope: 'public' },
  ]],
  ['Secteur privé', [
    { href: privateOfficeImport, aliases: [directory + '/importer'], label: 'Import des officines', icon: 'upload', scope: 'private' },
  ]],
  ['Référentiel commun', [
    { href: catalog, label: 'Médicaments', icon: 'pill', scope: 'shared' },
  ]],
  ['Suivi et surveillance', [
    { href: adminNetwork, label: 'Réseau sentinelle', icon: 'users' },
    { href: adminStatistics, label: 'Statistiques', icon: 'grid' },
    { href: adminConsolidation, label: 'Ruptures par territoire', icon: 'pin' },
    { href: adminSignals, label: 'Signaux sanitaires', icon: 'warning' },
  ]],
];

export function matchesAdminLink(link, path) {
  return path === link.href || link.aliases?.includes(path)
    || (!link.exact && path.startsWith(link.href + '/'));
}

export function resolveAdminPage(path) {
  // The former import URL is nested under the public registry.
  const groups = adminNavigation.flatMap(([group, links]) => links.map(link => ({ ...link, group })));
  return groups.find(link => link.aliases?.includes(path)) || groups.find(link => matchesAdminLink(link, path));
}
