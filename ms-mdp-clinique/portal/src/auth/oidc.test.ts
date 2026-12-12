import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { getStoredToken } from '../api/mdpClient';
import {
  codeChallenge,
  completeLogin,
  ensureSignedIn,
  getValidAccessToken,
  logout,
  navigation,
  refreshTokens,
  startLogin,
} from './oidc';

const AUTHORITY = 'http://gateway.test:8080';

function tokenReply(body: Record<string, unknown>, status = 200) {
  return { ok: status < 400, status, json: async () => body };
}

function formOf(fetchMock: ReturnType<typeof vi.fn>, call = 0): URLSearchParams {
  return fetchMock.mock.calls[call][1].body as URLSearchParams;
}

function seedSession(expiresInMs: number) {
  sessionStorage.setItem(
    'mdp_oidc_session',
    JSON.stringify({
      accessToken: 'access-1',
      refreshToken: 'refresh-1',
      idToken: 'id-1',
      expiresAt: Date.now() + expiresInMs,
    })
  );
}

describe('OIDC sign-in', () => {
  let assign: ReturnType<typeof vi.spyOn>;

  beforeEach(() => {
    vi.stubEnv('VITE_OIDC_AUTHORITY', AUTHORITY);
    assign = vi.spyOn(navigation, 'assign').mockImplementation(() => {});
  });

  afterEach(() => {
    vi.restoreAllMocks();
    vi.unstubAllGlobals();
    vi.unstubAllEnvs();
    sessionStorage.clear();
  });

  // RFC 7636, appendix B
  const verifier = 'dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk';
  const challenge = 'E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM';

  it('computes the S256 challenge with and without crypto.subtle (plain http)', async () => {
    expect(await codeChallenge(verifier)).toBe(challenge);

    const long = 'a'.repeat(64); // the length startLogin generates: two SHA-256 blocks
    const longChallenge = await codeChallenge(long);

    const real = globalThis.crypto;
    vi.stubGlobal('crypto', { getRandomValues: real.getRandomValues.bind(real) });
    expect(await codeChallenge(verifier)).toBe(challenge);
    expect(await codeChallenge(long)).toBe(longChallenge);
  });

  it('sends the browser to the authorize endpoint with PKCE', async () => {
    await startLogin();

    const url = new URL(assign.mock.calls[0][0] as string);
    const pending = JSON.parse(sessionStorage.getItem('mdp_oidc_pending')!);
    expect(url.origin + url.pathname).toBe(`${AUTHORITY}/oauth2/authorize`);
    expect(Object.fromEntries(url.searchParams)).toEqual({
      response_type: 'code',
      client_id: 'mdp-portal',
      redirect_uri: `${window.location.origin}/auth/callback`,
      scope: 'openid profile',
      state: pending.state,
      code_challenge: await codeChallenge(pending.verifier),
      code_challenge_method: 'S256',
    });
  });

  it('exchanges the code once and mirrors the access token for the pages', async () => {
    sessionStorage.setItem('mdp_oidc_pending', JSON.stringify({ state: 's1', verifier: 'v1' }));
    const fetchMock = vi
      .fn()
      .mockResolvedValue(tokenReply({ access_token: 'access-1', refresh_token: 'refresh-1', expires_in: 900 }));
    vi.stubGlobal('fetch', fetchMock);

    // Twice at once, as React StrictMode does in dev
    await Promise.all([completeLogin('?code=c1&state=s1'), completeLogin('?code=c1&state=s1')]);

    expect(fetchMock).toHaveBeenCalledTimes(1);
    expect(fetchMock.mock.calls[0][0]).toBe(`${AUTHORITY}/oauth2/token`);
    expect(formOf(fetchMock).get('grant_type')).toBe('authorization_code');
    expect(formOf(fetchMock).get('code_verifier')).toBe('v1');
    expect(getStoredToken()).toBe('access-1');
  });

  it('refuses a callback whose state does not match', async () => {
    sessionStorage.setItem('mdp_oidc_pending', JSON.stringify({ state: 's1', verifier: 'v1' }));
    const fetchMock = vi.fn();
    vi.stubGlobal('fetch', fetchMock);

    await expect(completeLogin('?code=c1&state=other')).rejects.toThrow();
    expect(fetchMock).not.toHaveBeenCalled();
    expect(getStoredToken()).toBeNull();
  });

  it('renews an expiring token with one request and mirrors the new one', async () => {
    seedSession(10_000);
    const fetchMock = vi
      .fn()
      .mockResolvedValue(tokenReply({ access_token: 'access-2', refresh_token: 'refresh-2', expires_in: 900 }));
    vi.stubGlobal('fetch', fetchMock);

    await Promise.all([refreshTokens(), refreshTokens()]);

    expect(fetchMock).toHaveBeenCalledTimes(1);
    expect(formOf(fetchMock).get('grant_type')).toBe('refresh_token');
    expect(formOf(fetchMock).get('refresh_token')).toBe('refresh-1');
    expect(getStoredToken()).toBe('access-2');
  });

  it('drops the session when G1 rejects the refresh, keeps it when G1 is unavailable', async () => {
    seedSession(30_000);
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(tokenReply({}, 503)));
    expect(await getValidAccessToken()).toBe('access-1');

    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(tokenReply({ error: 'invalid_grant' }, 400)));
    expect(await getValidAccessToken()).toBeNull();
    expect(getStoredToken()).toBeNull();
  });

  it('guards the app only when OIDC is configured', async () => {
    vi.stubEnv('VITE_OIDC_AUTHORITY', '');
    expect(await ensureSignedIn()).toBe(true);
    expect(assign).not.toHaveBeenCalled();

    vi.stubEnv('VITE_OIDC_AUTHORITY', AUTHORITY);
    expect(await ensureSignedIn()).toBe(false);
    expect(assign).toHaveBeenCalledTimes(1);
  });

  it('revokes, forgets the tokens and ends the G1 session on logout', async () => {
    seedSession(900_000);
    await getValidAccessToken(); // mirrors access-1
    const fetchMock = vi.fn().mockResolvedValue(tokenReply({}));
    vi.stubGlobal('fetch', fetchMock);

    await logout();

    expect(fetchMock.mock.calls[0][0]).toBe(`${AUTHORITY}/oauth2/revoke`);
    expect(getStoredToken()).toBeNull();
    const url = new URL(assign.mock.calls[0][0] as string);
    expect(url.pathname).toBe('/connect/logout');
    expect(url.searchParams.get('id_token_hint')).toBe('id-1');
    expect(url.searchParams.get('post_logout_redirect_uri')).toBe(`${window.location.origin}/`);
  });
});
