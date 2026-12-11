import React, { useEffect, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { completeLogin, scheduleSilentRenew, startLogin } from '../auth/oidc';

export const CallbackPage: React.FC = () => {
  const navigate = useNavigate();
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    let cancelled = false;
    completeLogin(window.location.search)
      .then(() => {
        if (cancelled) return;
        scheduleSilentRenew();
        navigate('/dossier', { replace: true });
      })
      .catch((err) => {
        if (!cancelled) setError(err instanceof Error ? err.message : 'La connexion a échoué.');
      });
    return () => {
      cancelled = true;
    };
  }, [navigate]);

  return (
    <div className="view-container">
      {error ? (
        <>
          <div className="alert alert-error">{error}</div>
          <div>
            <button type="button" className="btn-primary" onClick={() => void startLogin()}>
              Se reconnecter
            </button>
          </div>
        </>
      ) : (
        <div className="empty-state">Connexion en cours…</div>
      )}
    </div>
  );
};
