import React, { useEffect, useState } from 'react';
import AppHeader from './AppHeader';
import SidebarNav from './SidebarNav';
import PageBanner from './PageBanner';
import { getTokenClaims } from '../auth/session';
import { adminHome, adminNavigation, resolveAdminPage } from '../../features/admin/navigation';
import '../styles/admin.css';
import '../styles/admin-workspace.css';

const themeKey = 'pharmacy-admin-theme';
const scopeLabels = { public: 'Secteur public', private: 'Secteur privé', shared: 'Catalogue commun' };

export default function PharmacyAdminLayout({ title, subtitle, action, compact = false, children }) {
  const [dark, setDark] = useState(() => localStorage.getItem(themeKey) === 'dark');
  const [expanded, setExpanded] = useState(false);
  useEffect(() => { localStorage.setItem(themeKey, dark ? 'dark' : 'light'); }, [dark]);
  const path = window.location.pathname.replace(/\/$/, '') || adminHome;
  const page = resolveAdminPage(path);
  const isAdmin = (getTokenClaims().roles || []).includes('ADMIN_PHARMACIE');
  const shell = ['admin-shell admin-workspace-shell', compact && 'admin-shell-compact'].filter(Boolean).join(' ');

  return <div className={shell} data-theme={dark ? 'dark' : 'light'}>
    <a className="admin-skip-link" href="#admin-main">Aller au contenu</a>
    <AppHeader home={adminHome} dark={dark} toggleTheme={() => setDark(value => !value)}
      expanded={expanded} toggleNavigation={() => setExpanded(value => !value)} />
    <div className="admin-shell-body">
      <SidebarNav expanded={expanded} subtitle="Espace administration" activePath={page?.href || path}
        groups={isAdmin ? adminNavigation : []} />
      <div className="admin-workspace">
        <PageBanner title={title} subtitle={subtitle} action={action} home={adminHome}
          section={page?.href === adminHome ? null : page?.label || title}
          scope={page?.scope && <span className="admin-scope-label" data-scope={page.scope}>{scopeLabels[page.scope]}</span>} />
        <main id="admin-main" tabIndex={-1} className="admin-content">{children}</main>
      </div>
    </div>
  </div>;
}
