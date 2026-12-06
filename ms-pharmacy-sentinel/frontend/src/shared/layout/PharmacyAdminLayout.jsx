import React, { useEffect, useState } from 'react';
import AppHeader from './AppHeader';
import SidebarNav from './SidebarNav';
import PageBanner from './PageBanner';
import '../styles/admin.css';

const themeKey = 'pharmacy-admin-theme';

export default function PharmacyAdminLayout({ title, subtitle, action, compact = false, children }) {
  const [dark, setDark] = useState(() => localStorage.getItem(themeKey) === 'dark');
  const [expanded, setExpanded] = useState(false);
  useEffect(() => { localStorage.setItem(themeKey, dark ? 'dark' : 'light'); }, [dark]);

  return <div className={compact ? 'admin-shell admin-shell-compact' : 'admin-shell'} data-theme={dark ? 'dark' : 'light'}>
    <AppHeader dark={dark} toggleTheme={() => setDark(value => !value)}
      expanded={expanded} toggleNavigation={() => setExpanded(value => !value)} />
    <div className="admin-shell-body">
      <SidebarNav expanded={expanded} />
      <div className="admin-workspace">
        <PageBanner title={title} subtitle={subtitle} action={action} />
        <main className="admin-content">{children}</main>
      </div>
    </div>
  </div>;
}
