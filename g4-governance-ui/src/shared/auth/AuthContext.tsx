import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from 'react';
import { decodeJwtUser, type AuthUser } from './jwt';

const ACCESS_TOKEN_KEY = 'g1_access_token';
const REFRESH_TOKEN_KEY = 'g1_refresh_token';
const ID_TOKEN_KEY = 'g1_id_token';
const OAUTH_TRANSACTION_KEY = 'g1_oauth_transaction';
const TOKEN_ENDPOINT = import.meta.env.VITE_G1_TOKEN_ENDPOINT || '/oauth2/token';
const REVOKE_ENDPOINT = import.meta.env.VITE_G1_REVOKE_ENDPOINT || '/oauth2/revoke';

interface OAuthTransaction {
  state: string;
  verifier: string;
  returnTo: string;
}

interface G1TokenResponse {
  access_token: string;
  refresh_token?: string;
  id_token?: string;
  expires_in?: number;
  token_type?: string;
  error?: string;
  error_description?: string;
}

interface AuthContextValue {
  token: string | null;
  user: AuthUser | null;
  authError: string | null;
  switching: boolean;
  hasRole: (role: string) => boolean;
  hasAnyRole: (...roles: string[]) => boolean;
  startLogin: (returnTo?: string) => Promise<void>;
  completeLogin: (response: G1TokenResponse) => boolean;
  setAuthError: (message: string | null) => void;
  logout: () => Promise<void>;
}

const AuthContext = createContext<AuthContextValue | null>(null);

function issuerUrl(): string {
  return (import.meta.env.VITE_G1_ISSUER || 'http://localhost:8001').replace(/\/$/, '');
}

function clientId(): string {
  return import.meta.env.VITE_G1_CLIENT_ID || 'g1-portal';
}

export function g1RedirectUri(): string {
  return import.meta.env.VITE_G1_REDIRECT_URI || `${window.location.origin}/auth/callback`;
}

function postLogoutRedirectUri(): string {
  return import.meta.env.VITE_G1_LOGOUT_REDIRECT_URI || `${window.location.origin}/`;
}

function randomBase64Url(byteCount: number): string {
  const bytes = crypto.getRandomValues(new Uint8Array(byteCount));
  let binary = '';
  bytes.forEach((byte) => { binary += String.fromCharCode(byte); });
  return btoa(binary).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}

async function createCodeChallenge(verifier: string): Promise<string> {
  const digest = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(verifier));
  let binary = '';
  new Uint8Array(digest).forEach((byte) => { binary += String.fromCharCode(byte); });
  return btoa(binary).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}

function readToken(key: string): string | null {
  if (key !== ACCESS_TOKEN_KEY) return window.sessionStorage.getItem(key);
  return window.sessionStorage.getItem(ACCESS_TOKEN_KEY)
    || window.sessionStorage.getItem('token')
    || window.localStorage.getItem('token');
}

function clearTokens(): void {
  window.sessionStorage.removeItem(ACCESS_TOKEN_KEY);
  window.sessionStorage.removeItem(REFRESH_TOKEN_KEY);
  window.sessionStorage.removeItem(ID_TOKEN_KEY);
  // Remove the old development-only pasted token if one was saved by an earlier build.
  window.sessionStorage.removeItem('token');
  window.localStorage.removeItem('token');
}

async function requestToken(body: URLSearchParams): Promise<G1TokenResponse> {
  const response = await fetch(TOKEN_ENDPOINT, {
    method: 'POST',
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    body,
  });
  const payload = await response.json() as G1TokenResponse;
  if (!response.ok || !payload.access_token) {
    throw new Error(payload.error_description || payload.error || 'G1 n’a pas délivré de jeton.');
  }
  return payload;
}

