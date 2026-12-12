/**
 * Résolution de l'état d'authentification au chargement de la page.
 *
 * - Mode démonstration : accès direct, la connexion est sautée.
 * - Retour du fournisseur d'identité (`/auth/callback`) : échange du code ; toute erreur (paramètre
 *   `error` dans l'URL, `state` invalide, échec de l'échange) donne un écran d'erreur **sans
 *   redirection automatique** (garde-fou anti-boucle).
 * - Aucune session valide hors callback : redirection automatique vers la page de connexion
 *   (aucun écran « Se connecter »).
 */
import { IS_DEMO_MODE } from "../api/client";
import {
  CALLBACK_PATH,
  completeLogin,
  getValidAccessToken,
  LoginError,
  startLogin,
} from "./oidc";
import { hasSuperAdminRole } from "./roles";

export type PageState =
  | { status: "loading" }
  | { status: "redirecting" }
  | { status: "error"; message?: string }
  | { status: "unauthorized" }
  | { status: "ready" };

export async function resolveSession(): Promise<PageState> {
  if (IS_DEMO_MODE) return { status: "ready" };

  if (location.pathname === CALLBACK_PATH) {
    try {
      await completeLogin(location.search);
    } catch (error) {
      // On ne relance jamais la connexion automatiquement ici : ce serait une boucle.
      return {
        status: "error",
        message: error instanceof LoginError ? error.message : undefined,
      };
    } finally {
      history.replaceState(null, "", "/"); // jamais de code dans la barre d'adresse
    }
  }

  const token = await getValidAccessToken();
  if (token) {
    return hasSuperAdminRole(token) ? { status: "ready" } : { status: "unauthorized" };
  }

  // Aucune session valide : redirection automatique vers la connexion.
  try {
    await startLogin();
    return { status: "redirecting" };
  } catch {
    return { status: "error", message: "Le service de connexion est injoignable." };
  }
}
