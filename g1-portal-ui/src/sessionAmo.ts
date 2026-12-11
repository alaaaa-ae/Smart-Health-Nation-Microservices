/**
 * The AMO session comes from space-selector-ui, the tab that opened this one: the portal holds only an
 * access token, never a refresh token. To renew it, the portal asks the selector again; the selector
 * answers with a valid token (renewed on its side) or with "amo:session-absente" when logged out.
 */

export const origineSelecteur = () => new URL(import.meta.env.VITE_SPACE_SELECTOR_URL ||
  (import.meta.env.DEV ? `${location.protocol}//${location.hostname}:5174` : location.origin));

/** Thrown when the session cannot be renewed (selector closed or logged out). */
export class SessionExpiree extends Error {
  constructor() {
    super('Session expirée. Rouvrez l’espace depuis le choix de l’espace.');
  }
}

let demande: Promise<string | null> | null = null;

const SOURCE = 'token-source';

/**
 * True when the current token was handed over by the selector, so it can be renewed there (or, once
 * the selector tab is closed, reported as an expired session). Kept in sessionStorage: browsers drop
 * window.opener when the opener tab closes.
 */
export const vientDuSelecteur = () => sessionStorage.getItem(SOURCE) === 'selecteur';

/** Forget where the token came from (logout, or a token typed by hand). */
export const oublierSource = () => sessionStorage.removeItem(SOURCE);

/** A fresh token from the selector (stored in sessionStorage), or null if it cannot give one. One request at a time. */
export function demanderJeton(): Promise<string | null> {
  const ouvreur: Window | null = window.opener;
  if (!ouvreur || ouvreur.closed) return Promise.resolve(null);
  demande ??= new Promise<string | null>((resolve) => {
    const origine = origineSelecteur().origin;
    const terminer = (jeton: string | null) => {
      window.removeEventListener('message', recevoir);
      window.clearTimeout(delai);
      demande = null;
      if (jeton) {
        sessionStorage.setItem('token', jeton);
        sessionStorage.setItem(SOURCE, 'selecteur');
      }
      resolve(jeton);
    };
    const recevoir = (event: MessageEvent) => {
      if (event.origin !== origine || event.source !== ouvreur) return;
      if (event.data?.type === 'amo:session' && typeof event.data.jeton === 'string') terminer(event.data.jeton);
      else if (event.data?.type === 'amo:session-absente') terminer(null);
    };
    window.addEventListener('message', recevoir);
    const delai = window.setTimeout(() => terminer(null), 5000);
    ouvreur.postMessage('amo:session-demandee', origine);
  });
  return demande;
}

/** Expiry of a JWT access token in ms, or null if it is not a readable JWT. */
export function expiration(jeton: string): number | null {
  try {
    const partie = jeton.split('.')[1].replace(/-/g, '+').replace(/_/g, '/');
    const exp = JSON.parse(atob(partie)).exp;
    return typeof exp === 'number' ? exp * 1000 : null;
  } catch {
    return null;
  }
}
