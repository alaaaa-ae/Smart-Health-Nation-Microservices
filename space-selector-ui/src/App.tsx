import { useEffect, useRef, useState } from "react";
import { decodeToken, getToken, USE_MOCK_TOKEN } from "./auth/token";
import {
  accessTokenExpiresAt,
  CALLBACK_PATH,
  completeLogin,
  getValidAccessToken,
  LoginError,
  logout,
  refreshTokens,
  startLogin,
} from "./auth/oidc";
import { ROLE_TO_SPACE } from "./auth/roleSpaces";
import { getPartnerSpaces, type PartnerSpace } from "./auth/partnerSpaces";
import {
  getRecentActivities,
  MOCK_WORKSPACE_CONTENT,
} from "./data/mockWorkspace";
import type { AccessibleSpace } from "./types/auth";
import brandLogo from "./assets/smart-health-nation-logo.png";

const LAST_SPACE_KEY = "shn-last-space";
const THEME_KEY = "shn-theme";
type Theme = "light" | "dark";
type Popover = "account" | "notifications" | null;

type UserProfile = {
  name: string | null;
  email: string | null;
  salutation: string | null;
};

type PageState =
  | { status: "loading" }
  | { status: "error"; message?: string }
  | { status: "unauthorized"; profile: UserProfile; partners: PartnerSpace[] }
  | { status: "ready"; spaces: AccessibleSpace[]; profile: UserProfile; partners: PartnerSpace[] };

function getAccessibleSpaces(roles: string[]): AccessibleSpace[] {
  const spacesByPath = new Map<string, AccessibleSpace>();

  for (const role of roles) {
    const space = ROLE_TO_SPACE[role];
    if (space) {
      spacesByPath.set(space.path, space);
    }
  }

  return [...spacesByPath.values()];
}

/** Page state for an access token: the spaces its roles open, or "unauthorized" when none. */
function stateFromToken(token: string): PageState {
  try {
    const { claims, roles } = decodeToken(token);
    const profile: UserProfile = {
      name: typeof claims.name === "string" ? claims.name : null,
      email: typeof claims.email === "string" ? claims.email : null,
      salutation:
        typeof claims.title === "string"
          ? claims.title
          : typeof claims.civility === "string"
            ? claims.civility
            : null,
    };
    const spaces = getAccessibleSpaces(roles);
    const partners = getPartnerSpaces(roles);
    return spaces.length > 0
      ? { status: "ready", spaces, profile, partners }
      : { status: "unauthorized", profile, partners };
  } catch {
    return { status: "error" };
  }
}

/** Back from the login page (/auth/callback): exchange the code; otherwise reuse (or refresh) the session. */
async function resolveSession(): Promise<PageState> {
  // "/?logout=1": another G1 app (admin-ui) was logged out in this tab; end this app's session too,
  // so the selector does not keep showing the previous user. Plain "/" is unchanged.
  if (location.pathname === "/" && new URLSearchParams(location.search).get("logout") === "1") {
    history.replaceState(null, "", "/");
    if (getToken()) {
      await logout(); // leaves the page, back here logged out
      return { status: "loading" };
    }
  }
  if (location.pathname === CALLBACK_PATH) {
    try {
      await completeLogin(location.search);
    } catch (error) {
      return {
        status: "error",
        message: error instanceof LoginError ? error.message : undefined,
      };
    } finally {
      history.replaceState(null, "", "/"); // never keep the code in the address bar
    }
  }
  const token = (await getValidAccessToken()) ?? (USE_MOCK_TOKEN ? getToken() : null);
  return token ? stateFromToken(token) : { status: "error" };
}

// Resolved once per page load (React StrictMode runs effects twice in dev; a code works only once).
let initialSession: Promise<PageState> | null = null;

function getInitialTheme(): Theme {
  const savedTheme = window.localStorage.getItem(THEME_KEY);
  if (savedTheme === "light" || savedTheme === "dark") {
    return savedTheme;
  }
  return window.matchMedia("(prefers-color-scheme: dark)").matches
    ? "dark"
    : "light";
}

