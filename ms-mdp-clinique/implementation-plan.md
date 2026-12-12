# S4 — Implementation Plan `ms-mdp-clinique`

> The blueprint of the work. 2 people, 5 phases, dependency-driven (no timeline).
> Companion to `conventions.md` (internal rules) and the 3 reference docs.
> Last updated: 2026-12-10.

---

## 1. Context

- **Service**: `ms-mdp-clinique` (S4 — DPI Clinique), port 8012, gateway route `/fhir/v1/mdp/**`.
- **Stack**: Spring Boot 3.5 / Java 21, MongoDB, MinIO, Kafka, React (portal). Locked per Truth doc §8.3.
- **Team**: 2 people, split on read vs write (Option B).
- **Source of truth for the model, API, and permission matrix**: `DPI_Reference.md`.
- **Source of truth for our internal rules**: `conventions.md`.

This file says **what gets built, in what order, by whom**. It does not re-spec the model — that's in DPI_Reference.

---

## 2. Team split (ref: `conventions.md`)

### Person 1 — Reads + external read consumers + portal

- All FHIR `GET`s from DPI_Ref §4.2 (Patient, Encounter, Observation, Condition, Allergy, MedicationRequest, MedicationDispense, DiagnosticReport, DocumentReference, Composition, AuditEvent)
- `$everything` bundle assembly
- Search-param translation
- FHIR façade — read-side mappers (internal doc → FHIR R4 JSON)
- MinIO streaming `GET /files/{storage_key}`
- External read integrations: G5 Exchange / Reception / Scribe / Discharge, G2 Pharmacy Sentinel (scoped read)
- Patient portal (React, dossier view, consent toggle UI)

### Person 2 — Writes + Kafka + audit + enforcement + skeleton

