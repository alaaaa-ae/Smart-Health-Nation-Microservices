# space-selector-ui

Home page of the G1 portals. The user logs in once (CIN + one-time code on the ms-identite-ins login page), then sees one tile per space their roles open (`src/auth/roleSpaces.ts`).

## Run

```bash
npm install
npm run dev        # http://localhost:5174 (fixed: it is the login return URL registered in ms-identite-ins)
npm run build      # static files in dist/
```

Needs the api-gateway (`:8080`) and ms-identite-ins (dev profile, or `G1_PORTAL_REDIRECT_URIS` set) running.

To work on the design without the backend: `VITE_USE_MOCK_TOKEN=true npm run dev` (fake token with the roles CHERCHEUR and COMITE_RECHERCHE; dev server only).

## Configuration (`.env` / `.env.local`, read at build time)

| Variable | Default | |
|---|---|---|
| `VITE_GATEWAY_URL` | same host as the page, port `8080` | Public URL of the platform (api-gateway) |
| `VITE_OIDC_CLIENT_ID` | `g1-portal` | Login client in ms-identite-ins |
| `VITE_G1_PORTAL_URL` | dev: same host, port `5173` | g1-portal-ui (Inspecteur AMO space) |
| `VITE_G1_ADMIN_URL` | `http://172.16.1.221:5178` (dev: same host, `5178`) | admin-ui, the SUPER_ADMIN "Gestion des comptes" tile |
| `VITE_RECHERCHE_UI_URL` | `http://172.16.1.223:5177` (dev: same host, `5177`) | G3 recherche-ui, the Chercheur / Comité tiles |
| `VITE_PHARMACY_SENTINEL_URL`, `VITE_SUPERVISION_URL`, `VITE_MACERT_SOC_URL`, `VITE_MDP_PORTAL_URL`, `VITE_G5_PORTAL_URL` | the plan's addresses | Other groups' frontends (plain links, new tab) |
| `VITE_USE_MOCK_TOKEN` | `false` | See above |

These are build-time values (no `.env` in the container): in Docker they come from `deploy-compose.g1-frontends.yml`, see ENV-GUIDE.md.

On the identity side (ms-identite-ins `.env`), the selector's URLs must be registered exactly:
`G1_PORTAL_REDIRECT_URIS=http://<selector host>/auth/callback` and `G1_PORTAL_POST_LOGOUT_REDIRECT_URIS=http://<selector host>/`. The selector's origin must also be in the gateway's `CORS_ALLOWED_ORIGINS`.

## Login flow (`src/auth/oidc.ts`)

1. **Se connecter** → `GET <gateway>/oauth2/authorize` (authorization code + PKCE S256, client `g1-portal`, no secret).
2. Back on `/auth/callback?code=…&state=…`: the state is checked and the code exchanged at `POST <gateway>/oauth2/token`. Tokens are kept in `sessionStorage` (this tab only); the access token under the key `token`.
3. A minute before the access token expires (15 min), it is renewed with the refresh token (`grant_type=refresh_token&client_id=g1-portal`). The refresh token is rotated (each works once). A refused refresh (expired after 8 h unused, account deactivated) shows "Connexion requise" again.
4. **Se déconnecter** revokes the refresh token, then calls `<gateway>/connect/logout` to end the identity session, and comes back to `/`. The identity server then ends the user's sessions on every frontend (single logout).
5. **Inspecteur AMO tab (g1-portal-ui):** it never gets a refresh token. It asks this tab for a token (`amo:session-demandee`):
   - when it opens;
   - about 30 s before its access token expires;
   - after a 401, then it replays the call.

   This tab answers each time with a valid token, renewed first if needed, or with `amo:session-absente` when logged out. If this tab is closed, the portal shows "Session expirée" with a link back here.
6. The same logout runs when:
   - g1-portal-ui's **Se déconnecter** sends `amo:deconnexion`. It is accepted only from the portal window this tab opened, on its origin. This tab holds the id_token, so it ends the session.
   - admin-ui comes back here on `/?logout=1` after its own logout, so this tab does not keep showing the previous user.

Other G1 portals log in with the same client: while the identity session is open, they get their tokens without asking for the CIN again.

## Deployment

`dist/` is a static single-page app. The web server must answer `/auth/callback` with `index.html` (e.g. nginx `try_files $uri /index.html;`); `vite preview` already does.
