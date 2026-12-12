import { useEffect, useState, type ReactNode } from "react";
import { CALLBACK_PATH, completeLogin, getValidAccessToken, LoginError, startLogin } from "./oidc";

/** Page demandée avant la connexion, pour y revenir après /auth/callback. */
const RETURN_KEY = "oidc_return_to";

/** Mode démo ou jeton de dev : pas de connexion G1. */
const SKIP_LOGIN =
  import.meta.env.VITE_USE_MOCKS === "true" || (import.meta.env.DEV && !!import.meta.env.VITE_DEV_TOKEN);

type GateState = "checking" | "ready" | { error: string };

/**
 * Connexion G1 (client recherche-ui) avant d'afficher l'application :
 * - sur /auth/callback : échange le code contre les jetons, puis revient à la page demandée ;
 * - sinon : jeton valide (rafraîchi si besoin) ou redirection vers la page de connexion G1.
 * Venant du sélecteur d'espaces, la session G1 est déjà ouverte : ni CIN ni code redemandés.
 * Une seule exécution par chargement de page (StrictMode monte les effets deux fois en dev).
 */
let session: Promise<"ready" | "redirecting"> | null = null;

async function resolveSession(): Promise<"ready" | "redirecting"> {
  if (location.pathname === CALLBACK_PATH) {
    await completeLogin(location.search);
    const target = sessionStorage.getItem(RETURN_KEY) || "/";
    sessionStorage.removeItem(RETURN_KEY);
    history.replaceState(null, "", target);
    return "ready";
  }
  if (await getValidAccessToken()) return "ready";
  sessionStorage.setItem(RETURN_KEY, location.pathname + location.search);
  await startLogin();
  return "redirecting";
}

export default function AuthGate({ children }: { children: ReactNode }) {
  const [state, setState] = useState<GateState>(SKIP_LOGIN ? "ready" : "checking");

  useEffect(() => {
    if (SKIP_LOGIN) return;
    let active = true;
    session ??= resolveSession();
    session
      .then((result) => {
        if (active && result === "ready") setState("ready");
      })
      .catch((error: unknown) => {
        session = null;
        if (active) {
          setState({ error: error instanceof LoginError ? error.message : "La connexion a échoué." });
        }
      });
    return () => {
      active = false;
    };
  }, []);

  if (state === "ready") return <>{children}</>;
  if (state === "checking") {
    return (
      <div className="page-section" role="status">
        <p>Connexion en cours…</p>
      </div>
    );
  }
  return (
    <div className="page-section">
      <div className="notice notice-error" role="alert">
        <h2>Connexion impossible</h2>
        <p>{state.error}</p>
        <button type="button" onClick={() => void startLogin()}>
          Se reconnecter
        </button>
      </div>
    </div>
  );
}
