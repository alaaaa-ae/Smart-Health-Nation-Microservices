/**
 * Patient sign-in delegated to G1 (ms-identite-ins) through the api-gateway: OAuth2 authorization code
 * + PKCE (S256), public client (no secret), rotated refresh tokens (each works once).
 *
 * Hand-written rather than oidc-client-ts: the portal is also served over plain http on the LAN, where
 * the browser has no crypto.subtle.
 *
 * The access token is mirrored into the sessionStorage key the pages already read (getStoredToken).
 *
 * OIDC is on only when VITE_OIDC_AUTHORITY is set at build time. Without it, nothing here runs.
 */
import { saveToken, TOKEN_STORAGE_KEY } from '../api/mdpClient';
import { sha256 } from './sha256';

export const CALLBACK_PATH = '/auth/callback';

const SESSION_KEY = 'mdp_oidc_session';
const PENDING_KEY = 'mdp_oidc_pending';

/** Refresh this long before the access token expires. */
const REFRESH_MARGIN_MS = 60_000;
const MIN_RENEW_DELAY_MS = 5_000;
const RETRY_DELAY_MS = 30_000;

interface OidcSession {
  accessToken: string;
  refreshToken?: string;
  idToken?: string;
  /** Access token expiry, ms since epoch. */
  expiresAt: number;
}

interface PendingLogin {
  state: string;
  verifier: string;
}

interface TokenResponse {
  access_token: string;
  refresh_token?: string;
  id_token?: string;
  expires_in?: number;
}

/** Browser navigation, isolated so the tests can observe it. */
export const navigation = {
  assign: (url: string) => window.location.assign(url),
};

export function isOidcConfigured(): boolean {
  return Boolean(import.meta.env.VITE_OIDC_AUTHORITY);
}

/** Read at call time (not at import) so the tests can stub the environment. */
function config() {
  const env = import.meta.env;
  return {
    authority: (env.VITE_OIDC_AUTHORITY || 'http://localhost:8080').replace(/\/+$/, ''),
    clientId: env.VITE_OIDC_CLIENT_ID || 'mdp-portal',
    scope: env.VITE_OIDC_SCOPE || 'openid profile',
    redirectUri: `${window.location.origin}${CALLBACK_PATH}`,
    postLogoutRedirectUri: `${window.location.origin}/`,
  };
}

// ------------------------------------------------------------------ PKCE

function base64Url(bytes: Uint8Array): string {
  let binary = '';
  bytes.forEach((byte) => {
    binary += String.fromCharCode(byte);
  });
  return btoa(binary).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}

/** crypto.getRandomValues is available on plain http too (only crypto.subtle is not). */
function randomString(byteCount: number): string {
  return base64Url(crypto.getRandomValues(new Uint8Array(byteCount)));
}

export async function codeChallenge(verifier: string): Promise<string> {
  const data = new TextEncoder().encode(verifier);
  if (globalThis.crypto?.subtle) {
    return base64Url(new Uint8Array(await crypto.subtle.digest('SHA-256', data)));
  }
  return base64Url(sha256(data));
}

// ------------------------------------------------------------------ storage

function readSession(): OidcSession | null {
  try {
    const raw = window.sessionStorage.getItem(SESSION_KEY);
    return raw ? (JSON.parse(raw) as OidcSession) : null;
  } catch {
    return null;
  }
}

function storeTokens(tokens: TokenResponse): void {
  const previous = readSession();
  const session: OidcSession = {
    accessToken: tokens.access_token,
    refreshToken: tokens.refresh_token ?? previous?.refreshToken,
    idToken: tokens.id_token ?? previous?.idToken,
    expiresAt: Date.now() + (tokens.expires_in ?? 900) * 1000,
  };
  window.sessionStorage.setItem(SESSION_KEY, JSON.stringify(session));
  saveToken(session.accessToken);
}

function clearSession(): void {
  window.sessionStorage.removeItem(SESSION_KEY);
  window.sessionStorage.removeItem(PENDING_KEY);
  window.sessionStorage.removeItem(TOKEN_STORAGE_KEY);
  window.localStorage?.removeItem(TOKEN_STORAGE_KEY); // getStoredToken() also looks here
}

// ------------------------------------------------------------------ token endpoint

async function requestTokens(form: Record<string, string>): Promise<void> {
  const { authority, clientId } = config();
  const response = await fetch(`${authority}/oauth2/token`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/x-www-form-urlencoded', Accept: 'application/json' },
    body: new URLSearchParams({ client_id: clientId, ...form }),
  });
  const body = (await response.json().catch(() => ({}))) as Partial<TokenResponse>;
  if (!response.ok || typeof body.access_token !== 'string') {
    throw new TokenError(response.status);
  }
  storeTokens(body as TokenResponse);
}

class TokenError extends Error {
  readonly status: number;

  constructor(status: number) {
    super('La connexion a échoué ou a expiré.');
    this.status = status;
  }

  /** The server refused the grant (as opposed to being busy or down): the session is over. */
  get rejected(): boolean {
    return this.status >= 400 && this.status < 500 && this.status !== 429;
  }
}

// ------------------------------------------------------------------ login and callback

