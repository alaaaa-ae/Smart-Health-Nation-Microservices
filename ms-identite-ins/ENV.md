# ms-identite-ins: environment variables

Every variable of `ms-identite-ins/.env`, with its allowed values. Shared rules (secrets, formats, start order, values that must match other services): [../ENV-GUIDE.md](../ENV-GUIDE.md). The keystore and the full deployment steps are in [DEPLOYMENT.md](DEPLOYMENT.md).

🔒 marks a secret: generate it with `openssl rand -hex 32` unless the row says otherwise. Never commit it.

## 1. Profile

| Variable | Status | Allowed values | Default | Guidelines |
|---|---|---|---|---|
| `SPRING_PROFILES_ACTIVE` | **Required (empty)** | empty, or `dev` | empty | **Always empty on a server.** `dev` is for a developer's machine only: it generates a throwaway signing key (all tokens die at restart), creates clients with known secrets (`dev-secret`, …) and a super admin with a known password, and writes the login codes to the log. |

## 2. Tokens

| Variable | Status | Allowed values | Default | Example | Guidelines |
|---|---|---|---|---|---|
| `IDENTITY_ISSUER` | **Required** | `http://<gateway host>:8080` (or the public `https://` address if a proxy sits in front); no trailing `/` | `http://localhost:8001` | `http://172.16.1.242:8080` | The platform's public URL, i.e. the **gateway**, never this service's own `:8001`. Written in every token (`iss`) and in the OIDC discovery document. Must be **identical** in `api-gateway/.env`. Changing it later invalidates every token issued before. |
| `JWT_AUDIENCE` | Optional | any short text | `platform-api` | `platform-api` | Written in every token (`aud`). Keep the default; if you change it, change it in the gateway and in every service that validates tokens. |
| `JWT_KEYSTORE_PASSWORD` | **Required** 🔒 | the password chosen when creating the keystore | none | | Must open `./secrets/identity-signing.p12` (see DEPLOYMENT.md). Without it, or with a wrong one, the service does not start. |
| `JWT_KEY_ALIAS` | Optional | the keystore entry's alias | empty = the keystore's only key | `identity-signing` | Same alias as in the `keytool -alias` command. Required only if the keystore holds several keys. |
| `JWT_KEY_ID` | Optional | any stable text (letters, digits, `-`) | empty = computed from the public key | `identity-2026-12` | The `kid` of the tokens. Changing the key is a key rotation: the old tokens stop working, and users log in again. |

`JWT_KEYSTORE_PATH` is set by `docker-compose.yml` (`file:/run/secrets/identity-signing.p12`): do not set it.

## 3. Service discovery

| Variable | Status | Allowed values | Default | Example | Guidelines |
|---|---|---|---|---|---|
| `EUREKA_URL` | **Required** | `http://<registry host>:8761/eureka/` | `http://localhost:8761/eureka/` | `http://172.16.1.241:8761/eureka/` | Keep the final `/eureka/`. `localhost` is the container itself, so the default does not work in Docker. |
| `EUREKA_INSTANCE_IP_ADDRESS` | **Required** | IP of **this** host (LXC container) on the LAN | the container's IP (`172.x`, unreachable) | `172.16.1.243` | The address the gateway uses to reach this service. If it is wrong, the gateway answers 503 for every identity route. |

## 4. Database (the MySQL container of this compose project)

| Variable | Status | Allowed values | Default | Example | Guidelines |
|---|---|---|---|---|---|
| `MYSQL_DATABASE` | Optional | letters, digits, `_` | `identity_db` | `identity_db` | Keep the default. |
| `DB_USERNAME` | Optional | letters, digits, `_` | `identity` | `identity` | Keep the default. |
| `DB_PASSWORD` | **Required** 🔒 | random secret | `identity` (local development only) | | Used both to create the MySQL user and by the service to connect. |
| `MYSQL_ROOT_PASSWORD` | **Required** 🔒 | random secret | `root-dev-only` (local development only) | | Not used by the service; only for MySQL administration. |

