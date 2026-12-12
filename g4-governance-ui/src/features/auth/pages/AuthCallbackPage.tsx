import { useEffect, useRef, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { g1RedirectUri, useAuth, OAUTH_TRANSACTION_KEY, requestToken, type OAuthTransaction } from '../../../shared/auth/AuthContext';

const CLIENT_ID = import.meta.env.VITE_G1_CLIENT_ID || 'g1-portal';

function readTransaction(): OAuthTransaction | null {
  const raw = window.sessionStorage.getItem(OAUTH_TRANSACTION_KEY);
  if (!raw) return null;
  try { return JSON.parse(raw) as OAuthTransaction; } catch { return null; }
}

export function AuthCallbackPage() {
  const handled = useRef(false);
  const navigate = useNavigate();
  const { completeLogin, setAuthError } = useAuth();
  const [message, setMessage] = useState('Finalisation de votre connexion G1…');

  useEffect(() => {
    if (handled.current) return;
    handled.current = true;

    const params = new URLSearchParams(window.location.search);
    const code = params.get('code');
    const returnedState = params.get('state');
    const oauthError = params.get('error_description') || params.get('error');
    const transaction = readTransaction();
    window.history.replaceState({}, document.title, window.location.pathname);

    async function exchangeCode() {
      if (oauthError) throw new Error(oauthError);
      if (!transaction || !code || !returnedState || returnedState !== transaction.state) {
        throw new Error('Réponse OAuth invalide ou état de connexion expiré. Réessayez de vous connecter.');
      }

      const body = new URLSearchParams({
        grant_type: 'authorization_code',
        client_id: CLIENT_ID,
        code,
        redirect_uri: g1RedirectUri(),
        code_verifier: transaction.verifier,
      });
      const response = await requestToken(body);
      if (!completeLogin(response)) throw new Error('Le jeton G1 ne contient pas les informations de compte attendues.');
      window.sessionStorage.removeItem(OAUTH_TRANSACTION_KEY);
      navigate(transaction.returnTo || '/', { replace: true });
    }

    void exchangeCode().catch((error: unknown) => {
      window.sessionStorage.removeItem(OAUTH_TRANSACTION_KEY);
      const reason = error instanceof Error ? error.message : 'Échec de la connexion G1.';
      setAuthError(reason);
      setMessage(reason);
    });
  }, [completeLogin, navigate, setAuthError]);

  return <section className="card stack" aria-live="polite">
    <h1>Connexion G1</h1>
    <p>{message}</p>
    {message !== 'Finalisation de votre connexion G1…' && <a className="btn btn-primary" href="/">Retour à l’accueil</a>}
  </section>;
}
