import { getToken } from "../auth/token";
import { getValidAccessToken } from "../auth/oidc";

const BASE_URL = `${import.meta.env.VITE_API_BASE_URL ?? ""}/api/v1/recherche`;

/** Mode démo (VITE_USE_MOCKS=true) : chaque module d'API peut répondre avec des données simulées. */
export const MODE_DEMO = import.meta.env.VITE_USE_MOCKS === "true";

export class ApiError extends Error {
  constructor(public status: number, message: string) {
    super(message);
  }
}

/** Appel HTTP vers ms-recherche avec le jeton Bearer. */
export async function apiFetchResponse(path: string, init: RequestInit = {}): Promise<Response> {
  // Jeton G1 rafraîchi avant expiration ; à défaut (mode dev), le jeton de dev.
  const token = (await getValidAccessToken()) ?? getToken();
  const response = await fetch(`${BASE_URL}${path}`, {
    ...init,
    headers: {
      "Content-Type": "application/json",
      ...(token ? { Authorization: `Bearer ${token}` } : {}),
      ...init.headers,
    },
  });
  if (!response.ok) {
    const body = await response.json().catch(() => null);
    throw new ApiError(response.status, body?.message ?? response.statusText);
  }
  return response;
}

/** Appel HTTP vers ms-recherche avec décodage JSON et jeton Bearer. */
export async function apiFetch<T>(path: string, init: RequestInit = {}): Promise<T> {
  const response = await apiFetchResponse(path, init);
  return (response.status === 204 ? undefined : await response.json()) as T;
}