⚠️ MySQL reads these four values **only when its data volume is first created**. Changing them later in `.env` does nothing (the service then fails with "Access denied"). To change a password afterwards, change it inside MySQL (`ALTER USER`), or, only if the data can be lost, delete the volume: `docker compose down -v`.

`DB_URL` is built by `docker-compose.yml`: do not set it. Advanced: `MYSQL_HOST_PORT` (default `3306`, published on `127.0.0.1` only) can be changed if port 3306 is already taken on the host.

## 5. OAuth2 clients created at startup

| Variable | Status | Allowed values | Default | Guidelines |
|---|---|---|---|---|
| `SEED_CLIENTS` | **Required** | `true`, `false` | `false` | `true` on a server: every client below is created from `.env`. With `false`, no client is created, and nobody can log in or get a token. |

Each start compares the clients with `.env` and updates them, so a changed redirect URI or secret takes effect at the next restart. Emptying a value does **not** delete a client that already exists.

### Platform clients (mandatory when `SEED_CLIENTS=true`)

| Variable | Status | Allowed values | Default | Example | Guidelines |
|---|---|---|---|---|---|
| `DEV_CLIENT_ID` | Optional | client id | `platform-dev-client` | | Confidential login client (with secret) for a server-side frontend. Keep the default. |
| `DEV_CLIENT_SECRET` | **Required** 🔒 | random secret | none | | The service does not start if it is empty while `SEED_CLIENTS=true`. |
| `DEV_CLIENT_REDIRECT_URI` | **Required** | one exact URL | none | `http://172.16.1.221:5173/callback` | Where that frontend receives the login code. Exact match: scheme, host, port and path. |
| `DEV_BACKOFFICE_CLIENT_ID` | Optional | client id | `platform-backoffice` | | Machine client that manages accounts (scope `comptes.gestion`). Keep the default. |
| `DEV_BACKOFFICE_CLIENT_SECRET` | **Required** 🔒 | random secret | none | | Gives full control over accounts: give it only to the back-office tool. |

### Other groups' machine clients (`client_credentials`)

Each client is created only if its secret is set. Leave a secret empty to skip that client. Send the `client_id` and the secret to the group privately.

