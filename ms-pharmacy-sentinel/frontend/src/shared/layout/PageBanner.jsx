import React from 'react';
import Icon from '../ui/Icon';

function Breadcrumb() {
  const path = window.location.pathname;
  const section = path.startsWith('/admin/medicaments') ? 'Médicaments' : 'Officines';
  return <nav className="admin-breadcrumb" aria-label="Fil d’Ariane">
    <a href={import.meta.env.VITE_PORTAL_URL || '/'}>Accueil</a><Icon name="next" />
    <a href="/admin/officines">Sentinelle pharmaceutique</a><Icon name="next" />
    <span aria-current="page">{section}</span>
  </nav>;
}

export default function PageBanner({ title, subtitle, action }) {
  return <section className="admin-banner">
    <Breadcrumb />
    <div className="admin-banner-title">
      <div><h1>{title}</h1>{subtitle && <p>{subtitle}</p>}</div>
      {action}
    </div>
  </section>;
}