export function AuthProvider({ children }: { children: ReactNode }) {
  const [token, setToken] = useState<string | null>(() => readToken(ACCESS_TOKEN_KEY));
  const [authError, setAuthError] = useState<string | null>(null);
  const [switching, setSwitching] = useState(false);
  const user = useMemo(() => (token ? decodeJwtUser(token) : null), [token]);

  const completeLogin = useCallback((response: G1TokenResponse): boolean => {
    const decoded = decodeJwtUser(response.access_token);
    if (!decoded || decoded.roles.length === 0 || !response.refresh_token) {
      clearTokens();
      setToken(null);
      setAuthError('La réponse G1 ne contient pas un compte utilisateur avec rôle et refresh token.');
      return false;
    }
    window.sessionStorage.setItem(ACCESS_TOKEN_KEY, response.access_token);
    window.sessionStorage.setItem(REFRESH_TOKEN_KEY, response.refresh_token);
    if (response.id_token) window.sessionStorage.setItem(ID_TOKEN_KEY, response.id_token);
    setToken(response.access_token);
    setAuthError(null);
    return true;
  }, []);

  const startLogin = useCallback(async (returnTo = `${window.location.pathname}${window.location.search}`) => {
    setSwitching(true);
    setAuthError(null);
    try {
      const verifier = randomBase64Url(64);
      const state = randomBase64Url(32);
      const challenge = await createCodeChallenge(verifier);
      const safeReturnTo = returnTo.startsWith('/') && !returnTo.startsWith('//') && !returnTo.startsWith('/auth/callback')
        ? returnTo
        : '/';
      const transaction: OAuthTransaction = { state, verifier, returnTo: safeReturnTo };
      window.sessionStorage.setItem(OAUTH_TRANSACTION_KEY, JSON.stringify(transaction));

      const authorize = new URL(`${issuerUrl()}/oauth2/authorize`);
      authorize.search = new URLSearchParams({
        response_type: 'code',
        client_id: clientId(),
        scope: 'openid',
        redirect_uri: g1RedirectUri(),
        state,
        code_challenge: challenge,
        code_challenge_method: 'S256',
      }).toString();
      window.location.assign(authorize.toString());
    } catch (error) {
      setSwitching(false);
      setAuthError(error instanceof Error ? error.message : 'Impossible de démarrer la connexion G1.');
    }
  }, []);

  const refreshAccessToken = useCallback(async () => {
    const refreshToken = readToken(REFRESH_TOKEN_KEY);
    if (!refreshToken) {
      clearTokens();
      setToken(null);
      return;
    }
    try {
      const body = new URLSearchParams({
        grant_type: 'refresh_token',
        client_id: clientId(),
        refresh_token: refreshToken,
      });
      const response = await requestToken(body);
      completeLogin({
        ...response,
        id_token: response.id_token || readToken(ID_TOKEN_KEY) || undefined,
      });
    } catch (error) {
      clearTokens();
      setToken(null);
      setAuthError(error instanceof Error ? `Votre session G1 a expiré. Reconnectez-vous. (${error.message})` : 'Votre session G1 a expiré. Reconnectez-vous.');
    }
  }, [completeLogin]);

  useEffect(() => {
    if (!token) return undefined;
    const decoded = decodeJwtUser(token);
    const refreshIn = decoded?.exp ? Math.max(decoded.exp * 1000 - Date.now() - 60_000, 5_000) : 0;
    const timer = window.setTimeout(() => { void refreshAccessToken(); }, refreshIn);
    return () => window.clearTimeout(timer);
  }, [token, refreshAccessToken]);

  const logout = useCallback(async () => {
    const refreshToken = readToken(REFRESH_TOKEN_KEY);
    const idToken = readToken(ID_TOKEN_KEY);
    clearTokens();
    setToken(null);
    setAuthError(null);

    if (refreshToken) {
      const body = new URLSearchParams({
        client_id: clientId(),
        token: refreshToken,
        token_type_hint: 'refresh_token',
      });
      try {
        await fetch(REVOKE_ENDPOINT, {
          method: 'POST',
          headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
          body,
        });
      } catch {
        // Continue to end the identity-provider browser session even if revocation is unavailable.
      }
    }

    if (idToken) {
      const endSession = new URL(`${issuerUrl()}/connect/logout`);
      endSession.search = new URLSearchParams({
        id_token_hint: idToken,
        post_logout_redirect_uri: postLogoutRedirectUri(),
      }).toString();
      window.location.assign(endSession.toString());
    } else {
      window.location.assign(postLogoutRedirectUri());
    }
  }, []);

  const hasRole = useCallback((role: string) => Boolean(user?.roles.includes(role)), [user]);
  const hasAnyRole = useCallback((...roles: string[]) => roles.some((role) => Boolean(user?.roles.includes(role))), [user]);

  const value = useMemo<AuthContextValue>(() => ({
    token,
    user,
    authError,
    switching,
    hasRole,
    hasAnyRole,
    startLogin,
    completeLogin,
    setAuthError,
    logout,
  }), [token, user, authError, switching, hasRole, hasAnyRole, startLogin, completeLogin, logout]);

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

export function useAuth(): AuthContextValue {
  const ctx = useContext(AuthContext);
  if (!ctx) throw new Error('useAuth must be used within AuthProvider');
  return ctx;
}

export { OAUTH_TRANSACTION_KEY, requestToken };
export type { OAuthTransaction };
