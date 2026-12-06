import React from 'react';
import { setDevToken } from './session';

const portalUrl = import.meta.env.VITE_PORTAL_URL;

export default function SessionRequired({ roleLabel }) {
  function connect(event) {
    event.preventDefault();
    const token = new FormData(event.currentTarget).get('token').trim();
    if (token) {
      setDevToken(token);
      window.location.reload();
    }
  }
  return <section className="panel session">
    <h2>Connexion requise</h2>
    <p>Ouvrez cet espace avec un compte {roleLabel}.</p>
    {portalUrl && <a className="button primary" href={portalUrl}>Ouvrir le portail global</a>}
    {import.meta.env.DEV && <form className="session-form" onSubmit={connect}>
      <label>Jeton de développement<input name="token" type="password" autoComplete="off" required /></label>
      <button className="button primary">Ouvrir l’espace</button>
    </form>}
  </section>;
}
