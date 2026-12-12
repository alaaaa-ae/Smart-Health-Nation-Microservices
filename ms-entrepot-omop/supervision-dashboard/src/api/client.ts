import { getValidAccessToken, refreshTokens } from "../auth/oidc";
import {
  getDemoCollecte,
  getDemoHistorique,
  getDemoHub,
  getDemoIndicateurs,
  getDemoQualityReports,
  getDemoSources,
  getDemoStats,
} from "../data/demo/demoData";
import type { QualityReportItem, StatsResponse } from "../types/quality";
import type {
  CollecteResponse,
  HistoriqueResponse,
  HubEnvelope,
  SourceEtat,
  SourceIndicateurs,
} from "../types/supervision";

// Préfixe commun des endpoints de ms-entrepot-omop (la gateway ne réécrit pas
// les chemins). Surchargeable via VITE_API_BASE_URL ; par défaut on cible le
// préfixe servi par le service, en s'appuyant sur le proxy Vite en développement.
const API_BASE_URL = (import.meta.env.VITE_API_BASE_URL ?? "/api/v1/entrepot").replace(/\/+$/, "");
export const IS_DEMO_MODE = import.meta.env.VITE_DEMO_MODE === "true";

export class ApiError extends Error {
  status: number;

  constructor(status: number, message: string) {
    super(message);
    this.status = status;
  }
}

async function apiFetch<T>(path: string, init?: RequestInit, retrying = false): Promise<T> {
  const token = await getValidAccessToken();
  const headers = new Headers(init?.headers);
  headers.set("Accept", "application/json");
  if (token) {
    headers.set("Authorization", `Bearer ${token}`);
  }

  let response: Response;
  try {
    response = await fetch(`${API_BASE_URL}${path}`, {
      ...init,
      headers,
    });
  } catch {
    throw new ApiError(
      0,
      "Impossible de joindre le serveur de supervision (vérifiez que ms-entrepot-omop est démarré).",
    );
  }

  if (response.status === 401) {
    // One single refresh attempt (the refresh token is rotated); a second 401 means login is required.
    if (!retrying) {
      try {
        await refreshTokens();
        return apiFetch<T>(path, init, true);
      } catch {
        // refresh impossible (expired/revoked): fall through to the login request below
      }
    }
    throw new ApiError(401, "Session expirée. Veuillez vous reconnecter.");
  }
  if (response.status === 403) {
    throw new ApiError(403, "Accès réservé au super admin");
  }
  if (response.status === 503) {
    throw new ApiError(503, "Service d'authentification JWT non configuré côté serveur (503).");
  }

  if (!response.ok) {
    let detail = `Erreur HTTP ${response.status}`;
    try {
      const body = (await response.json()) as { detail?: string };
      if (body?.detail) {
        detail = body.detail;
      }
    } catch {
      // ignore non-JSON error body
    }
    throw new ApiError(response.status, detail);
  }

  return (await response.json()) as T;
}

export function fetchSources(): Promise<SourceEtat[]> {
  if (IS_DEMO_MODE) return Promise.resolve(getDemoSources());
  return apiFetch<SourceEtat[]>("/supervision/sources");
}

export function fetchIndicateurs(source?: string, code?: string): Promise<SourceIndicateurs[]> {
  if (IS_DEMO_MODE) return Promise.resolve(getDemoIndicateurs(source, code));
  const params = new URLSearchParams();
  if (source) params.set("source", source);
  if (code) params.set("code", code);
  const qs = params.toString();
  return apiFetch<SourceIndicateurs[]>(`/supervision/indicateurs${qs ? `?${qs}` : ""}`);
}

export function fetchHistorique(
  source: string,
  code: string,
  du?: string,
  au?: string,
  limite = 1000,
): Promise<HistoriqueResponse> {
  if (IS_DEMO_MODE) return Promise.resolve(getDemoHistorique(source, code, du, au, limite));
  const params = new URLSearchParams({ source, code, limite: String(limite) });
  if (du) params.set("du", du);
  if (au) params.set("au", au);
  return apiFetch<HistoriqueResponse>(`/supervision/historique?${params.toString()}`);
}

export function triggerCollecte(): Promise<CollecteResponse> {
  if (IS_DEMO_MODE) return Promise.resolve(getDemoCollecte());
  return apiFetch<CollecteResponse>("/supervision/collecte", { method: "POST" });
}

export function getQualityReports(region?: string): Promise<QualityReportItem[]> {
  if (IS_DEMO_MODE) return Promise.resolve(getDemoQualityReports(region));
  const qs = region ? `?region=${encodeURIComponent(region)}` : "";
  return apiFetch<QualityReportItem[]>(`/quality/reports${qs}`);
}

export function getStats(): Promise<StatsResponse> {
  if (IS_DEMO_MODE) return Promise.resolve(getDemoStats());
  return apiFetch<StatsResponse>("/stats");
}

export function getSupervisionHub(
  region?: string,
  du?: string,
  au?: string,
): Promise<HubEnvelope> {
  if (IS_DEMO_MODE) return Promise.resolve(getDemoHub());
  const params = new URLSearchParams();
  if (region) params.set("region", region);
  if (du) params.set("du", du);
  if (au) params.set("au", au);
  const qs = params.toString();
  return apiFetch<HubEnvelope>(`/supervision/hub${qs ? `?${qs}` : ""}`);
}
