import React from 'react';
import logo from '../assets/smart-health-nation-logo-transparent.png';
import Icon from '../ui/Icon';
import { clearDevToken, getAccessToken, getDevToken } from '../auth/session';
import { logoutFromG1 } from '../auth/oauth';

function profileFromToken() {
  try {
    const payload = getAccessToken()?.split('.')[1];
    if (!payload) return {};
    const bytes = Uint8Array.from(atob(payload.replace(/-/g, '+').replace(/_/g, '/')), c => c.charCodeAt(0));
    return JSON.parse(new TextDecoder().decode(bytes));
  } catch {
    return {};
  }
}

export default function AppHeader({ dark, toggleTheme, expanded, toggleNavigation, home = '/admin/officines', profileFallback, profileDetail, unreadNotifications = 0 }) {
  const profile = profileFromToken();
  const name = profile.name || [profile.given_name, profile.family_name].filter(Boolean).join(' ')
    || profileFallback || (profile.roles?.includes('ADMIN_PHARMACIE') ? 'Administration pharmacie' : profile.roles?.includes('PHARMACIEN') ? 'Compte pharmacien' : 'Compte pharmacie');
  const initials = name.split(/\s+/).slice(0, 2).map(word => word[0]).join('').toUpperCase();
  const portal = import.meta.env.VITE_PORTAL_URL;

  return <header className="admin-header">
    <button type="button" className="admin-icon-button admin-menu-toggle" aria-label="Menu de navigation"
      aria-controls="pharmacy-admin-navigation" aria-expanded={expanded} onClick={toggleNavigation}><Icon name="menu" /></button>
    <a className="admin-brand" href={home}><img src={logo} alt="Maroc Smart Health Nation" />
      <span>Plateforme hospitalière nationale · Maroc 2030</span>
    </a>
    <div className="admin-header-actions">
      <button type="button" className="admin-icon-button admin-theme" onClick={toggleTheme} aria-pressed={dark}
        aria-label={dark ? 'Activer le thème clair' : 'Activer le thème sombre'}><Icon name={dark ? 'sun' : 'moon'} /></button>
      <button type="button" className="admin-icon-button" disabled title="Notifications indisponibles"
        aria-label={unreadNotifications > 0 ? unreadNotifications + " notifications non lues" : "Notifications indisponibles"}><Icon name="bell" />{unreadNotifications > 0 && <span className="pharmacy-notification-count" aria-hidden="true">{unreadNotifications}</span>}</button>
      <details className="admin-profile">
        <summary><span className="admin-avatar" aria-hidden="true">{initials}</span>
          <span className="admin-profile-text"><strong>{name}</strong>{(profile.email || profileDetail) && <small>{profile.email || profileDetail}</small>}</span>
          <Icon name="chevron" />
        </summary>
        <div className="admin-profile-menu">
          <a href="/officines">Annuaire public</a>
          {portal && <a href={portal}>Portail global</a>}
          {getAccessToken() && <button type="button" onClick={() => logoutFromG1()}>Se déconnecter</button>}
          {import.meta.env.DEV && getDevToken() && <button type="button" onClick={() => {
            clearDevToken();
            window.location.reload();
          }}>Retirer le jeton local</button>}
        </div>
      </details>
    </div>
  </header>;
}