function getLastUsedSpace(): string | null {
  const storedPath = window.localStorage.getItem(LAST_SPACE_KEY);
  return Object.values(ROLE_TO_SPACE).some((space) => space.path === storedPath)
    ? storedPath
    : null;
}

function normalizeSalutation(value: string | null): string | null {
  if (!value) {
    return null;
  }

  const normalized = value.trim().toLowerCase().replace(/\./g, "");
  if (["dr", "doctor"].includes(normalized)) {
    return "Dr.";
  }
  if (["pr", "prof", "professeur"].includes(normalized)) {
    return "Pr.";
  }
  if (["m", "mr", "monsieur"].includes(normalized)) {
    return "M.";
  }
  if (["mme", "madame", "mrs", "ms"].includes(normalized)) {
    return "Mme";
  }
  return null;
}

function getGreeting(name: string | null, salutation: string | null): string {
  const nameSalutation =
    name?.match(/^(Dr\.?|Pr\.?|M\.?|Mr\.?|Monsieur|Mme\.?|Madame)\s+/i)?.[1] ??
    null;
  const greetingSalutation =
    normalizeSalutation(salutation) ?? normalizeSalutation(nameSalutation);
  const cleanName = name
    ?.replace(/^(Dr\.?|Pr\.?|M\.?|Mr\.?|Monsieur|Mme\.?|Madame)\s+/i, "")
    .trim();
  const nameParts = cleanName?.split(/\s+/).filter(Boolean) ?? [];
  const surname = nameParts.slice(-2).join(" ");
  return surname
    ? `Bonjour ${greetingSalutation ? `${greetingSalutation} ` : ""}${surname}, où travaillez-vous aujourd’hui ?`
    : "Bonjour, où travaillez-vous aujourd’hui ?";
}

function SpaceIcon({ path }: { path: string }) {
  if (path === "/admin") {
    return (
      <svg viewBox="0 0 24 24" fill="none" aria-hidden="true">
        <path d="M12 3 4 6v5c0 5 3.4 8.5 8 10 4.6-1.5 8-5 8-10V6z" />
        <circle cx="12" cy="10" r="2.5" />
        <path d="M8 16.5a4.5 4.5 0 0 1 8 0" />
      </svg>
    );
  }
  return path === "/chercheur" ? (
    <svg viewBox="0 0 24 24" fill="none" aria-hidden="true">
      <path d="M9 3h4m-2 0v5l5 5a4 4 0 0 1-3 7H7a3 3 0 0 1-2-5l5-5V8" />
      <path d="M8 16h8M15 5l3 3m-2-5 3 3" />
    </svg>
  ) : (
    <svg viewBox="0 0 24 24" fill="none" aria-hidden="true">
      <circle cx="9" cy="8" r="3" />
      <path d="M3 20v-1a6 6 0 0 1 12 0v1M16 5a3 3 0 0 1 0 6m2 3a5 5 0 0 1 3 5v1" />
    </svg>
  );
}

/**
 * Where the Chercheur / Comité spaces live: G3's recherche-ui. Reached by a plain link (no token
 * passed): recherche-ui logs in with its own client, and the open identity session spares the code.
 */
function rechercheUiUrl(): string {
  const fallback = import.meta.env.DEV ? `${location.protocol}//${location.hostname}:5177` : "http://172.16.1.223:5177";
  try {
    const url = new URL(import.meta.env.VITE_RECHERCHE_UI_URL?.trim() || fallback);
    return url.protocol === "http:" || url.protocol === "https:" ? url.href : fallback;
  } catch {
    return fallback;
  }
}

