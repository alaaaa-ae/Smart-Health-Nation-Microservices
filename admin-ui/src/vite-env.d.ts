/// <reference types="vite/client" />

interface ImportMetaEnv {
  /** Public URL of the platform (api-gateway): login, tokens and the account API. Default: same host, port 8080. */
  readonly VITE_GATEWAY_URL?: string;
  /** Login client in ms-identite-ins. Default: g1-admin. */
  readonly VITE_OIDC_CLIENT_ID?: string;
  /** space-selector-ui, for the "back to the selector" link. Default: same host, port 5174. */
  readonly VITE_SPACE_SELECTOR_URL?: string;
}

interface ImportMeta {
  readonly env: ImportMetaEnv;
}
