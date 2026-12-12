# ms-ai-grc

| Information | Valeur |
| :--- | :--- |
| Service Name | `ms-ai-grc` |
| Groupe | G4 — Gouvernance IA, Cybersécurité & DPI |
| Rôle fonctionnel | Registre national des IA en santé, classification par niveau de risque et suivi des analyses d'impact CNDP. |
| IP Proxmox | `192.168.1.14` |
| Port | `8009` |
| Route API Gateway | `/api/v1/ai-grc/**` |

## Overview

MS AI GRC is a Spring Boot resource server for health AI declarations. It checks declaration completeness, proposes a risk class from the questionnaire, records an agency agent's validated class, supports high-risk impact analyses with a simulated CNDP opinion, tracks requirement compliance, and publishes compliant declarations to a searchable registry.

It stores no patient data and makes no calls to S2, Kafka, CNDP, or other external services. The S2 read contract is `GET /api/v1/ai-grc/ai-systems/{id}`. S2 forwards the signed-in user's Bearer token; it must only open its dossier when the returned status is `REGISTERED`. The complete contract is in `../doc/payloads/g4-ms-ai-grc.json`.

## Run locally

Requirements: Java 21, Docker Desktop, and the included Maven wrapper.

```powershell
docker compose up -d postgres
.\mvnw.cmd spring-boot:run
```

The service listens on port `8009`; its local PostgreSQL uses host port `5433`. Flyway applies the schema at startup. Health is available at `http://localhost:8009/actuator/health`. With the `dev` Spring profile, OpenAPI UI is available at `http://localhost:8009/docs`.

## Authentication and access

The service validates G1 JWTs (signature, issuer, expiry, and audience) and reads `uid` plus the list-valued `roles` claim. Business routes require a Bearer token with `CHERCHEUR` or `AGENT_AGENCE`. Researchers may access only their declarations; attempts to read another researcher's declaration return 404. Agency agents can access the work queue and perform review actions. The registry is available to either role; registry statistics are agent-only. The Health Data Hub supervision route is the exception: it requires a service token with `stats.read`. Errors use a consistent JSON body and include the `X-Correlation-ID` response header.

By default, API documentation routes are protected by deny-by-default security (`DOCS_PUBLIC=false`). For local development use `SPRING_PROFILES_ACTIVE=dev` (or explicitly set `DOCS_PUBLIC=true`). Keep the docs private in shared or production environments.

## Main API routes

All paths below are relative to `/api/v1/ai-grc`.

| Method and path | Role | Purpose |
| --- | --- | --- |
| `POST /ai-systems` | CHERCHEUR | Create declaration; incomplete submissions get a deadline. |
| `PATCH /ai-systems/{id}` | Owner CHERCHEUR | Edit an editable declaration. |
| `POST /ai-systems/{id}/resubmit` | Owner CHERCHEUR | Resubmit the same AI ID. |
| `GET /ai-systems?owner=me` | CHERCHEUR | List own declarations. |
| `GET /ai-systems/{id}` | Owner or AGENT_AGENCE; configured integration client by `sub` | S2/S3 read lookup; only the validated risk class is exposed. S3's `ms-macert-soc` client may read by ID without owner checks. |
| `GET /ai-systems/registered?page=0&size=100` | Configured integration client (default `ms-macert-soc`) | List only registered AI systems with `aiId`, `name`, `version`, and validated `riskClass`. |
| `GET /ai-systems/queue`, `POST /ai-systems/{id}/claim` | AGENT_AGENCE | Browse and claim review work. |
| `GET /ai-systems/{id}/risk-classification`, `POST /ai-systems/{id}/risk-classification/validate` | Owner or agent / AGENT_AGENCE | Inspect or validate/override the proposed class; override needs justification. |
| `POST /ai-systems/{id}/impact-analyses`, `PATCH /ai-systems/{id}/impact-analyses/{analysisId}` | AGENT_AGENCE | Record high-risk impact analysis and simulated CNDP opinion. |
| `GET /ai-systems/{id}/requirements`, `PATCH /ai-systems/{id}/requirements/{code}` | Owner or agent / AGENT_AGENCE | Read and update compliance checks. |
| `POST /ai-systems/{id}/reject`, `POST /ai-systems/{id}/publish` | AGENT_AGENCE | Reasoned rejection or publication after required checks. |
| `GET /registry` | CHERCHEUR or AGENT_AGENCE | Search registered declarations by `q` and `riskClass`; paginated. |
| `GET /registry/stats` | AGENT_AGENCE | Registered totals by risk class and public-sector count. |
| `GET /stats` | Service token with `stats.read` scope | Aggregate governance KPIs for the Health Data Hub; no person or declaration identifiers. |
| `GET /notifications?unread=true`, `POST /notifications/{id}/read` | Authenticated role / recipient | List notifications and mark own notification read. |

Interactive OpenAPI UI is `/docs`; the specification is `/v3/api-docs` when docs are enabled.

### Health Data Hub supervision

`GET /api/v1/ai-grc/stats` returns the shared supervision envelope with source `gouvernance`. It exposes aggregate declaration totals, declarations by workflow status, declarations currently under Agency review, and counts of incomplete, rejected, abandoned, and registered declarations. The Hub must call it with a G1 service token carrying `stats.read`; user-role tokens are not sufficient. Example response: [`doc/payloads/stats.json`](doc/payloads/stats.json).

## Environment variables

| Variable | Default | Purpose |
| --- | --- | --- |
| `SERVER_PORT` | `8009` | HTTP server port. |
| `DB_URL` | `jdbc:postgresql://localhost:5433/ai_grc` | PostgreSQL JDBC URL. |
| `DB_USERNAME` / `DB_PASSWORD` | `ai_grc` / `ai_grc` | Local database credentials; override for shared deployments. |
| `IDENTITY_JWK_SET_URI` | `http://localhost:8001/oauth2/jwks` | G1 signing-key endpoint. |
| `IDENTITY_ISSUER` | `http://localhost:8001` | Required JWT issuer. |
| `JWT_AUDIENCE` | `platform-api` | Required JWT audience. |
| `EUREKA_URL` | `http://localhost:8761/eureka/` | Eureka service URL. |
| `AI_GRC_INTEGRATION_CLIENTS` | `ms-macert-soc` | Comma-separated JWT `sub` values allowed for read-only integration lookups and the registered-AI list. Other routes remain role-protected. |
| `DECLARATION_DEADLINE_DAYS` | `15` | Incomplete declaration deadline. |
| `EXPIRY_JOB_CRON` | `0 0 * * * *` | Expiry job schedule (hourly by default). |
| `DOCS_PUBLIC` | `false` | Permit public OpenAPI UI/spec routes; dev profile defaults to true. |

Set secrets and deployment URLs through environment configuration. Do not commit production credentials.

## Tests

Run unit and PostgreSQL Testcontainers integration tests from this directory:

```powershell
.\mvnw.cmd test
```
