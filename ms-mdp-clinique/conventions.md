# S4 — Conventions internes `ms-mdp-clinique`

> Shared reference between the 2 people working on S4. Anything not here is per-person judgment.
> Last updated: 2026-12-10.

---

## 1. DB / Mongo

**Collections** (3, per DPI_Reference §2):
- `patients`
- `consultations`
- `audit_events`

Plus three technical collections, not part of the data model:
- `counters` (`_id` = counter name, `seq`): atomic source of the next `cons-NNN` / `aud-NNN` / `pres-NNN`, initialised from the highest id already stored. `pres-NNN` is global across consultations (counter `prescriptions`).
- `topic_b_events` (`_id` = G5's `eventId`, `processedAt`): the Topic B events already applied (§6).
- `macert_alerts` (`_id` = the `Idempotency-Key`): the outbox of alerts for S3 (§3): `compte_uid`, `type`, `rule` (`DAY`/`NIGHT` for `ACCES_ANORMAL`, `HORS_ETAB` for `ACCES_HORS_ETABLISSEMENT`), `created_at`, `payload` (the exact JSON sent, kept so a resend is byte-identical), `status` (`PENDING`/`SENT`/`FAILED`), `attempts`, `next_attempt_at`, `last_error`. Operational, **not** an AuditEvent: the alert is about the read log, not an access to a dossier.

**IDs** — string, following the reference convention (`pat-001`, `cons-042`, `aud-001`). Mongo `_id` **is** this string directly — no ObjectId, no separate field. Matches FHIR references 1-to-1 (`Patient/pat-001`).

**Sub-resource ID prefixes** (from `DPI_Reference.md` §5, pinned here so both mappers agree): `pres-` (prescriptions), `cond-` (conditions), `all-` (allergies), `obs-` (observations), `proc-` (procedures), `disp-` (dispensations), `doc-` (attached documents), `dx-` (visit diagnoses → `encounter-diagnosis` Condition). FHIR references build on these verbatim, e.g. `MedicationRequest/pres-108`, `MedicationDispense/disp-pres108-01`, `DocumentReference/doc-cons042-01`.

**Stored sub-resource IDs** — every embedded entry above carries an `id` field (also those where `DPI_Reference.md` §2 lists none), **except visit diagnoses**, whose `dx-` id the mapper computes from the position in the list (`BACKLOG.md`, Codebase cleanup):
- Format: `{prefix}-{parent id without its hyphen}-{NN}`, e.g. `all-pat001-01`, `cond-pat001-01`, `obs-cons042-01`, `proc-cons042-01`, `disp-pres108-01`, `doc-cons042-01`. Prescriptions keep the reference form `pres-108`; those made from G5's discharge prescription are `pres-g5-{dischargeId}-{NN}` (§6), which the counter ignores.
- Assigned when the entry is created, never changed afterwards. Next `NN` = highest existing number + 1 (not list size + 1).
- Never use `storage_key` as an ID: FHIR IDs allow no `/` and at most 64 characters.

**Derived IDs** (not stored, computed by the mappers from the consultation id):
- `Composition` (from `compte_rendu`): `comp-cons042`
- `DiagnosticReport` (aggregate of lab observations + lab documents, one per consultation): `diag-cons042`

**Fields added to the model of `DPI_Reference.md`**:
- `consultations.prescriptions[].dureeTraitement`: treatment duration in days → FHIR `MedicationRequest.dispenseRequest.expectedSupplyDuration` (written with unit `jours`, like `MedicationDispense.daysSupply`; `d` is also accepted on input).
- `consultations.prescriptions[].dispensations[].identifier`: G2's unique id of the dispensation (idempotency key of the Topic C consumer, §6).
- `consultations.compte_rendu_history[]`: earlier versions of `compte_rendu`, appended by each amendment and by a Topic B discharge that replaces the report, oldest first. Stored only: not mapped in the entity, not exposed by any read.

**Embedding rules** (locked):
- `Patient` embeds: `insurance`, `allergies[]`, `conditions[]`, `research_consent`
- `Consultation` embeds: `doctor`, `organization`, `observations[]`, `diagnoses[]`, `procedures[]`, `prescriptions[]` (and `prescriptions[].dispensations[]`), `compte_rendu`, `attached_documents[]`
- `AuditEvent` — own collection, **never** embedded

**Insurance ownership**: `Patient.insurance` is S4-owned. It lives only in our `patients` collection, S4 is its sole writer, and nothing is fetched from `ms-identite-ins`. Every dossier must carry it: seed data does, and any later Patient-create flow must too.

**Indexes**:
- `patients.ins` — unique
- `consultations.patient_id`
- `consultations.doctor.inpe`
- `consultations.prescriptions.id` and `consultations.prescriptions.dispensations.identifier` — with the Topic C consumer (§6)
- `audit_events.agent.identity + recorded` — compound (for S3 forensic query)
- `audit_events.entity.patient_id + recorded` — compound
- `audit_events.recorded` — descending, for the abnormal-access scan (§3), which reads every account's recent events

Field names follow DPI_Reference §2 exactly. No renaming.

---

## 2. FHIR mapping

**Package**: `com.g4.msmdpclinique.fhir.mapper`

**One mapper class per FHIR resource** (`PatientMapper`, `EncounterMapper`, `ObservationMapper`, …). Each exposes:
- `toFhir(internalDoc) → FhirResource`
- `fromFhir(fhirResource) → internalDoc` (write side only)

**Reference format**: `Patient/pat-001`, `Encounter/cons-042`, `Practitioner/INPE000000001`, `Organization/CHU-RAB-01`.

> ⚠️ **INPE is G1-owned and already live.** `ms-identite-ins` V7 ships `INPE` + 9 zero-padded digits (e.g. `INPE000000042`) as the `inpe` claim. Validate with `^INPE\d{9}$`. `DPI_Reference.md` §5 uses the older `INPE-000001` form — follow the implementation, not the reference, for this one field.

**Search params**: translated in the controller layer, not in repositories. Mapper only knows single docs. `$everything` is assembled in a dedicated `EverythingService`, not inside `PatientMapper`.

**Dates**: ISO-8601 with timezone offset. Mongo stores as `Date`; mappers emit ISO strings.

**Encounter read/write share one mapper**: `EncounterMapper.toFhir` is the read projection and also the `PATCH Encounter` response. Its `participant.individual` carries the stored doctor: `reference` = `Practitioner/{inpe}`, `identifier` = `{ "system": "urn:ma:inpe", "value": "{inpe}" }` (added 2026-12-10 for `ms-ia-fraude`, which reads only that), and `nom`/`prenom`/`specialite` (our additions to the FHIR Reference, §5) when present, so the read and the PATCH response are the same shape. The `POST Observation` response comes from `ObservationMapper.toFhirSummary`, which differs from the read projection `toFhir` (no LOINC `system`, another date format).

---

## 3. Security / auth

- JWKS from `IDENTITY_JWK_SET_URI` (default `http://ms-identite-ins:8001/oauth2/jwks`)
- Issuer: `IDENTITY_ISSUER`
- Audience: `platform-api`
- Algorithm: RS256
- JWT revalidated locally on every request (zero-trust, per shared G4 rule)

**Role shape**: the permission matrix is keyed on G1's `roles` claim values as emitted — `RECEPTIONNISTE`, `MEDECIN`, `PHARMACIEN`, `PATIENT`, `ANALYSTE_CERT`. No translation or case change. `AuthenticatedUser.matrixRoles()` returns them de-duplicated, without null or blank entries.

Machine callers (G5 Scribe/Discharge/Exchange, G3 Entrepôt) do not appear here — they have no `roles` claim and would be authorized by scope; none is defined for G5 (`BACKLOG.md`, read access for other services). The supervision endpoint `GET /fhir/v1/mdp/stats` is one such case: it is gated on the service scope `stats.read` (G3's Hub client), not on a user role. The S3 forensic read (`GET AuditEvent`, M4) is another: gated on the service identity `sub = ms-macert-soc` (no scope), `AuditEvent` only.

**Outbound service token** (when *we* call another service — currently S3's alert gate, Phase 4c): S4 authenticates as the `client_credentials` client **`ms-mdp-clinique`** (G1-minted Dec 5; `aud=platform-api`, no scope, `sub=ms-mdp-clinique`). Fetch a token from `IDENTITY_TOKEN_URI` with HTTP Basic `ms-mdp-clinique:<secret>` + `grant_type=client_credentials`. Id and secret are form-encoded before Base64 (RFC 6749 §2.3.1), otherwise G1 rejects a secret containing `+` or `%`. Tokens live **15 min** — request a fresh one on expiry, don't cache longer. Secret via env, never in Git.

**Abnormal-access alerts (built, Phase 4c).** `AbnormalAccessDetector` runs every 60 s over the read log (`audit_events`: `action=R`, `outcome=0`, `agent.type=human`, a patient on the entity; the forensic search and refused reads do not count). One account is reported with `ACCES_ANORMAL` (`cible=COMPTE`, `gravite_estimee=GRAVE`) when it opened **≥ 50 distinct patients in the last hour**, or **≥ 10 distinct patients since 00:00 local time while it is between 00:00 and 05:00 in `Africa/Casablanca`**. The same patient read again counts once. At most one alert per account in an hour (the cooldown also covers the other rule). The alert goes in the outbox `macert_alerts`, and `MacertAlertSender` posts it every 30 s: `Idempotency-Key` = the alert id (`mdp-ACCES_ANORMAL-<uid>-<epoch second>`), same body on every resend, retries after 1 min, 5 min, 15 min, then hourly, until 24 h; `400`/`403`/`409` and other refusals are final; a `401` fetches a new token once. The body holds the account `uid`, the establishment when all its reads agree on one, a count in the description and up to 20 audit-event ids as evidence — **no patient data**. Nothing runs until `S4_SERVICE_CLIENT_SECRET` is set (`MDP_MACERT_ENABLED=false` turns it off for good).

**Out-of-establishment alerts (built, Phase 4c).** `OutOfEstablishmentAccessDetector` runs every 60 s over the same read log and reports a **`RECEPTIONNISTE`** who successfully read the dossier of a patient with at least one non-cancelled consultation naming an establishment, and **none at the account's `etablissement_actif`** (`agent.etablissement` against `organization.id`). The read is never blocked. No alert for other roles, for a patient with no consultation, or for an account without an establishment; a consultation without an establishment is ignored. **Timing:** a read is judged only once it is **10 min** old, against the consultations as they are when the scan runs, so one registered just after the lookup clears it (and one cancelled by then does not). The first such read is held **10 min more**, so the alert, queued about 20 min after it, also counts those that follow. At most one `ACCES_HORS_ETABLISSEMENT` per account per hour, independent of `ACCES_ANORMAL`; each alert starts where the previous one stopped, so a read is reported once, and those made in the meantime go in the next. Reads older than about 2 h at scan time (service stopped, secret unset) are not judged. **Body:** `gravite_estimee` `MOYEN`, `GRAVE` from **5 distinct patients** in the alert; `cible=COMPTE`; `etablissement_id` = the account's establishment (omitted if the reads came from several); the description gives that establishment, the count and the times; up to 20 audit-event ids — **no patient data, and nothing about where a patient is followed**. Same outbox, sender, retries and on/off switch as above; `Idempotency-Key` = `mdp-ACCES_HORS_ETABLISSEMENT-<uid>-<epoch second>`. `GET /Encounter/{id}` by reception is not in the read log (§4), so it raises nothing.

**Who calls vs. who is authorized**: G5 forwards the requests. When it forwards a user's token (`RECEPTIONNISTE`, `MEDECIN`), the matrix applies to that user's claims. G5 acting as a system would need service scopes: none is defined, because none was requested (`BACKLOG.md`, read access for other services).

**Permission filter**: `PermissionMatrixFilter` in `com.g4.msmdpclinique.security`. Reads multi-valued `roles` claim, applies §4.3 matrix as union of permissions, refuses with `outcome=4` AuditEvent on deny. It only checks the routes it lists: **every new write route must be added there**, or any authenticated caller can reach it.

**Claims we read**: `uid` (who the caller is, §4), `roles`, `inpe` (which practitioner: every doctor-match rule; ignored unless `^INPE\d{9}$`), `ins` (which patient: `PATIENT` accounts), `etablissement_actif`. G1 puts `ins` in the tokens of PATIENT accounts.

**Read side**: `ReadPermissionFilter`, same package, checks every `GET` / `HEAD` under `/fhir/` (`stats` excepted, see above). It is **closed by default**: a read route it does not list answers `403`, so every new read route must be added there.

| Caller | May read | Which patient |
|---|---|---|
| `MEDECIN` | Patient, `$everything`, Encounter, all clinical resources, files | With at least one consultation of theirs that is not `cancelled` (`inpe` = `doctor.inpe`). `Encounter?practitioner=` only with their own `inpe` |
| `RECEPTIONNISTE` | Patient, Encounter | Any |
| `PATIENT` | Patient, `$everything`, Encounter, all clinical resources, files, their research consent (§5) | Their own only (`ins` claim) |
| `PHARMACIEN` | MedicationRequest with `status=active`, AllergyIntolerance, minimal Patient (INS, name, gender, birth date, `active`) | Any |
| `ANALYSTE_CERT`, or `sub = ms-macert-soc` | AuditEvent | — |
| Anyone else, machines included | nothing | — |

With several roles the widest view that admits the request applies, in this order: `MEDECIN`, `RECEPTIONNISTE`, `PATIENT`, `PHARMACIEN`, `ANALYSTE_CERT`. A file belongs to the patients of the consultations that reference its `storage_key`; a file no consultation references is readable by nobody. A `MEDECIN` asking for an unknown patient gets `404` (`400` without a target); a `PATIENT` gets `403`.

**Clinical content** (what happens inside a consultation): written by `MEDECIN` only, never by reception, and only by the consultation's assigned doctor (`inpe` = `doctor.inpe`). Allowed while the consultation is not `cancelled`, `finished` included (late results, amendments); `cancelled` → `409`. Writes are targeted atomic updates of the embedded entry, never a save of the whole document.

**Changing what is already written** (decided, applies to the clinical writes still to build): the contract stays `POST` only, with no new `PATCH` / `PUT` routes for clinical content, and history is kept. A prescription is never edited: the old one is stopped and a new one issued. An allergy changes by its `status`. The visit report is amended (`status=amended`). Adding any such route later changes the shared API contract and is agreed with the other groups first.

**Allergies** live on the patient, not on a consultation: a `MEDECIN` may write one for a patient with whom they have at least one consultation, active or past (a `cancelled` one does not count).

---

## 4. AuditEvent writing

**Writes** on:
- Every FHIR write (POST, PATCH)
- Every scoped read where the scope is a privacy boundary: Pharmacist read (`prescriptions.active + allergies.read`), Patient self-read, S3 forensic `AuditEvent` search
- Every permission refusal (`outcome=4` or higher)
- Every MinIO file access (read + write)

**Minimal read-logging** (added for S3 M4 + anomaly detection — reverses the earlier "implicit by role" stance): one `R` event per **dossier access** (a Patient / `$everything` / Encounter-list read), carrying `uid`, `recorded`, `entity.patient_id`, `etablissement_actif` and the caller IP. Per-sub-resource reads (an individual Observation, etc.) are **not** logged — only the dossier-level access, to keep volume down. The scoped reads listed above (pharmacist, patient self, S3 forensic) are still logged as their own entries.

**`agent.role` resolution**: a single value in G1's uppercase shape (e.g. `RECEPTIONNISTE`). The JWT carries no role binding (`etablissement_actif` is only the establishment id), so we record the role actually used to pass the matrix for this operation. This only labels the audit line; permissions always use the union of all the caller's roles.

> **Settled 2026-12-07.** `etablissement_actif` is just the establishment id, not a role binding; a precise resolution would need an `affectation_etablissement` lookup or a `role_actif` claim from G1. We will not pursue either — the fallback above is the final rule, and it affects only the audit label.

**Agreed with Person 1** (implemented 2026-12-06):
- `agent.identity` (agent key): the G1 **`uid`** — always in the JWT, stable, and the forensic search key for S3 M4. Supersedes the earlier `inpe`-preferred rule (`inpe` is absent for reception/patient/analyst, so it can't be the universal key). `inpe` is kept as an optional secondary business id where present; machine callers use the token `sub`.
- `agent.network`: the TCP peer address; `X-Forwarded-For` is not trusted yet.
- `agent.etablissement`: `etablissement_actif` from the JWT, captured on every event → exposed as FHIR `source.site` (M4). Empty for roles without it (pharmacist, patient, machine).
- Reads: `action=R`, one event per request, written by `ReadPermissionFilter` (the file download by `FileReadController`). The event is stored before the response leaves; if it cannot be stored the read fails. Only a `2xx` is logged as a success.

| Read | `reason` | `scope` | `entity` |
|---|---|---|---|
| `PATIENT`, any route | `patient_self_read` | per resource | as below |
| `PHARMACIEN`, any route | `pharmacy_read` | per resource; `prescriptions.active` for MedicationRequest | as below |
| AuditEvent search | `forensic_search` | `audit.read` | `resource=Agent`, `id` = the account searched |
| Other roles: Patient search, Patient, `$everything`, Encounter list | `patient_search`, `patient_read`, `everything_read`, `encounter_list_read` | `patient.read` / `encounter.read` | the patient |
| Other roles: one Encounter or clinical resource | not logged | — | — |
| File download | `file_download` | `files.read` | `resource=DocumentReference`, `id` = `storage_key` |
| Any refused read | `permission_denied`, `outcome=4` | per resource | the target when known |

- `agent.inpe` is stored when present; the FHIR `AuditEvent` exposes only `uid` as `agent.who`. Events written before 2026-12-06 keep the old `agent.identity` form (INPE for doctors, `uid:<n>` for others) and are not migrated.
- Refused Encounter create: `action=C`, `outcome=4`, `entity.resource=Consultation`, `entity.id=null`, `entity.patient_id` from `subject.reference` when well-formed, `scope=encounter.write`, `reason=permission_denied` or `patient_not_found`. Success: same with `outcome=0`, the new id, `reason=encounter_created`.
- `Consultation.doctor` is empty at create and set by a later PATCH; `DPI_Reference.md` §2.2 now says so (reworded with Person 1, 2026-12-07).
- `PATCH Encounter`: `action=U`, `scope=encounter.write`. Success (`outcome=0`): `doctor_assigned` or `encounter_updated`. Refused (`outcome=4`): `permission_denied`, `encounter_not_found`, `forbidden_field`, `invalid_status_transition`. Badly formed bodies (`400`) are not audited, as for create.

- `POST Observation`: `action=C`, `scope=observation.write`, `entity.resource=Observation`. Success (`outcome=0`): `observation_created`, with the new id. Refused (`outcome=4`, `entity.id=null`): `permission_denied`, `encounter_not_found`, `patient_mismatch`, `invalid_status_transition` (cancelled), `concurrent_update`. Badly formed bodies (`400`) are not audited.

- `POST Composition`: `scope=composition.write`, `entity.resource=Composition`, `entity.id=comp-…`. Success: `action=C` `composition_created`, or `action=U` `composition_amended`. Refused: the `POST Observation` reasons, plus `author_mismatch` and `report_already_exists`.
- `POST MedicationRequest`: `action=C`, `scope=medicationrequest.write`, `entity.resource=MedicationRequest`. Success: `medicationrequest_created`. Refused: the `POST Observation` reasons, plus `requester_mismatch`.
- `POST AllergyIntolerance`: `action=C`, `scope=allergy.write`, `entity.resource=AllergyIntolerance`. Success: `allergy_created`. Refused: `permission_denied`, `patient_not_found` (`entity.patient_id` = the reference as sent), `no_prior_encounter`, `concurrent_update`.
- `POST /files` (upload): `action=C`, `scope=files.write`, `entity.resource=DocumentReference`, `entity.id` = the `storage_key`. Success: `file_uploaded`. Refused (`entity.id=null`): the `POST Observation` reasons, plus `patient_not_found` and `file_already_exists`. Badly formed requests (no or empty file, type not accepted, bad name, missing `patient` / `encounter`) are not audited.
- `POST DocumentReference`: `action=C`, `scope=documentreference.write`, `entity.resource=DocumentReference`, `entity.id=doc-…`. Success: `documentreference_created`. Refused: the `POST Observation` reasons, plus `storage_key_mismatch`, `file_not_uploaded` and `file_already_attached`.

- `PUT research-consent`: `action=U`, `scope=consent.write`, `entity.resource=Patient`. Success: `research_consent_granted` or `research_consent_revoked`. Refused (`outcome=4`, `entity.id=null`): `permission_denied` (not a `PATIENT`, or not their own INS), `patient_not_found`. `entity.patient_id` is the S4 id, or the INS as sent when it names no dossier or the filter refuses the role. A `400` is not audited.

- Topic C dispensation (consumer, not a REST call): `action=C`, agent `type=system`, `identity=groupe-b.pharmacy-sentinel`, `inpe` = the pharmacist's, from the message (declared, not verified), `role=PHARMACIEN`, `scope=dispensation.write`, `entity.resource=MedicationDispense`, `entity.id=disp-…`, `entity.patient_id` from the prescription. Success: `dispensation_recorded`. Rejected (`outcome=4`, `entity.id=null`): `invalid_event`, `prescription_not_found`. A replayed message writes nothing.

- Topic B dossier (consumer, not a REST call): `action=C` (a patient S4 did not have) or `U`, agent `type=system`, `identity=groupe-e.unknown` (the message names no service), no `role` and no `inpe`, `scope=dossier.sync`, `entity.resource=Patient`, `entity.id` and `entity.patient_id` = the patient. Success: `dossier_ingested`. Rejected (`outcome=4`, `action=U`, `entity.id=null`, `patient_id` when the message got far enough to name it): `invalid_event`. A replayed message writes nothing and is not audited.

**Writer**: `AuditEventService.record(...)` in `com.g4.msmdpclinique.service`. Called from the two permission filters (refusals, and the logged reads), the write services, the two Kafka ingestion services and `FileReadController`. AuditEvent **is its own collection** — never embedded.

---

## 5. HTTP conventions

**Base path**: `/fhir/v1/mdp/**` (matches gateway route, port 8012).

**Error envelope** (copy G1's shape from `api-gateway` README §12):
```json
{
  "status": 403,
  "error": "Forbidden",
  "code": "FORBIDDEN",
  "message": "…",
  "path": "/fhir/v1/mdp/Encounter/…",
  "timestamp": "2026-12-03T19:00:00Z",
  "correlation_id": "…",
  "details": []
}
```
Stable `code` enum: `UNAUTHENTICATED`, `FORBIDDEN`, `RESOURCE_NOT_FOUND`, `DATA_CONFLICT` (409, G1's code), `MALFORMED_REQUEST`, `UNSUPPORTED_MEDIA_TYPE`, `PAYLOAD_TOO_LARGE`, `TOO_MANY_REQUESTS`, `SERVICE_UNAVAILABLE`, `INTERNAL_ERROR` (unexpected 500).

> Note: these codes are reused from G1's canonical set in `api-gateway` `GatewayErrors` — `MALFORMED_REQUEST` replaces our earlier `VALIDATION_ERROR` (G1 already has one). `UNSUPPORTED_MEDIA_TYPE` and `PAYLOAD_TOO_LARGE` are added for the MinIO upload path.

Messages in French.

**Correlation header**: `X-Correlation-ID`. Generate a UUID if the incoming request doesn't carry one. Echo back in responses. Propagating it to Kafka messages and MinIO calls was planned and is not built.

**AuditEvent search** (`GET /fhir/v1/mdp/AuditEvent`): `agent` and a date window (`date=ge…` and `date=le…`) are mandatory (`400` otherwise); the journal is never read in bulk. The `next` link is an absolute URL, built from the request and the gateway's `X-Forwarded-*` headers, for this link only: do not set `server.forward-headers-strategy`, which would put a caller's `X-Forwarded-For` into `agent.network` (§4). In the link the colons of a time are left as they are and everything else is percent-encoded (a `+` offset is `%2B`): S3 expands the link as a URI template, which encodes each `%` again, so an encoded colon came back as `%253A` and the page was refused (found 2026-12-09 with the real S3; an offset in S3's own dates would still break, and S3 sends UTC `Z`). Pages (`_page`) start at 0.

**Idempotency**: the Kafka consumers (Topics B and C) detect a replay from the message's own identifier (§6). The REST writes have no idempotency key yet (see the POST sections below).

**JSON style**: FHIR routes return FHIR R4 standard JSON (camelCase per spec). Non-FHIR endpoints (consent toggle, file upload response, `GET /fhir/v1/mdp/stats`) return snake_case bodies.

**Research consent** (`GET` and `PUT /fhir/v1/mdp/patient/{ins}/research-consent`): non-FHIR, `PUT` body `{"granted": true|false}` (a JSON boolean, anything else is `400`). `PATIENT` only, and only when the token's `ins` equals `{ins}` (an S4 id is not accepted there). Returns `{ "ins", "granted", "updated_at", "updated_by": "patient" }`. It stores the value and publishes nothing: consent only decides whether later dossier changes go on Topic A (§6). `GET`: same caller rule (an INS with no dossier here is `403`, where the `PUT` answers `404`), same body; a dossier with no stored value answers `granted: false` with `updated_at` and `updated_by` `null`. It is logged like any patient self-read (§4), `scope=consent.read`.

**PATCH Encounter** (`PATCH /fhir/v1/mdp/Encounter/{id}`): a partial FHIR Encounter with `resourceType`, carrying one intention only.
- Doctor association (`RECEPTIONNISTE`): `participant` with exactly one `individual` holding `reference` = `Practitioner/INPE#########`, `nom`, `prenom`, optional `specialite`. `nom`, `prenom`, `specialite` are our additions to the FHIR `Reference`. Stored as received, nothing is looked up. An `identifier` sent there is ignored, even one naming another INPE: the doctor is the `reference`. Reception may reassign while the consultation is open.
- `status` and/or `period.end` (`MEDECIN`): only when the token's `inpe` equals `doctor.inpe`. `finished` requires an end date.
- A `cancelled` consultation is closed to both (`409`).
- A `finished` consultation only accepts a correction of `period.end` by its doctor (`status` may be repeated as `finished`). It is never reopened or reassigned (`409`).
- Any other stored field may be repeated but not changed (`400`).

**POST Observation** (`POST /fhir/v1/mdp/Observation`):
- Required: `category[0].coding[0].code` (`vital-signs` | `laboratory` | `exam`), `code.coding[0].code` (LOINC), a label (`coding[0].display` or `code.text`), `subject` (must be the consultation's patient), `encounter`, `effectiveDateTime`, and exactly one of `valueQuantity` / `valueString`.
- Stored `unit` is `valueQuantity.unit`, else `valueQuantity.code`. A `valueString` has no unit.
- `status` is not stored: it must be absent or `final`. `valueQuantity.comparator` is refused (`400`). Other FHIR fields are ignored.
- Append-only: no update or delete; a correction is a new observation.
- `ObservationMapper.toFhirSummary` shapes the `201` response, which differs from the read (§2).

**POST Composition / MedicationRequest / AllergyIntolerance** (statuses and fields as in `DPI_Reference.md` §2):
- A list of which only one entry is stored (`author`, `dosageInstruction`, `reaction`, `manifestation`) is refused (`400`) with more than one.
- Composition: `author` (INPE + `display`) must be the caller; `section.text.div` is stored as the section text; `date` defaults to now; `source` is not accepted yet. A consultation has one report: replacing it requires `status=amended` (`409` otherwise), so a `preliminary` report is also finalised that way.
- MedicationRequest: `requester`, if sent, must be the caller. `authoredOn` is not stored: responses and reads use the visit start. `expectedSupplyDuration` is a whole number of days.
- AllergyIntolerance: `patient.reference` takes the S4 id or the INS. `verificationStatus` is ignored.
- No idempotency key: a request sent twice creates two entries (a second Composition is refused unless `amended`).

**Attachments** (`POST /fhir/v1/mdp/files`, then `POST /fhir/v1/mdp/DocumentReference`; DPI_Reference §4.2). `MEDECIN` only, the consultation's assigned doctor, consultation not `cancelled`: the rules of the clinical content above. G5 (Exchange, Medical Scribe) will be admitted with the other service clients, by their own authorization rule, not by the doctor match: not built.
- Upload: `multipart/form-data` with `file` (`application/pdf`, `application/dicom`, `image/jpeg` or `image/png`, 25 MB at most, `MDP_MAX_UPLOAD_SIZE`), `patient` (S4 id or INS) and `encounter` (consultation id). S4 makes up the key, `patient-{patient_id}/consult-{consultation_id}/{filename}` (§7): the filename is the last segment of the name sent, with anything but letters, digits, `.`, `-`, `_` replaced by `_`; an empty name, one starting with `.` or containing `..` is refused (`400`). A name already used in that consultation is never overwritten (`409`). Returns `201` with `{ "storage_key", "url" }`. The upload alone does not change the dossier (no `attached_documents` entry, no Topic A message).
- DocumentReference: `type` (`lab_report`, `imaging`, `ordonnance_pdf`, `compte_rendu_pdf`, `other`), `subject`, `context.encounter[0]`, one `content[0].attachment` with a `contentType` (gives `format`) and a `url`, which is the `url` the upload returned or just its `storage_key`. The key must be under `patient-{id}/consult-{id}/` of this very patient and consultation (`400` otherwise), the object must exist in MinIO (`400`: send it first), and not be attached already (`409`). S4 sets `id` (`doc-{cons}-NN`), `uploaded_at` (now) and `uploaded_by` (the caller's INPE); `id`, `date` and `author` sent are ignored. Append-only: no update or delete; a file never referenced stays in MinIO, unreadable by anyone (§3). A stored reference is published on Topic A like any other change.

**Supervision stats** (`GET /fhir/v1/mdp/stats`): non-FHIR, under our gateway route since that is the only one the gateway forwards (no path rewriting). Returns G3's fixed envelope — `source`, `genere_le`, `elements[]` (each `code`, `libelle`, `donnees`, optional `affichage`). `ecritures_refusees` counts refused writes only (`outcome=4`, action `C` or `U`), not refused reads. Operational counts only, **never PII** (no name, INS, or dossier id): G3 computes clinical stats from the Topic A dossiers, not from here. Scope-gated (`stats.read`, see §3). Published in `/docs` OpenAPI with a payload sample.

---

## 6. Kafka

**Broker**: our service's `docker-compose.yml` ships a single-broker KRaft Kafka **for local dev testing only** — spins up with the service so Person 2 can integration-test the consumer/producer without reaching outside the folder. For deployment and cross-service integration, the broker is a top-level service in the **root** `docker-compose.yml` (locked, Truth §8.3 — explicitly not G1's local Kafka under `ms-facturation-amo`). Topics A and B are shared with G1/G3/G5, so production runs against the root broker. Our local one is throwaway.

### Topic A — outbound to G3 (we own)
- Name: `g4.dossier.research-consented`
- Producer: S4 only
- Consumer: `ms-entrepot-omop` (G3)
- Key: patient `ins`
- Payload: the patient's full dossier as a **FHIR R4 Bundle** (JSON) — the same serialization as `GET …/$everything` (`Organization` and `DiagnosticReport` included), **except the Patient, which is the minimal one** (`id`, INS, `active`, name, gender, birth date; no CIN, phone, email or address — G3 does not get them); `Patient.identifier.system = urn:ma:ins`, `Organization.identifier.system = urn:ma:etablissement`. Built by reusing the read-side `EverythingService`/mappers, **not** re-serialized in the producer — so the producer depends on Person 1's read side. (FHIR chosen at G3's request + teacher ask; reverses the earlier internal-JSON decision.)
- **Excluded**: attached-file binaries (`DocumentReference` only, no bytes), `AuditEvent`, `research_consent` (implicit by presence)
- Trigger: any durable change on a patient with `research_consent.granted == true`
- Built (`DossierPublicationService.publishIfConsented(patientId)` → `TopicAProducer`): the topic is `mdp.kafka.topics.outbound-a` (`KAFKA_TOPIC_A`). Called once the write is stored and audited: `POST MedicationRequest`, `AllergyIntolerance`, `Composition`, `Observation`, `DocumentReference`, a Topic C dispensation, and each Topic B message applied. `POST` and `PATCH Encounter` do not call it, so their change goes out with the next one (`BACKLOG.md`, Topic A). It reads the patient, stops unless consent is granted, assembles the bundle with `EverythingService.assembleForResearch` (`assemble` with the minimal Patient via `PatientMapper.toFhirMinimal`; `$everything` keeps calling `assemble`, full Patient), serializes it with the application's `ObjectMapper` and sends it keyed by the INS (the S4 id, with a warning, for a patient who has none). Refused writes and failed writes publish nothing.
- Best effort, no outbox: the write is already stored, so a failure (broker away, assembly error) is only logged and never reaches the caller; the next durable change publishes the then-current dossier. The bundle is assembled on the thread of the write. A withdrawn consent stops later messages and recalls none (DPI_Reference §4.4). Not audited on its own: the write that triggered it is.
- Local broker: `kafka-init` creates the topic. The shared broker creates none, so someone must create it there.

### Topic B — inbound from G5
- Name: `g5.discharge.finalized` (G5's contract, built 2026-12-10)
- Producer: G5 (`ms-hospital-discharge`)
- Consumers: S4 + `ms-facturation-amo` (G1), independent
- Payload: `{ eventId, eventType: "g5.discharge.final-bundle.finalized", schemaVersion: 1, occurredAt, dischargeId, bundle }`, `bundle` a FHIR R4 `collection`. Sample: `src/test/resources/topic-b/discharge-finalized.json`
- Delivery at least once; idempotence key: `eventId`
- On consume: upsert Patient + Consultation docs → log AuditEvent (`system`, `groupe-e.unknown`: the envelope names no service, and G5's `source` Kafka header is not read) → if consent granted, publish Topic A
- Built (`TopicBConsumer` → `TopicBIngestionService`, reader `TopicBMessageReader`, mapper `DischargeBundleMapper`): the topic is `mdp.kafka.topics.inbound-b` (`KAFKA_TOPIC_B`), with the group, the error handler and the `<topic>.dlq` of Topic C; a message refused for good is a `TopicBRejected`, dead-lettered at once.
- Mapping. Only `Patient`, `Encounter` and `DocumentReference` are read; every other resource and field is ignored. A value the Bundle leaves out is not written.
  - `Patient`: INS = `identifier` of system `urn:ma:ins`, else the first non-CIN one; the dossier is the one holding that INS, else a new one whose `_id` is the Bundle's `Patient.id`. `name`, `gender` (`F`/`M`), `birthDate`, `telecom`, `address`, `active` when present.
  - `Encounter` → consultation of the same id: `status`, `class.code`, and `period`, `type[].text`, `reasonCode[].text` when present. `participant` and `serviceProvider` are not read.
  - `DocumentReference` (status `current` or absent): filed under the `context.encounter` it names, else the Bundle's only Encounter. `text/plain` and JSON (`application/json`) documents together make the consultation's `compte_rendu` (one section each, status `final`, `validated_at` = `occurredAt`). G5 sends its four discharge documents as JSON: each is turned into labelled French lines (`DischargeDocumentText`), its bookkeeping fields dropped, an unknown field kept under its own name; JSON that cannot be laid out is kept as sent. PDF, DICOM, JPEG and PNG go to MinIO under `patient-{id}/consult-{id}/g5-{documentId}.{format}`; any other type, or one without inline `data`, is only listed (no URL). A file S4 stored itself under the same id is not replaced.
  - G5's discharge prescription (`identifier` of system `urn:g5:discharge-document`, value `{dischargeId}:PRESCRIPTION`, one object and not a list) is in the report like the others, and each of its `medications[]` is also added to the stay as an `active` prescription: `id` = `pres-g5-{dischargeId}-{NN}` (its place in the list), `medicament` = `medicationName`, `posologie` = the other values on one labelled line (`medicationCode` among them), `validityStart` = the date of `occurredAt` in `Africa/Casablanca`. No `atc_code`, quantity, duration, repeats or `validityEnd` is read from G5's free text. None when `prescriptionRequired` is `false`, and none on a `cancelled` consultation.
- **What we hold wins.** The Bundle's patient and encounters are a copy of our dossier that G5 took at medical validation and sends after the patient left. They create a patient or consultation we do not have. On one we hold, the values below are written only where ours is empty: a discharge changes no status, and `active` is never changed. The documents are what the discharge brings, and are written.
- Rejected, as `invalid_event` and before the first write: an unreadable message or one without `eventId`; a Bundle without exactly one `Patient` with an id and an INS; an Encounter without `id`, `status` or `class.code`, listed twice, or of another subject; a document with content that cannot be filed under one Encounter, or whose `data` is not base64; a new patient id already held under another INS; a consultation already stored under another patient.
- The writes are targeted updates, never a save of the whole document, so what the Bundle leaves out and what the entity does not map is kept. A visit report that differs from the stored one is appended to `compte_rendu_history` in the update that replaces it; the same report applied again adds nothing. `insurance` is never written, a patient created here starts with `research_consent.granted=false` (`updated_by=system`), and the prescriptions already held, with their `dispensations[]`, are untouched: the discharge's are added by an atomic push, only while their id is not there.
- Idempotence: `topic_b_events` (§1). An `eventId` already applied writes, audits and publishes nothing. The id is recorded after the writes and the audit, so a failure in between applies the event again, with the same result.
- Audit (§4) once per applied message, then `DossierPublicationService.publishIfConsented(patientId)`.
- No answer goes back to G5, which expects none (ours on `g4.discharge.sync-ack` was removed 2026-12-10): a refused discharge shows in `<topic>.dlq` and the audit log.

### Topic C — inbound from G2 (dispensation)

Decided 6 Dec 2026 with G2 and G1: the pharmacist's sale is a Kafka event, not a `POST MedicationDispense`. Full contract in `DPI_Reference.md` §4.6.
- Names (settled 11 Dec 2026): `g2.dispensation.private.completed` for private pharmacies, `g4.dispensation.public.completed` for public ones. Producer: G2. Consumers: S4 + `ms-facturation-amo` (G1), independent. Recommended key: the prescription id, so one prescription's dispensations are handled in order.
- Payload: a FHIR R4 `MedicationDispense` JSON. S4 reads **nine required values**: `identifier[0].value`, `authorizingPrescription[0].reference` (`MedicationRequest/{id}`, the id our read returns: `pres-NNN`, or `pres-g5-…` for a discharge one), `performer[0].actor.reference` (`Practitioner/{inpe}`), `performer[0].onBehalfOf.reference` (`Organization/{id}`), `whenHandedOver`, `quantity.value` (> 0), `medicationCodeableConcept.text` (non-blank), `medicationCodeableConcept.coding[0].code` (ATC, non-blank, format not checked), `daysSupply.value` (whole number > 0). Everything else is ignored.
- Checks: none beyond the above. Prescription status, repeat count, quantity against the prescribed one, validity dates and the INPE format are **not** checked (the implemented services do not track them); the `inpe` is stored as received.
- On consume: find the consultation by `prescriptions.id` → skip if the `identifier` is already stored → atomic push into that prescription's `dispensations[]` only (`id` = `disp-presNNN-NN` assigned by S4, `status=completed`) → AuditEvent (§4) → if consent granted, publish Topic A.
- Rejected (unreadable, a required value missing, unknown prescription): to `<topic>.dlq` plus an `outcome=4` event. Nothing else is rejected.
- Built (`DispensationConsumer` → `DispensationService`, mapper `DispensationEventMapper`): the topics are `mdp.kafka.topics.inbound-c` (`KAFKA_TOPIC_C`, comma-separated, default the two names above), consumer group `ms-mdp-clinique`, offsets from `earliest`. `KafkaConfig` sets one `DefaultErrorHandler` for every listener: a `DispensationRejected` goes at once to `<topic>.dlq` (same partition, so the DLQ needs at least as many partitions as the topic); any other failure (MongoDB away...) is retried 3 times, 1 s apart, then also dead-lettered. The audit event of a refusal is written before the message is dead-lettered. A replay is spotted by a lookup of the `identifier` over every prescription, then guarded by the atomic update itself (`$push` only while neither the identifier nor the new `disp-` id is stored), so two copies of a message handled at once store one. The unique partial index on `prescriptions.dispensations.identifier` stops a second consultation from holding the same identifier; it cannot stop two entries inside one document, which the update condition does.
- Topic A: after a stored dispensation, `DossierPublicationService.publishIfConsented(patientId)` is called (see Topic A above). A replayed or rejected message publishes nothing.

---

## 7. MinIO

- Bucket: `s4-dossiers` (private)
- Path format: `patient-{patient_id}/consult-{consultation_id}/{filename}`
- Access: only via S4 — no signed URLs, no public URLs. `GET /fhir/v1/mdp/files/{storage_key}` streams bytes server-side after JWT + matrix check.
- Env: `MINIO_ENDPOINT`, `MINIO_ACCESS_KEY`, `MINIO_SECRET_KEY`, `MINIO_BUCKET`
- Each file read and write writes an AuditEvent (`files.read`, `files.write`, §4). `POST /fhir/v1/mdp/files` writes the bytes (§5, *Attachments*), `POST DocumentReference` attaches them.
- Local stack: `minio` plus a one-shot `minio-init` that creates the bucket. `minio/minio` can no longer be pulled, so the image is Chainguard's build of its maintained fork (`cgr.dev/chainguard/minio`, pinned by digest, publisher signature not verified). Local development only: the deployment image is still to be chosen. The same image provides `mc`.

---

## 8. Code layout

Mirror the G1 pattern already in `ms-identite-ins` / `ms-facturation-amo`:

```
src/main/java/com/g4/msmdpclinique/
    config/         # Beans, properties, Mongo config, Kafka config
    web/            # Controllers (FHIR + portal-facing), request/response DTOs
    service/        # Business logic (AuditEventService, EverythingService, ResearchConsentService, …)
    entity/         # @Document classes (Patient, Consultation, AuditEvent)
    repository/     # Spring Data Mongo repositories
    security/       # JWT config, PermissionMatrix, PermissionMatrixFilter, ReadPermissionFilter
    dev/            # Dev profile only: seed loader, local token minter
    integration/
        kafka/      # Topic A producer, Topic B and Topic C consumers
        minio/      # MinIO client wrapper
        macert/     # Alerts to S3: detectors, outbox, sender
    fhir/
        mapper/     # 1 class per FHIR resource
        search/     # Search-param translation
```

**Naming**: `*Controller`, `*Service`, `*Repository`, `*Mapper`.

---

## 9. Git / collaboration

- Branch: `feat/g4-ms-mdp-clinique-<topic>` (e.g. `feat/g4-ms-mdp-clinique-encounter-write`)
- PR rule: the other person reviews and approves before merge. No self-merge.
- Commit style: short imperative subject, body if non-trivial. Reference ticket/issue if any.
- Sync cadence: 20 min sync at the end of each phase, plus async pings on anything that changes the Mongo schema or the FHIR mapping shape.
- Schema changes: never silent. Edit this file + ping the other person before coding.

---

## 10. Local run

- Everything (service + Mongo + MinIO + Kafka + portal) spins up with `docker-compose up` from the service folder.
- Compose file lives in `ms-mdp-clinique/docker-compose.yml`. Person 2 ships the first version and we grow it as phases progress.
- Seed data: `ms-mdp-clinique/src/main/resources/seed/` (`salma-patient.json`, `salma-consultation.json`) — the DPI_Reference §5 example, packaged in the jar. Loaded on dev startup by `SeedRunner`, guarded on the `dev` profile and `mdp.seed.enabled`. Existing documents are not overwritten: run `docker compose down -v` to reload after editing the seed.

---

## 11. Operational endpoints

- `GET /health` — simple up check (NOT `/actuator/health`). Path matches the shape G1 uses for its `platform.health.services` aggregator. ⚠️ `ms-mdp-clinique` is **not yet** in that map (on 2026-12-10 it lists `ms-identite-ins`, `ms-facturation-amo`, `ms-ia-fraude`, `ms-entrepot-omop`, `ms-macert-soc`). Getting added is a G1 gateway PR — not blocking us, but noted.
- `GET /metrics` — Prometheus format (NOT `/actuator/prometheus`; matches shared `prometheus.yml` scrape target). Requires `micrometer-registry-prometheus` + exposure config remapping.
- `GET /docs` — OpenAPI UI (springdoc). Static spec also served at `/docs/openapi.json`.

---

## 12. Config / env vars

Full surface the service reads at startup. Defaults are dev-friendly (compose DNS). Production overrides via env.

| Variable | Default | Purpose |
|---|---|---|
| `SERVER_PORT` | `8012` | HTTP port (matches gateway route + prometheus) |
| `SPRING_DATA_MONGODB_URI` | `mongodb://mongo:27017/mdp` | Mongo connection |
| `IDENTITY_ISSUER` | `http://ms-identite-ins:8001` | JWT issuer |
| `IDENTITY_JWK_SET_URI` | `http://ms-identite-ins:8001/oauth2/jwks` | JWKS for RS256 validation |
| `IDENTITY_AUDIENCE` | `platform-api` | JWT `aud` |
| `KAFKA_BOOTSTRAP_SERVERS` | `kafka:9092` | Local dev broker; override to root-compose broker for integration |
| `KAFKA_TOPIC_A` | `g4.dossier.research-consented` | Outbound, we produce |
| `KAFKA_TOPIC_B` | `g5.discharge.finalized` | Inbound, we consume; dead letters go to `<name>.dlq` |
| `KAFKA_TOPIC_C` | `g2.dispensation.private.completed,g4.dispensation.public.completed` | Inbound dispensations from G2, we consume (comma-separated, one topic per pharmacy sector); dead letters go to `<name>.dlq` |
| `MINIO_ENDPOINT` | `http://minio:9000` | MinIO URL |
| `MINIO_ACCESS_KEY` | *(required)* | — |
| `MINIO_SECRET_KEY` | *(required)* | — |
| `MINIO_BUCKET` | `s4-dossiers` | Bucket name |
| `MDP_MAX_UPLOAD_SIZE` | `25MB` | Largest file (and request) accepted by `POST /files` |
| `EUREKA_CLIENT_SERVICE_URL_DEFAULTZONE` | `http://service-registry:8761/eureka/` | Eureka URL |
| `MDP_DEV_TOKEN_MINT_ENABLED` | `false` | `dev` profile only: local `/dev/mint-token` for curl testing. While on, `ms-identite-ins` tokens are rejected |
| `IDENTITY_TOKEN_URI` | `http://api-gateway:8080/oauth2/token` | OAuth2 token endpoint (via gateway) for our outbound service token; dev `http://localhost:8080/oauth2/token` |
| `S4_SERVICE_CLIENT_ID` | `ms-mdp-clinique` | our `client_credentials` id for outbound calls |
| `S4_SERVICE_CLIENT_SECRET` | *(empty: no alert is sent)* | client secret; dev `mdp-clinique-secret`, prod sent privately by G1, never in Git |
| `MACERT_EVENTS_URL` | `http://api-gateway:8080/api/v1/macert/evenements` | S3 common gate for the alerts (Phase 4c) |
| `MDP_MACERT_ENABLED` | `true` | Alert detection and delivery run only when this is `true` **and** `S4_SERVICE_CLIENT_SECRET` is set. Thresholds, windows, cooldown and timeouts are the `mdp.macert.*` settings (`MacertProperties`); for `ACCES_HORS_ETABLISSEMENT`: `out-of-establishment-settle` (`PT10M`), `out-of-establishment-collect` (`PT10M`), `out-of-establishment-grave-threshold` (`5`) |

`MDP_*` entries in the root `.env.example` are a G1-coordinated add, not our file. The gateway host in `IDENTITY_TOKEN_URI` / `MACERT_EVENTS_URL` uses compose DNS by default; the Proxmox deployment IP (e.g. `192.168.1.10:8080`) is environment-specific.

---

*End — update as decisions evolve.*
