/// <reference types="vite/client" />

interface ImportMetaEnv {
  /** Base des appels API (vide = même origine : proxy Vite en dev, API Gateway en prod). */
  readonly VITE_API_BASE_URL?: string;
  /** "true" : données simulées, sans backend ni jeton (mode démo). */
  readonly VITE_USE_MOCKS?: string;
  /** Gateway (connexion G1, jetons). Défaut : même hôte, port 8080. */
  readonly VITE_GATEWAY_URL?: string;
  /** Client de connexion G1. Défaut : recherche-ui. */
  readonly VITE_OIDC_CLIENT_ID?: string;
  /** Jeton de dev (localStorage), sans connexion G1. */
  readonly VITE_DEV_TOKEN?: string;
  /** URL de la page de choix des espaces (space-selector-ui). */
  readonly VITE_CASTING_URL?: string;
}

interface ImportMeta {
  readonly env: ImportMetaEnv;
}
