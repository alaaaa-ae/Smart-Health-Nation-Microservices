# `verify/` — throwaway end-to-end stack (dev only)

A disposable Docker stack and script to exercise `ms-mdp-clinique` against a **real**
`ms-identite-ins` with **real tokens** — the checks the main `docker-compose.yml` can't do, because
it ships neither the identity service nor the gateway.

Not part of the service. Dev-only, local-only, never deployed. Everything here uses dev secrets and
`tmpfs` (no named volumes), so a plain `down` leaves nothing behind.

## Files
- `compose.yml` — project **`g4-verify`**: `ms-identite-ins` (+ `mysql`) and `ms-mdp-clinique`
  (+ `mongo`, `minio`, `kafka`), one network, built from source with relative paths. Both services
  share `IDENTITY_ISSUER=http://ms-identite-ins:8001` so the token `iss` validates.
- `check.py` — the end-to-end checks (Python 3, standard library only; drives `docker compose exec`).
- `login.mjs`, `selector-login.mjs` — the browser checks (modes E and H); `browser.mjs` is what they share.

## Prerequisites
- Docker running; ports `8001` and `8012` free.
- No local JDK needed — both services build inside their images.

## Mode A — real tokens (consent, reads, stats)
From this folder:
```bash
docker compose up -d --build
python -I check.py          # one PASS line per check, ends with ALL PASSED
docker compose down         # throwaway: no -v needed, nothing persists
```
`check.py` logs in a **real** patient (OTP flow, code read from the identity log) and verifies, with
real tokens:
- `GET …/$everything` and file download on the patient's own dossier → 200;
- `PUT …/research-consent` on/off → stored in Mongo as `granted` / `updated_by=patient`;
- the consent toggle publishes nothing on Topic A, but the **next** dossier change (a Topic C
  dispensation) does, and after consent-off it does not;
- `GET …/research-consent` returns what is stored, and each read is audited;
- both consent operations carry their responses and examples in `/docs/openapi.json`;
- another patient's dossier and consent → 403; no token → 401;
- `GET …/stats` → 200 with `entrepot-omop` (`stats.read`), 403 without the scope, 401 without a token.

### The INS match (why `check.py` inserts a patient)
Real patient tokens carry a G1 identity INS (`INS-MA-2026-77120345`, CIN `CD789012`), but our seed
patient is `INS-0000000001`. `check.py` creates the G1 account, then **clones `pat-001` into a
`pat-900` carrying the G1 INS** (plus a consultation + a MinIO file) so the token resolves to a
dossier. `pat-001` stays as the "other patient" for the refusal checks. This needs the dev seed
loaded (`SPRING_PROFILES_ACTIVE=dev`, which `compose.yml` sets).

## Mode B — dev-minted tokens (M4 / `ms-macert-soc`)
To exercise the forensic `AuditEvent` read without the identity service, run with
the local token minter instead (it signs locally). Mode D uses the real `ms-macert-soc` client:
```bash
MDP_DEV_TOKEN_MINT_ENABLED=true docker compose up -d --build mongo minio minio-init kafka kafka-init ms-mdp-clinique
python -I check.py m4       # mints {"sub":"ms-macert-soc"}, seeds events, checks search, paging and refusals
docker compose down
```
While the minter is on, real identity tokens are rejected — so Modes A and B can't share one instance.

## Mode C — dev-minted tokens (`ACCES_HORS_ETABLISSEMENT`)
Alert detection runs only with a client secret; any value will do, since nothing here receives the alert.
```bash
MDP_DEV_TOKEN_MINT_ENABLED=true S4_SERVICE_CLIENT_SECRET=verify-only   docker compose up -d --build mongo minio minio-init kafka kafka-init ms-mdp-clinique
python -I check.py hors     # about 3 minutes: real reads, then one row in macert_alerts
docker compose down
```
It keeps the default delays and back-dates the read-log entries instead of waiting 20 minutes.

## Mode D — real G1 and real S3 (`integration`)
`compose.integration.yml` adds `ms-macert-soc` and its PostgreSQL, and points the services at each other
by Docker DNS. No gateway, no dev-minted token. Ports `8001`, `8011` and `8012` must be free. It needs
about 5 GB of memory and takes about 6 minutes once the images are built.
```bash
docker compose -p g4-integration -f compose.yml -f compose.integration.yml up -d --build
python -I check.py integration
docker compose -p g4-integration -f compose.yml -f compose.integration.yml down
```
It logs in a real receptionist and analyst, checks that both alert types reach S3 (`202`), then has S3
run its own investigation against our audit log.

Not covered: the api-gateway (routing, `X-Forwarded-*`, rate limits) and the shared deployment secret.

