/// <reference types="vite/client" />

interface ImportMetaEnv {
  /** Public URL of the api-gateway. Setting it turns the OIDC sign-in on. */
  readonly VITE_OIDC_AUTHORITY?: string;
  /** Public OIDC client registered with G1. Default: mdp-portal. */
  readonly VITE_OIDC_CLIENT_ID?: string;
  /** Default: openid profile. */
  readonly VITE_OIDC_SCOPE?: string;
}

interface ImportMeta {
  readonly env: ImportMetaEnv;
}