/** G1 admin-ui (account management, SUPER_ADMIN). Plain link: it logs in with its own client (g1-admin). */
function g1AdminUrl(): string {
  const fallback = import.meta.env.DEV ? `${location.protocol}//${location.hostname}:5178` : "http://172.16.1.221:5178";
  try {
    const url = new URL(import.meta.env.VITE_G1_ADMIN_URL?.trim() || fallback);
    return url.protocol === "http:" || url.protocol === "https:" ? url.href : fallback;
  } catch {
    return fallback;
  }
}

const SHORTCUTS: Record<string, string> = { "/chercheur": "1", "/comite": "2", "/inspecteur-amo": "3", "/admin": "4" };

function destinationEspace(path: string) {
  if (path === "/chercheur" || path === "/comite") return new URL(path, rechercheUiUrl());
  if (path === "/admin") return new URL("/", g1AdminUrl());
  return path === "/inspecteur-amo"
    ? new URL(path, import.meta.env.VITE_G1_PORTAL_URL ||
        (import.meta.env.DEV ? `${location.protocol}//${location.hostname}:5173` : location.origin))
    : new URL(path, location.origin);
}

function ouvrirInspecteur(destination: URL) {
  if (destination.origin === location.origin) {
    location.assign(destination.href);
    return;
  }
  const portail = window.open(destination.href, "_blank");
  if (!portail) return;
  // The portal asks for the session when it opens, then again before its access token expires (or on
  // a 401): it never holds a refresh token. Each answer is a valid token, renewed here first if needed.
  // Only for the window opened above, on its origin, while it is open.
  const recevoir = async (event: MessageEvent) => {
    if (event.source !== portail || event.origin !== destination.origin || event.data !== "amo:session-demandee") return;
    const jeton = (await getValidAccessToken()) ?? (USE_MOCK_TOKEN ? getToken() : null);
    if (portail.closed) return;
    portail.postMessage(jeton ? { type: "amo:session", jeton } : { type: "amo:session-absente" }, destination.origin);
  };
  window.addEventListener("message", recevoir);
  // "Se déconnecter" in that portal tab: log out here (this tab holds the id_token), which ends the
  // user's sessions on every frontend. Only from the window opened above, on its origin.
  const deconnexion = (event: MessageEvent) => {
    if (event.source !== portail || event.origin !== destination.origin || event.data !== "amo:deconnexion") return;
    window.removeEventListener("message", deconnexion);
    void logout();
  };
  window.addEventListener("message", deconnexion);
  const nettoyage = window.setInterval(() => {
    if (!portail.closed) return;
    window.removeEventListener("message", recevoir);
    window.removeEventListener("message", deconnexion);
    window.clearInterval(nettoyage);
  }, 30_000);
}

/**
 * Other groups' frontends: plain links, nothing else. No token, no postMessage, no opener
 * (rel="noopener noreferrer"): each frontend logs in on its own with its own client.
 */
function PartnerSpaces({ partners }: { partners: PartnerSpace[] }) {
  return (
    <section className="partner-section" aria-labelledby="partner-heading">
      <h2 id="partner-heading" className="partner-heading">
        Vos autres plateformes
      </h2>
      <p className="partner-intro">
        Ces services sont gérés par les autres équipes de la plateforme et s’ouvrent dans un nouvel onglet.
      </p>
      <div className="space-grid partner-grid">
        {partners.map((partner) => (
          <a
            className="space-card space-card-slate partner-card"
            key={partner.url}
            href={partner.url}
            target="_blank"
            rel="noopener noreferrer"
          >
            <p className="space-category">{partner.category}</p>
            <h3 className="space-title">{partner.title}</h3>
            <p className="space-description">{partner.description}</p>
            <span className="space-action">
              Ouvrir
              <span aria-hidden="true">↗</span>
            </span>
          </a>
        ))}
      </div>
    </section>
  );
}

