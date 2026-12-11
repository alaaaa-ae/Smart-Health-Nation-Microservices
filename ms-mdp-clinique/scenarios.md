# Scénarios transversaux

## Scénario 1 — Mise sur le marché d'une IA

A researcher declares a new AI (trained on entrepôt data) to S1, which assigns a risk class. Based on that class, the researcher is prompted to open a certification dossier in S2. S2 evaluates the AI on sealed test sets and decides. If certified, the AI is published to the public registry and becomes deployable. Re-certification runs automatically every 24 months.

## Scénario 2 — Consultation clinique

A patient arrives at the hospital. Reception asks for their INS and uses it to retrieve the dossier from S4 (authenticated through Groupe D). Groupe E's UI reads the dossier from S4 via FHIR GET endpoints and displays it to the doctor. During the visit, the doctor may use a certified AI running locally on the hospital laptop as decision support. The doctor dictates conclusions, Groupe E's Scribe transcribes them, the doctor validates the compte rendu, and Groupe E writes it to S4 through the FHIR API. For a hospitalised patient, Groupe E publishes the discharge on **Kafka Topic B** once they have left: S4 consumes the event and merges it into MongoDB, and `ms-facturation-amo` (Groupe D) is expected to consume the same event to generate the FSE. If the patient has ticked the research-reuse consent, S4 then publishes the updated dossier on **Kafka Topic A** for Groupe A's entrepôt. Every access to S4 is logged.

## Scénario 3 — Événements Kafka vers l'entrepôt de recherche

The project uses **two Kafka topics** instead of batch exports. **Topic B** (owned by Groupe E) carries the dossier of a hospital discharge: Groupe E publishes, S4 and `ms-facturation-amo` (Groupe D) consume independently. **Topic A** (owned by G4) carries dossiers of patients who have opted into research reuse: S4 publishes on every change, `ms-entrepot-omop` (Groupe A) consumes and pseudonymises the INS on ingest. S4 does not push anything to Facturation or `ms-ia-fraude` directly — Facturation gets its data from Topic B, and fraud detection is a Facturation-side synchronous call (`POST /fraud/analyze`) that does not involve us.

## Scénario 4 — Incident de cybersécurité

A hospital or RSSI declares an incident to S3. S3 qualifies severity, assigns an analyst, and tracks resolution. Depending on the case: if a certified AI is involved, S3 notifies S2 which suspends the certification; if forensic audit is needed, S3 queries S4's access log; otherwise the incident closes directly.

## Scénario 5 — Accès patient à son dossier

A patient authenticates through Groupe D, opens their personal interface (built by us), and S4 returns their dossier in read-only mode. The portal also exposes a **research-reuse consent checkbox** (`patient.research_consent.granted`): the patient can tick or untick it at any time, and only the patient is allowed to modify it. When ticked, S4 starts publishing the patient's dossier on Kafka Topic A whenever it changes, so Groupe A's entrepôt receives it. When unticked, future publications stop; already-published pseudonymised data is not recalled. Every access and every consent change is logged.

## Scénario 6 — Cycle de vie d'un chercheur (cross-group avec Group A)

A researcher creates one account and lands on a dashboard showing their past data requests, the AI models they've developed, and the public registry of certified AIs. They submit a data request, which Group A's data-release committee reviews and accepts or refuses. If accepted, they receive pseudonymised data from the entrepôt. They train an AI model on it, then submit it to our S1 for risk classification and to S2 for certification. If certified, the model is published to the public registry, visible to all researchers.

## Scénario 7 — Achat de médicament en pharmacie

A patient presents at a pharmacy with their INS. The pharmacist searches S4 by INS and sees only the patient's active prescriptions and allergies — nothing else. After dispensing the medicine, the pharmacy publishes a `MedicationDispense` event on **Kafka Topic C**, linked to the original prescription: S4 records it, and Groupe D consumes the same event for reimbursement, so our group doesn't relay it.

This scenario is also the downstream path for the discharge prescription issued in the Sortie hospitalière BPMN (§6.2 of `USI_Vision_Metier_Summary.md`): when a discharged patient goes to a city pharmacy, the `MedicationRequest` produced by Groupe E Discharge arrives in S4 via Kafka Topic B and is picked up here through the same pharmacy flow. Per the Q14 resolution, there is no in-house hospital pharmacy path — every discharge prescription flows through this scenario.
