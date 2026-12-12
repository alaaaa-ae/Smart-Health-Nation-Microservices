const clientId = import.meta.env.VITE_OAUTH_CLIENT_ID || 'pharmacy-sentinel';
const gatewayUrl = import.meta.env.VITE_IDENTITY_GATEWAY_URL || 'http://localhost:8080';
const callbackUrl = import.meta.env.VITE_OAUTH_REDIRECT_URI || 'http://localhost:5173/auth/callback';
const postLogoutRedirectUrl = import.meta.env.VITE_OAUTH_POST_LOGOUT_REDIRECT_URI || `${window.location.origin}/`;
const verifierKey = 'pharmacy-oauth-verifier';
const stateKey = 'pharmacy-oauth-state';
const returnToKey = 'pharmacy-oauth-return-to';
const refreshTokenKey = 'pharmacy-oauth-refresh-token';
let callbackExchange;

function base64Url(bytes) {
  let binary = '';
  bytes.forEach(byte => { binary += String.fromCharCode(byte); });
  return btoa(binary).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/g, '');
}

export async function startLogin(returnTo = window.location.pathname + window.location.search) {
  const verifier = base64Url(crypto.getRandomValues(new Uint8Array(32)));
  const state = base64Url(crypto.getRandomValues(new Uint8Array(24)));
  const digest = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(verifier));
  const challenge = base64Url(new Uint8Array(digest));

  sessionStorage.setItem(verifierKey, verifier);
  sessionStorage.setItem(stateKey, state);
  sessionStorage.setItem(returnToKey, returnTo.startsWith('/') && !returnTo.startsWith('//') ? returnTo : '/');

  const authorize = new URL('/oauth2/authorize', gatewayUrl);
  authorize.search = new URLSearchParams({
    response_type: 'code',
    client_id: clientId,
    scope: 'openid',
    redirect_uri: callbackUrl,
    state,
    code_challenge: challenge,
    code_challenge_method: 'S256',
  });
  window.location.assign(authorize.toString());
}

export function finishLogin() {
  if (!callbackExchange) callbackExchange = exchangeAuthorizationCode();
  return callbackExchange;
}

async function exchangeAuthorizationCode() {
  const params = new URLSearchParams(window.location.search);
  const code = params.get('code');
  const returnedState = params.get('state');
  const expectedState = sessionStorage.getItem(stateKey);
  const verifier = sessionStorage.getItem(verifierKey);
  if (params.has('error')) throw new Error(params.get('error_description') || params.get('error'));
  if (!code || !returnedState || returnedState !== expectedState || !verifier) {
    throw new Error('La réponse de connexion est invalide ou a expiré. Relancez la connexion.');
  }

  const response = await fetch(`${gatewayUrl}/oauth2/token`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    body: new URLSearchParams({
      grant_type: 'authorization_code',
      client_id: clientId,
      code,
      redirect_uri: callbackUrl,
      code_verifier: verifier,
    }),
  });
  const result = await response.json();
  if (!response.ok || !result.access_token) {
    throw new Error(result.error_description || result.message || 'Échange du code contre le jeton impossible.');
  }

  localStorage.setItem('token', result.access_token);
  if (result.id_token) localStorage.setItem('pharmacy-id-token', result.id_token);
  if (result.refresh_token) sessionStorage.setItem(refreshTokenKey, result.refresh_token);
  sessionStorage.removeItem('pharmacy-dev-token');
  const returnTo = sessionStorage.getItem(returnToKey) || '/';
  sessionStorage.removeItem(verifierKey);
  sessionStorage.removeItem(stateKey);
  sessionStorage.removeItem(returnToKey);
  return returnTo;
}

export async function logoutFromG1() {
  const idToken = localStorage.getItem('pharmacy-id-token');
  const refreshToken = sessionStorage.getItem(refreshTokenKey);

  // Revoke the browser's refresh token first; logout must still continue if revocation fails.
  if (refreshToken) {
    try {
      await fetch(`${gatewayUrl}/oauth2/revoke`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
        body: new URLSearchParams({
          client_id: clientId,
          token: refreshToken,
          token_type_hint: 'refresh_token',
        }),
      });
    } catch {
      // The G1 logout endpoint below remains the authoritative session logout.
    }
  }

  localStorage.removeItem('token');
  localStorage.removeItem('pharmacy-id-token');
  sessionStorage.removeItem(refreshTokenKey);
  sessionStorage.removeItem('pharmacy-dev-token');

  if (!idToken) {
    window.location.assign('/');
    return;
  }

  const logout = new URL('/connect/logout', gatewayUrl);
  logout.search = new URLSearchParams({
    id_token_hint: idToken,
    client_id: clientId,
    post_logout_redirect_uri: postLogoutRedirectUrl,
  });
  window.location.assign(logout.toString());
}
