# Environment guide: service-registry, ms-identite-ins, api-gateway

How to fill the `.env` files of the three G1 platform services. This page covers what the three have in common. Each service has its own page listing every variable, its allowed values and the rules:

| Service | Page | Template |
|---|---|---|
| service-registry (Eureka, port 8761) | [service-registry/ENV.md](service-registry/ENV.md) | `service-registry/.env.example` |
| ms-identite-ins (login and tokens, port 8001) | [ms-identite-ins/ENV.md](ms-identite-ins/ENV.md) | `ms-identite-ins/.env.example` |
| api-gateway (single entry point, port 8080) | [api-gateway/ENV.md](api-gateway/ENV.md) | `api-gateway/.env.example` |

The root `docker-compose.yml` and `.env.example` (the whole platform on one machine, including the other groups' services) are not covered here.

## 1. How to use these pages

**Fast path:** from the repository root, run `scripts/setup-env.sh --gateway-ip <IP> --identity-ip <IP> --other-ip <IP>`. It creates the three `.env` files from the templates with your IPs, generates every platform secret, sets the shared secret of the other groups' clients (see section 4), and creates the JWT signing keystore. It is safe to run again: existing values are kept. Then check the rest with the steps below.

1. In each service folder: `cp .env.example .env` (or let the script do it), then edit `.env`.
2. Go through the service's page from top to bottom. Each variable is marked:
   - **Required**: the service does not start, or does not work, without a correct value.
   - **Check**: the template's value works only if your hosts match the example; adapt it.
   - **Optional**: the default is fine; change it only for the reason given.
   - **Do not set**: managed by `docker-compose.yml`, or fixed by design.
   - 🔒 **Secret**: never commit it, never paste it in a chat or a report.
3. Variables that are not in `.env.example` are listed at the end of each page ("Advanced"). Leave them out of `.env` unless you have the reason given there.

## 2. Host layout (shared deployment plan)

The templates use the addresses of the shared deployment plan (subnet `172.16.1.0/24`). The control plane runs on node `Control` (`172.16.1.231`), one LXC per service, static IPs:

| LXC (static IP) | Runs | Ports open to the LAN |
|---|---|---|
| `172.16.1.241` | service-registry | 8761 (internal network only) |
| `172.16.1.242` | api-gateway (+ its Redis, not published) | 8080 |
| `172.16.1.243` | ms-identite-ins (+ its MySQL, not published) | 8001 |
| `172.16.1.244` | Kafka broker | 9092 |

Each group runs its services in one LXC on its own node:

| Group | LXC (static IP) | Services used by these templates |
|---|---|---|
| G1 | `172.16.1.221` | ms-facturation-amo (8002), ms-ia-fraude (8003), g1-portal-ui (5173), space-selector-ui (5174) |
| G2 | `172.16.1.222` | Pharmacy Sentinel frontend (5173) |
| G3 | `172.16.1.223` | ms-entrepot-omop (8006), ms-recherche (8007), supervision-dashboard (5175) |
| G4 | `172.16.1.224` | ms-macert-soc (8011) and its frontend (5176) |
| G5 | `172.16.1.225` | ms-health-data-exchange portal (8013) |

If an address changes, `scripts/setup-env.sh --registry-ip/--gateway-ip/--identity-ip` rewrites the control-plane ones; fix a group's address directly in the three `.env` files.

Browsers only talk to the gateway (`:8080`) and to the frontends. Port 8761 has no authentication: keep it off the public network.

## 3. Values that must match across services

Most deployment failures come from these. Check every row once all three `.env` files are filled:

| What | service-registry | ms-identite-ins | api-gateway | Rule |
|---|---|---|---|---|
| Platform public URL (token issuer) | | `IDENTITY_ISSUER` | `IDENTITY_ISSUER` | **Same string**, character for character: `http://<gateway host>:8080`, no trailing slash. Also used by every other service that validates tokens. |
| Token audience | | `JWT_AUDIENCE` | `JWT_AUDIENCE` | Same value (default `platform-api`) in every service that validates tokens. |
| Registry address | `EUREKA_INSTANCE_HOSTNAME` | `EUREKA_URL` | `EUREKA_URL` | `EUREKA_URL` = `http://<registry host>:8761/eureka/` (with the final `/`). |
| Identity public keys | | (served at `/oauth2/jwks`) | `IDENTITY_JWK_SET_URI` | `http://<identity host>:8001/oauth2/jwks`, reachable from the gateway host. |
| Frontend URLs | | `*_REDIRECT_URIS`, `*_POST_LOGOUT_REDIRECT_URIS` | `CORS_ALLOWED_ORIGINS` | Each frontend's origin (`http://<host>:<port>`) must be in `CORS_ALLOWED_ORIGINS`, and its `/auth/callback` URL in the identity redirect URIs. |
| Browser IP range | | | `GATEWAY_TRUSTED_PROXIES` | Must match the IPs of the machines that open the platform in a browser (the LAN), or the login page sends them to the wrong host. |
| Client secrets given to other groups | | `ENTREPOT_*`, `DPI_INGEST_*`, `MDP_CLINIQUE_*`, `MACERT_SOC_*`, `CERTIFICATION_DM_IA_*` | | The other group puts the same `client_id` and secret in its own config. |

## 4. Rules for every secret

**School-project exception:** the other groups' machine clients (`ENTREPOT_*`, `DPI_INGEST_*`, `MDP_CLINIQUE_*`, `MACERT_SOC_*`, `CERTIFICATION_DM_IA_*` and the S3 alert sources) all use one shared secret. It is written in `scripts/setup-env.sh` and in [SHARED-TEST-CREDENTIALS.md](SHARED-TEST-CREDENTIALS.md) on purpose, so every group can test right away; erase everything after the presentation. The rules below still apply to all the **other** secrets: the back-office client, the keystore, the database, Redis and the super admin.

- Generate them with `openssl rand -hex 32` (64 characters, only `0-9a-f`).
  - Avoid `openssl rand -base64`: its output can contain `+`, `/` and `=`.
  - A `+` breaks `curl -u client:secret`, which does not URL-encode it (finding F2 in `api-gateway/E2E-REPORT.md`).
- One value per secret: never reuse the same value for two variables.
- `.env` files are ignored by git. Check with `git status` before every commit that no `.env` appears.
- Never put a real secret in `.env.example`, in a README or in a test report.
- Keep the values in a password manager, or in a file outside the repository that only you can read.
- Secrets for another group (machine-client secrets) are sent to that group privately, never in a shared channel.

## 5. Value formats used on these pages

| Format | Written as | Examples |
|---|---|---|
| Duration | number + unit: `ms`, `s`, `m`, `h`, `d` (a bare number means milliseconds) | `500ms`, `30s`, `15m`, `8h` |
| Boolean | `true` or `false` (lower case) | `true` |
| List | comma-separated; spaces around commas are ignored | `http://a:5173,http://b:5174` |
| URL | full, with `http://` and the port | `http://172.16.1.242:8080` |
| Regex | Java regex, between single quotes in `.env` so the backslashes stay | `'172\.16\.1\.\d{1,3}'` |

In `.env`, write `KEY=value` with no spaces around `=` and no quotes, except for the regex above. A line starting with `#` is a comment.

## 6. Start order and checks

On the control plane, each LXC clones the repository and runs **its** service from `deploy-compose.control.yml` (repository root), with `scripts/control-plane.sh` (it passes the service's own `.env` to compose):

| LXC | Once | Start | Logs |
|---|---|---|---|
| `172.16.1.241` | `scripts/setup-env.sh` | `scripts/control-plane.sh registry` | `scripts/control-plane.sh registry logs -f` |
| `172.16.1.243` | `scripts/setup-env.sh` (also creates the keystore) | `scripts/control-plane.sh identity` | `… identity logs -f ms-identite-ins` |
| `172.16.1.242` | `scripts/setup-env.sh` | `scripts/control-plane.sh gateway` | `… gateway logs -f api-gateway` |
| `172.16.1.244` | | `scripts/control-plane.sh kafka`, then `scripts/create-kafka-topics.sh` | `… kafka logs -f` |

G1's own LXC (`172.16.1.221`) runs two Compose files from the repository root:

| File | Runs | Ports |
|---|---|---|
| `deploy-compose.g1-frontends.yml` | space-selector-ui, g1-portal-ui, admin-ui (static files served by nginx; the portal forwards `/api/` to the gateway) | 5174, 5173, 5178 |
| `deploy-compose.g1-backends.yml` | ms-facturation-amo and ms-ia-fraude, each with its PostgreSQL (not published); optional fraud Kafka worker (`--profile kafka`) | 8002, 8003 |

Every address defaults to the deployment plan. On the G1 LXC, from the repository root, after the control plane is up:

```bash
cp deploy-g1.env.example .env      # then fill FACTURATION_DB_PASSWORD and FRAUDE_POSTGRES_PASSWORD
docker compose -f deploy-compose.g1-backends.yml up -d --build
docker compose -f deploy-compose.g1-frontends.yml up -d --build
```

- **The root `.env` comes from `deploy-g1.env.example`, never from the root `.env.example`.** Compose reads the root `.env` automatically. The root `.env.example` is for the local all-in-one `docker-compose.yml`, and its `IDENTITY_ISSUER` / `EUREKA_URL` / `KAFKA_BOOTSTRAP_SERVERS` would replace the plan addresses: tokens would be rejected and Eureka unreachable, with no clear error.
- **Database passwords:** set both before the first start. Each database keeps the password it was created with.
- **Frontends have no `.env` of their own.** Their `VITE_*` values are build args, filled in by `deploy-compose.g1-frontends.yml` from `G1_HOST`, `GATEWAY_URL` and the partner URLs (plan addresses by default), and baked into the JavaScript when the image is built. After changing one, build again (`up -d --build`). Only g1-portal-ui also reads `GATEWAY_URL` at run time, for its nginx `/api/` proxy.
- **Checks:**
  - `http://172.16.1.241:8761` lists `MS-FACTURATION-AMO` and `MS-IA-FRAUDE` at `172.16.1.221`;
  - `http://172.16.1.221:8002/actuator/health` and `http://172.16.1.221:8003/health` answer `UP`;
  - `http://172.16.1.221:5174` shows the login button.

### Activer Kafka et reprendre un déploiement G1 existant

Quand Kafka est joignable, régler `FACTURATION_KAFKA_ENABLED=true` dans le `.env` du LXC, puis lancer les composants métier et le consommateur.

```bash
docker compose -f deploy-compose.g1-backends.yml --profile kafka up -d --build
docker compose -f deploy-compose.g1-backends.yml --profile kafka ps -a
```

Les tâches `fraude-db-init` et `g1-kafka-init` doivent terminer avec le code 0. Les topics G1 sont créés sur le broker du plan de contrôle. Pour une vérification HTTP avant sa mise en service, conserver `FACTURATION_KAFKA_ENABLED=false` et démarrer le Compose des API sans le profil `kafka`.

Sur le LXC qui utilise déjà l’ancien `deploy-compose.yml`, réutiliser le `.env` existant et ses mots de passe. Le nouveau Compose accepte aussi l’ancien nom `FACTURATION_POSTGRES_PASSWORD`. S’assurer que les volumes existent avec `docker volume inspect g1_facturation-postgres-data g1_fraude-postgres-data`, puis déclarer ces volumes comme externes dans le `.env` utilisé par le nouveau Compose. Conserver aussi le réglage `USE_MOCK_EXTERNAL` souhaité. Le nouveau Compose active par défaut les adaptateurs simulés, réservés aux données de démonstration.

```dotenv
G1_POSTGRES_VOLUMES_EXTERNAL=true
FACTURATION_POSTGRES_VOLUME=g1_facturation-postgres-data
FRAUDE_POSTGRES_VOLUME=g1_fraude-postgres-data
```

Depuis le répertoire de l’ancien déploiement, arrêter ses composants métier avant de lancer les API depuis le nouveau clone.

```bash
docker compose -f deploy-compose.yml stop ms-facturation-amo ms-ia-fraude ms-ia-fraude-kafka postgres-facturation postgres-fraude
```

Vérifier les deux URL de santé et les deux instances Eureka indiquées ci-dessus.

Each LXC runs `setup-env.sh` itself: no secret has to be copied between LXCs (the identity secrets and keystore are only used on `.243`, the gateway only needs its own Redis password, the registry has none). Then check, in this order:

1. **service-registry.** Open `http://172.16.1.241:8761/`: the dashboard shows.
2. **ms-identite-ins.** Started after the registry (the keystore is created by `setup-env.sh`).
   - `docker logs ms-identite-ins` shows `Started` and one `Seeded OAuth2 client` (or `already registered`) line per client.
   - `MS-IDENTITE-INS` appears in the Eureka dashboard with the identity host's IP.
3. **api-gateway.** Started after the identity service, then:
   - `curl http://<gateway host>:8080/.well-known/openid-configuration` answers 200, and its `"issuer"` is exactly `IDENTITY_ISSUER`;
   - `curl http://<gateway host>:8080/actuator/health` answers `{"status":"UP"}`.
4. **From a browser on another machine of the LAN:** open a frontend, log in with a CIN, then log out.
   - A 403 on the login form means the frontend or gateway origin is missing from `CORS_ALLOWED_ORIGINS`.
   - Landing on `<identity host>:8001` means `GATEWAY_TRUSTED_PROXIES` is wrong.

5. **Kafka.** `scripts/create-kafka-topics.sh` lists the plan's 4 topics (A, B, and the two Topic C names `g2.dispensation.private.completed` and `g4.dispensation.public.completed`) and their `.dlq` (3 partitions, replication factor 1). It waits up to 60 s for the broker.

After starting or restarting ms-identite-ins, the gateway can answer 503 for up to about a minute, until the registry has its new address (finding F3). Wait before testing again.

## 7. Final checklist

- [ ] No `CHANGE-ME` left: `grep -n CHANGE-ME */.env` prints nothing.
- [ ] Every 🔒 value generated with `openssl rand -hex 32`, all different.
- [ ] `SPRING_PROFILES_ACTIVE` is empty in `ms-identite-ins/.env` (never `dev` on a server).
- [ ] `IDENTITY_ISSUER` is identical in identity and gateway, and is the gateway's address as browsers see it.
- [ ] Every frontend has its callback URL in identity and its origin in `CORS_ALLOWED_ORIGINS`.
- [ ] Each `EUREKA_INSTANCE_IP_ADDRESS` is the IP of the host itself (LXC IP), not a Docker IP (`172.x`).
- [ ] `GATEWAY_TRUSTED_PROXIES` covers the LAN where the browsers are.
- [ ] Either `SMTP_HOST` is set (real e-mail), or `OTP_LOG_CODES=true` for a classroom demo.
- [ ] The test-only values are gone, for example a short `G1_PORTAL_ACCESS_TOKEN_TTL`.
- [ ] `git status` shows no `.env` file.