export default function App() {
  const [pageState, setPageState] = useState<PageState>({ status: "loading" });
  const [activePopover, setActivePopover] = useState<Popover>(null);
  const [accountMessage, setAccountMessage] = useState<string | null>(null);
  const [theme, setTheme] = useState<Theme>(getInitialTheme);
  const [lastUsedPath, setLastUsedPath] = useState<string | null>(
    getLastUsedSpace,
  );
  const [unreadNotifications, setUnreadNotifications] = useState(2);
  const headerControlsRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    let active = true;
    initialSession ??= resolveSession();
    void initialSession.then((state) => {
      if (active) setPageState(state);
    });
    return () => {
      active = false;
    };
  }, []);

  // Renew the access token a minute before it expires (the refresh token is rotated each time); the
  // new token may carry other roles, so the spaces are recomputed. No expiry = mock token.
  useEffect(() => {
    if (pageState.status !== "ready" && pageState.status !== "unauthorized") {
      return;
    }
    const expiresAt = accessTokenExpiresAt();
    if (!expiresAt) {
      return;
    }
    const timer = window.setTimeout(async () => {
      try {
        await refreshTokens();
        const token = getToken();
        setPageState(token ? stateFromToken(token) : { status: "error" });
      } catch {
        setPageState({
          status: "error",
          message: "Votre session a expiré. Veuillez vous reconnecter.",
        });
      }
    }, Math.max(expiresAt - Date.now() - 60_000, 5_000));
    return () => window.clearTimeout(timer);
  }, [pageState]);

  useEffect(() => {
    document.documentElement.dataset.theme = theme;
    window.localStorage.setItem(THEME_KEY, theme);
  }, [theme]);

  useEffect(() => {
    if (!activePopover) {
      return;
    }

    function handlePointerDown(event: PointerEvent) {
      if (
        event.target instanceof Node &&
        !headerControlsRef.current?.contains(event.target)
      ) {
        setActivePopover(null);
        setAccountMessage(null);
      }
    }

    function handleKeyDown(event: KeyboardEvent) {
      if (event.key === "Escape") {
        setActivePopover(null);
        setAccountMessage(null);
      }
    }

    document.addEventListener("pointerdown", handlePointerDown);
    document.addEventListener("keydown", handleKeyDown);
    return () => {
      document.removeEventListener("pointerdown", handlePointerDown);
      document.removeEventListener("keydown", handleKeyDown);
    };
  }, [activePopover]);

  useEffect(() => {
    if (pageState.status !== "ready") {
      return;
    }
    const accessibleSpaces = pageState.spaces;

    function handleShortcut(event: KeyboardEvent) {
      if (
        event.altKey ||
        event.ctrlKey ||
        event.metaKey ||
        event.shiftKey ||
        (event.target instanceof HTMLElement &&
          (event.target.isContentEditable ||
            event.target.closest("input, textarea, select")))
      ) {
        return;
      }

      const targetPath =
        event.key === "1"
          ? "/chercheur"
          : event.key === "2"
            ? "/comite"
            : event.key === "3"
              ? "/inspecteur-amo"
              : event.key === "4" ? "/admin" : null;
      const destination = accessibleSpaces.find(
        (space) => space.path === targetPath,
      );
      if (destination) {
        event.preventDefault();
        rememberSpace(destination.path);
        if (destination.path === "/inspecteur-amo") ouvrirInspecteur(destinationEspace(destination.path));
        else window.location.assign(destinationEspace(destination.path).href);
      }
    }

    window.addEventListener("keydown", handleShortcut);
    return () => window.removeEventListener("keydown", handleShortcut);
  }, [pageState]);

  const profile =
    pageState.status === "ready" || pageState.status === "unauthorized"
      ? pageState.profile
      : null;
  const displayName =
    profile?.name ?? profile?.email ?? "Utilisateur connecté";
  const initials = profile?.name
    ? profile.name
        .replace(/^(dr\.?|pr\.?)\s+/i, "")
        .split(/\s+/)
        .slice(0, 2)
        .map((part) => part.charAt(0))
        .join("")
        .toUpperCase()
    : profile?.email?.charAt(0).toUpperCase() ?? "U";
  const recentActivities =
    pageState.status === "ready"
      ? getRecentActivities(pageState.spaces)
      : [];

  function rememberSpace(path: string) {
    window.localStorage.setItem(LAST_SPACE_KEY, path);
    setLastUsedPath(path);
  }

  function togglePopover(popover: Exclude<Popover, null>) {
    setAccountMessage(null);
    setActivePopover((current) => (current === popover ? null : popover));
  }

  function handleLogin() {
    setPageState({ status: "loading" });
    void startLogin(); // leaves the page for the identity login page
  }

  function handleLogout() {
    setActivePopover(null);
    setPageState({ status: "loading" });
    void logout(); // revokes the session, then back to this page logged out
  }

  return (
    <main className="portal-page">
      <header className="topbar">
        <div className="topbar-content">
          <div className="header-brand">
            <img
              className="brand-logo"
              src={brandLogo}
              alt="Maroc Smart Health Nation"
            />
            <div className="brand-copy">
              <span>Plateforme hospitalière nationale · Maroc 2030</span>
            </div>
          </div>

          <div className="header-controls" ref={headerControlsRef}>
            <button
              className="icon-button"
              type="button"
              aria-label={`Passer au thème ${theme === "light" ? "sombre" : "clair"}`}
              title={`Thème ${theme === "light" ? "sombre" : "clair"}`}
              onClick={() =>
                setTheme((current) => (current === "light" ? "dark" : "light"))
              }
            >
              {theme === "light" ? (
                <svg viewBox="0 0 24 24" aria-hidden="true">
                  <path d="M20.2 15.1A8.3 8.3 0 0 1 8.9 3.8 8.5 8.5 0 1 0 20.2 15.1Z" />
                </svg>
              ) : (
                <svg viewBox="0 0 24 24" aria-hidden="true">
                  <circle cx="12" cy="12" r="4" />
                  <path d="M12 2v2m0 16v2M4.93 4.93l1.42 1.42m11.3 11.3 1.42 1.42M2 12h2m16 0h2M4.93 19.07l1.42-1.42m11.3-11.3 1.42-1.42" />
                </svg>
              )}
            </button>

            <div className="popover-anchor">
              <button
                className="icon-button notification-trigger"
                type="button"
                aria-label={`Notifications : ${unreadNotifications} non lues`}
                aria-expanded={activePopover === "notifications"}
                aria-controls="notifications-panel"
                onClick={() => togglePopover("notifications")}
              >
                <svg viewBox="0 0 24 24" aria-hidden="true">
                  <path d="M18 9a6 6 0 0 0-12 0c0 7-3 7-3 9h18c0-2-3-2-3-9m-8 12h4" />
                </svg>
                {unreadNotifications > 0 && (
                  <span className="notification-count" aria-hidden="true">
                    {unreadNotifications}
                  </span>
                )}
              </button>
              {activePopover === "notifications" && (
                <section
                  className="popover-panel notification-panel"
                  id="notifications-panel"
                  aria-label="Notifications"
                >
                  <div className="popover-heading">
                    <h2>Notifications</h2>
                    <span>{unreadNotifications} non lues</span>
                  </div>
                  <ul className="notification-list">
                    <li>
                      <strong>Un dossier attend votre évaluation</strong>
                      <span>Comité de recherche · Aujourd’hui</span>
                    </li>
                    <li>
                      <strong>Votre étude a été mise à jour</strong>
                      <span>Espace Chercheur · Hier</span>
                    </li>
                  </ul>
                  <button
                    className="popover-action"
                    type="button"
                    disabled={unreadNotifications === 0}
                    onClick={() => setUnreadNotifications(0)}
                  >
                    Tout marquer comme lu
                  </button>
                </section>
              )}
            </div>

            <div className="popover-anchor">
              <button
                className="profile-trigger"
                type="button"
                aria-label={`Menu du compte : ${displayName}`}
                aria-expanded={activePopover === "account"}
                aria-controls="account-panel"
                onClick={() => togglePopover("account")}
              >
                <span className="profile-avatar" aria-hidden="true">
                  {initials}
                </span>
                <span className="profile-copy">
                  <span className="profile-name">{displayName}</span>
                  {profile?.email && (
                    <span className="profile-caption">{profile.email}</span>
                  )}
                </span>
                <svg
                  className="profile-chevron"
                  viewBox="0 0 20 20"
                  aria-hidden="true"
                >
                  <path d="m5 7.5 5 5 5-5" />
                </svg>
              </button>
              {activePopover === "account" && (
                <div
                  className="popover-panel account-panel"
                  id="account-panel"
                  role="region"
                  aria-label="Menu du compte"
                >
                  <div className="account-summary">
                    <span className="profile-avatar" aria-hidden="true">
                      {initials}
                    </span>
                    <span>
                      <strong>{displayName}</strong>
                      {profile?.email && <small>{profile.email}</small>}
                    </span>
                  </div>
                  <div className="account-actions" aria-label="Options du compte">
                    <button
                      type="button"
                      onClick={() =>
                        setAccountMessage(
                          "Les informations du profil sont associées à votre compte.",
                        )
                      }
                    >
                      Profil
                    </button>
                    <button
                      type="button"
                      onClick={() =>
                        setAccountMessage(
                          "Les coordonnées d’aide restent à configurer.",
                        )
                      }
                    >
                      Aide
                    </button>
                    {accountMessage && (
                      <p className="account-message" role="status">
                        {accountMessage}
                      </p>
                    )}
                    <button
                      className="logout-action"
                      type="button"
                      onClick={handleLogout}
                    >
                      Se déconnecter
                    </button>
                  </div>
                </div>
              )}
            </div>
          </div>
        </div>
      </header>

      <section className="welcome-banner" aria-labelledby="page-title">
        <div className="welcome-pattern" aria-hidden="true">
          <svg viewBox="0 0 840 720" preserveAspectRatio="xMidYMid slice">
            <defs>
              <pattern
                id="welcome-hexagons"
                width="84"
                height="72"
                patternUnits="userSpaceOnUse"
              >
                <path d="M21 2 38 11V29L21 38 4 29V11Z M63 38 80 47V65L63 74 46 65V47Z" />
              </pattern>
            </defs>
            <rect width="100%" height="100%" fill="url(#welcome-hexagons)" />
          </svg>
        </div>
        <h1 id="page-title">
          {getGreeting(profile?.name ?? null, profile?.salutation ?? null)}
        </h1>
        <p className="welcome-description">
          Sélectionnez l’espace auquel vous souhaitez accéder.
        </p>
      </section>

      <section className="spaces-section" aria-label="Espaces disponibles">
        {pageState.status === "loading" && (
          <p className="status-message" role="status">
            Chargement de vos accès…
          </p>
        )}

        {pageState.status === "error" && (
          <div className="notice notice-error" role="alert">
            <h2>Connexion requise</h2>
            <p>
              {pageState.message ??
                "Connectez-vous avec votre numéro de CIN pour accéder à vos espaces."}
            </p>
            <button className="login-action" type="button" onClick={handleLogin}>
              Se connecter
            </button>
          </div>
        )}

        {pageState.status === "unauthorized" && pageState.partners.length === 0 && (
          <div className="notice notice-empty" role="status">
            <h2>Accès non autorisé</h2>
            <p>Aucun espace n’est associé à votre compte.</p>
          </div>
        )}

        {pageState.status === "unauthorized" && pageState.partners.length > 0 && (
          <PartnerSpaces partners={pageState.partners} />
        )}

        {pageState.status === "ready" && (
          <>
            <div className="space-grid">
              {pageState.spaces.map((space) => {
                const content = MOCK_WORKSPACE_CONTENT[space.path] ?? {
                  description: "Consultez les FSE signalées et enregistrez vos décisions de contrôle.",
                  metrics: [],
                };
                const isLastUsed = lastUsedPath === space.path;
                const shortcut = SHORTCUTS[space.path] ?? "3";
                const destination = destinationEspace(space.path);

                return (
                  <a
                    className={`space-card space-card-${space.accent}`}
                    key={space.path}
                    href={destination.href}
                    aria-keyshortcuts={shortcut}
                    onClick={(event) => {
                      rememberSpace(space.path);
                      if (space.path === "/inspecteur-amo") {
                        event.preventDefault();
                        ouvrirInspecteur(destination);
                      }
                    }}
                  >
                    <div className="space-card-top">
                      <span className="space-icon">
                        <SpaceIcon path={space.path} />
                      </span>
                      {isLastUsed && (
                        <span className="last-used-badge">
                          Dernier utilisé
                        </span>
                      )}
                    </div>

                    <p className="space-category">
                      {space.category}
                      <span className="shortcut-key" aria-hidden="true">
                        {shortcut}
                      </span>
                    </p>
                    <h2 className="space-title">{space.title}</h2>
                    <p className="space-description">{content.description}</p>
                    <div
                      className="space-metrics"
                      aria-label={`Indicateurs pour ${space.title}`}
                    >
                      {content.metrics.map((metric) => (
                        <div className="space-metric" key={metric.label}>
                          <strong>
                            {new Intl.NumberFormat("fr-MA").format(
                              metric.value,
                            )}
                          </strong>
                          <span>{metric.label}</span>
                        </div>
                      ))}
                    </div>
                    <span className="space-action">
                      Accéder à l’espace
                      <span aria-hidden="true">→</span>
                    </span>
                    <span className="sr-only">
                      Raccourci clavier : touche {shortcut}
                    </span>
                  </a>
                );
              })}
            </div>

            {recentActivities.length > 0 && (
            <section
              className="recent-section"
              aria-labelledby="recent-heading"
            >
              <div className="section-heading">
                <span className="recent-heading-icon" aria-hidden="true">
                  <svg viewBox="0 0 24 24" fill="none">
                    <path d="M4 5h16v15H4zM8 3v4m8-4v4M4 9h16" />
                    <path d="m8 14 2 2 5-5" />
                  </svg>
                </span>
                <div>
                  <span className="section-eyebrow">Activité récente</span>
                  <h2 id="recent-heading">Reprendre où vous en étiez</h2>
                  <p>Retrouvez vos derniers dossiers en un clic.</p>
                </div>
              </div>
              <ul className="recent-list">
                {recentActivities.map((activity) => {
                  const activitySpace =
                    ROLE_TO_SPACE[
                      activity.path === "/chercheur"
                        ? "CHERCHEUR"
                        : "COMITE_RECHERCHE"
                    ];

                  return (
                    <li key={`${activity.path}-${activity.title}`}>
                      <a
                        className={`recent-item recent-item-${activitySpace.accent}`}
                        href={destinationEspace(activity.path).href}
                        onClick={() => rememberSpace(activity.path)}
                      >
                        <span className="recent-item-icon" aria-hidden="true">
                          <SpaceIcon path={activity.path} />
                        </span>
                        <span className="recent-copy">
                          <span className="recent-space-label">
                            {activitySpace.title}
                          </span>
                          <strong>{activity.title}</strong>
                        </span>
                        <time className="recent-time" dateTime={activity.date}>
                          <svg viewBox="0 0 16 16" aria-hidden="true">
                            <path d="M3 4h10v10H3zM5 2v4m6-4v4M3 7h10" />
                          </svg>
                          {new Intl.DateTimeFormat("fr-MA", {
                            day: "numeric",
                            month: "short",
                            year: "numeric",
                          }).format(new Date(activity.date))}
                        </time>
                      </a>
                    </li>
                  );
                })}
              </ul>
            </section>
            )}

            {pageState.partners.length > 0 && (
              <PartnerSpaces partners={pageState.partners} />
            )}
          </>
        )}
      </section>
    </main>
  );
}
