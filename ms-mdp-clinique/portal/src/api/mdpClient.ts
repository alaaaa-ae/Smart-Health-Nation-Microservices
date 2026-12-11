import type { ConsentUpdateResponse, FhirBundle } from '../types/fhir';

export const TOKEN_STORAGE_KEY = 'mdp_portal_jwt';

export interface DecodedToken {
  raw: string;
  sub?: string;
  ins?: string;
  uid?: string | number;
  roles: string[];
}

export function getStoredToken(): string | null {
  if (typeof window === 'undefined') return null;
  // DEVELOPMENT / TEST FALLBACK ONLY: `?token=` is for local testing (curl, /dev/mint-token) and the
  // portal tests. In deployment the real login is OIDC (src/auth/oidc.ts), which writes the same key.
  const params = new URLSearchParams(window.location.search);
  const fromQuery = params.get('token');
  if (fromQuery) {
    window.sessionStorage?.setItem(TOKEN_STORAGE_KEY, fromQuery);
    params.delete('token');
    const cleanSearch = params.toString();
    const nextUrl = window.location.pathname + (cleanSearch ? `?${cleanSearch}` : '');
    window.history.replaceState({}, '', nextUrl);
    return fromQuery;
  }
  return window.sessionStorage?.getItem(TOKEN_STORAGE_KEY) ?? window.localStorage?.getItem(TOKEN_STORAGE_KEY) ?? null;
}

export function saveToken(token: string): void {
  window.sessionStorage?.setItem(TOKEN_STORAGE_KEY, token.trim());
}

export function decodeJwt(token: string): DecodedToken | null {
  try {
    const parts = token.split('.');
    if (parts.length < 2) return null;
    const base64 = parts[1].replace(/-/g, '+').replace(/_/g, '/');
    const json = decodeURIComponent(
      atob(base64)
        .split('')
        .map((c) => '%' + ('00' + c.charCodeAt(0).toString(16)).slice(-2))
        .join('')
    );
    const payload = JSON.parse(json) as Record<string, unknown>;
    const roles = Array.isArray(payload.roles)
      ? payload.roles.filter((r): r is string => typeof r === 'string')
      : [];
    const ins =
      typeof payload.ins === 'string'
        ? payload.ins
        : typeof payload.sub === 'string' && payload.sub.startsWith('INS-')
          ? payload.sub
          : undefined;
    return {
      raw: token,
      sub: typeof payload.sub === 'string' ? payload.sub : undefined,
      ins,
      uid: typeof payload.uid === 'string' || typeof payload.uid === 'number' ? payload.uid : undefined,
      roles,
    };
  } catch {
    return null;
  }
}

async function parseErrorMessage(response: Response): Promise<string> {
  try {
    const body = (await response.json()) as { message?: string; error?: string };
    return body.message || body.error || `Erreur HTTP ${response.status}`;
  } catch {
    return `Erreur HTTP ${response.status}`;
  }
}

export async function fetchEverything(patientIdOrIns: string, token: string): Promise<FhirBundle> {
  const response = await fetch(`/fhir/v1/mdp/Patient/${encodeURIComponent(patientIdOrIns)}/$everything`, {
    headers: {
      Authorization: `Bearer ${token}`,
      Accept: 'application/fhir+json, application/json',
    },
  });
  if (!response.ok) {
    throw new Error(await parseErrorMessage(response));
  }
  return (await response.json()) as FhirBundle;
}

export async function downloadAttachedFile(fileUrl: string, token: string, filename: string): Promise<void> {
  const normalizedUrl = fileUrl.startsWith('/fhir/v1/mdp/files/')
    ? fileUrl
    : `/fhir/v1/mdp/files/${fileUrl.replace(/^\/+/, '')}`;
  const response = await fetch(normalizedUrl, {
    headers: {
      Authorization: `Bearer ${token}`,
    },
  });
  if (!response.ok) {
    throw new Error(await parseErrorMessage(response));
  }
  const blob = await response.blob();
  const objectUrl = URL.createObjectURL(blob);
  const link = document.createElement('a');
  link.href = objectUrl;
  link.download = filename;
  document.body.appendChild(link);
  link.click();
  link.remove();
  URL.revokeObjectURL(objectUrl);
}

export async function fetchResearchConsent(ins: string, token: string): Promise<ConsentUpdateResponse> {
  const response = await fetch(`/fhir/v1/mdp/patient/${encodeURIComponent(ins)}/research-consent`, {
    headers: {
      Authorization: `Bearer ${token}`,
      Accept: 'application/json',
    },
  });
  if (!response.ok) {
    throw new Error(await parseErrorMessage(response));
  }
  return (await response.json()) as ConsentUpdateResponse;
}

export async function updateResearchConsent(
  ins: string,
  granted: boolean,
  token: string
): Promise<ConsentUpdateResponse> {
  const response = await fetch(`/fhir/v1/mdp/patient/${encodeURIComponent(ins)}/research-consent`, {
    method: 'PUT',
    headers: {
      Authorization: `Bearer ${token}`,
      'Content-Type': 'application/json',
    },
    body: JSON.stringify({ granted }),
  });
  if (!response.ok) {
    throw new Error(await parseErrorMessage(response));
  }
  return (await response.json()) as ConsentUpdateResponse;
}
