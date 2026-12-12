# admin-ui: account management (G1)

The `SUPER_ADMIN`'s web page for managing platform accounts. It works through the `/api/v1/ins/comptes/**` API of
`ms-identite-ins`, reached via the api-gateway. With it the super admin can:

- list the accounts of each role and filter them by CIN, name or e-mail;
- create an account. If the CIN already has an account, the role is added to it (the e-mail must match);
- add, deactivate or reactivate a person's establishments (médecins, réceptionnistes, déclarants);
- remove a role. If it was the account's last role, the account is deactivated.

It opens from the space selector: the **"Gestion des comptes"** tile is shown to `SUPER_ADMIN` only and is a plain
link. admin-ui has its own login client, `g1-admin` (public, PKCE, 10 min access token, 2 h session). The identity
session that the selector already opened means the super admin is not asked to log in again. Anyone without the
`SUPER_ADMIN` role sees "Accès réservé", and the API refuses them anyway.

## Configuration (build time)

| Variable | Default | Role |
| --- | --- | --- |
| `VITE_GATEWAY_URL` | dev: same host, port 8080 (**required** in Docker) | api-gateway: login, tokens, account API |
| `VITE_OIDC_CLIENT_ID` | `g1-admin` | login client in ms-identite-ins |
| `VITE_SPACE_SELECTOR_URL` | same host, port 5174 | "← Choix de l'espace" link |

What the server needs in addition:

- `ms-identite-ins`: `G1_ADMIN_REDIRECT_URIS=http://<host>:5178/auth/callback` and
  `G1_ADMIN_POST_LOGOUT_REDIRECT_URIS=http://<host>:5178/`. If these are empty, the client is not created.
- api-gateway: `http://<host>:5178` added to `CORS_ALLOWED_ORIGINS`.
- space-selector-ui: `VITE_G1_ADMIN_URL`, the tile's target. Default: `http://172.16.1.221:5178`.

## Run

- Docker, from the root: `docker compose -f deploy-compose.g1-frontends.yml up -d --build admin-ui`, served on port 5178.
- Dev: `npm ci && npm run dev`, served on http://localhost:5178. The dev profile of ms-identite-ins already registers it.

Use the address exactly as registered. `localhost`, `127.0.0.1` and the LAN IP are different origins, and the login is
refused with 400 if the address does not match.
