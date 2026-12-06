import React from 'react';
import Icon from '../ui/Icon';

export default function SidebarNav({ expanded }) {
  const path = window.location.pathname;
  const links = [
    { label: 'Officines', href: '/admin/officines', icon: 'shop', active: !path.startsWith('/admin/medicaments') },
    { label: 'Médicaments', href: '/admin/medicaments', icon: 'pill', active: path.startsWith('/admin/medicaments') },
  ];
  return <aside className={`admin-sidebar${expanded ? ' expanded' : ''}`} id="pharmacy-admin-navigation">
    <div className="admin-sidebar-title"><strong>Sentinelle pharmaceutique</strong><span>Administration du référentiel pharmaceutique</span></div>
    <nav aria-label="Administration pharmacie">
      <div className="admin-nav-group"><h2>Pilotage</h2>
        <span className="admin-nav-item unavailable" title="Tableau de bord en attente de raccordement"><Icon name="grid" /> Tableau de bord</span>
      </div>
      <div className="admin-nav-group"><h2>Référentiels</h2>
        {links.map(({ label, href, icon, active }) => <a key={href} className="admin-nav-item" href={href}
          aria-current={active ? 'page' : undefined}><Icon name={icon} />{label}</a>)}
      </div>
    </nav>
  </aside>;
}
