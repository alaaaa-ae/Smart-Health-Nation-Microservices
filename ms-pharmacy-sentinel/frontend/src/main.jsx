import React from 'react';
import { createRoot } from 'react-dom/client';
import './styles.css';

function App() {
  return (
    <main className="page-shell">
      <section className="welcome-card" aria-labelledby="page-title">
        <div className="brand-mark" aria-hidden="true">+</div>
        <p className="eyebrow">Morocco Smart Health Nation 2030</p>
        <h1 id="page-title">Pharmacy Sentinel Network</h1>
        <p className="intro">
          Socle technique prêt. Les espaces métier et leurs contrats seront ajoutés
          progressivement selon les besoins validés de l’équipe pharmacie.
        </p>
        <div className="service-status">
          <span className="status-dot" />
          <span>Interface citoyenne et pharmacie en préparation</span>
        </div>
      </section>
      <footer>Réseau souverain de pharmacies sentinelles · Maroc</footer>
    </main>
  );
}

createRoot(document.getElementById('root')).render(
  <React.StrictMode>
    <App />
  </React.StrictMode>,
);
