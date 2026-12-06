import React from 'react';
import logo from '../assets/smart-health-nation-logo.png';
import Icon from '../ui/Icon';

export default function SiteLayout({ title, subtitle, action, sectionLabel, home, navigation, children }) {
  return <>
    <header className="topbar">
      <div className="topbar-inner">
        <a className="brand" href={home}>
          <img src={logo} alt="Maroc Smart Health Nation" />
          <span>Plateforme hospitalière nationale <span className="brand-extra">· Maroc 2030</span></span>
        </a>
        <nav aria-label="Navigation principale">
          {navigation}
        </nav>
      </div>
    </header>
    <section className="hero">
      <div className="hero-inner">
        <div>
          <div className="section-label"><Icon name="shop" /> {sectionLabel}</div>
          <h1>{title}</h1>
          <p>{subtitle}</p>
        </div>
        {action}
      </div>
    </section>
    <main className="layout">{children}</main>
    <footer className="footer">Maroc Smart Health Nation · Pharmacy Sentinel</footer>
  </>;
}
