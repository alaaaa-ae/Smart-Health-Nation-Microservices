/// <reference types="vite/client" />

interface ImportMetaEnv {
  /** Public URL of the platform (api-gateway). Default: same host as the page, port 8080. */
  readonly VITE_GATEWAY_URL?: string;
  /** OAuth2 client of the G1 frontends in ms-identite-ins. Default: g1-portal. */
  readonly VITE_OIDC_CLIENT_ID?: string;
  /** URL of g1-portal-ui (Inspecteur AMO space). */
  readonly VITE_G1_PORTAL_URL?: string;
  /** G3 recherche-ui, where the Chercheur / Comité tiles go (plain link). Default: .223:5177 (dev: same host, 5177). */
  readonly VITE_RECHERCHE_UI_URL?: string;
  /** G1 admin-ui, where the SUPER_ADMIN "Gestion des comptes" tile goes (plain link). Default: .221:5178 (dev: same host, 5178). */
  readonly VITE_G1_ADMIN_URL?: string;
  /** Other groups' frontends (plain links on the selector). Defaults: the shared deployment plan. */
  readonly VITE_PHARMACY_SENTINEL_URL?: string;
  readonly VITE_SUPERVISION_URL?: string;
  readonly VITE_MACERT_SOC_URL?: string;
  readonly VITE_MDP_PORTAL_URL?: string;
  readonly VITE_G5_PORTAL_URL?: string;
  /** "true": use a fake token instead of logging in (dev server only, design work). */
  readonly VITE_USE_MOCK_TOKEN?: string;
}

interface ImportMeta {
  readonly env: ImportMetaEnv;
}
