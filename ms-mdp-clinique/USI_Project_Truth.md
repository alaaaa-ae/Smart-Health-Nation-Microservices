# Maroc Smart Health Nation — Project Truth Document

> **Purpose**: This is the single source of truth for our group's project. It reflects the current, locked state of all decisions. It is updated as the project progresses.
>
> **Last updated**: Dec 10, 2026
>
> **Companion documents**:
> - `conventions_BPMN.md` — modeling conventions for the BPMN diagrams (notation, acteurs, colors, tool).
> - `scenarios.md` — the seven end-to-end scenarios covering our services and cross-group interactions.
> - `DPI_Reference.md` — source of truth for S4's data model, FHIR resources, API contract, and access log structure.

---

## 1. Project snapshot

### 1.1 Where we are
| Phase | Status |
|---|---|
| 1. Généralités | ✅ Done (covered by course) |
| 2. Démarche d'urbanisation | ✅ Done (covered by course) |
| 3. **Vision Stratégique** | ✅ **Complete** — 2 Ishikawas + descriptions + KPI SMART table delivered |
| 4. **Vision Métier** | ✅ **Complete** — Nov 29: all 4 service BPMNs revised + 2 companion BPMNs (Pharmacie, Sortie hospitalière) created; scenarios finalized |
| 5. **Vision Fonctionnelle** | 🚧 **In progress** — cartographie consolidée done, `DPI_Reference.md` at v2.5 |
| 6. **Vision Applicative** | 🚧 **In progress** — stack / DB / Kafka / consent locked (Dec 3); S4 built and checked locally (Dec 10) |

### 1.2 Upcoming deadlines
| Date | Event |
|---|---|
| ~~Mon Nov 23~~ | ✅ Vision Métier soumise — teacher review pending |
| ~~Tue Nov 24~~ | ✅ 1re réunion inter-groupes (Q1, Q5, Q7, Q8 résolues ; Q3, Q6 partielles) |
| ~~Wed Nov 25~~ | ✅ 2e réunion inter-groupes (déplacée du 26 nov) — Q11 résolue, 7 scénarios validés, périmètre pharmacie défini |
| ~~Sun Nov 29~~ | ✅ BPMN revisions complete (4 services + 2 compagnons) + `DPI_Reference.md` extracted |
| ~~Thu Dec 3~~ | ✅ Vision Applicative key decisions locked (Spring Boot Java 21, MongoDB for S4 + PostgreSQL default for S1/S2/S3, Kafka topics A+B, consent model, G1 confirms INPE addition) · `DPI_Reference.md` v2.2 |
| (Later) | Vision Fonctionnelle review |
| (Later) | Final implementation + demo video + report submission on Google Classroom |

---

## 2. Team

| Member | Role |
|---|---|
| EL FADIL Assel | **Coordinator** |
| HARISS Houssam | Member |
| ES-SERRAR Achraf | Member |
| ESSAMIT Taha | Member |
| EL HAUARI Amine | Member |
| SADIKI Abderrahim | Member |
| EL OUAZZANI TOUHAMI Aymane | Member |

**Course**: Urbanisation des Systèmes d'Information (Pr. Yasser MESMOUDI) — GI3, ENSAT, 2026/2027.

---

## 3. Case study: Maroc Smart Health Nation

### 3.1 Vision
Morocco wants to transform its healthcare system through digital technology and AI, treating health data as a sovereign strategic infrastructure. AI should help doctors reach underserved areas without replacing medical judgment. Proposed budget: **4.8 billion MAD (2027–2030)**.

### 3.2 Four strategic pillars

| Pilier | Name | Budget | Focus |
|---|---|---|---|
| **1** | Smart Data & Sovereign Infrastructure | 2,100 M MAD | National Health ID, electronic patient records, sovereign Health Data Hub |
| **2** | Smart Governance & Institutional Trust | 420 M MAD | Laws, regulation, certification, cybersecurity, national AI-Health Agency |
| **3** | Smart Talent & Social Adoption | 780 M MAD | Training, hybrid profiles, public trust |
| **4** | Smart Care & Sovereign Innovation | 1,500 M MAD | Clinical use cases, territorial coverage, innovation fund |