## Mode E — browser login rehearsal (real G1 identity + api-gateway)
`compose.login.yml` adds the `api-gateway` (+ Redis) and the **built** portal container, with the gateway's
public URL as the issuer. `login.mjs` drives headless Chrome through the patient login. Ports `8001`,
`8012`, `8080` and `5174` must be free. Needs Docker, Chrome, Python 3 and Node 22 or later.
```bash
docker compose -p g4-login -f compose.yml -f compose.login.yml up -d --build
node login.mjs               # PASS/FAIL lines for checks a to g, ends with ALL PASSED (about 2 minutes)
docker compose -p g4-login -f compose.yml -f compose.login.yml down
```
The browser reaches `portal.lan:5174` and `gateway.lan:8080`, names that only that Chrome maps to
`127.0.0.1`: plain http on a non-localhost origin, as on the deployment LAN. `mdp-portal` is registered
through `SPRING_APPLICATION_JSON`; no G1 file is changed. If a check fails, the script prints where the
browser was and keeps a screenshot and the network log.

Not covered: Eureka, the real e-mail delivery of the code (read from the identity log), and browsers
other than Chrome.

## Mode F — G5 discharge on Topic B (`topicb`)
Publishes G5's sample (`src/test/resources/topic-b/discharge-finalized.json`) on `g5.discharge.finalized` and checks
the stored dossier, the recorded `eventId`, an update of an existing dossier with a PDF,
a redelivery, a message built like G5's publisher (our own $everything plus four JSON documents), a pharmacist reading its
prescription and a Topic C dispensation against it, a copy taken before the
doctor finished the stay (which must not undo it), and a bundle that is refused. Its own project, so it never touches another stack.
```bash
MDP_DEV_TOKEN_MINT_ENABLED=true docker compose -p g4-verify-topicb up -d --build mongo minio minio-init kafka kafka-init ms-mdp-clinique
python -I check.py topicb
docker compose -p g4-verify-topicb down -v   # this project only: the check needs an empty database next time
```

## Mode G — G5's real discharge service (`g5`)
`compose.g5.yml` adds G5's `ms-hospital-discharge`, built unchanged from the repo, to the identity service and ours:
in-memory H2, no Scribe (so no external AI), no MySQL, no G5 portal, no gateway. Real accounts and tokens only.
Ports `8001`, `8012` and `8014` must be free. About 3 minutes once the images are built.
```bash
docker compose -p g4-verify-g5 -f compose.yml -f compose.g5.yml up -d --build
python -X utf8 -I check.py g5
docker compose -p g4-verify-g5 -f compose.yml -f compose.g5.yml down -v   # this project only
```
The doctor creates and validates the discharge through G5's API, then finishes the stay with `PATCH Encounter`;
reception generates the invoice and confirms the departure; G5 publishes on `g5.discharge.finalized`. It checks that
the event is applied, that the stay stays `finished` although G5's copy says `in-progress`, the visit report, the two
discharge medicines seen by a pharmacist, the audit entry, Topic A, a redelivery and a Topic C dispensation, and
prints the message size and the reads G5 made. The script needs an empty database: tear down before running it again.

## Mode H — from G1's space selector to our portal
`compose.selector.yml` adds G1's `space-selector-ui`, built unchanged, to mode E's stack. The selector's own dev and
preview servers use `5174` like our portal, so here it is on `5173`, at `selector.lan`; its link is built to our
portal and its login client (`g1-portal`) is given that address through environment settings. Ports `5173`, `5174`,
`8001`, `8012` and `8080` must be free.
```bash
docker compose -p g4-login -f compose.yml -f compose.login.yml -f compose.selector.yml up -d --build
node selector-login.mjs            # PASS/FAIL and SEEN lines for checks a to h, ends with ALL PASSED (about 2 minutes)
node selector-login.mjs --browse   # the same by hand: a visible Chrome; the one-time codes are printed here
docker compose -p g4-login -f compose.yml -f compose.login.yml -f compose.selector.yml down
```
It checks that a patient who signed in on the selector gets their own dossier in a new tab with no second CIN or code;
the multi-line visit report (a G5-shaped discharge sent on Topic B) at desktop and phone width; reload; a patient with
no dossier with us; and that a doctor is offered G5's portal, not ours. `SEEN` lines report what logging out on one side
does to the other, and the messages shown: they pass or fail nothing. `SHOTS=folder` keeps screenshots.

Not covered: the deployment addresses, Eureka, the real e-mail delivery of the code, and browsers other than Chrome.

## Java tests (no local JDK)
From `ms-mdp-clinique/`, in Git Bash:
```bash
MSYS_NO_PATHCONV=1 docker run --rm -v "$(pwd -W)":/src:ro -v mdp-m2:/root/.m2 -v //var/run/docker.sock:/var/run/docker.sock -e TESTCONTAINERS_HOST_OVERRIDE=host.docker.internal maven:3.9-eclipse-temurin-21 sh -c "mkdir /app && cp -r /src/pom.xml /src/src /src/doc /app/ && cd /app && mvn -B test"
```

## Rules of thumb
- Always use the project name each mode gives (**`g4-verify`**, set by `name:` in `compose.yml`, when it
  gives none). Never run `down -v`
  on your default `ms-mdp-clinique` project — that would wipe its Mongo volume.
- First run leaves anonymous build-cache images (`g4-verify-*`); `docker compose down` removes the
  containers and network, `tmpfs` data vanishes with them.