- Walking skeleton (Phase 1)
- All FHIR writes (`POST`, `PATCH`) from DPI_Ref §4.2
- Write-side mappers (FHIR → internal doc)
- Permission matrix enforcement (DPI_Ref §4.3)
- AuditEvent writer + agent-role resolution — agent key = `uid` (always from the JWT; supersedes the INPE-preferred rule), event carries `etablissement_actif` (→ FHIR `source.site`), plus minimal read-logging (one `R` per dossier access) so M4 + anomaly detection have data
- Kafka Topic B consumer (merge G5 payloads into Mongo)
- Kafka Topic A producer (consent-gated, full dossier as a FHIR Bundle via Person 1's `EverythingService`)
- MinIO upload `POST /files`
- Consent endpoint (`PUT /fhir/v1/mdp/patient/{ins}/research-consent`) — (non-FHIR endpoint, snake_case body, but must sit under `/fhir/v1/mdp/**` — our only gateway route, and the gateway does no path rewriting.)
- Supervision stats endpoint (`GET /fhir/v1/mdp/stats`) for G3's Hub — operational counts only, scope-gated
- S3 (maCERT) integration: `sub=ms-macert-soc` permission branch for `AuditEvent` (M4) + outbound `ACCES_ANORMAL` alert sender to the common gate

### Shared / coordination
- Mongo schema (3 collections, agreed before repo code is written)
- FHIR mapper conventions (naming, references, date formats)
- Role strings (G1's uppercase values, used as-is by the matrix)
- Local `docker-compose.yml` (Person 2 ships v1, both update)

---

## 3. Phase dependency graph

```
Phase 1 — Foundation
    │
    └──► Phase 2 — First end-to-end slice (serial gate — both halves must click)
            │
            └──► Phase 3 — Fill FHIR coverage + matrix + MinIO
                    │
                    ├──► Phase 4a — Kafka (Person 2)       ─┐
                    │                                       │
                    ├──► Phase 4b — Portal + consent (P1)  ─┼──► Phase 5 — Scenarios + demo
                    │                                       │
                    └──► Phase 4c — S3 alerts (Person 2)   ─┘
```

**Serial gates**: Phase 1 → 2 → 3 → (4a+4b) → 5.
**Parallel windows**: inside every phase except Phase 2, the two people work in parallel on their own halves.

---

## 4. Phase 1 — Foundation

**Goal**: both people can start their halves against a running service with real data.

**Status** (2026-12-05): Complete ✅ (Person 2's skeleton/persistence + Person 1's portal scaffold and static FHIR mapper spike).

**Person 2 — skeleton + persistence** ✅
- Spring Boot 3.5 / Java 21 project, Maven wrapper, groupId `com.g4`
- Dependencies: web, data-mongodb, oauth2-resource-server, actuator, netflix-eureka-client, micrometer-registry-prometheus, kafka, minio client, springdoc-openapi
- JWKS resource-server config (issuer, audience, JWKS URL from env)
- Eureka client registration as `ms-mdp-clinique`
- Mongo config + connection
- `@Document` classes: `Patient`, `Consultation`, `AuditEvent` (full fields per DPI_Ref §2)
- Spring Data repositories (empty interfaces)
- Index declarations (see `conventions.md` §1)
- Seed loader (`SeedRunner`, dev-only) that inserts Salma from DPI_Ref §5
- `/health`, `/metrics`, `/docs` endpoints wired to the paths in `conventions.md` §11
- Dockerfile
- Minimal `docker-compose.yml` with the service + Mongo, plus Mongo Express (`:8081`, dev database viewer) and a local `service-registry` (`:8761`) built from the shared folder — it has no Dockerfile and no root-compose entry

Carried into Phase 2: the JWT validation with a real `ms-identite-ins` token is wired but not yet exercised.

**Person 1 — parallel work (no backend dependency)** ✅
- React + Vite + TS portal scaffold (align with `g1-portal-ui` structure)
- Routing shell: `/dossier`, `/consent` (`/login` removed per G1 upstream JWT flow)
- Static FHIR mapping spike: `PatientMapper` and `EncounterMapper` written against the DPI_Ref §5 JSON fixtures (no Mongo yet) — proves the mapper shape before Phase 2

**Shared — 30-min joint session at Phase 1 start**
- Confirm Mongo field names (anywhere the reference is ambiguous)
- Confirm mapper package layout and naming
- Confirm the role strings both halves check (G1's uppercase values)

**Done when**
- `docker-compose up` brings up a service that registers in Eureka, answers `/health`, and has Salma queryable via a Mongo shell
- Person 1's portal shell renders a blank dossier page
- Person 1's static mapper spike produces valid FHIR JSON for Salma

**Blocks**: Phase 2 cannot start without the skeleton running.

---

## 5. Phase 2 — First end-to-end slice (serial gate)

**Goal**: prove the write → read loop works through both halves, with permissions and audit wired. This is the most important phase — don't skip steps to save time.

**Status** (2026-12-05): Complete ✅ — Person 2's write + enforcement half and Person 1's first reads are built; the POST → GET round trip and wrong-role FORBIDDEN + AuditEvent checks pass end-to-end.

**Person 1 — first reads** ✅
- `GET /fhir/v1/mdp/Patient?identifier={ins}` → returns Salma as a FHIR Patient
- `GET /fhir/v1/mdp/Patient/{id}`
- `GET /fhir/v1/mdp/Encounter?patient={id}`
- Full read-side mapper for Patient and Encounter

**Person 2 — first write + enforcement** (done)
- Insurance is S4-owned: `Patient.insurance` lives only in our `patients` collection and every dossier carries it (project-simulation decision: seed data always has it; later Patient-create flows must too). Encounter create looks up the patient, builds the `Consultation` and saves; 404 and audit (outcome 4) when the patient is absent. No outbound call to `ms-identite-ins`.
- The permission matrix uses G1's uppercase role values directly (`RECEPTIONNISTE`, `MEDECIN`, `PHARMACIEN`, `PATIENT`, `ANALYSTE_CERT`); `AuditEvent.agent.role` stores the same shape.
- `POST /fhir/v1/mdp/Encounter` creates a `Consultation` in Mongo; id from the `counters` collection (`cons-NNN`, atomic `findAndModify $inc`). `doctor` is empty at create and assigned by a later PATCH (DPI_Reference §2.2 reworded to match, agreed with Person 1).
- `PermissionMatrixFilter` enforces DPI_Reference §4.3 for Encounter writes: Réception (`RECEPTIONNISTE`) only. Médecin is `PATCH` only in §4.3.
- `AuditEventService.record(...)` writes both success (outcome 0) and refusal (outcome 4). `agent.identity` is the JWT `uid`, else the token subject (machines); `inpe` and `etablissement_actif` are stored beside it (changed 2026-12-06: it used to be the `inpe`, else `uid:<uid>`).
- Write-side `EncounterMapper` (FHIR payload → internal `Consultation`).
- Dev-only `/dev/mint-token`, gated by profile `dev` + `mdp.dev.token-mint.enabled`, mints RS256 tokens shaped like G1's for local curl testing. While on, real identity tokens are rejected.
- Covered by unit tests and a full write path against Testcontainers Mongo through the real security chain.

**Shared — mapper conventions session**
- Agree how references are built, how embedded sub-resources map (observations, diagnoses, etc.)
- Agree how refusals are logged (shape of the AuditEvent on `outcome=4`)

**Integration checkpoint**
- Both run service locally, Person 2 posts a new Encounter, Person 1 queries it back. Round trip proves:
  - Permission filter accepts a valid caller
  - Mongo write + read see the same doc
  - FHIR mapping is consistent between write and read sides
  - AuditEvent is in the collection

**Done when**
- The POST → GET round trip succeeds end-to-end
- A POST with a wrong-role JWT returns a FORBIDDEN error envelope AND writes an AuditEvent with `outcome=4`

**Blocks**: Phase 3 — don't expand until this works. Divergence here compounds.

---

## 6. Phase 3 — Fill FHIR coverage + matrix + MinIO

**Goal**: every route in DPI_Ref §4.2 answers. Matrix fully applied. Files uploadable and downloadable.

**Status** (2026-12-06): Person 1's read catalog, `$everything`, `AuditEvent` forensic search, and MinIO streaming are built ✅. Of Person 2's part, `GET /fhir/v1/mdp/stats`, `PATCH Encounter` (reception, assigned doctor), `POST Observation`, `POST Composition`, `POST MedicationRequest` (assigned doctor) and `POST AllergyIntolerance` (doctor who has seen the patient) are built ✅, as are the read side of the matrix for user roles and `ms-macert-soc` (`ReadPermissionFilter`), read auditing, `uid` as the audit agent key and a local MinIO ✅. `DocumentReference`, `POST /files` and consent followed. No G5 / G2 service scope is needed (closed 2026-12-07, `BACKLOG.md`, read access for other services). The dispensation write moved to Phase 4a (Kafka Topic C, decided 6 Dec 2026).

Open on `POST Observation`:
- A wrong observation cannot be marked as such: the model has no `status`, so the correction sits beside the original. Adding one is a schema change, to agree with Person 1.
- A `valueString` result has no unit (the seed's `"140/90"` has `mmHg`).
- Fields we do not store (`note`, `interpretation`, `component`…) are ignored without an error.
- No idempotency key: a request sent twice creates two observations.
- The `201` shape (`ObservationMapper.toFhirSummary`) differs from the read one (no LOINC `system`, another date format). Merging them would change the response: not decided.

**Person 1 — reads out to full catalog** ✅
- Remaining GETs: `Observation`, `Condition`, `AllergyIntolerance`, `MedicationRequest` (+ `status=active`), `MedicationDispense`, `DiagnosticReport`, `DocumentReference`, `Composition`
- `GET /fhir/v1/mdp/Patient/{id}/$everything` (bundle assembly — new `EverythingService`); the same serialization feeds Topic A, so include `Organization` + `DiagnosticReport` and set `Patient.identifier.system=urn:ma:ins` / `Organization.identifier.system=urn:ma:etablissement` (FHIR Bundle for G3)
- `GET /fhir/v1/mdp/AuditEvent` with agent + date filters (S3 M4 forensic query): FHIR `searchset` with `agent.who.identifier.value = uid`, `agent.network.address`, `entity.what.reference = Patient/{id}`, `source.site`; `_count` + `next` paging; `agent` matches the stored `uid`. Calls `AuditEventService.record` on each dossier read (minimal read-logging hook).
- `GET /fhir/v1/mdp/files/{storage_key}` streaming from MinIO (auth + matrix check → stream bytes)
- Search-param translation (date ranges, `?category=`, `?code=`, `?practitioner=`)
- First smoke integration with G5 Exchange & G2 Pharmacy Sentinel teams — share endpoint URLs + sample responses

**Person 2 — writes out to full catalog + matrix**
- Remaining writes: (✅ `POST DocumentReference` for the assigned doctor, G5 clients not yet; ✅ `PATCH Encounter` for user roles, ✅ `POST Observation`, ✅ `POST Composition`, ✅ `POST MedicationRequest`, ✅ `POST AllergyIntolerance`)
  - ✅ Schema add on `prescriptions[]` (Topic A bundle follows the read mapper): `dureeTraitement` (treatment duration in days, doctor-entered) → FHIR `MedicationRequest.dispenseRequest.expectedSupplyDuration`; carry it through `POST MedicationRequest`, the read mapper, and the Topic A bundle (schema change → ping Person 1)
- ✅ `GET` / `PUT /fhir/v1/mdp/patient/{ins}/research-consent` (patient-only, JWT `ins` claim = `{ins}`)
- ✅ `POST /fhir/v1/mdp/files` multipart upload → MinIO → returns `storage_key` (assigned doctor)
- ✅ Matrix wired for the user roles of DPI_Ref §4.3 (Médecin, Réception, Patient, Pharmacien, Analyste CERT). The Scribe / Discharge / Exchange system clients are not built: none was requested (`BACKLOG.md`, read access for other services)
- ✅ Scoped reads enforced:
  - Pharmacien → only active MedicationRequest + minimal Patient + Allergies
  - Patient self → only their own `$everything`
  - Analyste CERT → only AuditEvent search
  - Machine caller `sub=ms-macert-soc` (S3 M4) → `GET AuditEvent` only — service-token branch, not a user role
- ✅ AuditEvent writing on all writes + all scoped reads + all MinIO accesses; **plus minimal read-logging** (one `R` per dossier access) for M4 + anomaly detection; every event carries `uid` (agent key) and `etablissement_actif` (→ `source.site`)
- ~~`POST MedicationDispense`~~ → replaced by the Topic C consumer (Phase 4a). `pharmacien.nom` / `pharmacie.nom` stay optional (G2 sends references only)
- ✅ `GET /fhir/v1/mdp/stats` — supervision endpoint for G3's Hub (`ms-entrepot-omop`), hourly pull. Non-FHIR, snake_case, G3's fixed envelope (`source` = `dpi`, `genere_le`, `elements[]`). **Operational counts only, no PII** (G3 derives clinical stats from the Topic A dossiers themselves). Elements: `consultations_total`, `documents_crees_total` (attached documents), `ecritures_refusees` (`AuditEvent outcome=4`). Gated on service scope `stats.read` (machine caller = the Hub's client), not a user role. In `/docs` OpenAPI, sample in `doc/payloads/stats.json`.
  - ✅ `ecritures_refusees` counts refused writes only (action `C` or `U`), now that refused reads are audited.
  - Open: a refused `/stats` call is not audited, although `conventions.md` §4 asks for every refusal to be.

**Not the same as Kafka Topic A.** Topic A ships the patient dossiers (record-level, consent-gated); `/stats` ships only our service's operational numbers. Both stay.

**Done when**
- Every route in DPI_Ref §4.2 answers 2xx under the right role and 403 under the wrong role
- Every write + scoped read + MinIO access produces an AuditEvent entry
- Salma's dossier can be fully reconstructed via `$everything`
- `GET /fhir/v1/mdp/stats` returns a valid G3 envelope with a `stats.read` token, `403` without the scope and `401` without a token ✅

**Blocks**: Phase 4 (both halves).

---

## 7. Phase 4 — Kafka + portal (parallel halves)

### Phase 4a — Kafka (Person 2)

**Goal**: dossier updates flow in from G5 and G2 and out to G3, all idempotent, all audited.

**Status** (2026-12-10): built ✅ and checked locally (Java tests; `verify/README.md`, modes A, F and G). Not yet run on the deployment's broker.

- ✅ Add Kafka broker to our local `docker-compose.yml` (single broker, KRaft, `apache/kafka:4.4.0` as in the root compose; `kafka-init` creates the topics we use)
- ✅ **Topic B consumer**: `g5.discharge.finalized`, built to G5's discharge contract (`conventions.md` §6); S4's insurance, consent and dispensations are never overwritten. Open points against G5's publisher: `BACKLOG.md`
  - Read the envelope and its FHIR Bundle (`Patient`, `Encounter`, `DocumentReference`)
  - Upsert Patient doc + upsert each Consultation doc; text and JSON documents make the visit report, files go to MinIO
  - On a patient or consultation we already hold, our values win; the discharge prescription also becomes `active` prescriptions
  - Log AuditEvent (`system`, `groupe-e.unknown`)
  - Idempotence: skip an `eventId` already applied. No answer goes back to G5
  - If `patient.research_consent.granted == true`, trigger Topic A publish
- ✅ **Topic C consumer** (dispensation from G2, on `g2.dispensation.private.completed` and `g4.dispensation.public.completed`; contract in `DPI_Reference.md` §4.6, `conventions.md` §6). Built, and it publishes on Topic A through `DossierPublicationService`
  - Read the nine required values from the FHIR `MedicationDispense`; ignore the rest
  - Find the consultation by `prescriptions.id`; skip a replayed `identifier`
  - Atomic push into that prescription's `dispensations[]` (S4 assigns `id`, fixes `status=completed`)
  - AuditEvent `dispensation_recorded` (agent: system `groupe-b.pharmacy-sentinel`); reject only unreadable messages, a missing required value or an unknown prescription, to `<topic>.dlq` with an `outcome=4` event
  - Add the indexes `prescriptions.id` and `prescriptions.dispensations.identifier`; trigger Topic A if consent granted
  - ✅ The `MedicationDispense` read mapper exposes the new `identifier` and reports the dispensed drug
- ✅ **Topic A producer**: `g4.dossier.research-consented`. Built for the write paths we own (MedicationRequest, AllergyIntolerance, Composition, Observation, DocumentReference, Topic C dispensation; not Encounter create / PATCH) as `DossierPublicationService` → `TopicAProducer`, and the Topic B consumer calls it too
  - Payload: the patient's full dossier as a **FHIR R4 Bundle** — reuse Person 1's `EverythingService`/mappers (the `$everything` serialization, `Organization` and `DiagnosticReport` included, with the minimal Patient); do not re-serialize in the producer
  - `Patient.identifier.system = urn:ma:ins`, `Organization.identifier.system = urn:ma:etablissement`
  - Exclude: attached-file binaries (`DocumentReference` only), AuditEvent, consent field
  - Key: patient INS
  - Trigger: a durable write on a consented patient (from the clinical write endpoints + from Topic B consume)
  - ✅ Person 1's FHIR read side (`EverythingService`, incl. `Organization`/`DiagnosticReport`) is in, and the producer reuses it
- ✅ Trigger hooked into the clinical write paths and the Topic B consumer

**Done when**
- A mock Topic B message merges into Mongo cleanly, including a replay
- A mock Topic C message adds one dispensation to the right prescription, a replay adds nothing, and an unknown prescription lands in the dead-letter topic
- A write on a consented patient publishes a Topic A message visible in a local consumer

### Phase 4b — Portal + consent (Person 1) ✅

**Goal**: patient can see their dossier and toggle research consent.

**Status** (2026-12-09): Portal built ✅ — dossier view (`$everything`), file download (`GET /files/{storage_key}`), consent toggle that shows the stored value, and `mdp-portal` container in `docker-compose.yml`. The consent endpoint (Person 2, §2) was checked with a real patient token. Sign-in through G1 (OIDC, authorization code + PKCE) is in the portal, built by Person 2 with Person 1's agreement; G1 registered the `mdp-portal` client (2026-12-10); the login on the deployment is still to be tested (`BACKLOG.md`, portal sign-in).

- Sign-in: OIDC through the gateway when `VITE_OIDC_AUTHORITY` is set (callback `/auth/callback`); otherwise the `?token=` development fallback. The token is decoded for `ins` — no `/login` route
- Dossier view page: calls `GET /fhir/v1/mdp/Patient/{patientId}/$everything` scoped to own INS
- Renders Patient header, Conditions (`problem-list-item` + `encounter-diagnosis`), Allergies, Encounters list, per-Encounter detail (Observations, Prescriptions + Dispensations, Procedures, Compositions)
- Attached documents: click → `GET /fhir/v1/mdp/files/{storage_key}` streamed
- Consent toggle UI → reads with `GET`, saves with `PUT /fhir/v1/mdp/patient/{ins}/research-consent`
- Portal served from its own container (`mdp-portal`) in `docker-compose.yml` (Person 1 adds the block, Person 2 reviews)

**Done when**
- A patient JWT logs in, sees their full dossier, toggles consent on/off, and the toggle round-trips to Mongo

### Phase 4c — S3 security alerts (Person 2)

**Goal**: S4 reports abnormal and out-of-establishment access to the S3 maCERT common gate.

- [x] `integration/macert` outbound client → `POST /api/v1/macert/evenements` (via gateway)
- [x] `client_credentials` token (`sub=ms-mdp-clinique`, audience `platform-api`) — depends on G1 minting our client
- [x] Detect `ACCES_ANORMAL` from the read log: ≥50 distinct dossiers/h, or ≥10 between 00:00–05:00 (`Africa/Casablanca`), per account
- [x] Outbox + non-blocking retry (1 min / 5 min / 15 min, then hourly for 24 h, same key); stable `Idempotency-Key`; anti-avalanche (here: one alert per account per hour); payload carries **no PII**
- [x] Detect `ACCES_HORS_ETABLISSEMENT` from the read log: a receptionist reads a patient followed only at other establishments; `MOYEN`/`GRAVE`, same outbox, one per account per hour (`conventions.md` §3)

**Done when**
- [x] A simulated access burst produces one `ACCES_ANORMAL` alert accepted by S3 (or a local stub), idempotent on resend — accepted by the real S3 on 2026-12-08 (`BACKLOG.md`, S3 alerts)
- [x] A receptionist reading a patient followed only elsewhere queues one `ACCES_HORS_ETABLISSEMENT` alert, and the same read from the patient's establishment none (local stack, 2026-12-09)
- [x] Both alert types sent to the real S3 on one local network, behind the reads of a real `CHU-RAB-01` receptionist: `202`, held by S3 as ours (2026-12-09). S3's own investigation then read our `AuditEvent` log with its real client: it found a paging bug on S3's side, worked around here (`BACKLOG.md`, S3 alerts)
- [ ] The same run through the live gateway

### Converges to Phase 5
4a, 4b and 4c must be done before Phase 5 starts.

---

## 8. Phase 5 — Scenarios + demo

**Goal**: real end-to-end runs of the project scenarios against our stack, deployed.

- **Scenario 2 (consultation)**: G5 Reception creates Encounter → Scribe POSTs Composition + Observations → G5 publishes the discharge on Topic B → S4 consumes → if consent, Topic A publishes
- **Scenario 5 (patient portal + consent)**: patient logs in, sees dossier, toggles consent, we verify Topic A behavior changes accordingly
- **Scenario 7 (pharmacy)**: G2 Pharmacy Sentinel reads active prescriptions by INS (scoped), then publishes the dispensation on Kafka Topic C (one topic per pharmacy sector); our consumer records it on the prescription (idempotent by `identifier`) and `AuditEvent` logs it
- Fix gaps other groups find when they plug in
- OpenAPI final pass at `/docs`
- Dockerfile cleanup, `docker-compose.yml` final version
- Deploy to Proxmox LXC container

**Done when**
- The three scenarios run end-to-end without manual intervention
- Service is reachable from the Proxmox deployment
- Demo video can be recorded against the live stack

---

## 9. Integration checkpoints

Hard moments where both halves (or external groups) must click. Don't skip these.

| # | Checkpoint | Who | Blocks |
|---|---|---|---|
| **C1** | Service runs locally, registers in Eureka, Salma in Mongo | Person 2 | Phase 2 start |
| **C2** | POST Encounter → GET Encounter round trip + refusal AuditEvent | Both | Phase 3 start |
| **C3** | Every DPI_Ref §4.2 route answers under correct roles | Both | Phase 4 start |
| **C4** | Topic B consumer + Topic A producer working on mock messages | Person 2 | Phase 5 start |
| **C5** | Portal full dossier view + consent toggle working end-to-end | Person 1 | Phase 5 start |
| **C6** | Scenario 2 runs end-to-end with G5 | Both + G5 | demo |
| **C7** | Scenario 7 runs end-to-end with G2 | Both + G2 | demo |

---

## 10. External dependencies

| Dep | Owner | Status | Mitigation |
|---|---|---|---|
| `inpe` claim in G1 JWT | G1 | ✅ Confirmed Dec 3 | — |
| `ms-mdp-clinique` `client_credentials` client (`sub=ms-mdp-clinique`) for outbound S3 alerts | G1 | ✅ Done Dec 5 — `aud=platform-api`, no scope; token at `/oauth2/token` (15-min), dev secret `mdp-clinique-secret` | Prod secret sent privately; gateway IP is Proxmox-dependent |
| S3 maCERT M4 auth | S3 (G4) | ✅ Confirmed Dec 5: accept `sub=ms-macert-soc` on `AuditEvent` only; `agent` search = G1 uid | — |
| Topic B payload shape | G5 | ✅ FHIR R4 Bundle in G5's envelope; publisher in class `main` `eb0fe1f` | Run with their service locally 2026-12-10 (`verify/README.md`, mode G) |
| Topic B name | G5 | ✅ `g5.discharge.finalized` (2026-12-10) | G5 expects no answer from us |
| Topic A consumer lives | G3 (`ms-entrepot-omop`) | ✅ Confirmed 2026-12-07 (reader built) | Listens on `g4.dossier.research-consented` |
| Topic A payload format | G3 (`ms-entrepot-omop`) | ✅ Decided: **FHIR R4 Bundle** (G3 required it + teacher ask) | Reuse read-side `EverythingService` (+ `Organization`/`DiagnosticReport` + `system` fields); topic name and INS key settled with G3 (2026-12-09) |
| `etablissements.csv` referential (one establishment code across the platform) | G3 (owns CSV) + G1 (emits it in `etablissement_actif`) + G5 (sends it as `serviceProvider`) | ✅ Resolved 2026-12-09 — G1 verified (class `main` `e8f5fee`), G5 confirmed | `organizations.json` holds G3's 9 codes; demo re-based on `CHU-RAB-01`. `ACCES_HORS_ETABLISSEMENT`, which needed them, is built. Pharmacies are not in the CSV |
| G1 exact role string list | G1 | ✅ Used as emitted, checked with real tokens (`verify/README.md`) | `PermissionMatrix` is one edit if strings change |
| PATIENT accounts in G1 | G1 | ✅ Done — accounts are created from an INS (`/api/v1/ins/comptes/patients`) and tokens carry `ins` | Tried with a real token 2026-12-08 (reads and consent) |
| Portal OIDC client `mdp-portal` | G1 | ✅ Registered 2026-12-10 | Left: SMTP on the server, then the login test on the deployment |
| `ms-macert-soc` `client_credentials` client, for S3's `AuditEvent` read | G1 | ✅ Merged into this branch 2026-12-09 (class `main` `e8f5fee`) | We check only `sub=ms-macert-soc`; shared test secret in `SHARED-TEST-CREDENTIALS.md`; run by the real S3 on 2026-12-09 (local, dev secret, no gateway); not yet against the live gateway |
| Resolved `role_actif` claim in JWT (currently `etablissement_actif` is just the establishment ID) | G1 | ✅ Decided 2026-12-07 — not pursued | Final rule = the fallback in `conventions.md` §4 (role used to pass the matrix); it labels the audit line only |
| G3 adds Kafka consumer for Topic A | G3 | ✅ Done — G3 confirmed 2026-12-07 their Topic A reader is built | Topic name settled: `g4.dossier.research-consented` (env var `KAFKA_TOPIC_A`) |
| `ms-facturation-amo` adds Kafka consumer for Topic B (today they only consume `paiement.ordonne`) | G1 | 🔸 Open — raise in GC | Not blocking us; nothing changes on our side |
| `stats.read` service scope for G3's Hub client | G1 | ✅ Done — G1's `entrepot-omop` client carries it | `/stats` exercised with that real token 2026-12-08 |
| G3 supervision collector needs our stats URL + element list | G3 (`ms-entrepot-omop`) | ✅ Sent; G3 confirmed Dec 5 they will add our source, `stats.json` and URL | Our URL is `/fhir/v1/mdp/stats` (not their `/api/v1/...` default — our only gateway route is `/fhir/v1/mdp/**`, no rewriting). Settled with G3 (2026-12-09) |
| Pharmacy Sentinel's REST URL | G2 | ✅ Handled on our side 2026-12-11 | They call `/fhir/v1/mdp/fhir/MedicationRequest`; we answer there too (`BACKLOG.md`, Topic C) |

Nothing here blocks Phases 1–3. The Phase 4c G1 client is minted (prod secret delivered privately). Everything else is already enough to build against.

---

## 11. Working rules

Rules that keep the two of you unstuck.

1. **Schema changes are never silent.** If you edit a Mongo field or a mapper signature, update `conventions.md` and ping the other person before merging.
2. **Stub, don't wait.** Any missing external dep gets a mock JSON file in `test/resources/` and a TODO. Never block a phase on another group.
3. **PR rule**: the other person reviews and approves before merge. No self-merge. No bypass on the shared coordination zone (Mongo, mappers, security).
4. **One mapping style.** Agreed in Phase 2 session, not renegotiated after.
5. **Sync at phase boundaries.** 20 min at the end of each phase — what landed, what's next, what hurt.
6. **Scope discipline.** This plan defines phases. If something is outside the current phase, note it in a `BACKLOG.md` and keep moving.
7. **Demo-ready at Phase 5 start.** Don't ship anything half-done into Phase 5 — fix it in Phase 3 or 4.
8. **Group chat for cross-group asks.** The 4 team-group GC is for things that touch other services. Internal S4 things stay between us.

---

## 12. Update protocol

- Edit this file when a phase completes or scope shifts.
- Bump the `Last updated` date at the top.
- Remove things that are no longer true (this is a blueprint, not a log).
- Only update at phase boundaries or when a decision changes.

---

*End — the blueprint.*
