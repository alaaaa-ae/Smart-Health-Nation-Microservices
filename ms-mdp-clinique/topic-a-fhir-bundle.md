# Topic A — FHIR Bundle (what S4 publishes to G3)

> What each Kafka message on Topic A contains. Companion to `DPI_Reference.md` §4.4.
> Last updated: 2026-12-10.

## The channel

- **Topic**: `g4.dossier.research-consented` (Kafka, we own it) · **Key**: patient `INS`.
- **One message = one patient's full dossier**, serialized as a **FHIR R4 Bundle**
- **Gated on consent**: only patients with `research_consent.granted = true`. Republished after each clinical write, Topic C dispensation and Topic B discharge. `POST` and `PATCH Encounter` publish nothing yet: their change goes with the next message.

## Envelope

```json
{
  "resourceType": "Bundle",
  "type": "collection",
  "entry": [
    { "resource": { "resourceType": "Patient", "...": "..." } },
    { "resource": { "resourceType": "Encounter", "...": "..." } }
  ]
}
```

Each `entry[].resource` is one FHIR resource below. A dossier has one `Patient` + one `Organization` per site, and 0..n of the rest.

## Resources and their key fields

| Resource | What it is | Key fields |
|---|---|---|
| **Patient** | The patient — the **minimal** one: no CIN, phone, email or address (unlike `$everything`) | `id`, `identifier` (`system = urn:ma:ins`, `value` = INS), `active`, `name` (family/given), `gender`, `birthDate` |
| **Organization** | A hospital/lab/pharmacy | `id`, `identifier` (`system = urn:ma:etablissement`), `name`, `type` |
| **Condition** | A chronic condition/history item **and** each visit diagnosis | `id`, `subject`, `clinicalStatus`, `code` (coding `system` = ICD-10 or SNOMED + `text`), `onsetDateTime`. Chronic: from `patient.conditions[]`, `category = problem-list-item`. Visit diagnosis: from `consultation.diagnoses[]`, `category = encounter-diagnosis`, with `encounter` ref, id `dx-{cons}-NN` |
| **AllergyIntolerance** | An allergy | `id`, `patient`, `clinicalStatus`, `type`, `criticality`, `code` (`text`/coding) |
| **Encounter** | A consultation/visit | `id`, `status`, `class`, `type` (`text`), `subject`, `period` (start/end), `reasonCode`, `serviceProvider` (→ Organization), `participant.individual` (the doctor: `reference`, `identifier` with `system = urn:ma:inpe` and `value` = INPE, plus our additions `nom`, `prenom`, `specialite`) |
| **Observation** | A measurement (vital/lab/exam) | `id`, `status`, `category`, `code` (coding `system` = LOINC), `subject`, `encounter`, `effectiveDateTime`, `valueQuantity` **or** `valueString` (which carries no unit) |
| **Procedure** | An act performed | `id`, `status`, `code` (coding `system` = SNOMED + `text`), `subject`, `encounter`, `performedDateTime`, `note` |
| **MedicationRequest** | A prescription | `id`, `status`, `intent`, `medicationCodeableConcept` (`text` = DCI + dose, ATC coding if available), `subject`, `encounter`, `authoredOn` (the visit start), `requester`, `dosageInstruction[0].text`, `dispenseRequest` (`validityPeriod`, `numberOfRepeatsAllowed`, `quantity`, `expectedSupplyDuration` in days) |
| **MedicationDispense** | A dispensation at a pharmacy | `id`, `identifier` (`value` = the pharmacy's id of the dispensation, no `system`; may be absent), `status`, `medicationCodeableConcept` (dispensed med — **may differ from prescribed**; ATC if available), `subject`, `authorizingPrescription` (→ MedicationRequest), `performer` (→ Organization), `whenHandedOver`, `quantity` (`{value}`, no unit: Topic C does not carry one), `daysSupply` (`{value, unit:"jours"}`) |
| **Composition** | The structured visit report | `id`, `status`, `type` (LOINC), `subject`, `encounter`, `date`, `author` (`reference` + `display`), `title`, `section[]` (`title`, `code` if any, `text` = `{status: "generated", div}`) |
| **DocumentReference** | A reference to an attached file | `id`, `type.coding[0].code` (`lab_report`, `imaging`…), `status`, `subject`, `date`, `author`, `description`, `content.attachment` (`contentType`, `url` → `GET /fhir/v1/mdp/files/{storage_key}`, `title`), `context.encounter` — **reference only, no bytes** |
| **DiagnosticReport** | Laboratory report: one per consultation that has a `laboratory` observation or a `lab_report` file | `id`, `status`, `category` (`LAB`), `code` (`11502-2`), `subject`, `encounter`, `effectiveDateTime`, `result` (→ the `laboratory` Observations), `presentedForm` (the `lab_report` files) |

References between resources use `ResourceType/id` (e.g. `Encounter.subject = "Patient/pat-001"`).

## Not included in the Bundle

- **File bytes** — only the `DocumentReference` (its `url`), never the binary itself.
- **AuditEvent** — the access log is never shared.
- **`research_consent`** — not exposed in FHIR; the message existing already means consent is granted.
- **CIN, phone, email, address** — the Patient is the minimal one (`PatientMapper.toFhirMinimal`, the same as a pharmacist sees). Only the Patient differs from `GET …/$everything`, which keeps them for the portal and G5.

## Notes

- **Date-times** are sent in UTC (`2026-11-20T08:00:00Z`).
- **Blood pressure** is currently a single `valueString` (`"140/90"`, LOINC `85354-9`), not split into systolic/diastolic components. G3 confirmed 2026-12-07 the single value is fine; revisit only if they later need the two numeric components.
- **Practitioner** is referenced (e.g. `MedicationRequest.requester`, `Encounter.participant`) by `Practitioner/{inpe}`; the master Practitioner record is G1-owned.

## Example — one consented patient (Salma)

A single Topic A message for the DPI_Reference §5 patient. Trimmed: not every resource of her dossier is shown. Her demo data has no visit report; the `Composition` shows the shape of one.

```json
{
  "resourceType": "Bundle",
  "type": "collection",
  "entry": [
    {
      "resource": {
        "resourceType": "Patient",
        "id": "pat-001",
        "identifier": [
          { "use": "official", "system": "urn:ma:ins", "value": "INS-0000000001" }
        ],
        "active": true,
        "name": [{ "family": "Alaoui", "given": ["Salma"] }],
        "gender": "female",
        "birthDate": "1990-05-14"
      }
    },
    {
      "resource": {
        "resourceType": "Organization",
        "id": "CHU-RAB-01",
        "identifier": [
          { "system": "urn:ma:etablissement", "value": "CHU-RAB-01" }
        ],
        "name": "CHU Ibn Sina Rabat",
        "type": [{ "text": "hospital" }]
      }
    },
    {
      "resource": {
        "resourceType": "Condition",
        "id": "cond-pat001-01",
        "category": [{ "coding": [{ "code": "problem-list-item" }] }],
        "subject": { "reference": "Patient/pat-001" },
        "clinicalStatus": { "coding": [{ "code": "active" }] },
        "code": {
          "coding": [{ "system": "http://hl7.org/fhir/sid/icd-10", "code": "I10" }],
          "text": "Hypertension artérielle"
        },
        "onsetDateTime": "2024-03-01"
      }
    },
    {
      "resource": {
        "resourceType": "AllergyIntolerance",
        "id": "all-pat001-01",
        "patient": { "reference": "Patient/pat-001" },
        "clinicalStatus": { "coding": [{ "code": "active" }] },
        "type": "allergy",
        "criticality": "high",
        "code": { "text": "Pénicilline" },
        "recordedDate": "2024-07-15",
        "reaction": [{ "manifestation": [{ "text": "Urticaire généralisée" }], "severity": "moderate" }]
      }
    },
    {
      "resource": {
        "resourceType": "Encounter",
        "id": "cons-042",
        "status": "finished",
        "class": { "code": "AMB" },
        "type": [{ "text": "Consultation de médecine générale" }],
        "subject": { "reference": "Patient/pat-001" },
        "period": { "start": "2026-11-20T08:00:00Z", "end": "2026-11-20T08:25:00Z" },
        "reasonCode": [{ "text": "Contrôle de la tension artérielle" }],
        "serviceProvider": { "reference": "Organization/CHU-RAB-01" },
        "participant": [
          { "individual": { "reference": "Practitioner/INPE000000001", "identifier": { "system": "urn:ma:inpe", "value": "INPE000000001" }, "nom": "Bennani", "prenom": "Youssef", "specialite": "Médecine générale" } }
        ]
      }
    },
    {
      "resource": {
        "resourceType": "Condition",
        "id": "dx-cons042-01",
        "category": [{ "coding": [{ "code": "encounter-diagnosis" }] }],
        "subject": { "reference": "Patient/pat-001" },
        "encounter": { "reference": "Encounter/cons-042" },
        "clinicalStatus": { "coding": [{ "code": "active" }] },
        "code": {
          "coding": [{ "system": "http://hl7.org/fhir/sid/icd-10", "code": "I10" }],
          "text": "Hypertension artérielle"
        }
      }
    },
    {
      "resource": {
        "resourceType": "Observation",
        "id": "obs-cons042-01",
        "status": "final",
        "category": [{ "coding": [{ "code": "vital-signs" }] }],
        "code": { "coding": [{ "system": "http://loinc.org", "code": "8867-4", "display": "Heart rate" }] },
        "subject": { "reference": "Patient/pat-001" },
        "encounter": { "reference": "Encounter/cons-042" },
        "effectiveDateTime": "2026-11-20T08:05:00Z",
        "valueQuantity": { "value": 72, "unit": "/min" }
      }
    },
    {
      "resource": {
        "resourceType": "Observation",
        "id": "obs-cons042-02",
        "status": "final",
        "category": [{ "coding": [{ "code": "vital-signs" }] }],
        "code": { "coding": [{ "system": "http://loinc.org", "code": "85354-9", "display": "Blood pressure panel" }] },
        "subject": { "reference": "Patient/pat-001" },
        "encounter": { "reference": "Encounter/cons-042" },
        "effectiveDateTime": "2026-11-20T08:06:00Z",
        "valueString": "140/90"
      }
    },
    {
      "resource": {
        "resourceType": "Procedure",
        "id": "proc-cons042-01",
        "status": "completed",
        "code": {
          "coding": [{ "system": "http://snomed.info/sct", "code": "18557009" }],
          "text": "Suture de plaie superficielle"
        },
        "subject": { "reference": "Patient/pat-001" },
        "encounter": { "reference": "Encounter/cons-042" },
        "performedDateTime": "2026-11-20T08:15:00Z",
        "note": [{ "text": "Plaie du doigt, 2 points" }]
      }
    },
    {
      "resource": {
        "resourceType": "MedicationRequest",
        "id": "pres-108",
        "status": "active",
        "intent": "order",
        "medicationCodeableConcept": {
          "coding": [{ "system": "http://www.whocc.no/atc", "code": "C08CA01" }],
          "text": "Amlodipine 5 mg, comprimé"
        },
        "subject": { "reference": "Patient/pat-001" },
        "encounter": { "reference": "Encounter/cons-042" },
        "authoredOn": "2026-11-20T08:00:00Z",
        "requester": { "reference": "Practitioner/INPE000000001" },
        "dosageInstruction": [{ "text": "1 comprimé par jour le matin" }],
        "dispenseRequest": {
          "validityPeriod": { "start": "2026-11-20", "end": "2027-02-20" },
          "numberOfRepeatsAllowed": 2,
          "quantity": { "value": 30, "unit": "comprimé" }
        }
      }
    },
    {
      "resource": {
        "resourceType": "MedicationDispense",
        "id": "disp-pres108-01",
        "identifier": [{ "value": "seed-disp-pres108-01" }],
        "status": "completed",
        "subject": { "reference": "Patient/pat-001" },
        "medicationCodeableConcept": {
          "coding": [{ "system": "http://www.whocc.no/atc", "code": "C08CA01" }],
          "text": "Amlodipine 5 mg, comprimé"
        },
        "authorizingPrescription": [{ "reference": "MedicationRequest/pres-108" }],
        "performer": [{ "actor": { "reference": "Organization/PHARM-RAB-012" } }],
        "whenHandedOver": "2026-11-21T10:30:00Z",
        "quantity": { "value": 30 },
        "daysSupply": { "value": 30, "unit": "jours" }
      }
    },
    {
      "resource": {
        "resourceType": "Composition",
        "id": "comp-cons042",
        "status": "final",
        "type": { "coding": [{ "system": "http://loinc.org", "code": "11488-4" }] },
        "subject": { "reference": "Patient/pat-001" },
        "encounter": { "reference": "Encounter/cons-042" },
        "date": "2026-11-20T08:25:00Z",
        "author": [{ "reference": "Practitioner/INPE000000001", "display": "Youssef Bennani" }],
        "title": "Compte rendu de consultation",
        "section": [
          { "title": "Conclusion", "text": { "status": "generated", "div": "TA contrôlée, traitement poursuivi." } }
        ]
      }
    },
    {
      "resource": {
        "resourceType": "DocumentReference",
        "id": "doc-cons042-01",
        "status": "current",
        "type": { "coding": [{ "code": "lab_report" }] },
        "subject": { "reference": "Patient/pat-001" },
        "date": "2026-11-20T13:00:00Z",
        "author": [{ "reference": "Organization/CHU-RAB-01" }],
        "description": "Numération formule sanguine — résultats normaux",
        "content": [
          { "attachment": { "contentType": "application/pdf", "url": "/fhir/v1/mdp/files/patient-001/consult-042/bilan-sanguin.pdf", "title": "Numération formule sanguine — résultats normaux" } }
        ],
        "context": { "encounter": [{ "reference": "Encounter/cons-042" }] }
      }
    },
    {
      "resource": {
        "resourceType": "DiagnosticReport",
        "id": "diag-cons042",
        "status": "final",
        "category": [{ "coding": [{ "code": "LAB" }] }],
        "code": { "coding": [{ "code": "11502-2", "display": "Laboratory report" }], "text": "Rapport de biologie" },
        "subject": { "reference": "Patient/pat-001" },
        "encounter": { "reference": "Encounter/cons-042" },
        "effectiveDateTime": "2026-11-20T08:00:00Z",
        "presentedForm": [
          { "contentType": "application/pdf", "url": "/fhir/v1/mdp/files/patient-001/consult-042/bilan-sanguin.pdf", "title": "Numération formule sanguine — résultats normaux" }
        ]
      }
    }
  ]
}
```
