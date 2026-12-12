import React, { useState } from 'react';
import { startLogin } from './oauth';

export default function LoginButton({ children = 'Se connecter', returnTo, className = 'button primary' }) {
  const [error, setError] = useState('');
  async function connect() {
    setError('');
    try {
      await startLogin(returnTo);
    } catch {
      setError('Impossible de démarrer la connexion. Réessayez dans un instant.');
    }
  }
  return <>
    <button type="button" className={className} onClick={connect}>{children}</button>
    {error && <p role="alert" className="error">{error}</p>}
  </>;
}
