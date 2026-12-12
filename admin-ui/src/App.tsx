import { useEffect, useState } from "react";
import { CALLBACK_PATH, completeLogin, getValidAccessToken, LoginError, logout, startLogin } from "./auth/oidc";
import { AccountsPanel } from "./AccountsPanel";
import { GROUPS, ROLES, type RoleDef } from "./roles";
import brandLogo from "./assets/smart-health-nation-logo.png";

const SELECTOR_URL =
  import.meta.env.VITE_SPACE_SELECTOR_URL || `${location.protocol}//${location.hostname}:5174/`;

type Session =
  | { status: "loading" }
  | { status: "error"; message: string }
  | { status: "forbidden"; email: string | null }
  | { status: "ready"; email: string | null };

function claimsOf(token: string): Record<string, unknown> {
  try {
    const part = token.split(".")[1].replace(/-/g, "+").replace(/_/g, "/");
    const bytes = Uint8Array.from(atob(part), (c) => c.charCodeAt(0));
    return JSON.parse(new TextDecoder().decode(bytes)) as Record<string, unknown>;
  } catch {
    return {};
  }
}

/**
 * Once per page load (StrictMode runs effects twice in dev): on /auth/callback exchange the code;
 * otherwise use the token (refreshed if needed) or go to the login page. Coming from the selector,
 * the identity session is already open: the user is not asked anything again.
 */
let sessionPromise: Promise<Session | null> | null = null;

/**
 * Set on "Se déconnecter". After the identity logout the browser comes back here: instead of opening
 * the login page (whoever logged in next would land back here), it goes on to the selector's logout,
 * so the selector in this tab drops the previous user's session too and shows its login screen.
 */
const LOGGED_OUT_KEY = "g1-admin:logged-out";

function handleLogout() {
  sessionStorage.setItem(LOGGED_OUT_KEY, "1");
  void logout();
}


async function resolveSession(): Promise<Session | null> {
  if (location.pathname === CALLBACK_PATH) {
    await completeLogin(location.search);
    history.replaceState(null, "", "/");
    sessionStorage.removeItem(LOGGED_OUT_KEY);
  }
  const token = await getValidAccessToken();
  if (sessionStorage.getItem(LOGGED_OUT_KEY)) {
    sessionStorage.removeItem(LOGGED_OUT_KEY);
    const selector = new URL(SELECTOR_URL);
    selector.search = "logout=1";
    location.replace(selector.href);
    return null; // leaving the page
  }
  if (!token) {
    await startLogin();
    return null; // leaving the page
  }
  const claims = claimsOf(token);
  const roles = Array.isArray(claims.roles) ? claims.roles : [claims.roles];
  const email = typeof claims.email === "string" ? claims.email : null;
  return roles.includes("SUPER_ADMIN") ? { status: "ready", email } : { status: "forbidden", email };
}

export default function App() {
  const [session, setSession] = useState<Session>({ status: "loading" });
  const [role, setRole] = useState<RoleDef>(ROLES[0]);

  useEffect(() => {
    let active = true;
    sessionPromise ??= resolveSession();
    sessionPromise
      .then((result) => {
        if (active && result) setSession(result);
      })
      .catch((error: unknown) => {
        sessionPromise = null;
        if (active) {
          setSession({ status: "error", message: error instanceof LoginError ? error.message : "La connexion a échoué." });
        }
      });
    return () => {
      active = false;
    };
  }, []);

  return (
    <div className="app">
      <header className="topbar">
        <div className="brand">
          <img src={brandLogo} alt="Smart Health Nation" />
          <div>
            <strong>Gestion des comptes</strong>
            <span>Plateforme hospitalière nationale · Maroc 2030</span>
          </div>
        </div>
        <div className="topbar-actions">
          <a className="link-button" href={SELECTOR_URL}>
            ← Choix de l’espace
          </a>
          {(session.status === "ready" || session.status === "forbidden") && (
            <>
              {session.email && <span className="user-email">{session.email}</span>}
              <button type="button" className="button button-secondary logout-action" onClick={handleLogout}>
                Se déconnecter
              </button>
            </>
          )}
        </div>
      </header>

      {session.status === "loading" && <p className="status-message">Connexion en cours…</p>}

      {session.status === "error" && (
        <div className="notice notice-error" role="alert">
          <h2>Connexion impossible</h2>
          <p>{session.message}</p>
          <button type="button" className="button" onClick={() => void startLogin()}>
            Se reconnecter
          </button>
        </div>
      )}

      {session.status === "forbidden" && (
        <div className="notice notice-error" role="alert">
          <h2>Accès réservé</h2>
          <p>La gestion des comptes est réservée aux super administrateurs.</p>
          <p>Vos espaces sont accessibles depuis le choix de l’espace.</p>
          <a className="button" href={SELECTOR_URL}>Aller au choix de l’espace</a>
        </div>
      )}


      {session.status === "ready" && (
        <div className="layout">
          <nav className="sidebar" aria-label="Types de comptes">
            {GROUPS.map((group) => (
              <div className="sidebar-group" key={group}>
                <p className="sidebar-title">{group}</p>
                {ROLES.filter((r) => r.group === group).map((r) => (
                  <button
                    type="button"
                    key={r.role}
                    className={`sidebar-item${r.role === role.role ? " is-active" : ""}`}
                    aria-current={r.role === role.role ? "page" : undefined}
                    onClick={() => setRole(r)}
                  >
                    {r.label}
                  </button>
                ))}
              </div>
            ))}
          </nav>
          <main className="content">
            <AccountsPanel key={role.role} role={role} />
          </main>
        </div>
      )}
    </div>
  );
}