/** Sends the browser to G1's login page (CIN + e-mailed code). */
export async function startLogin(): Promise<void> {
  const { authority, clientId, scope, redirectUri } = config();
  const pending: PendingLogin = { state: randomString(16), verifier: randomString(48) };
  window.sessionStorage.setItem(PENDING_KEY, JSON.stringify(pending));
  const params = new URLSearchParams({
    response_type: 'code',
    client_id: clientId,
    redirect_uri: redirectUri,
    scope,
    state: pending.state,
    code_challenge: await codeChallenge(pending.verifier),
    code_challenge_method: 'S256',
  });
  navigation.assign(`${authority}/oauth2/authorize?${params}`);
}

let completing: Promise<void> | null = null;

/**
 * On /auth/callback: checks the state and exchanges the code for tokens. Concurrent calls share one
 * exchange, because a code works only once and React StrictMode runs effects twice in dev.
 */
export function completeLogin(search: string): Promise<void> {
  completing ??= exchangeCode(search).finally(() => {
    completing = null;
  });
  return completing;
}

async function exchangeCode(search: string): Promise<void> {
  const params = new URLSearchParams(search);
  const raw = window.sessionStorage.getItem(PENDING_KEY);
  window.sessionStorage.removeItem(PENDING_KEY);

  if (params.get('error')) {
    throw new Error('La connexion a été refusée ou annulée.');
  }
  const pending = raw ? (JSON.parse(raw) as PendingLogin) : null;
  const code = params.get('code');
  if (!pending || !code || params.get('state') !== pending.state) {
    throw new Error('Réponse de connexion invalide ou périmée. Veuillez vous reconnecter.');
  }
  await requestTokens({
    grant_type: 'authorization_code',
    code,
    redirect_uri: config().redirectUri,
    code_verifier: pending.verifier,
  });
}

// ------------------------------------------------------------------ refresh

let refreshing: Promise<void> | null = null;

/** Concurrent calls share one request, since a refresh token works only once. */
export function refreshTokens(): Promise<void> {
  refreshing ??= (async () => {
    const refreshToken = readSession()?.refreshToken;
    if (!refreshToken) throw new Error('Session expirée.');
    try {
      await requestTokens({ grant_type: 'refresh_token', refresh_token: refreshToken });
    } catch (error) {
      if (error instanceof TokenError && error.rejected) clearSession();
      throw error;
    }
  })().finally(() => {
    refreshing = null;
  });
  return refreshing;
}

/** A usable access token (renewed first if it is about to expire), or null when a login is needed. */
export async function getValidAccessToken(): Promise<string | null> {
  const session = readSession();
  if (!session) return null;
  if (session.expiresAt - Date.now() > REFRESH_MARGIN_MS) {
    saveToken(session.accessToken);
    return session.accessToken;
  }
  try {
    await refreshTokens();
  } catch {
    // Keep using the current token while it lasts (e.g. the gateway is briefly unreachable).
  }
  const current = readSession();
  return current && current.expiresAt > Date.now() ? current.accessToken : null;
}

let renewTimer: number | undefined;

/** Renews the access token shortly before it expires, for as long as the tab stays open. */
export function scheduleSilentRenew(minDelayMs = MIN_RENEW_DELAY_MS): void {
  window.clearTimeout(renewTimer);
  const session = readSession();
  if (!session?.refreshToken) return;
  const delay = Math.max(session.expiresAt - Date.now() - REFRESH_MARGIN_MS, minDelayMs);
  renewTimer = window.setTimeout(() => {
    refreshTokens().then(
      () => scheduleSilentRenew(),
      () => scheduleSilentRenew(RETRY_DELAY_MS) // does nothing if the session was cleared
    );
  }, delay);
}

// ------------------------------------------------------------------ guard and logout

/**
 * Run before the app renders. Returns false when the browser is leaving for G1's login page.
 * Always true when OIDC is not configured, and on the callback route.
 */
export async function ensureSignedIn(): Promise<boolean> {
  if (!isOidcConfigured() || window.location.pathname === CALLBACK_PATH) return true;
  if (await getValidAccessToken()) {
    scheduleSilentRenew();
    return true;
  }
  await startLogin();
  return false;
}

/**
 * Revokes the refresh token, forgets the tokens, then ends the G1 session (OIDC logout) so the next
 * login asks for the CIN again; the browser comes back to this app's home page.
 */
export async function logout(): Promise<void> {
  window.clearTimeout(renewTimer);
  await refreshing?.catch(() => undefined); // so an in-flight renewal cannot restore the session
  const { authority, clientId, postLogoutRedirectUri } = config();
  const session = readSession();
  clearSession();
  if (session?.refreshToken) {
    await fetch(`${authority}/oauth2/revoke`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
      body: new URLSearchParams({
        client_id: clientId,
        token: session.refreshToken,
        token_type_hint: 'refresh_token',
      }),
      keepalive: true,
    }).catch(() => undefined); // best effort: the G1 session is ended below anyway
  }
  if (!session?.idToken) {
    navigation.assign(postLogoutRedirectUri);
    return;
  }
  const params = new URLSearchParams({
    id_token_hint: session.idToken,
    client_id: clientId,
    post_logout_redirect_uri: postLogoutRedirectUri,
  });
  navigation.assign(`${authority}/connect/logout?${params}`);
}
