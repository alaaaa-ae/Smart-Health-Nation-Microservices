import React, { useId } from 'react';
import Icon from '../ui/Icon';

function Breadcrumb({ section, home }) {
  const path = window.location.pathname;
  const label = section === undefined ? (path.startsWith('/admin/medicaments') ? 'Médicaments' : 'Officines') : section;
  return <nav className="admin-breadcrumb" aria-label="Fil d’Ariane">
    <a href={import.meta.env.VITE_PORTAL_URL || '/'}>Accueil</a><Icon name="next" />
    <a href={home || '/admin'} aria-current={label ? undefined : 'page'}>
      {home === '/admin' ? 'Administration pharmacie' : 'Sentinelle pharmaceutique'}
    </a>
    {label && <><Icon name="next" /><span aria-current="page">{label}</span></>}
  </nav>;
}

export default function PageBanner({ title, subtitle, action, section, home, detail, scope }) {
  const patternId = useId();
  return <section className="admin-banner">
    <svg className="admin-banner-pattern" aria-hidden="true" focusable="false">
      <defs>
        <pattern id={patternId} width="56" height="97" patternUnits="userSpaceOnUse">
          <path d="M0 16.167L28 0 56 16.167V48.5L28 64.667 0 48.5V16.167 M28 64.667V97"
            fill="none" stroke="currentColor" strokeWidth="1" />
        </pattern>
      </defs>
      <rect width="100%" height="100%" fill={`url(#${patternId})`} />
    </svg>
    <div className="admin-banner-content">
      <div className="admin-banner-copy">
        <Breadcrumb section={section} home={home} />
        {scope}
        <h1>{title}</h1>
        {subtitle && <p>{subtitle}</p>}
        {detail}
      </div>
      {action}
    </div>
  </section>;
}
