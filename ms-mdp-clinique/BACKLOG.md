# Backlog

Items noted for later (`implementation-plan.md` §11, rule 6).

## Current status (2026-12-11)

**Built:** Phases 1 to 4 of `implementation-plan.md`. **Not done:** Phase 5, the scenarios against the deployment.

**Last checked locally (2026-12-10):** on the branch with the synced class `main` and S1's screens (`7e8255c2`), `verify/README.md` modes A, D, E, G and H, the ones that build or run code the sync changed: all passed. `g4-governance-ui`: 20 tests, type check and build passed. Before the sync (with S3's fix, `e735224`) every G4 test suite (Java: ours 326, S1 24, S2 50, S3 135; UI: our portal 13, S3's 47) and modes B, C and F passed too; not rerun, as the sync changes no G4 folder. After the second sync (`2b3e667c`): our 326 Java tests passed; nothing else rerun, as it changes no G4 folder.

**2026-12-11, G2's pharmacy** (we answer its prescription path and consume its two topics): our 328 Java tests, `verify/` mode A and demo take 3 passed. In take 3 G2's own service, built unchanged, read a discharge prescription from us through G1's gateway and its dispensation reached the patient's dossier and G3. Takes 1 and 2 and the other `verify/` modes were not rerun.

**Git (2026-12-10):** our work up to `214dff5` is merged into `main` (pull request #12, `bc30c4a`) and S1's into `main` too (pull request #13, `a8c9cdc`). S3's `next` link fix (`de2cab1`, `be63458`) is merged on our branch and reaches `main` with the next pull request. The class repo's `main` was then synced into ours (`cd276343`) and merged on our branch (`2c882386`, no conflict). It changes no G4 folder; it does change, among others, G1's identity service, space selector and api-gateway, and G2's services. A second sync (`2b3e667c`: G2's pharmacy screens, its office import, and pharmacy settings in the root compose) merges with no conflict and changes no G4 folder. `origin/feat/g4-governance-ui` has a newer commit (`6c4dd4de`, removes S1's placeholder page) that conflicts with S1's screens on our branch in three files of `g4-governance-ui`: not merged.

**Next:** push the demo work, then the pull request into `main`.

**Demo video (2026-12-11):** six takes built, rehearsed and recorded; what they show and how to run them: `demo/README.md`. Through G1's gateway and registry they ran what no `verify/` mode had: the alerts and S3's audit read behind the gateway, G3's Kafka consumer on our Topic A, S1's and S2's screens against their services, and S3's links with S1 and S2 in both directions. Rehearsals: takes 1 to 3 passed after take 4 was added, takes 4, 5 and 6 after the last changes, and take 2 after the label fixes below; takes 1 and 3 were not rerun after take 6 and those fixes.

**Labels fixed outside `ms-mdp-clinique/` (2026-12-11),** found while rehearsing take 6. S3's UI (`ms-macert-soc/ui`): the badge now shows S2's latest decision, not the first; the analyst's page no longer calls a certified AI uncertified; the declaration summary names the AI that was entered. S2's suspension screen (`g4-governance-ui`): « Gravité déclarée » is now « Classe de risque (S1) », which is what it shows. Tests and type check passed for both (47 and 20 tests).

**What the sync means for us** (read 2026-12-10): G1 added single logout (Portal sign-in), an `admin-ui` login client and public certification routes at the gateway; G2 added a Kafka producer (Topic C). Nothing to change on our side then; its path and topics were taken up on 2026-12-11 (Topic C).

**Also in that pull request:** S1's screens in `g4-governance-ui` (`e016a32`, then S1's build fix `1eb52cda`), merged on our branch; first tried against the services on 2026-12-11 (takes 4 and 5), as was S3 reading S1 (`fa086aa`, pull request #13; take 6). G1 has been sent our portal's address and role, and has confirmed them (Portal sign-in); G5 has been sent what the run found (Topic B).

**Waiting on others**

| Group | What is left |
|---|---|
| G5 | Make `eventId` unique; turn the publisher on (`DISCHARGE_KAFKA_ENABLED`) on the deployment; close the stay at discharge |
| G2 | Nothing blocking. When convenient: remove the second `fhir` in the prescriptions URL, so that we can drop our second route (Topic C) |
| Whoever runs the Kafka broker (`scripts/create-kafka-topics.sh`) | Create the two dispensation topics and their `.dlq`: the script only creates the old `g2.dispensation.completed` (Topic C) |
| G1 | SMTP on the server, so patients receive their login code |
| S1 | The registry (`GET /api/v1/ai-grc/registry`) answers 500 when the search is empty: `cast(:q as string)` in `AiSystemRepository.searchRegistry` |
| S2 | The upload field on the dossier page lists TXT and MD, which the service refuses, and leaves out DOCX and ZIP |
| S3 | Check that the gateway's 5 s response timeout suits an investigation of up to 10 pages |
| Fraud service (`ms-ia-fraude`) | Fix the address it calls us at, and agree how it is allowed to read (below) |

**To do on the deployment:** create the topics (Topic A; Topic B and both Topic C topics with their `.dlq`), open the portal from G1's selector as a real patient whose INS we hold, and run the alerts and S3's audit read through the live gateway.

**Open points on our side** (details in the sections below)
- Known, left as is: a repeated `eventId` from G5 drops a discharge silently (Topic B).
- Noted, not fixed: G5's Topic B message now names itself in a `source` header, which we do not read; our audit still says `groupe-e.unknown` (`conventions.md` §4).
- Closed 2026-12-10: logging out now carries over between the selector and our portal (Portal sign-in).
- Noted, not fixed: portal report layout and two messages seen in the selector test (Portal sign-in).
- Not decided: `POST` and `PATCH Encounter` publish nothing on Topic A (Topic A).
- Not decided: four leftovers whose removal would change behaviour or the build (Codebase cleanup).
- Done 2026-12-10: our `Encounter` also names the doctor in `participant.individual.identifier`, which the fraud service reads; its address and its token are still to be fixed on its side (below).

## Codebase cleanup

**Done 2026-12-10:** removed our answer to G5 on `g4.discharge.sync-ack`, unused code, files and CSS, the committed `portal/tsconfig.tsbuildinfo`, and outdated statements in the docs.

**Left, not decided** (each changes behaviour or the build):
- The portal's `?token=` development shortcut is also in a build with OIDC on: in a tab already signed in, an address carrying another token replaces it until the next renewal. A visitor with no session is sent to G1 first.
- `POST Observation` answers with a shape that differs from the read (`ObservationMapper.toFhirSummary` against `toFhir`: no LOINC `system`, another date format).
- A visit diagnosis gets its `dx-` id from its position in the list: `Consultation.Diagnosis` stores none, although `conventions.md` §1 says embedded entries do (TODO in `ConditionMapper`).
- `spring-boot-starter-validation` is in `pom.xml` and nothing uses it.

**Left over, safe to remove** (seen 2026-12-10, checking the docs): `TopicBRejected.source()` is always null, because G5's message names no service, so the audit agent is always `groupe-e.unknown`.

## Read access for other services

**Closed 2026-12-07.** Settled by G1's token contract (shared in the GC) and confirmed against the code. When a user is behind the call, G5/G2 forward that user's token and the matrix already governs it: G5 Exchange does this today (`setBearerAuth(user.accessToken())`), and `MEDECIN` / `RECEPTIONNISTE` / `PHARMACIEN` are enforced for reads and writes; dossier updates (Topic B) and dispensations (Topic C) reach us over Kafka, which carries no token. A service client is only for a call with **no user behind it** over HTTP — `client_credentials`, `sub=client_id`, no `roles`/`uid`, scopes only (the shape of the existing `ms-macert-soc` and `stats.read` branches). G1 has minted none for G5/G2 against S4 and none is requested. Messages sent to G5 and G2: forward the user token (`MEDECIN`/`RECEPTIONNISTE` for G5, `PHARMACIEN` for G2), else ask G1 for a service client + scope. **Reopen only if a group comes back needing a no-user HTTP call** — then G1 defines the scope and we add a `SCOPE_*` branch here and in `PermissionMatrix` (the comment there marks the spot).

## Patient `ins` claim

**Closed 2026-12-07.** The merged `ms-identite-ins` `AccessTokenCustomizer` emits `ins` for PATIENT accounts. G1 now creates those accounts (`/api/v1/ins/comptes/patients`, from an existing INS), so PATIENT tokens exist. **Tried with a real one 2026-12-08**: own `$everything` and file download, consent on and off, and a refusal on another dossier.

## Research consent endpoint

**Built 2026-12-08** (`conventions.md` §5): `PUT /fhir/v1/mdp/patient/{ins}/research-consent`. The toggle only stores the value: nothing goes on Topic A until the patient's next dossier change.

**Read route built 2026-12-09**: `GET` on the same path returns the stored value. **Closed 2026-12-09**: `ConsentPage` calls it on load and keeps the toggle disabled until the value arrives.

## Portal sign-in

**Built 2026-12-09** (`portal/src/auth/`): OIDC with G1, authorization code + PKCE, public client `mdp-portal`; hand-written because plain http on the LAN has no `crypto.subtle`. **Rehearsed locally 2026-12-09** against G1's own `ms-identite-ins` and `api-gateway` over plain http, with `mdp-portal` registered through environment settings: login, token claims, file download, consent, two silent renewals, reload and logout all worked. `docker-compose.yml` passes `VITE_OIDC_AUTHORITY`, `VITE_OIDC_CLIENT_ID` and `VITE_OIDC_SCOPE` to the `mdp-portal` image build; all are empty by default, so OIDC stays off unless set.

**G1 registered `mdp-portal` 2026-12-10** (message, and now in the class repo `main` at `4656d02`: `MDP_PORTAL_*` in `ms-identite-ins/.env.example`, `application.yml` and `application-dev.yml`, plus origin `http://172.16.1.224:5174` added to the gateway's `CORS_ALLOWED_ORIGINS`). Contract G1 gave: public client, authorization code + PKCE S256, no secret, scopes `openid profile`; redirect URIs `http://localhost:5174/auth/callback` and `http://172.16.1.224:5174/auth/callback`; post-logout `http://localhost:5174/` and `http://172.16.1.224:5174/`; CORS allows both origins; access token 15 min, refresh token 8 h rotated at each use (old one refused, keep the latest). Issuer is `http://localhost:8080` locally and `http://172.16.1.242:8080` on the server — build the image with that as `VITE_OIDC_AUTHORITY` (and give `ms-mdp-clinique` the same `IDENTITY_ISSUER`). Two notes from G1: URLs must match exactly (port, path, and the trailing `/` on logout), and `/connect/logout` needs the **latest** `id_token` in `id_token_hint` or it answers 400 — our `oidc.ts` already keeps the newest `id_token` each refresh and sends addresses built from the browser's origin, so run the portal on `localhost:5174` or `172.16.1.224:5174` (not `127.0.0.1`). Left: G1 sets SMTP on the server so patients receive the code, and the end-to-end login is tested on the deployment with a real patient whose INS also exists in our database.

**G1's space selector links to us (message and `main` `f5d87c1`, 2026-12-10):** a `PATIENT` gets a plain link to `http://172.16.1.224:5174/`, with no token passed. Nothing to change here: `main.tsx` already starts the login when the portal opens without a session, provided the image was built with `VITE_OIDC_AUTHORITY`. `MEDECIN` should keep going to G5: our portal only shows the signed-in patient's own dossier. **G1 confirmed 2026-12-10** it is set up that way: `PATIENT` to us, `MEDECIN` and `RECEPTIONNISTE` to G5.

**Tested from G1's selector 2026-12-10, locally** (`verify/README.md`, mode H; `space-selector-ui` built unchanged, `main` `eeb325d`). A `PATIENT` signs in once with CIN and code, sees only « Mon dossier médical », and gets their own dossier in a new tab without being asked again. It works because both log in on the same identity session; no token passes between them. Reload keeps the session. A patient with no dossier with us gets an empty page. A `MEDECIN` is offered G5's portal only, and our address typed by hand shows them no dossier. On the server this still needs the image built with `VITE_OIDC_AUTHORITY`, and G1's SMTP.

**Closed 2026-12-10 by G1's single logout** (in the synced `main`, mode H rerun): logging out in the portal or on the selector now ends the other one too. The other tab is refused at its next token renewal, and asks for the CIN when reloaded; an access token already issued stays valid until it expires (15 min). Nothing changed on our side.

**Before the sync, logging out did not carry over** (seen in the earlier run):
- Logout in the portal: the selector tab stays signed in and still renews its token; its link then asks for the CIN again.
- Logout on the selector: an open portal tab stays signed in, renews its token and shows the dossier after a reload; a new portal tab asks for the CIN. On a shared computer the dossier stays readable until that tab is closed or logged out. **G1 answered 2026-12-10 that this is intended**: each application keeps its own tokens, and a new login after the selector's logout asks for the CIN again. **Left as is**: the portal has its own « Déconnexion ». If reopened, on our side only: sign the patient out after a few minutes without activity.

**Seen in the same run, ours. Decided 2026-12-10: noted only, not fixed for now.**
- Each visit report section's first line follows its title on the same line (« Ordonnance de sortie : Ordonnance nécessaire : oui »). Line breaks and indentation are otherwise kept, at desktop and phone width.
- A patient with no dossier reads « Vous n'avez pas accès à cette ressource ou à ce patient. »
- A doctor on our address reads « Patient introuvable : {their e-mail} »: without an `ins` claim the portal asks for the dossier under the token's `sub`.

## Deployment MinIO image

The local stack uses `cgr.dev/chainguard/minio`, pinned by digest. Signature verification is out of scope (decided 2026-12-07); the deployment image is the deployment's own choice.

## Seed data

**Closed 2026-12-07**: not a bug. The seed file writes the doctor of `cons-042` as `INPE-000001`, as `DPI_Reference.md` §5 does, and `SeedRunner` rewrites it to `INPE000000001` when loading, so a doctor token with that `inpe` can reach `pat-001` and write to `cons-042`. A database seeded before that rewrite existed keeps the old value until it is reloaded.

## CIN lookup for the pharmacy flow

**Closed 2026-12-07.** G2 resolves the CIN to an INS with G1 first, then calls S4 with the INS, which our `?patient={id}` routes already accept (`findByIdOrIns`). No CIN search, `cin` index, or duplicate-CIN handling is needed on our side. Listed in `DPI_Reference.md` §6 (point 7).

## Fraud service reads (`ms-ia-fraude`)

Seen in `main` `eb0fe1f` (2026-12-10), not run. It simulates us by default (`USE_MOCK_EXTERNAL=true`). In real mode `external_clients.py` calls `/fhir/Encounter?patient=`, `/fhir/Patient/{ins}` and `/fhir/Patient/{ins}/$everything` under `FRAUDE_G4_BASE_URL`: our routes are `/fhir/v1/mdp/...`, which no base address turns those into. It sends a fixed token (`FRAUDE_G4_TOKEN`): if that is a service token, the matrix refuses it, and this is the no-user HTTP call that reopens "Read access for other services". **Doctor's INPE — done 2026-12-10:** it reads the doctor from `participant.individual.identifier.value`, which our `Encounter` now carries (`urn:ma:inpe`, `conventions.md` §2). **Still missing, on its side:** the address (`/fhir/v1/mdp/...`) and a token the matrix accepts (above). Our `Encounter?patient=` search already takes the INS.

## Topic C: left to settle

**Settled 2026-12-11: two topics, one per pharmacy sector**, as G2's code publishes them: `g2.dispensation.private.completed` and `g4.dispensation.public.completed`. We consume both (`KAFKA_TOPIC_C`, comma-separated), each with its own `<topic>.dlq`; the single `g2.dispensation.completed` is dropped on our side. The message key does not matter to us — each dispensation is idempotent by its own `identifier` (decided 2026-12-07).

**G2's prescription read: we answer it where they ask.** Their path is `/fhir/v1/mdp/fhir/MedicationRequest`, a constant (`DispensationClients.FHIR_PATH`); we serve that second path too, with the same permissions and audit as ours. Drop it once they remove the second `fhir`.

**Left, not ours:**
- The broker creates no topic by itself, and `scripts/create-kafka-topics.sh` creates only `g2.dispensation.completed`: the two sector topics and their `.dlq` (same partition count) are missing from the deployment.
- The root compose sets `PHARMACY_DISPENSATION_TOPIC`, which G2's code does not read (harmless: its defaults are the two names above).
- `ms-facturation-amo` (G1) is listed as a consumer of Topic C: it should be told the topics are now two.

Two follow-ups left by it:
- Closed 2026-12-07: the `MedicationDispense` reads (`$everything`, the search, Topic A) report the dispensed drug and expose the stored `identifier`. A dispensation that records no drug falls back to the prescription's.
- Closed 2026-12-07: the seed dispensation `disp-pres108-01` now carries `identifier` (`seed-disp-pres108-01`, a value G2 will not send), `medicament` and `atc_code`. A database seeded earlier keeps the old entry until it is reloaded.

## S3 alerts: left to settle

The abnormal-access and out-of-establishment alerts are built (`conventions.md` §3). **Real delivery checked 2026-12-08** against S3 at commit `eee5f6b` (since merged to `main`): a receptionist account logged in through `ms-identite-ins` opened three dossiers, our `macert_alerts` row turned `SENT` on the first attempt, and S3 stored the event and opened an incident. Local run with the dev profile secrets, direct calls (no gateway), the threshold lowered to 3 and shorter timers. To set outside that run: `MACERT_EVENTS_URL` and `IDENTITY_TOKEN_URI` (both default to `api-gateway`), `S4_SERVICE_CLIENT_SECRET` (nothing is sent without it), and `IDENTITY_ISSUER` equal to the issuer G1 puts in its tokens. The class code is now merged into this branch (2026-12-09): G1's updated `ms-identite-ins`, the `ms-macert-soc` client, and a shared test secret for the machine clients (`SHARED-TEST-CREDENTIALS.md` at the repo root; our client is `ms-mdp-clinique`, no scope, `aud=platform-api`). **Rerun 2026-12-09** against the real S3 and the merged `ms-identite-ins` on one local network (direct calls, no gateway, dev secrets, no dev-minted token): a real `CHU-RAB-01` receptionist read patients, and both alert types were `SENT` on the first attempt, answered `202` and held by S3 as ours (`ACCES_ANORMAL` on the day rule in one run, the night rule in another). What is left is to run the alerts against the **live gateway**, not only the local stack.

Follow-ups left by it:
- S3's `AuditEvent` read: **run 2026-12-09 by the real S3** with its own `ms-macert-soc` client (dev secret, no gateway). Its investigation read an account's accesses and parsed the date, action, dossier, establishment and IP from our Bundle, and we audited its pages under `sub=ms-macert-soc`. It found the paging bug below. Not yet run through the live gateway. We check only `sub=ms-macert-soc`, so the client's `comptes.lecture` scope does not matter.
- `ACCES_HORS_ETABLISSEMENT` — **built 2026-12-09** (`conventions.md` §3), as S3 asked. Checked on a local stack up to the queued `macert_alerts` row, then **sent to the real S3 on 2026-12-09** (`SENT`, `202`, held by S3 and grouped with the `ACCES_ANORMAL` of the same account). Decided 2026-12-09: queued about 20 min after the first such read; `MOYEN`, `GRAVE` from 5 patients; a consultation without an establishment is ignored; `GET /Encounter/{id}` by reception stays out of the read log, so consultations requested directly by id are not seen.
- **Establishment codes — resolved 2026-12-09.** One code across the platform: G3's `ms-entrepot-omop/data/etablissements.csv` (`{TYPE}-{VILLE}-{NUM}`, 9 hospitals in Fès, Rabat and Tanger). G1 emits it in `etablissement_actif`, validated against `identity.etablissements.codes` (verified in the class repo `main` at `e8f5fee`; the underscore form is retired). G5 confirmed on 2026-12-09 that it sends G1's value as `Organization/{code}`, without conversion. On our side `organizations.json` holds the 9 codes and the demo is re-based on `CHU-RAB-01`; `agent.etablissement` is still the token's value passed through verbatim. A real staff token carrying `CHU-RAB-01` ran against us on 2026-12-09 (login with CIN and one-time code on the merged `ms-identite-ins`, dossier reads, alert). Still open: pharmacies are not in G3's CSV (`PHARM-RAB-012` is our own demo value); a dev database seeded before this change keeps the old codes, because the seeder only inserts what is missing.
- The count includes every human role (a busy reception desk opening 50 dossiers in an hour raises an alert). Decided 2026-12-07: intended — no role is excluded.
- Closed 2026-12-07: the `next` link of our `AuditEvent` search is an absolute URL (`conventions.md` §5). To check at deployment: if S3 calls through the gateway, its address must match the gateway's `GATEWAY_TRUSTED_PROXIES`, or the gateway sends no `X-Forwarded-Host` and the link names our internal address. The value in `api-gateway/.env.example` covers `192.168.1.x`.
- **S3's investigation failed past 100 accesses — found 2026-12-09, worked around on our side (commit `2782b08`).** S3's `ClientHttpAuditS4` gives our `next` link to `RestClient.uri(String)`, a URI template, which encodes each `%` again: `%3A` reached us as `%253A`, we answered `400` and S3 showed a `502` with no result. The colons of a time now stay unencoded in the link (`conventions.md` §5). A `+` offset (`%2B`) would still break, but S3 sends UTC `Z`. **Fixed by S3** (`de2cab1`, `be63458`: they now follow the link as a `URI`), run against us on 2026-12-10 (mode D: all 102 accesses over more than one page). Our workaround does no harm and is left in place; the comment on `encode()` in `AuditEventReadController` describes S3 before the fix. **Still to ask S3:** check that the gateway's 5 s response timeout (`MACERT_RESPONSE_TIMEOUT_MS`) suits an investigation of up to 10 pages; use `comptes.lecture`, because G1 answers `400` to `comptes.gestion` for their client — **done**: it is the default of `MACERT_SCOPE_COMPTES` in `main` `eb0fe1f` (account lookups not run).

## Topic B: left to settle

**Built 2026-12-10 to G5's contract** (`conventions.md` §6). **G5's publisher is in `main` since `eb0fe1f` (2026-12-10)**, off by default (`DISCHARGE_KAFKA_ENABLED`). It sends our own `$everything` plus a `Composition` and four `application/json` documents (report, prescription, instructions, discharge decision), which we put in the stay's visit report. Run with their service on 2026-12-10 (below). The topics `g5.discharge.finalized` and its `.dlq` must be created on the shared broker, which creates none by itself.

**Decided 2026-12-10:** take G5's topic, envelope and sample as sent, without reopening them with questions (narrowed below: on what we already hold, our values win). The shared deployment plan (§4.3) has the same topic name and its `.dlq`.

**G5's REST calls — closed 2026-12-10** (class `main` `eb0fe1f`): their live client, `FhirG4DpiReadClient`, calls our `/fhir/v1/mdp` routes with the doctor's or receptionist's token. The old `HttpG4DpiClient`, which missed the prefix, is deprecated and not used. Their client is read-only: it creates and closes no consultation.

Open against G5's publisher (read in their code, 2026-12-10):
- **The discharge prescription was only text — fixed 2026-12-10** (`conventions.md` §6). A pharmacist's `MedicationRequest?status=active` did not return it, though `scenarios.md` expects it to. Each medicine now also becomes an `active` prescription of the stay, and Topic C dispensations can be recorded against it. Decided with it:
  - The validity starts on the departure date (in Morocco) and has no end: G5 sends no dates or number of refills, so the prescription stays listed as active.
  - `medicationCode` goes in the dosing text, not in `atc_code`: G5 does not say it is ATC. So these prescriptions have no coded medicine.
  - A medicine without a name, and a prescription document we cannot read, stay text only (logged).
- **A stale copy could undo a change — fixed 2026-12-10** (`conventions.md` §6). G5 reads our `$everything` once, at medical validation, and sends that copy after departure, up to 24 h later (their limit on the copy's age). We wrote what it carried, so a stay finished in between went back to `in-progress`, and a consultation's class, type, reason and dates and the patient's demographics were put back. Reproduced before the fix (tests and mode F). Decided with it:
  - On a patient or consultation we already hold, our values win: the Bundle only fills the empty ones. A discharge no longer changes a stay's status; that stays with `PATCH Encounter`. This narrows the 2026-12-10 choice to apply G5's mapping as sent.
  - The visit report and files are still written. The report a discharge replaces is kept in `compte_rendu_history`.
- **Nothing closes a stay at discharge** (read in their code, 2026-12-10): G5's `FhirG4DpiReadClient.closeEncounter` returns `false` and their message repeats our own `Encounter`, so a stay stays `in-progress` until its doctor sends `PATCH Encounter`.
- **A consultation reaches us from nowhere in G5's code** (checked 2026-12-10). The other docs say consultation content arrives through our REST write routes (`DPI_Reference.md` §4.2), not Topic B: the routes are ready, but no G5 client in the repo sends a write, and the Scribe has no real client for our API yet.
- **Closed 2026-12-10: G5 expects no answer from us** (kept simple on purpose; this supersedes their 2026-12-09 message, which asked for one). Their `README.md`, `API_REFERENCE.md` and `DISCHARGE_WORKFLOW.md` say so, their code has no consumer, and `PUBLISHED` means only that the broker accepted the message. We no longer send ours (`g4.discharge.sync-ack`, removed the same day): a discharge we refuse shows only in our `.dlq` and audit log.
- **Size.** The whole dossier travels in each message, with its documents inline; the broker's default limit is about 1 MB. Our test message was 12 KB.
- One title is mis-encoded in their source (`Compte rendu mÃ©dical validÃ©`, the report written without Scribe) and will show that way.

Follow-ups left by it:
- **Closed 2026-12-07, superseded 2026-12-10:** we had decided to let G5's copy overwrite what S4 wrote. The consumer built to G5's Bundle reads only `Patient`, `Encounter` and `DocumentReference`, so allergies, conditions and observations are not touched, and the item above settles the rest.
- **Closed 2026-12-10:** the consumer no longer rewrites a stay's `prescriptions[]`; it pushes the discharge's one by one, so a dispensation or prescription stored meanwhile is kept.
- **Closed 2026-12-07:** no new patient is entered through Topic B in the project, so a dossier created there without `insurance` does not arise in practice.
- The discharge envelope names no producing service and Kafka carries no token: the audit agent is `groupe-e.unknown`.

### Run with G5's real service (2026-12-10)

`verify/README.md`, mode G: their code unchanged (`main` `eeb325d`), real `ms-identite-ins` tokens, H2, no Scribe, no gateway. **The chain works:** validation, invoice, departure, publication, applied by us, the stay kept `finished` although their copy said `in-progress`, the four documents in the visit report, both medicines `active` for a pharmacist, one audit entry, Topic A, no duplicate on redelivery, a Topic C dispensation. Message: 12 216 bytes for a small dossier. No call of theirs was refused. Not covered: the gateway, MySQL, Scribe, their portal.

Found by the run:
- **A repeated `eventId` loses a discharge, and nobody is told.** Their id is `g5-discharge-{database row number}-finalized-v1`. After restarting their service (empty H2) a second patient's discharge got number 1 again: we logged "already applied, ignored", wrote and audited nothing, and they showed `PUBLISHED`. With MySQL this happens only if their database is recreated. **Decided 2026-12-10: no change on our side, noted only.** If reopened: the key could be `eventId` + `occurredAt` (their stored message repeats both on a redelivery), but the prescription ids `pres-g5-{dischargeId}-{NN}` would then also repeat across patients, and a Topic C dispensation finds its stay by that id.
- **One discharge makes the doctor's token read our `$everything` 30 times** (and search the patient 30 times) before departure; each is an entry in our read log. The abnormal-access alert counts distinct patients, so it is not raised by this.
- The decision section reads « Validé par : 2 »: they send the G1 `uid`.
- In `fhir` mode `POST /api/v1/discharge` also needs `patientIns` (read in their code); their `API_REFERENCE.md` names only `encounterId`.

## Topic A: left to settle

The producer is built (`conventions.md` §6). **Settled with G3 (2026-12-09):** the topic is `g4.dossier.research-consented` (setting `KAFKA_TOPIC_A`), which G3's reader listens on by default (class repo `main` at `e8f5fee`), and the message key is the INS. The shared broker creates no topic by itself.

**Run together (2026-12-10, `demo/`, take 3):** G3's consumer accepted our two messages into its Rabat region under a pseudonym, and its database held none of the patient's name, INS, CIN, e-mail or phone.

Follow-ups left by it:
- **No outbox** — a publish that fails (broker away) is logged and dropped, then made up for by the patient's next durable change. Decided 2026-12-07: acceptable to G3; no transactional outbox needed.
- The bundle is assembled on the thread of the write. Move it to an async executor if dossiers grow large enough to slow the API.
- **Not decided (seen 2026-12-10):** `POST` and `PATCH Encounter` publish nothing, although the trigger is described as any durable change. A new stay, a doctor's assignment or a closed stay reaches G3 only with the patient's next change that does publish.

