# api-gateway: environment variables

Every variable of `api-gateway/.env`, with its allowed values. Shared rules (secrets, formats, start order, values that must match other services): [../ENV-GUIDE.md](../ENV-GUIDE.md). Deployment steps: [DEPLOYMENT.md](DEPLOYMENT.md).

🔒 marks a secret: generate it with `openssl rand -hex 32`. Never commit it.

## 1. Service discovery

| Variable | Status | Allowed values | Default | Example | Guidelines |
|---|---|---|---|---|---|
| `EUREKA_URL` | **Required** | `http://<registry host>:8761/eureka/` | `http://localhost:8761/eureka/` | `http://172.16.1.241:8761/eureka/` | Keep the final `/eureka/`. Even when the registry runs on the same host, use the LAN IP: `localhost` is the container itself. |
| `EUREKA_INSTANCE_IP_ADDRESS` | **Required** | IP of **this** host (LXC container) on the LAN | the container's IP (`172.x`) | `172.16.1.242` | Shown on the Eureka dashboard; used by any service that would call the gateway through Eureka. |

## 2. Token validation (must match ms-identite-ins)

| Variable | Status | Allowed values | Default | Example | Guidelines |
|---|---|---|---|---|---|
| `IDENTITY_ISSUER` | **Required** | `http://<this gateway's host>:8080` (or the public `https://` address if a proxy sits in front); no trailing `/` | `http://localhost:8001` | `http://172.16.1.242:8080` | **Exactly** the value of `IDENTITY_ISSUER` in `ms-identite-ins/.env`. One different character and every API call gets 401 `invalid_token`. |
| `IDENTITY_JWK_SET_URI` | **Required** | `http://<identity host>:8001/oauth2/jwks` | `http://localhost:8001/oauth2/jwks` | `http://172.16.1.243:8001/oauth2/jwks` | Direct address of the identity service (`lb://` cannot be used here). Test it from the gateway host: `curl http://172.16.1.243:8001/oauth2/jwks` must return `{"keys":[…]}`. |
| `JWT_AUDIENCE` | Optional | same value as in ms-identite-ins | `platform-api` | `platform-api` | Tokens without this `aud` are refused. |

## 3. Browsers

| Variable | Status | Allowed values | Default | Example | Guidelines |
|---|---|---|---|---|---|
| `CORS_ALLOWED_ORIGINS` | **Required** | comma-separated origins: `http://<host>:<port>`, no path, no trailing `/` | `http://localhost:3000,http://localhost:5173,http://localhost:5174,http://localhost:5175,http://localhost:5176,http://localhost:5177,http://localhost:5178` | `http://172.16.1.221:5173,http://172.16.1.221:5174,http://172.16.1.222:5173,http://172.16.1.223:5175,http://172.16.1.224:5176,http://172.16.1.224:5174,http://172.16.1.223:5177,http://172.16.1.221:5178` | One entry per frontend, exactly as in the browser's address bar (`localhost` and the IP are different origins). Missing origin: the browser blocks the frontend's calls (CORS error in the console). If a TLS proxy sits in front of the gateway, also add its public `https://…` origin, or the login form gets a 403 (finding F4). Avoid `*`. |
| `CORS_ALLOW_CREDENTIALS` | Optional | `true`, `false` | `false` | `false` | Keep `false`: the frontends send their token in the `Authorization` header, not in cookies. `true` only if a frontend needs cookies, and never together with `*`. |
| `GATEWAY_TRUSTED_PROXIES` | **Required** | Java regex of client IPs, in single quotes | `127\.0\.0\.1\|0:0:0:0:0:0:0:1` (this machine only) | `'172\.16\.1\.\d{1,3}\|127\.0\.0\.1\|0:0:0:0:0:0:0:1'` | Must match **the IPs of the browsers** (your LAN), or of the reverse proxy if there is one. For those callers the gateway tells the identity service its public address, so the login page stays on `:8080`. If it doesn't match, the login sends browsers to `<identity host>:8001` and fails. Escape each dot as `\.`. For a `10.0.0.x` LAN: `'10\.0\.0\.\d{1,3}\|127\.0\.0\.1\|0:0:0:0:0:0:0:1'`. |
| `RATE_LIMIT_TRUSTED_PROXIES` | **Check** | `0`, `1`, `2`, … | `0` | `0` | `0` when browsers connect directly (the gateway then ignores `X-Forwarded-For`, so a client cannot fake its IP). Set it to the number of proxies in front of the gateway (usually `1` behind a reverse proxy). Otherwise every user shares the proxy's IP and its rate limit (only 1 token request per second for everyone). |

In the table, `\|` stands for `|` (Markdown needs the escape): in `.env` write a plain `|`.

## 4. Redis (rate limiting)