### 3.3 Full IS service catalog (16 services)
**Pilier 1**: INS Identity Service · Interoperability Layer (MOHIM/FHIR) · **DPI Clinique & HIE** · Health Data Hub & Cloud Souverain
**Pilier 2**: **AI-GRC Platform** · **Certification & Registre DM-IA** · Sandbox Réglementaire & API · **maCERT-Santé & SOC**
**Pilier 3**: PNFIAS Learning Platform · Hybrid Talent Hub · Consent & Trust Platform · Multilingual Citizen Layer
**Pilier 4**: Clinical AI Deployment · Téléradiologie & Télémédecine · Pharmacy Sentinel Network · Health AI Innovation Platform

---

## 4. Our 4 services (LOCKED)

### 4.1 Overview

| ID | Service | Pilier | Role in one line |
|---|---|---|---|
| **S1** | AI-GRC Platform | 2 | Register medical AIs + classify risk + record opposable requirements |
| **S2** | Certification & Registre DM-IA | 2 | Evaluate + certify medical AIs + public registry |
| **S3** | maCERT-Santé & SOC | 2 | Collect, qualify, and track cybersecurity incidents |
| **S4** | DPI Clinique (Dossier Patient Informatisé) | 1 | Unified electronic medical record per patient (FHIR-compliant) |

### 4.2 S1 — AI-GRC Platform

