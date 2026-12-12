# Smart Health platform: client credentials for the other groups

How your service gets a token from the G1 platform (ms-identite-ins, through the api-gateway).

> **School project only.** For this demo, every other group's machine client uses the **same secret**, so that nobody waits for a secret to test. It is in this repository on purpose. Everything will be erased after the presentation. Never reuse this value anywhere else.

## Shared client secret

```
c5ec1788456952235dd4beb39a5d56e60508452f00300ef60fabdb31bf29f7c1
```

## Platform addresses

Shared deployment plan: the gateway is `172.16.1.242`, the identity service `172.16.1.243`, the registry `172.16.1.241`. Locally, use `localhost` instead.

| What | Value |
|---|---|
| Token endpoint (`IDENTITY_TOKEN_URI`) | `POST http://172.16.1.242:8080/oauth2/token` |
| Issuer (`iss`, `IDENTITY_ISSUER`) | `http://172.16.1.242:8080` (the gateway, **not** `172.16.1.243:8001`) |
| Audience (`aud`, `IDENTITY_AUDIENCE`) | `platform-api` |
| Public keys (JWKS, `IDENTITY_JWK_SET_URI`) | `http://172.16.1.243:8001/oauth2/jwks` (or through the gateway: `http://172.16.1.242:8080/oauth2/jwks`) |
| Eureka | `http://172.16.1.241:8761/eureka/` |

You do not need any key from G1 to validate tokens: your JWT library downloads the public keys from the JWKS URL.

## Machine clients (`client_credentials`, all with the shared secret)

| `client_id` | Scope to ask for | Used by | What the token allows |
|---|---|---|---|
| `entrepot-omop` | `stats.read` | G3 data warehouse | Read the groups' statistics |
| `dpi-ingest` | `entrepot.ingest` | G4 DPI | Push FHIR bundles to ms-entrepot-omop |
| `ms-mdp-clinique` | *(none)* | G4 S4 | Send security alerts to S3 (S3 checks `sub`) |
| `ms-macert-soc` | `comptes.lecture` | G4 S3 | **Read** professional accounts (`GET /api/v1/ins/comptes/**`, no patients, no super admins); call S1, S2, S4 |
| `ms-certification-dm-ia` | *(none)* | G4 S2 | Send committee decisions to S3 (S3 checks `sub`) |
| `ms-identite-ins`, `ms-ia-fraude` | *(none)* | G1 | Send security alerts to S3 |
| `ms-pharmacy-sentinel` | `comptes.lecture comptes.pharmaciens.creation comptes.pharmaciens.association` (ask for all three) | G2 | **Read** accounts; **create** a pharmacist account (`POST /api/v1/ins/comptes/pharmaciens`); with `comptes.pharmaciens.association` the same POST adds the PHARMACIEN role to an existing account (same e-mail; refused for SUPER_ADMIN, inactive accounts, other e-mail, role already held), otherwise an existing CIN gets 409 `CIN_DEJA_UTILISE`; check a CIN first with `GET /api/v1/ins/comptes/pharmaciens/verification-cin?cin=…`; without `scope`: send security alerts to S3 |
| `ms-citizen-multilingual` | *(none)* | G2 | Send security alerts to S3 |
| `ms-health-data-exchange` | *(none)* | G5 | Send security alerts to S3 |

Use **your own** `client_id`: the token's `sub` is the `client_id`, and the receiving services check it. A client gets only its own scope; asking for another one is refused (`400 invalid_scope`).

```bash
SECRET=c5ec1788456952235dd4beb39a5d56e60508452f00300ef60fabdb31bf29f7c1
# with a scope
curl -s -u ms-macert-soc:$SECRET -d grant_type=client_credentials -d scope=comptes.lecture \
     http://<gateway>:8080/oauth2/token
# several scopes: space-separated (here %20)
curl -s -u ms-pharmacy-sentinel:$SECRET -d grant_type=client_credentials \
     -d scope=comptes.lecture%20comptes.pharmaciens.creation%20comptes.pharmaciens.association http://<gateway>:8080/oauth2/token
# without a scope
curl -s -u ms-certification-dm-ia:$SECRET -d grant_type=client_credentials \
     http://<gateway>:8080/oauth2/token
```

Answer: `{"access_token": "...", "token_type": "Bearer", "expires_in": 899, ...}`. The token lasts 15 minutes: ask for a new one when it expires (there is no refresh token for machine clients). Send it as `Authorization: Bearer <access_token>`.

## Login clients for frontends (public, no secret)

Browser apps log users in with the authorization code flow + PKCE (S256), with no secret.

| `client_id` | Frontend | Local return URL |
|---|---|---|
| `pharmacy-sentinel` | G2 Pharmacy Sentinel | `http://localhost:5173/auth/callback` |
| `g1-portal` | G1 space-selector-ui, g1-portal-ui | `http://localhost:5174/auth/callback`, `http://localhost:5173/auth/callback` |
| `supervision-dashboard` | Super admin supervision screen | `http://localhost:5175/auth/callback` |
| `macert-soc` | G4 S3 frontend | `http://localhost:5176/auth/callback` |

For the server, send G1 your frontend's real return URL: it must match exactly. A working example of the flow: `space-selector-ui/src/auth/oidc.ts`.

## Not shared

The platform's own secrets are not in this file and are not shared: the back-office client (full account administration), the super admin password, the signing key, the database and Redis passwords. Ask G1 if you need an account created or changed.
