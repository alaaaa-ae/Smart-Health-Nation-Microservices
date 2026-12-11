import React from 'react';
import { NavLink } from 'react-router-dom';
import { Activity, FileHeart, LogOut, ShieldCheck, UserCheck } from 'lucide-react';
import { isOidcConfigured, logout } from '../auth/oidc';

export const Navbar: React.FC = () => {
  return (
    <header className="navbar">
      <div className="nav-container">
        <NavLink to="/dossier" className="nav-brand">
          <div className="brand-icon">
            <Activity size={20} strokeWidth={2.5} />
          </div>
          <div>
            <div className="brand-title">Smart Health Nation</div>
            <div className="brand-sub">Dossier Médical Partagé</div>
          </div>
        </NavLink>

        <nav className="nav-tabs" aria-label="Navigation principale">
          <NavLink
            to="/dossier"
            className={({ isActive }) => `tab-btn ${isActive ? 'active' : ''}`}
          >
            <FileHeart size={15} />
            Mon Dossier
          </NavLink>
          <NavLink
            to="/consent"
            className={({ isActive }) => `tab-btn ${isActive ? 'active' : ''}`}
          >
            <UserCheck size={15} />
            Consentement
          </NavLink>
        </nav>

        <div className="nav-actor" style={{ display: 'flex', alignItems: 'center', gap: '0.75rem' }}>
          <span className="actor-badge">
            <ShieldCheck size={14} />
            <strong>Espace Patient</strong>
          </span>
          {isOidcConfigured() && (
            <button type="button" className="btn-secondary" onClick={() => void logout()}>
              <LogOut size={14} />
              Déconnexion
            </button>
          )}
        </div>
      </div>
    </header>
  );
};
