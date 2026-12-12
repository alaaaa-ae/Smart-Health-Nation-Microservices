import React, { useEffect, useState } from 'react';
import { finishLogin } from './oauth';

export default function AuthCallback() {
  const [error, setError] = useState('');
  useEffect(() => {
    let mounted = true;
    finishLogin()
      .then(path => { if (mounted) window.location.replace(path); })
      .catch(() => { if (mounted) setError('La connexion a échoué. Relancez la connexion.'); });
    return () => { mounted = false; };
  }, []);

  return <main className="auth-callback">
    <section className="panel">
      <h1>{error ? 'Connexion impossible' : 'Connexion en cours'}</h1>
      <p role={error ? 'alert' : 'status'}>{error || 'Vérification de votre session…'}</p>
      {error && <a className="button primary" href="/">Retour à Sentinel</a>}
    </section>
  </main>;
}