| Variable | Status | Allowed values | Default | For | Guidelines |
|---|---|---|---|---|---|
| `ENTREPOT_CLIENT_ID` / `ENTREPOT_CLIENT_SECRET` 🔒 | Optional | client id / random secret | `entrepot-omop` / empty | G3 data warehouse, reads statistics (scope `stats.read`) | Set the secret if G3 is deployed. |
| `DPI_INGEST_CLIENT_ID` / `DPI_INGEST_CLIENT_SECRET` 🔒 | Optional | same | `dpi-ingest` / empty | G4 DPI, sends FHIR bundles (scope `entrepot.ingest`) | Set the secret if G4 is deployed. |
| `MDP_CLINIQUE_CLIENT_ID` / `MDP_CLINIQUE_CLIENT_SECRET` 🔒 | Optional | same | `ms-mdp-clinique` / empty | ms-mdp-clinique as an alert source (S3 checks the token's `sub`) | Set the secret if S3 is deployed. |
| `MACERT_SOC_CLIENT_ID` / `MACERT_SOC_CLIENT_SECRET` 🔒 | Optional | same | `ms-macert-soc` / empty | S3 ms-macert-soc, **reads** professional accounts (scope `comptes.lecture`: GET only, no patients, no super admins) | Set the secret if S3 is deployed. Never give S3 the `comptes.gestion` scope. |
| `CERTIFICATION_DM_IA_CLIENT_ID` / `CERTIFICATION_DM_IA_CLIENT_SECRET` 🔒 | Optional | same | `ms-certification-dm-ia` / empty | S2 ms-certification-dm-ia, sends committee decisions to S3 (S3 checks the token's `sub`) | Set the secret if S2 and S3 are deployed. Send it to **S2's** team. |
| `IDENTITE_INS_CLIENT_ID` / `IDENTITE_INS_CLIENT_SECRET` 🔒 | Optional | same | `ms-identite-ins` / empty | S3 alert source (G1, this service); S3 checks the token's `sub` | Set the secret only when that service sends alerts to S3; send it to its team. |
| `IA_FRAUDE_CLIENT_ID` / `IA_FRAUDE_CLIENT_SECRET` 🔒 | Optional | same | `ms-ia-fraude` / empty | S3 alert source (G1); S3 checks the token's `sub` | Set the secret only when that service sends alerts to S3; send it to its team. |
| `CITIZEN_MULTILINGUAL_CLIENT_ID` / `CITIZEN_MULTILINGUAL_CLIENT_SECRET` 🔒 | Optional | same | `ms-citizen-multilingual` / empty | S3 alert source (G2); S3 checks the token's `sub` | Set the secret only when that service sends alerts to S3; send it to its team. |
| `PHARMACY_SENTINEL_SERVICE_CLIENT_ID` / `PHARMACY_SENTINEL_SERVICE_CLIENT_SECRET` 🔒 | Optional | same | `ms-pharmacy-sentinel` / empty | G2 Sentinel backend (not the `pharmacy-sentinel` login client): S3 alert source (S3 checks `sub`), reads accounts (`comptes.lecture`) creates **new** pharmacist accounts (`comptes.pharmaciens.creation`) and adds the PHARMACIEN role to existing accounts (`comptes.pharmaciens.association`) | Set the secret only when that service sends alerts to S3; send it to its team. |
| `HEALTH_DATA_EXCHANGE_CLIENT_ID` / `HEALTH_DATA_EXCHANGE_CLIENT_SECRET` 🔒 | Optional | same | `ms-health-data-exchange` / empty | S3 alert source (G5); S3 checks the token's `sub` | Set the secret only when that service sends alerts to S3; send it to its team. |

Keep the default client ids: the other groups have them in their own configuration.

### Frontend login clients (public: PKCE, no secret)

Each client is created only if its redirect URIs are set. Rules for every URI:
- **Exact match**: same scheme, host, port and path as the frontend uses, with no extra `/`.
- Several URIs are comma-separated.
- The frontend's origin (`http://<host>:<port>`) must also be in the gateway's `CORS_ALLOWED_ORIGINS`.

| Variable | Status | Allowed values | Default | Example | Guidelines |
|---|---|---|---|---|---|
| `SENTINEL_CLIENT_ID` | Optional | client id | `pharmacy-sentinel` | | Pharmacy Sentinel (React). Keep the default. |
| `SENTINEL_REDIRECT_URIS` | **Check** | list of URLs | empty = not created | `http://172.16.1.222:5173/auth/callback` | Sentinel's real callback on the server (G2's LXC). |
| `SENTINEL_POST_LOGOUT_REDIRECT_URIS` | **Check** | list of URLs | empty (dev: `http://localhost:5173/`) | `http://172.16.1.222:5173/` | Sentinel's home page after `/connect/logout`. Keep the final `/`: it must match exactly. (`G1_PORTAL_POST_LOGOUT_REDIRECT_URIS` is for the `g1-portal` client only.) |
| `G1_PORTAL_CLIENT_ID` | Optional | client id | `g1-portal` | | G1 frontends: space-selector-ui and g1-portal-ui. Keep the default: `space-selector-ui` uses it. |
| `G1_PORTAL_REDIRECT_URIS` | **Required** | list of URLs | empty = not created | `http://172.16.1.221:5174/auth/callback,http://172.16.1.221:5173/auth/callback,http://172.16.1.225:8013/oauth2/callback` | One `/auth/callback` per G1 frontend, plus G5's portal (`/oauth2/callback`, it uses this client). Without the selector's URL, its login button gets a 400 error. |
| `G1_PORTAL_POST_LOGOUT_REDIRECT_URIS` | **Required** | list of URLs | empty | `http://172.16.1.221:5174/,http://172.16.1.225:8013` | The selector's home page, **with** the final `/`, and G5's portal. Without it, "Se déconnecter" gets a 400 error. |
| `SUPERVISION_CLIENT_ID` | Optional | client id | `supervision-dashboard` | | Super admin supervision screen. Keep the default. |
| `SUPERVISION_REDIRECT_URIS` | **Check** | list of URLs | empty = not created | `http://172.16.1.223:5175/auth/callback` | Port 5175 (5174 is the selector's). |
| `SUPERVISION_POST_LOGOUT_REDIRECT_URIS` | **Check** | list of URLs | empty (dev: `http://localhost:5175/`) | `http://172.16.1.223:5175/` | The dashboard's home page after `/connect/logout` (the dashboard uses it). Keep the final `/`: it must match exactly. |
| `MACERT_FRONT_CLIENT_ID` | Optional | client id | `macert-soc` | | S3 ms-macert-soc frontend (G4). Keep the default. |
| `MACERT_FRONT_REDIRECT_URIS` | **Check** | list of URLs | empty = not created | `http://172.16.1.224:5176/auth/callback` | Port 5176. Ask S3's team for the real URL on the server. |
| `MACERT_FRONT_POST_LOGOUT_REDIRECT_URIS` | Optional | list of URLs | empty | `http://172.16.1.224:5176/` | Only if that frontend calls `/connect/logout`. |
| `MDP_PORTAL_CLIENT_ID` | Optional | client id | `mdp-portal` | | G4 ms-mdp-clinique patient portal (Dossier médical). Keep the default. |
| `MDP_PORTAL_REDIRECT_URIS` | **Check** | list of URLs | empty = not created | `http://172.16.1.224:5174/auth/callback` | Port 5174 on G4's LXC. Add its origin to the gateway's `CORS_ALLOWED_ORIGINS`. |
| `MDP_PORTAL_POST_LOGOUT_REDIRECT_URIS` | Optional | list of URLs | empty | `http://172.16.1.224:5174/` | Page the browser returns to after `/connect/logout`. |
| `RECHERCHE_UI_CLIENT_ID` | Optional | client id | `recherche-ui` | | G3 ms-recherche frontend (Chercheur / Comité spaces). Keep the default. |
| `RECHERCHE_UI_REDIRECT_URIS` | **Check** | list of URLs | empty = not created | `http://172.16.1.223:5177/auth/callback` | Port 5177 on G3's LXC (to confirm with them). Add its origin to the gateway's `CORS_ALLOWED_ORIGINS`. The selector's Chercheur / Comité tiles link to this frontend. |
| `RECHERCHE_UI_POST_LOGOUT_REDIRECT_URIS` | Optional | list of URLs | empty | `http://172.16.1.223:5177/` | Page the browser returns to after `/connect/logout`. |
| `G1_ADMIN_CLIENT_ID` | Optional | client id | `g1-admin` | | G1 admin-ui (account management, `SUPER_ADMIN` only). Keep the default. |
| `G1_ADMIN_REDIRECT_URIS` | **Check** | list of URLs | empty = not created | `http://172.16.1.221:5178/auth/callback` | admin-ui on the G1 LXC, port 5178. Add its origin to the gateway's `CORS_ALLOWED_ORIGINS`. The selector's "Gestion des comptes" tile links to it. |
| `G1_ADMIN_POST_LOGOUT_REDIRECT_URIS` | Optional | list of URLs | empty | `http://172.16.1.221:5178/` | Page the browser returns to after `/connect/logout`. |
| `G1_ADMIN_ACCESS_TOKEN_TTL`, `G1_ADMIN_REFRESH_TOKEN_TTL` | Optional | duration | `10m`, `2h` | | Shorter than the other frontends on purpose: this client can create and deactivate accounts. |

### Token lifetimes (Advanced, not in `.env.example`)

| Variables | Allowed values | Default | Guidelines |
|---|---|---|---|
| `DEV_CLIENT_ACCESS_TOKEN_TTL`, `DEV_BACKOFFICE_CLIENT_ACCESS_TOKEN_TTL`, `ENTREPOT_CLIENT_ACCESS_TOKEN_TTL`, `DPI_INGEST_CLIENT_ACCESS_TOKEN_TTL`, `MDP_CLINIQUE_CLIENT_ACCESS_TOKEN_TTL`, `MACERT_SOC_CLIENT_ACCESS_TOKEN_TTL`, `CERTIFICATION_DM_IA_CLIENT_ACCESS_TOKEN_TTL`, `IDENTITE_INS_CLIENT_ACCESS_TOKEN_TTL`, `IA_FRAUDE_CLIENT_ACCESS_TOKEN_TTL`, `CITIZEN_MULTILINGUAL_CLIENT_ACCESS_TOKEN_TTL`, `PHARMACY_SENTINEL_SERVICE_CLIENT_ACCESS_TOKEN_TTL`, `HEALTH_DATA_EXCHANGE_CLIENT_ACCESS_TOKEN_TTL`, `SENTINEL_ACCESS_TOKEN_TTL`, `G1_PORTAL_ACCESS_TOKEN_TTL`, `SUPERVISION_ACCESS_TOKEN_TTL`, `MACERT_FRONT_ACCESS_TOKEN_TTL`, `MDP_PORTAL_ACCESS_TOKEN_TTL`, `RECHERCHE_UI_ACCESS_TOKEN_TTL` | duration | `15m` | How long an access token works. Keep `15m`: a removed role or a deactivated account takes effect within that time. Do not deploy a short value used for testing (such as `2m`). |
| `SENTINEL_REFRESH_TOKEN_TTL`, `G1_PORTAL_REFRESH_TOKEN_TTL`, `SUPERVISION_REFRESH_TOKEN_TTL`, `MACERT_FRONT_REFRESH_TOKEN_TTL`, `MDP_PORTAL_REFRESH_TOKEN_TTL`, `RECHERCHE_UI_REFRESH_TOKEN_TTL` | duration | `8h` | A browser session left unused this long must log in again. Each refresh gives a new refresh token. `8h` covers a working day. |

## 6. First platform administrator

| Variable | Status | Allowed values | Default | Example | Guidelines |
|---|---|---|---|---|---|
| `SUPER_ADMIN_EMAIL` | **Required** (first start) | valid e-mail, at most 254 characters | none | `admin@smart-health.ma` | Must not already belong to another kind of account (the service refuses to start). |
| `SUPER_ADMIN_PASSWORD` | **Required** (first start) 🔒 | 12 to 128 characters | none | | Set both e-mail and password, or neither (the service refuses to start otherwise). |
| `SUPER_ADMIN_NOM` / `SUPER_ADMIN_PRENOM` | Optional (Advanced) | 1 to 80 characters | `Administrateur` / `Plateforme` | | Name shown for that account. |

The account is created **only if no active super admin exists**. Later changes to these lines do nothing: change the password from the platform instead. You may remove the password from `.env` once the account exists.

## 6b. Établissement codes

| Variable | Status | Allowed values | Default | Example | Guidelines |
|---|---|---|---|---|---|
| `ETABLISSEMENTS_CODES` | Optional (Advanced) | comma-separated codes, case ignored; empty = accept any code | G3's 9 codes: `CHU-FES-01,HOP-FES-02,HOP-FES-03,CHU-RAB-01,HOP-RAB-02,HOP-RAB-03,HOP-TNG-01,HOP-TNG-02,HOP-TNG-03` | `CHU-RAB-01,CHU-FES-01` | Codes an affectation may use, so `etablissement_actif` in the tokens is always a code the other services know (G3's `ms-entrepot-omop/data/etablissements.csv`). Leave it unset unless G3 adds an établissement; then add the new code here too. An unknown code is refused with 400 `ETABLISSEMENT_INCONNU`. |

## 7. One-time passwords (CIN login)

Every role except the super admin logs in with a CIN and a code sent by e-mail. **One of the two must be true**, or nobody can log in with a CIN:
- `SMTP_HOST` is set (real e-mails), or
- `OTP_LOG_CODES=true` (classroom demo: codes in `docker logs ms-identite-ins`).

| Variable | Status | Allowed values | Default | Example | Guidelines |
|---|---|---|---|---|---|
| `SMTP_HOST` | **Check** | SMTP server name | empty = no e-mail | `smtp.gmail.com` | |
| `SMTP_PORT` | Optional | `587` | `587` | `587` | Use 587 with STARTTLS. Port 465 (implicit SSL) is not supported. |
| `SMTP_USERNAME` | With `SMTP_HOST` | the mailbox login | empty | `plateforme.shn@gmail.com` | Full address for Gmail. |
| `SMTP_PASSWORD` | With `SMTP_HOST` 🔒 | the mailbox password | empty | | For Gmail: an "app password" (16 letters, needs two-step verification on the account), not the normal password. |
| `SMTP_STARTTLS` | Optional | `true`, `false` | `true` | `true` | Keep `true`. `false` only for a local test server that has no TLS. |
| `OTP_MAIL_FROM` | Optional | e-mail address | `no-reply@smart-health.local` | `no-reply@smart-health.ma` | Gmail replaces it with `SMTP_USERNAME` unless that address is allowed on the account. |
| `OTP_LOG_CODES` | Optional | `true`, `false` | `false` | `false` | `true` **only for a demo without SMTP**: anyone who reads the logs can log in as anyone. |

Advanced (not in `.env.example`):

| Variable | Allowed values | Default | Meaning |
|---|---|---|---|
| `OTP_LENGTH` | 4 to 10 | `6` | Digits in the code. |
| `OTP_TTL` | duration | `5m` | How long a code works. |
| `OTP_MAX_ATTEMPTS` | 1 to 10 | `5` | Wrong codes allowed before the code is cancelled. |
| `OTP_RESEND_COOLDOWN` | duration | `60s` | Minimum time between two codes for the same account. |
| `OTP_MAIL_SUBJECT` | text | `Votre code de connexion Smart Health` | E-mail subject. |

## 8. Behind the gateway, JVM, image

| Variable | Status | Allowed values | Default | Guidelines |
|---|---|---|---|---|
| `FORWARD_HEADERS_STRATEGY` | Optional | `native`, `framework`, `none` | `native` | Keep `native`: the service trusts `X-Forwarded-*` only from private-range addresses (the gateway). That is how the login page sends the browser back to the gateway and not to `:8001`. |
| `JAVA_OPTS` | Optional | JVM options | `-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError` | Without a memory limit on the LXC, use e.g. `-Xmx512m -XX:+ExitOnOutOfMemoryError`. Plan about 512 MB for the service plus about 400 MB for MySQL. |
| `IMAGE_TAG` | Optional | Docker tag | `latest` | A date or commit lets you go back to an older image. |

Advanced: `SERVER_PORT` (**do not set**, 8001 is fixed by compose and Eureka), `LOG_LEVEL_ACCESS` (`INFO` logs one line per request; `WARN` to silence it).

## Common mistakes

- **`IDENTITY_ISSUER` set to `:8001`, or different from the gateway's.** Every API call then gets 401 `invalid_token`.
- **`SPRING_PROFILES_ACTIVE=dev` on the server.** Known passwords and known client secrets.
- **Changing `DB_PASSWORD` after the first start.** See the ⚠️ in section 4.
- **A redirect URI that differs by one character** (`localhost` vs the IP, a missing port, a trailing `/`). The authorize page then answers 400.
- **Neither SMTP nor `OTP_LOG_CODES`.** The CIN form answers normally, but no code ever arrives.

## Check after start

- `docker logs ms-identite-ins`:
  - `Started MsIdentiteInsApplication`;
  - one `Seeded OAuth2 client '…'` or `already registered` line per configured client;
  - `Created SUPER_ADMIN account` on the first start.
- On the Eureka dashboard, `MS-IDENTITE-INS` shows `EUREKA_INSTANCE_IP_ADDRESS:8001`.