**Plain English**: A government registry for medical AIs. A researcher who has developed an AI (typically trained on data obtained via Group A's entrepôt) registers it here. The platform records what the AI does, assigns it a risk class (low/medium/high), checks legal requirements (responsibility, explicability, human oversight), and stores impact analyses. **S1 does not test the AI** — it's intake and categorization based on the researcher's declaration. Based on the assigned risk class, the researcher is prompted (but not automatically forwarded) to open a certification dossier in S2.

| | |
|---|---|
| **Role** | Register AIs and DM-IAs; assign risk class; verify opposable requirements (responsibility, explicability, human oversight); conduct impact analyses |
| **APIs exposed** | Declare an AI · consult/update its profile · classify risk · record impact analysis · consult registry |
| **Consumes** | No external service |
| **Data** | AI profiles, risk classes, impact analyses, requirements and their compliance status |
| **Primary users** | Chercheurs (external, unified account shared with Group A), Agent Agence |
| **KPI** | % of public-sector AIs registered and classified |

### 4.3 S2 — Certification & Registre DM-IA

**Plain English**: The "driving license test" for medical AIs. Researchers submit a dossier (documentation, test results, security audits). The agency runs the AI on **sealed test sets** (hidden datasets) to verify real-world performance, bias, and robustness. Decision taken by the **comité de certification**: certified / rejected / suspended. Approved AIs appear in a **public registry** visible to all researchers. Periodic re-certification required. **This is where actual testing happens.**

| | |
|---|---|
| **Role** | Instruct certification dossiers: document submission, evaluation on sealed test sets, decision, publication to public registry, re-certification |
| **APIs exposed** | Open dossier · submit documents · launch and record evaluation · decide (certified/rejected/suspended) · consult public registry · trigger re-certification |
| **Consumes** | S1 (risk class), S3 (incidents linked to a certified DM-IA) |
| **Data** | Dossiers, supporting documents, evaluation results, versioned decisions |
| **Primary users** | Chercheurs, Évaluateurs Agence, Membre comité de certification, grand public (read-only registry) |
| **KPI** | 100% of public DM-IAs certified by 2030; average processing time |

### 4.4 S3 — maCERT-Santé & SOC

**Plain English**: A coordination and dashboard tool for cybersecurity incidents in healthcare. Hospitals declare incidents, analysts classify severity and track resolution, a SOC dashboard shows what's happening across all hospitals. **S3 does not fix breaches** — remediation is done by the hospital's IT team or external responders. S3 is the dispatcher + incident log, not the firefighter. If a certified AI is involved in a serious incident, S3 notifies S2 to suspend certification.

| | |
|---|---|
| **Role** | Receive and qualify cybersecurity incidents from establishments; track to resolution; provide SOC dashboard and alerts; handle connected medical device security |
| **APIs exposed** | Declare incident · qualify severity · assign and track · consult dashboard · receive alerts |
| **Consumes** | No external service (simulated logs for demo) |
| **Data** | Incidents, event logs, supervision indicators |
| **Primary users** | Déclarant hôpital / RSSI, Analyste CERT |
| **KPI** | Health CERT operational in 2028; coverage of CHUs and 12 GSTs by 2 SOCs in 2030; average incident declaration delay |

### 4.5 S4 — DPI Clinique (Dossier Patient Informatisé)

**Plain English**: The digital version of a patient's medical file, shared across all healthcare providers. "Google Drive of a patient's health history" — but regulated, secure, and designed for interoperability. Doctors anywhere in Morocco can read/write to the same patient record with proper authorization. Solves the problem where today a patient exists in 5 hospitals with 5 different file numbers and no shared history. **Reception/doctor UI is built by Groupe E** and consumes S4's dossier retrieval and update APIs. **Patient read-only interface is built by us** (added scope). **Pharmacy dispensing** is written back to S4 by Group B's Pharmacy Sentinel Network with a scoped permission slice.

> Modèle de données et contrat API détaillés dans `DPI_Reference.md`.

| | |
|---|---|
| **Role** | Centralize and share each patient's medical record; maintain history of consultations, prescriptions, dispensations, lab results, allergies, vaccinations; keep an immutable access log of every access; hold the patient's research-reuse consent |
| **APIs exposed** | FHIR R4 GETs (patient, encounter, observation, diagnostic report, document reference, medication request, composition), FHIR writes (clinical content), dispensation recorded from G2's Kafka event, file streaming for attached documents, patient-portal read endpoints. Full endpoint catalog + role-permission matrix in `DPI_Reference.md` §4. |
| **Consumes** | Centralized auth service (Groupe D) for JWT validation only — insurance (AMO) data is owned and stored by S4; Kafka **Topic B** (owned by G5) for hospital discharges, and **Topic C** (owned by G2) for pharmacy dispensations. Publishes **Topic A** (owned by G4) with the full dossier on every change touching a research-consented patient — `ms-entrepot-omop` (Groupe A) consumes. |
| **Data** | Voir `DPI_Reference.md` |
| **Primary users** | Doctors (via Groupe E UI), Reception staff (via Groupe E UI), Patients (via our read-only interface), **Pharmaciens** (via Group B's Pharmacy service, scoped read) |
| **KPI** | 70% of public hospitals equipped by 2030; interoperability score from 1.8/5 → 3.5/5; HL7 FHIR R4 compliance |

### 4.6 End-to-end scenarios

The seven end-to-end scenarios covering S1–S4 and their cross-group interactions live in the companion file `scenarios.md` (simple textual descriptions). BPMN modeling of each scenario is produced separately per the conventions in `conventions_BPMN.md`.

---

## 5. Target microservices architecture

```
  Patients   Médecins / Réception (via UI Groupe E)   Chercheurs   Agent Agence   CERT/SOC   Pharmaciens (via Group B)
       |              |                                    |            |            |            |
       +--------------+------------------+-----------------+------------+------------+------------+
                                         |
                       Auth centralisée (Groupe D — service dédié)
                                         |
                         API Gateway + autorisation par rôle
                                         |
    +------------+------------+--------------+
    |            |            |              |
    S1         S2          S3             S4
   AI-GRC   Certification   maCERT       DPI Clinique
   Platform  & Registre     & SOC        (FHIR R4 + MongoDB)
              DM-IA                            |
    |            |            |                |
    +------------+------------+----------------+
                                   |
             Kafka (top-level broker, root compose)
                                   |
             Topic A (G4 produces) → Groupe A entrepôt
             Topic B (G5 produces) → S4 + Facturation (G1)
             Topic C (G2 produces) → S4 + Facturation (G1)
                                   |
                  Poste Proxmox (TP4): LXC containers, DBs, supervision
```

### 5.1 Service-to-service flows (inside our architecture)
- **S2 → S1**: reads risk class of the AI being certified (M1)
- **S3 → S2**: notifies when a certified AI is involved in a serious incident → triggers suspension (M2)
- **S3 → S4**: queries access log for forensic audit during security incidents (M4, by user and time window)
- **All services → Shared observability** (optional): logs sent to a central Prometheus/Grafana

*Note: the previous M3 (AI direct access to S4) is removed — certified AIs run locally on hospital work laptops under the doctor's control and do not access S4 directly.*

### 5.2 Cross-group flows (to other project groups)
- **All services ↔ Groupe D (auth centralisée)**: single auth service issues tokens for every human account type across all groups. Each service maps the token's identity to local permission tags (see §5.3).
- **S4 ↔ Groupe D `ms-identite-ins`**: JWT validation only. S4 makes no INS or AMO lookup; insurance data is owned and stored by S4.
- **S4 → Groupe A `ms-entrepot-omop`** : via **Kafka Topic A** (G4-owned). S4 publishes the full patient dossier whenever it changes, but **only for patients who have ticked the research-reuse consent** in the patient portal. Groupe A pseudonymises on its side.
- **S4 ↔ Groupe B Pharmacy Sentinel Network** : reads are synchronous FHIR GETs (active prescriptions). **Writes (decided 6 Dec 2026)**: Group B publishes the dispensation on **Kafka Topic C** once the medicine is handed over; S4 and Groupe D (Facturation) consume it independently. There is no REST write and S4 does not relay anything.
- **S4 ↔ Groupe E (Exchange, Scribe, Discharge, Reception UI)** : two channels.
  - **Reads** : synchronous FHIR GETs on S4's API (Patient, Encounter, Observation, DiagnosticReport, DocumentReference, MedicationRequest, Composition).
  - **Writes** : content produced during a consultation goes through S4's FHIR write routes with the user's token; a hospital discharge arrives on **Kafka Topic B** once the patient has left. S4 consumes and merges it into MongoDB. `ms-facturation-amo` (Groupe D) is expected to consume the same topic for billing — **S4 does not push anything to Facturation anymore**.
- **S1 + S2 ↔ Groupe A researcher identity**: the researcher is a single unified account across Group A's entrepôt platform and our S1/S2. The dashboard (listing data requests + AI models in development + public registry) is provisionally hosted on Group A's side and pulls our status.

### 5.3 Actors and centralized authentication

Authentication is centralized at a dedicated Groupe D auth service (resolved Nov 25). The following is the trimmed role set; permission tags per service decide what each role can actually do.

| Account type | Scope |
|---|---|
| **Chercheur** | Declares AIs (S1), submits certification dossiers (S2), reads public registry (S2), submits data requests (Groupe A) |
| **Agent Agence** | Classifies risk (S1), runs evaluations (S2) |
| **Membre comité certification** | Takes certification decisions (S2) |
| **Déclarant hôpital / RSSI** | Declares incidents (S3) |
| **Analyste CERT** | Qualifies, assigns, tracks incidents; consults SOC dashboard (S3) |
| **Médecin** | Reads and writes clinical content on patients they have an `Encounter` with (S4) |
| **Réception** | INS lookup + dossier retrieval (S4) — compte distinct du Médecin (Q12 résolue) |
| **Patient** | Reads own dossier (S4) |
| **Pharmacien** | Reads active prescriptions by INS (scoped to prescriptions + minimal patient + allergies); dispensation reaches S4 through a Kafka event from Group B |

Group A's internal reviewers (data-release committee) and our reviewers (certification committee) remain **two distinct bodies with different mandates**, even where their "regulator" identity shape overlaps in the auth system.

---

## 6. Other groups' services

| Group | Pilier(s) | Services | Direct interaction with us |
|---|---|---|---|
| **Group A** (Health Data Hub) | 1 | `ms-entrepot-omop` (pseudonymisation + entrepôt OMOP) · `ms-recherche` (portail recherche + registre diabète) · `ms-ia-complications` (IA prédictive de complications, explicable) | Kafka Topic A consumer (S4 publishes consented dossiers); shared researcher identity with S1/S2 |
| **Group B** | 3 + 4 | Pharmacy Sentinel Network · Multilingual Citizen Layer | Pharmacy Sentinel reads active prescriptions from S4 (FHIR GET) and publishes the dispensation on Kafka Topic C, consumed by S4 and Groupe D |
| **Our group** | 1 + 2 | AI-GRC · Certification & Registre DM-IA · maCERT-Santé & SOC · **DPI Clinique** | — |
| **Group D** (G1) | 1 + 2 | `ms-identite-ins` (INS + droits AMO + centralized auth + practitioner registry with INPE) · `ms-facturation-amo` (FSE + NGAP + TNR + `fse_consultation`) · `ms-ia-fraude` (détection de fraude pré-paiement) · `api-gateway` · `service-registry` (Eureka) | JWT for all our services; subscribes to Kafka Topic B for consultation FSEs and to Topic C for pharmacy dispensations |
| **Group E** | 1 + 4 | Smart Health Data Exchange (fédération interhospitalière FHIR R4) · Smart Hospital Discharge (orchestration de sortie) · AI Medical Scribe (STT + NLP + IA générative) | Reads from S4 via FHIR GETs; writes consultation content through S4's FHIR API and publishes each hospital discharge on Kafka Topic B (S4 consumes; Facturation expected to) |

---

## 7. Vision Métier — état final

> **Note (Nov 29)**: The seven end-to-end scenarios are maintained in `scenarios.md` (simple textual form). The previous single mega-scenario in §4.6 and its finalized BPMN transversal (previously in §7.4) are superseded. All 4 service BPMNs have been revised post-Nov 25 decisions, and 2 companion BPMNs (Accès pharmacie, Sortie hospitalière) have been created.

### 7.1 What the teacher wants
Per the course (Chapitre 4 — Architecture Métier):
- **Cartographie des processus métier** (process mapping): identify + classify existing and target business processes
- **BPMN models** of target business processes to be implemented
- **BPMN notation is mandatory** — the professor explicitly required it in the project assignment

### 7.2 État des livrables

| Livrable | État |
|---|---|
| Cartographie des processus métier existants (AS-IS, 3 familles : pilotage / opérationnels / support) | ✅ Compilée dans le rapport |
| Cartographie des processus métier cibles (TO-BE) | ✅ Compilée dans le rapport |
| BPMN S1 — Déclaration et classification d'une IA | ✅ Révisé Nov 29 (post-décisions Nov 25) |
| BPMN S2 — Instruction d'un dossier de certification | ✅ Révisé Nov 29 (post-décisions Nov 25) |
| BPMN S3 — Gestion d'un incident de cybersécurité | ✅ Révisé Nov 29 (payload M4 mis à jour) |
| BPMN S4 — Consultation et mise à jour du DPI | ✅ Révisé Nov 29 (révision majeure : branche A supprimée, Réception ajoutée, etc.) |
| BPMN compagnon — Accès pharmacie | ✅ Créé Nov 29 |
| BPMN compagnon — Sortie hospitalière | ✅ Créé Nov 29 |
| Descriptions textuelles des BPMN | ✅ Incluses dans le rapport (format : liste numérotée + annotations) |
| Scénarios transversaux (textuels) | ✅ Maintenus dans `scenarios.md` (7 scénarios) |
| Rapport compilé (LaTeX, ~19 pages) : intro + cartographies + 4 BPMN services + 2 compagnons + descriptions + conclusion | 🚧 À regénérer suite aux révisions du 29 nov |

**Modeling conventions** (notation, acteurs, colors, tool, vérification): voir `conventions_BPMN.md`.

### 7.3 Processus métier modélisés (un par service)

| Service | Processus métier cible modélisé |
|---|---|
| **S1** | *Déclaration et classification d'une IA en santé* (chercheur declares AI → system or agency assigns risk class → requirements checklist attached → AI appears in registry) |
| **S2** | *Instruction d'un dossier de certification DM-IA* (chercheur opens dossier → uploads documents → agency evaluator reviews → launches sealed-test evaluation → comité decides → public registry updated → re-certification scheduled) |
| **S3** | *Gestion d'un incident de cybersécurité santé* (hospital declares incident → CERT analyst qualifies severity → assigns handler → tracks status → publishes alerts if needed → closes incident → if certified AI involved, notifies S2) |
| **S4** | *Consultation et mise à jour du dossier patient* (doctor authenticates → searches patient by INS → opens record → adds consultation / prescription / observation → access logged with caller identity → optionally shares with another establishment via FHIR) |

### 7.4 Répartition réelle des livrables

| Livrable | État |
|---|---|
| Cartographie AS-IS + TO-BE | ✅ 2 membres |
| BPMN S1 + description | ✅ Révisé Nov 29 |
| BPMN S2 + description | ✅ Révisé Nov 29 |
| BPMN S3 + description | ✅ Révisé Nov 29 |
| BPMN S4 principal + description | ✅ Révisé Nov 29 |
| BPMN compagnon Accès pharmacie | ✅ Créé Nov 29 |
| BPMN compagnon Sortie hospitalière | ✅ Créé Nov 29 |
| Mise à jour rapport stratégique antérieur | ✅ 1 membre |
| Compilation du rapport final LaTeX | 🚧 Assel (coordinator) — regénération suite aux révisions du 29 nov |
| Scénarios transversaux (`scenarios.md`) | ✅ Finalisés Nov 29 |

---

## 8. Project rules & conventions reference

### 8.1 Urbanization sequence (course)
```
Généralités → Démarche → Vision Stratégique → Vision Métier → Vision Fonctionnelle → Vision Applicative/Technique
```

### 8.2 Teacher's locked constraints
- Architecture paradigm: **microservices**
- Deployment: **Proxmox** on TP4 machines (one per group)
- Modeling notation: **BPMN 2.0** (mandatory for target business processes — detailed conventions in `conventions_BPMN.md`)
- Each group has a **coordinator**
- Cross-group harmonization is **required** (especially for transversal services and communications)

### 8.3 Tech stack (locked Dec 3, 2026)
- **Backend** : Spring Boot **Java 21** across all 4 G4 services (matches the shared conventions already codified in `ms-identite-ins`, `ms-facturation-amo`, `api-gateway`).
- **Database** : **MongoDB** for S4 (document-oriented, matches the dossier model) · **PostgreSQL** as the default for S1/S2/S3 (each service team confirms at kickoff) · 1 DB per service.
- **FHIR (S4)** : hand-rolled FHIR R4 facade on top of MongoDB (lighter than HAPI, no Node dependency like Medplum). Serialization happens at the API boundary; internal storage keeps the dénormalized model from `DPI_Reference.md`.
- **Messaging** : **Kafka** as a top-level service in the root `docker-compose.yml` (not G1's local Kafka under `ms-facturation-amo`). Topics A and B transport full dossiers as FHIR R4 Bundles (JSON).
- **Object storage (S4)** : MinIO in an LXC container, accessed only via S4 (no signed URLs, S4 streams the bytes).
- **Frontend** : TBD by the team owning the Patient portal (likely React to align with `g1-portal-ui`).
- **Containerization** : Docker + docker-compose · **Deployment** : LXC containers on Proxmox.
- **API Gateway** : Spring Cloud Gateway (G1-owned, already running).
- **Auth** : OAuth2 / JWT RS256 via JWKS from `ms-identite-ins` — zero-trust, revalidated per service. G1 confirmed on Dec 3 that the `inpe` claim will be added to the JWT and `inpe` columns to `medecin` / `pharmacien` tables.
- **No shared G4 library** — security filter, correlation filter, error envelope copy-pasted per service like the rest of the repo.
- **Monitoring** : Prometheus (scrape targets already declared in shared `prometheus.yml`) + Grafana (optional).

### 8.4 Key domain terms
- **DM-IA**: Dispositif Médical à base d'Intelligence Artificielle
- **DPI**: Dossier Patient Informatisé
- **DMP**: Dossier Médical Partagé (synonym of DPI in common usage)
- **FHIR**: Fast Healthcare Interoperability Resources (HL7 standard, we target R4)
- **DICOM**: Digital Imaging and Communications in Medicine (medical imaging standard)
- **INS**: Identifiant National de Santé
- **HIE**: Health Information Exchange
- **CNDP**: Commission Nationale de contrôle de la protection des Données à caractère Personnel
- **CERT**: Computer Emergency Response Team
- **SOC**: Security Operations Center
- **NGAP**: Nomenclature Générale des Actes Professionnels
- **FSE**: Feuille de Soins Électronique
- **TNR**: Tarif National de Référence
- **ALD**: Affection de Longue Durée
- **CHU**: Centre Hospitalier Universitaire
- **GST**: Groupement Sanitaire Territorial
- **AMO**: Assurance Maladie Obligatoire
- **CNSS**: Caisse Nationale de Sécurité Sociale
- **CNOPS**: Caisse Nationale des Organismes de Prévoyance Sociale
- **OMOP**: Observational Medical Outcomes Partnership (data standard used by Group A)
- **ATNA**: Audit Trail and Node Authentication (IHE profile for healthcare auditing)

---

## 9. Open questions

Items not yet decided. Each question has enough context to be understood on its own, without needing the rest of the doc.

### 9.1 Résolues lors des réunions inter-groupes

**24 novembre**:
- **Q1 ✅ S4 vs Groupe E** — S4 owns storage, access, dossier creation, and data entry entirely. Groupe E handles transport + reception/doctor UI only, with no storage on their side.
- **Q5 ✅ Pseudonymisation entrepôt Groupe A** — Groupe A handles pseudonymisation on their side (HMAC-SHA256 on INS). Transport: initially planned as a daily FHIR batch; now Kafka Topic A event-driven (see Dec 3 resolution).
- **Q7 ✅ IA des autres groupes via S1+S2** — Not required. Doctors only use certified AIs via hospital work laptops; back-end AIs of other groups do not need our certification.
- **Q8 ✅ Déclenchement re-certification** — Automatic (cron) on the 24-month timer.

**25 novembre**:
- **Q11 ✅ Architecture de l'authentification** — Centralized at a single dedicated Groupe D auth service, with a trimmed role set and per-service permission tags. Full account inventory in §5.3.
- **✅ Flux S1 → S2** — Not automatic; the researcher is prompted in the UI based on the risk class S1 assigned.
- **✅ Unification Éditeur / Chercheur** — Merged into a single **Chercheur** account type shared with Group A.
- **✅ Scénario cycle de vie du chercheur** — Cross-group end-to-end flow (Group A data → AI training → S1 → S2 → public registry) ratified; two review committees (data-release on Group A's side, certification on our side) remain distinct bodies.
- **✅ Intégration pharmacie (Groupe B)** — Pharmacy Sentinel Network reads active prescriptions by INS (scope restreint : prescriptions + patient minimal + allergies) and writes the dispensation back to S4. Group B sends dispense events directly to Groupe D for AMO reimbursement; S4 does not relay.
- **✅ Groupe E Discharge** — No fundamental friction. Discharge orchestration state lives on Groupe E's side; they sync clinical closure to S4 and write the discharge prescription back.

**29 novembre**:
- **Q12 ✅ Séparation Réception / Médecin** — Resolved: Réception and Médecin are two distinct accounts in the auth system. The audit specificity of the access log and the clinical read/write boundary both justified the split.
- **Q14 ✅ Groupe E Discharge Step 6** — Resolved: there is no in-house hospital pharmacy in the project scope. The discharge prescription flows through the standard city-pharmacy path (Scénario 7 in `scenarios.md`, BPMN §6.1 of `USI_Vision_Metier_Summary.md`).

**3 décembre**:
- **Q2 ✅ Gardien du consentement patient** — Resolved: le consentement de réutilisation (recherche / entraînement d'IA) est stocké dans le dossier S4 (`patient.research_consent`), opt-in explicite, modifié uniquement par le patient via le portail en lecture seule. Il gate la publication sur Topic A vers Groupe A. Il n'y a pas de "Consent & Trust Platform" séparée.
- **Q9 ✅ Serveur FHIR pour S4** — Resolved: pas de HAPI ni de Medplum. S4 implémente une façade FHIR R4 à la main par-dessus MongoDB (sérialisation à la frontière de l'API, stockage interne dénormalisé selon `DPI_Reference.md`).
- **Q13 ✅ Flux Groupe E → Groupe A** — Resolved by design: tous les flux de dossiers passent par Kafka. S4 est le seul producteur du Topic A vers Groupe A (filtré par consentement). Groupe E ne pousse pas directement vers Groupe A.
- **Flux S4 → Facturation / IA-fraude** — Resolved: S4 ne pousse plus rien vers Groupe D. `ms-facturation-amo` consomme directement le Topic B (où G5 publie les dossiers post-consultation) ; `ms-ia-fraude` reste synchrone sur sa propre API (`POST /fraud/analyze`), hors scope S4.
- **Stack applicative** — Locked: Spring Boot Java 21 pour les 4 services ; MongoDB pour S4, PostgreSQL par défaut pour S1/S2/S3 (chaque équipe confirme) ; FHIR façade manuelle ; Kafka top-level dans le compose racine ; MinIO sans URL signées ; pas de bibliothèque partagée G4. Voir §8.3.
- **Registre Practitioner + INPE** — G1 confirme l'ajout de la colonne `inpe` sur `medecin` / `pharmacien` dans `ms-identite-ins`, l'ajout de la claim `inpe` au JWT, et l'exposition de l'INPE dans `GET /api/v1/practitioners?hospitalId={id}`.

**6 décembre**:
- **✅ Dispensation par Kafka (Topic C)** — Resolved with Groupe B (G2) and Groupe D (G1): the pharmacist's sale is published as an event; S4 fills `dispensations[]` from it and `ms-facturation-amo` consumes the same event. Replaces `POST MedicationDispense`. The minimal fields S4 needs are in `DPI_Reference.md` §4.6.

**7 décembre**:
- **✅ CIN lookup for the pharmacy flow** — Not needed: G2 resolves the CIN to an INS with G1 first, then calls S4 with the INS. S4 has no CIN search.

**8 décembre**:
- **✅ Role names** — S4's permission matrix (`DPI_Reference.md` §4.3) uses the `roles` strings G1 emits, as they are; checked with real tokens.

**9 décembre**:
- **✅ Référentiel `etablissements.csv`** — Resolved for hospitals: Groupe A's `ms-entrepot-omop/data/etablissements.csv` is the reference (9 hospitals in Fès, Rabat and Tanger, format `{TYPE}-{VILLE}-{NUM}`). G1 emits these codes in `etablissement_actif`, G5 sends them as `Organization/{code}`, and S4 accepts exactly these in `organizations.json`. Pharmacies are not in the file.
- **✅ Topic A** — Settled with Groupe A: `g4.dossier.research-consented`, keyed by the patient's INS.
- **✅ Topic B** — Built to Groupe E's contract (10 Dec 2026): `g5.discharge.finalized`, their envelope with a FHIR R4 Bundle, published at hospital discharge. Run with their service locally the same day.

### 9.2 Partiellement résolues (information collectée, suite requise)

**Q3 — Format JWT (Groupe D)**
Centralization is locked (Q11). Exact JWT format and claim details now largely known via the recon (RS256, JWKS at `ms-identite-ins`, claims `uid`, `email`, `roles` (multi-valued), `etablissements`, `etablissement_actif`, `inpe`, `ins`). Lifetimes are known (access token 15 min; refresh token 8 h, rotated at each use). Signing-key rotation still to confirm with G1.
*Interlocuteur : Groupe D (G1)*

### 9.3 Toujours ouvertes — à résoudre avant ou pendant implémentation

**Q15 — Dashboard chercheur boundary**
The researcher dashboard shows both data requests (Group A territory) and AI models in certification (our territory). Provisionally agreed: Group A hosts the dashboard and pulls our S1/S2 status via API. To confirm at implementation time.
*Interlocuteur : Groupe A + équipe interne*

### 9.4 Nouveaux items de scope (pas des questions)
- **Patient read-only interface** : built by us (not Groupe E). Added scope on our side.
- **Journal d'accès S4, modèle de données, contrat API FHIR, matrice de permissions** : specifiés dans `DPI_Reference.md`.
- **Consent model** : opt-in explicite par le patient, UI = checkbox sur le portail patient. Gate le Topic A vers Groupe A.

---

### Update protocol
When a decision becomes locked:
1. Update the relevant section of this file
2. Update "Last updated" date at the top
3. If a phase status changes (section 1.1), update it
4. Remove anything that's no longer true — this is a truth document, not a log
5. But only update at the end of a session or when prompted

---

*End of document.*
