/**
 * Copied from space-selector-ui (G1). Login with ms-identite-ins through the api-gateway: OAuth2
 * authorization code + PKCE (S256) with the public client "recherche-ui" (no secret). The user logs in on the identity login page (CIN + one-time
 * code), comes back to /auth/callback, and the code is exchanged here for an access token, a refresh
 * token (rotated: each works once) and an id_token (used to end the identity session on logout).
 *
 * Tokens are kept in sessionStorage (this tab only). The access token stays under the key "token",
 * which token.ts reads.
 */
import { sha256 } from "./sha256";

const env = import.meta.env;

export const CALLBACK_PATH = "/auth/callback";

/** Public URL of the platform = the api-gateway (default: same host, port 8080). */
const GATEWAY_URL = (env.VITE_GATEWAY_URL || `${location.protocol}//${location.hostname}:8080`).replace(/\/+$/, "");
const CLIENT_ID = env.VITE_OIDC_CLIENT_ID || "recherche-ui";
const REDIRECT_URI = `${location.origin}${CALLBACK_PATH}`;
const POST_LOGOUT_REDIRECT_URI = `${location.origin}/`;
const SCOPE = "openid profile";

/** Refresh this long before the access token expires. */
const REFRESH_MARGIN_MS = 60_000;

const KEYS = {
  accessToken: "token",
  refreshToken: "refresh_token",
  idToken: "id_token",
  expiresAt: "token_expires_at",
  pending: "oidc_pending_login",
} as const;

interface TokenResponse {
  access_token: string;
  refresh_token?: string;
  id_token?: string;
  expires_in?: number;
}

interface PendingLogin {
  state: string;
  verifier: string;
}

export class LoginError extends Error {}

// ------------------------------------------------------------------ PKCE helpers