| Variable | Status | Allowed values | Default | Guidelines |
|---|---|---|---|---|
| `REDIS_PASSWORD` | **Required** 🔒 | random secret | empty = no password | The same value goes to the Redis container and to the gateway (compose does it). Redis keeps no data, so changing it later is simple: `docker compose up -d` restarts both. |

`REDIS_HOST` and `REDIS_PORT` are set by `docker-compose.yml`: do not set them. Advanced: `REDIS_HOST_PORT` (default `6379`, published on `127.0.0.1` only) can be changed if 6379 is already taken on the host. If Redis is down, the rate limit is skipped (requests still pass) and a warning is logged.

## 5. Routes to other services

The gateway finds services in Eureka (`lb://<name>`). Only set these to force a direct address.

| Variable | Status | Allowed values | Default | Example | Guidelines |
|---|---|---|---|---|---|
| `FRAUDE_SERVICE_URI` | **Check** | `lb://ms-ia-fraude` or `http://<host>:8003` | `lb://ms-ia-fraude` | `http://172.16.1.221:8003` | ms-ia-fraude now registers in Eureka (`EUREKA_ENABLED=true` on its side). Then remove the line and the default (Eureka) applies. Keep a direct URL only if ms-ia-fraude runs without Eureka. |
| `RECHERCHE_SERVICE_URI` | Optional | `lb://ms-recherche` or `http://<host>:8007` | `lb://ms-recherche` | `http://172.16.1.223:8007` | Leave unset if ms-recherche registers in Eureka under the name `ms-recherche`. Set a direct URL only if it runs without Eureka. |
| `IDENTITY_SERVICE_URI` (Advanced) | Optional | `lb://ms-identite-ins` or `http://<host>:8001` | `lb://ms-identite-ins` | | Leave unset. |
| `FACTURATION_SERVICE_URI` (Advanced) | Optional | `lb://ms-facturation-amo` or `http://<host>:8002` | `lb://ms-facturation-amo` | | Leave unset. |

A service that is not running or not registered answers 503 (JSON body with `Retry-After`). The other routes are not affected.

## 6. Health page of the other services (`/actuator/health/services`)

Direct base URLs, used **only** by this status page: a wrong value shows that service as DOWN and changes nothing else.

| Variable | Status | Allowed values | Default | Example |
|---|---|---|---|---|
| `HEALTH_IDENTITY_URI` | **Check** | `http://<host>:<port>`, no path | `http://localhost:8001` | `http://172.16.1.243:8001` |
| `HEALTH_FACTURATION_URI` | **Check** | same | `http://localhost:8002` | `http://172.16.1.221:8002` |
| `HEALTH_FRAUDE_URI` | **Check** | same | `http://localhost:8003` | `http://172.16.1.221:8003` |
| `HEALTH_ENTREPOT_URI` | **Check** | same | `http://localhost:8006` | `http://172.16.1.223:8006` |
| `HEALTH_MACERT_URI` | **Check** | `http://<host>:8011/actuator` (S3 serves `/actuator/health`) | `http://localhost:8011/actuator` | `http://172.16.1.224:8011/actuator` |

Advanced: `DOWNSTREAM_HEALTH_USE_DISCOVERY=true` takes the addresses from Eureka instead (the four lines are then only a fallback). `DOWNSTREAM_HEALTH_TIMEOUT` (default `1500ms`) and `DOWNSTREAM_HEALTH_CACHE_TTL` (default `5s`) set how long a check waits and how long a result is reused.

## 7. JVM, image

| Variable | Status | Allowed values | Default | Guidelines |
|---|---|---|---|---|
| `JAVA_OPTS` | Optional | JVM options | `-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError` | Without a memory limit on the LXC, use e.g. `-Xmx512m -XX:+ExitOnOutOfMemoryError`. |
| `IMAGE_TAG` | Optional | Docker tag | `latest` | A date or commit lets you go back to an older image. |

## 8. Advanced (not in `.env.example`): timeouts, retries, circuit breaker, rate limits

The defaults were tested together (E2E report). Change them only to fix a measured problem.

