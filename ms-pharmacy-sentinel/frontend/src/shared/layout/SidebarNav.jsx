import React from 'react';
import Icon from '../ui/Icon';
import { getTokenClaims } from '../auth/session';

export default function SidebarNav({ expanded, groups, subtitle = "Administration du référentiel", activePath }) {
  const path = activePath || window.location.pathname;
  const roles = getTokenClaims().roles || [];
  const admin = roles.includes('ADMIN_PHARMACIE');
  const pharmacist = roles.includes('PHARMACIEN');
  const links = [
    ...(admin ? [
      { label: 'Officines', href: '/admin/officines', icon: 'shop' },
      { label: 'Médicaments', href: '/admin/medicaments', icon: 'pill' },
    ] : []),
    ...(admin ? [{ label: 'Consolidation des ruptures', href: '/admin/securite-sanitaire/ruptures', icon: 'grid' }] : []),
    ...(admin ? [
      { label: 'Réseau sentinelle', href: '/admin/collecte/reseau-sentinelle', icon: 'users', group: 'collecte' },
      { label: 'Signaux sanitaires', href: '/admin/surveillance/signaux', icon: 'warning', group: 'collecte' },
      { label: 'Statistiques', href: '/admin/statistiques', icon: 'grid', group: 'collecte' },
    ] : []),
    ...(pharmacist ? [
      { label: 'Mes ruptures', href: '/pharmacien/securite-sanitaire/ruptures', icon: 'pill' },
      { label: 'Pharmacovigilance', href: '/pharmacien/securite-sanitaire/pharmacovigilance', icon: 'bell' },
    ] : []),
  ];

  return <aside className={`admin-sidebar${expanded ? ' expanded' : ''}`} id="pharmacy-admin-navigation">
    <div className="admin-sidebar-title"><strong>Sentinelle pharmaceutique</strong><span>{subtitle}</span></div>
    <nav aria-label="Navigation pharmacie">
      {groups ? groups.map(([title, entries]) => <div className="admin-nav-group" key={title}><h2>{title}</h2>
        {entries.map(link => <NavLink key={link.href} link={link} path={path} />)}
      </div>) : <>
      {admin && <div className="admin-nav-group"><h2>Référentiels</h2>
        {links.filter(({ href }) => href.startsWith('/admin/officines') || href.startsWith('/admin/medicaments'))
          .map(link => <NavLink key={link.href} link={link} path={path} />)}
      </div>}
      {(admin || pharmacist) && <div className="admin-nav-group"><h2>Sécurité sanitaire</h2>
        {links.filter(({ href }) => href.includes('/securite-sanitaire/'))
          .map(link => <NavLink key={link.href} link={link} path={path} />)}
      </div>}
      {admin && <div className="admin-nav-group"><h2>Collecte et surveillance</h2>
        {links.filter(({ group }) => group === 'collecte').map(link => <NavLink key={link.href} link={link} path={path} />)}
      </div>}
      </>}
    </nav>
  </aside>;
}

function NavLink({ link, path }) {
  const active = path === link.href;
  return <a className="admin-nav-item" href={link.href} aria-current={active ? 'page' : undefined}>
    <Icon name={link.icon} /><span>{link.label}</span>
  </a>;
}
