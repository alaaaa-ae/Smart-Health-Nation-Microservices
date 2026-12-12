/**
 * Calls to the account API of ms-identite-ins (/api/v1/ins/comptes/**) through the api-gateway, with
 * the logged-in super admin's access token (refreshed before it expires). The server enforces every
 * rule (SUPER_ADMIN only, établissement codes, one account per CIN…); this app only shows its answers.
 */
import { getValidAccessToken, startLogin } from "./auth/oidc";

const env = import.meta.env;
const GATEWAY_URL = (env.VITE_GATEWAY_URL || `${location.protocol}//${location.hostname}:8080`).replace(/\/+$/, "");
const BASE = `${GATEWAY_URL}/api/v1/ins/comptes`;

export interface FieldError {
  field: string;
  message: string;
}

/** An error answered by the API (uniform format: status, code, message, details). */
export class ApiError extends Error {
  constructor(
    public readonly status: number,
    public readonly code: string,
    message: string,
    public readonly details: FieldError[] = [],
  ) {
    super(message);
  }
}

export async function api<T>(method: string, path: string, body?: unknown): Promise<T> {
  const token = await getValidAccessToken();
  if (!token) {
    await startLogin(); // session over: back to the login page
    throw new ApiError(401, "SESSION_EXPIREE", "Session expirée, reconnexion…");
  }
  let response: Response;
  try {
    response = await fetch(`${BASE}${path}`, {
      method,
      headers: {
        Accept: "application/json",
        Authorization: `Bearer ${token}`,
        ...(body === undefined ? {} : { "Content-Type": "application/json" }),
      },
      body: body === undefined ? undefined : JSON.stringify(body),
    });
  } catch {
    throw new ApiError(0, "INJOIGNABLE", "Le service est injoignable. Réessayez dans quelques instants.");
  }
  if (response.status === 204) return undefined as T;
  const json = await response.json().catch(() => null);
  if (!response.ok) {
    throw new ApiError(
      response.status,
      json?.code ?? `HTTP_${response.status}`,
      json?.message ?? (response.status === 403 ? "Accès refusé." : `Erreur ${response.status}.`),
      Array.isArray(json?.details) ? json.details : [],
    );
  }
  return json as T;
}

// ------------------------------------------------------------------ response shapes

export interface Compte {
  id: number;
  nom: string;
  prenom: string;
  cin: string | null;
  email: string;
  telephone: string | null;
  roles: string[];
  statut_compte: "ACTIF" | "INACTIF";
  created_at?: string;
  updated_at?: string;
}

export interface Affectation {
  id: number;
  etablissement_id: string;
  service_affectation: string | null;
  statut: "ACTIVE" | "INACTIVE";
}

/** A list entry: either a plain account, or {compte, ...role fields} for roles with their own table. */
export type AccountItem = Compte | ({ compte: Compte } & Record<string, unknown>);

export interface Page<T> {
  content: T[];
  page: number;
  size: number;
  total_elements: number;
  total_pages: number;
}

export function compteOf(item: AccountItem): Compte {
  return "compte" in item && item.compte ? (item.compte as Compte) : (item as Compte);
}

/** Role-specific fields of an entry (INPE, specialty, team…), without the account and affectations. */
export function extraFieldsOf(item: AccountItem): [string, unknown][] {
  if (!("compte" in item)) return [];
  return Object.entries(item).filter(([key, value]) => key !== "compte" && key !== "affectations" && value !== null);
}