| Variables | Default | Meaning |
|---|---|---|
| `SERVER_PORT` | `8080` | **Do not set**: fixed by compose and in `IDENTITY_ISSUER`. |
| `IDENTITY_RESPONSE_TIMEOUT_MS`, `FACTURATION_RESPONSE_TIMEOUT_MS`, `FRAUDE_RESPONSE_TIMEOUT_MS` | `3000` | Wait for a service's answer before retrying or failing (ms). |
| `IDENTITY_CONNECT_TIMEOUT_MS`, `FACTURATION_CONNECT_TIMEOUT_MS`, `FRAUDE_CONNECT_TIMEOUT_MS` | `1000` | Wait for the connection (ms). |
| `GATEWAY_CONNECT_TIMEOUT_MS` / `GATEWAY_RESPONSE_TIMEOUT` | `5000` / `30s` | Same, for routes without their own value. |
| `RETRY_RETRIES`, `RETRY_FIRST_BACKOFF`, `RETRY_MAX_BACKOFF`, `RETRY_BACKOFF_FACTOR` | `2`, `100ms`, `500ms`, `2` | Retries of idempotent requests (GET…) after a 502/503/504 or a connection error. |
| `CB_TIMEOUT_DURATION` | `10s` | Total time limit of a call, retries included. **Rule:** it must stay above (retries + 1) × response timeout + backoffs, i.e. 9.3 s with the defaults. If you raise a response timeout or `RETRY_RETRIES`, raise this too. |
| `CB_FAILURE_RATE_THRESHOLD`, `CB_SLOW_CALL_RATE_THRESHOLD`, `CB_SLOW_CALL_DURATION_THRESHOLD` | `50`, `80`, `2s` | The circuit opens when this % of calls fail, or this % are slower than the threshold. |
| `CB_SLIDING_WINDOW_TYPE`, `CB_SLIDING_WINDOW_SIZE`, `CB_MINIMUM_NUMBER_OF_CALLS` | `COUNT_BASED`, `20`, `10` | Calls looked at to compute those rates. |
| `CB_WAIT_DURATION_IN_OPEN_STATE`, `CB_PERMITTED_CALLS_IN_HALF_OPEN_STATE`, `CB_AUTO_TRANSITION_TO_HALF_OPEN` | `10s`, `3`, `true` | While open, the service gets no traffic for this long, then a few test calls. |
| `FALLBACK_RETRY_AFTER` | `CB_WAIT_DURATION_IN_OPEN_STATE` | `Retry-After` header of the 503 answer. |
| `MACERT_RESPONSE_TIMEOUT_MS` / `MACERT_CONNECT_TIMEOUT_MS` | `5000` / `1000` | S3 (ms-macert-soc) route: its M4 investigation can take up to 5 s. |
| `MACERT_TIMEOUT_DURATION` | `16s` | S3's total time limit: (2 retries + 1) × 5 s + backoffs = 15.3 s. Raise it with `MACERT_RESPONSE_TIMEOUT_MS`. |
| `MACERT_SLOW_CALL_DURATION_THRESHOLD` | `5s` | S3 calls count as slow above this (default for others: 2 s), so normal 5 s answers do not open its breaker. |
| `RATE_LIMIT_TOKEN_REPLENISH_RATE` / `_BURST_CAPACITY` / `_REQUESTED_TOKENS` | `1` / `10` / `1` | `POST /oauth2/token`, per client IP: 1 per second, bursts of 10. |
| `RATE_LIMIT_OAUTH2_REPLENISH_RATE` / `_BURST_CAPACITY` / `_REQUESTED_TOKENS` | `10` / `20` / `1` | Login pages and other `/oauth2/**`, per client IP. |
| `RATE_LIMIT_API_REPLENISH_RATE` / `_BURST_CAPACITY` / `_REQUESTED_TOKENS` | `20` / `40` / `1` | Business APIs, per user (token `sub`). |
| `RATE_LIMIT_FAIL_OPEN_WARN_INTERVAL` | `30s` | How often "Redis unreachable" is logged. |
| `REDIS_TIMEOUT`, `REDIS_CONNECT_TIMEOUT` | `500ms` | Redis waits; above that, the request passes without a limit. |
| `LOG_LEVEL_ACCESS` | `INFO` | One log line per request; `WARN` to silence it. |
| `LOG_LEVEL_REDIS_RATE_LIMITER` | `OFF` | `DEBUG` to see each rate-limit decision. |

## Common mistakes

- **`IDENTITY_ISSUER` not identical to ms-identite-ins.** Every API call gets 401.
- **A frontend origin missing from `CORS_ALLOWED_ORIGINS`.** CORS error in the browser, or 403 on the login form.
- **`GATEWAY_TRUSTED_PROXIES` left at its default on a server.** The login redirects the browser to `:8001`.
- **A reverse proxy added in front, `RATE_LIMIT_TRUSTED_PROXIES` left at `0`.** Every user shares one rate limit, and you see many 429 errors.
- **`IDENTITY_JWK_SET_URI` unreachable from the gateway host** (firewall, wrong IP). Every API call gets 401.

## Check after start

- `docker logs api-gateway` shows `Started ApiGatewayApplication`.
- `curl http://<gateway>:8080/actuator/health` returns `{"status":"UP"}`.
- `curl http://<gateway>:8080/.well-known/openid-configuration` returns 200, with `"issuer"` equal to `IDENTITY_ISSUER`.
- `curl http://<gateway>:8080/actuator/health/services` lists each downstream service as UP or DOWN.