function base64Url(bytes: Uint8Array): string {
  let binary = "";
  bytes.forEach((byte) => {
    binary += String.fromCharCode(byte);
  });
  return btoa(binary).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

function randomString(byteCount: number): string {
  return base64Url(crypto.getRandomValues(new Uint8Array(byteCount)));
}

export async function codeChallenge(verifier: string): Promise<string> {
  const data = new TextEncoder().encode(verifier);
  if (globalThis.crypto?.subtle) {
    return base64Url(new Uint8Array(await crypto.subtle.digest("SHA-256", data)));
  }
  return base64Url(sha256(data)); // plain http on the LAN: no crypto.subtle
}

// ------------------------------------------------------------------ session storage

function storeTokens(tokens: TokenResponse): void {
  sessionStorage.setItem(KEYS.accessToken, tokens.access_token);
  if (tokens.refresh_token) sessionStorage.setItem(KEYS.refreshToken, tokens.refresh_token);
  if (tokens.id_token) sessionStorage.setItem(KEYS.idToken, tokens.id_token);
  const lifetimeMs = (tokens.expires_in ?? 900) * 1000;
  sessionStorage.setItem(KEYS.expiresAt, String(Date.now() + lifetimeMs));
}

export function clearSession(): void {
  for (const key of Object.values(KEYS)) {
    sessionStorage.removeItem(key);
  }
  localStorage.removeItem(KEYS.accessToken); // older versions kept the token here
}

/** Milliseconds since epoch at which the access token expires, or null if there is none. */
export function accessTokenExpiresAt(): number | null {
  const value = Number(sessionStorage.getItem(KEYS.expiresAt));
  return sessionStorage.getItem(KEYS.accessToken) && value > 0 ? value : null;
}

// ------------------------------------------------------------------ token endpoint

async function tokenRequest(form: Record<string, string>): Promise<TokenResponse> {
  let response: Response;
  try {
    response = await fetch(`${GATEWAY_URL}/oauth2/token`, {
      method: "POST",
      headers: { "Content-Type": "application/x-www-form-urlencoded", Accept: "application/json" },
      body: new URLSearchParams(form),
    });
  } catch {
    throw new LoginError("Le service de connexion est injoignable.");
  }
  const body = await response.json().catch(() => ({}));
  if (!response.ok || typeof body.access_token !== "string") {
    throw new LoginError(
      response.status === 429
        ? "Trop de tentatives. Réessayez dans quelques instants."
        : "La connexion a échoué ou a expiré.",
    );
  }
  return body as TokenResponse;
}

// ------------------------------------------------------------------ login, callback, refresh, logout

/** Sends the browser to the identity login page (CIN + one-time code). */
export async function startLogin(): Promise<void> {
  const pending: PendingLogin = { state: randomString(16), verifier: randomString(48) };
  sessionStorage.setItem(KEYS.pending, JSON.stringify(pending));
  const params = new URLSearchParams({
    response_type: "code",
    client_id: CLIENT_ID,
    redirect_uri: REDIRECT_URI,
    scope: SCOPE,
    state: pending.state,
    code_challenge: await codeChallenge(pending.verifier),
    code_challenge_method: "S256",
  });
  location.assign(`${GATEWAY_URL}/oauth2/authorize?${params}`);
}

/** On /auth/callback: checks the state and exchanges the code for tokens. */
export async function completeLogin(search: string): Promise<void> {
  const params = new URLSearchParams(search);
  const pendingJson = sessionStorage.getItem(KEYS.pending);
  sessionStorage.removeItem(KEYS.pending);

  if (params.get("error")) {
    throw new LoginError("La connexion a été refusée ou annulée.");
  }
  const pending: PendingLogin | null = pendingJson ? JSON.parse(pendingJson) : null;
  const code = params.get("code");
  if (!pending || !code || params.get("state") !== pending.state) {
    throw new LoginError("Réponse de connexion invalide ou périmée. Veuillez vous reconnecter.");
  }
  storeTokens(
    await tokenRequest({
      grant_type: "authorization_code",
      client_id: CLIENT_ID,
      code,
      redirect_uri: REDIRECT_URI,
      code_verifier: pending.verifier,
    }),
  );
}

let refreshing: Promise<void> | null = null;

/**
 * New access token from the refresh token (which is rotated: the response carries the next one).
 * Concurrent calls share one request, since a refresh token works only once.
 */
export function refreshTokens(): Promise<void> {
  if (!refreshing) {
    refreshing = (async () => {
      const refreshToken = sessionStorage.getItem(KEYS.refreshToken);
      if (!refreshToken) throw new LoginError("Session expirée.");
      try {
        storeTokens(
          await tokenRequest({ grant_type: "refresh_token", client_id: CLIENT_ID, refresh_token: refreshToken }),
        );
      } catch (error) {
        clearSession(); // expired, revoked or account deactivated: log in again
        throw error;
      }
    })().finally(() => {
      refreshing = null;
    });
  }
  return refreshing;
}

/** A usable access token (refreshed first if it is about to expire), or null when a login is needed. */
export async function getValidAccessToken(): Promise<string | null> {
  const token = sessionStorage.getItem(KEYS.accessToken);
  const expiresAt = accessTokenExpiresAt();
  if (token && expiresAt && expiresAt - Date.now() > REFRESH_MARGIN_MS) {
    return token;
  }
  if (!sessionStorage.getItem(KEYS.refreshToken)) {
    return null;
  }
  try {
    await refreshTokens();
    return sessionStorage.getItem(KEYS.accessToken);
  } catch {
    return null;
  }
}

/**
 * Revokes the refresh token, forgets the tokens, then ends the identity session (OIDC logout) so the
 * next login asks for the CIN again; the browser comes back to this app's home page.
 */
export async function logout(): Promise<void> {
  const refreshToken = sessionStorage.getItem(KEYS.refreshToken);
  const idToken = sessionStorage.getItem(KEYS.idToken);
  clearSession();
  if (refreshToken) {
    await fetch(`${GATEWAY_URL}/oauth2/revoke`, {
      method: "POST",
      headers: { "Content-Type": "application/x-www-form-urlencoded" },
      body: new URLSearchParams({ client_id: CLIENT_ID, token: refreshToken, token_type_hint: "refresh_token" }),
      keepalive: true,
    }).catch(() => undefined); // best effort: the identity session is ended below anyway
  }
  if (idToken) {
    const params = new URLSearchParams({
      id_token_hint: idToken,
      client_id: CLIENT_ID,
      post_logout_redirect_uri: POST_LOGOUT_REDIRECT_URI,
    });
    location.assign(`${GATEWAY_URL}/connect/logout?${params}`);
  } else {
    location.assign(POST_LOGOUT_REDIRECT_URI);
  }
}
