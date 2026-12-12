# DPI — Référence du Dossier Patient Informatisé

**Groupe Smart Health Nation · Service S4** · Version 2.5 · 10 décembre 2026

> Document de référence partagé entre tous les groupes. Décrit le **modèle de données interne** du DPI (comment S4 stocke les dossiers) et le **contrat d'API FHIR R4** que S4 expose aux autres services.

---

## 1. Standard et conformité

- **Contrat d'API** : HL7 FHIR R4 (JSON) — ce que S4 expose aux autres groupes
- **Stockage interne** : modèle dénormalisé centré sur la Consultation — choix propre à S4, invisible aux consommateurs de l'API
- **Unités de mesure** : UCUM
- **Terminologies** :
  - Diagnostics et conditions : CIM-10 (de préférence) ou SNOMED
  - Actes médicaux : SNOMED (demandé par Groupe A pour conversion OMOP)
  - Observations cliniques et biologiques : LOINC
  - Médicaments : texte libre (nom DCI + dosage) ; code ATC optionnel
- **Identifiants** :
  - Patient : INS (Identifiant National de Santé, référentiel Groupe D) + CIN (optionnel)
  - Professionnel de santé : INPE (Identifiant National des Professionnels Exerçants)
  - Établissement : format partagé `{TYPE}-{VILLE}-{NUM}` (ex. `CHU-RAB-01`) — CSV co-maintenu avec Groupe A

---

## 2. Modèle de données interne

Trois collections principales : **Patient**, **Consultation**, **AuditEvent**. Patient porte les données durables (identité, couverture, allergies, conditions chroniques) ; Consultation porte tout ce qui se passe pendant une visite (observations, diagnostics, prescriptions, dispensations, actes, documents attachés) ; AuditEvent est le journal d'accès.

### 2.1 Patient

Identité du patient et ses données durables (couverture AMO, allergies, antécédents médicaux).

| Champ | Type | Obligatoire | Description |
|---|---|---|---|
| `id` | string | ✅ | Identifiant interne S4 |
| `ins` | string | ✅ | Identifiant National de Santé |
| `cin` | string | ❌ | Carte d'Identité Nationale |
| `active` | boolean | ✅ | Dossier actif |
| `nom` | string | ✅ | Nom de famille |
| `prenom` | string | ✅ | Prénom |
| `gender` | char | ✅ | `F` ou `M` |
| `birthDate` | date | ✅ | Date de naissance (YYYY-MM-DD) |
| `address` | string | ❌ | Adresse complète |
| `ville` | string | ❌ | Ville |
| `phone_number` | string | ❌ | Numéro de téléphone |
| `email` | string | ❌ | Adresse email |
| `insurance` | object | ✅ | Couverture AMO — voir 2.1.1 |
| `allergies[]` | list | ❌ | Allergies et intolérances — voir 2.1.2 |
| `conditions[]` | list | ❌ | Antécédents et conditions chroniques — voir 2.1.3 |
| `research_consent` | object | ✅ | Consentement à la réutilisation des données pour la recherche / l'entraînement d'IA — voir 2.1.4 |

#### 2.1.1 `insurance` (couverture AMO)

| Sous-champ | Type | Obligatoire | Description |
|---|---|---|---|
| `organisme` | code | ✅ | `CNSS` \| `CNOPS` \| `autre` |
| `numeroBeneficiaire` | string | ✅ | Numéro bénéficiaire AMO |
| `statut` | code | ✅ | `actif` \| `suspendu` \| `expiré` |
| `dateDebut` | date | ✅ | Date d'ouverture des droits |
| `dateFin` | date | ❌ | Date de fin si connue |
| `ald.actif` | boolean | ✅ | Affection Longue Durée reconnue (100% remboursement) |
| `ald.pathologie` | string | ❌ | Pathologie ALD (si `actif=true`) |
| `ald.dateReconnaissance` | date | ❌ | Date de reconnaissance ALD |

#### 2.1.2 `allergies[]` (par allergie)

| Sous-champ | Type | Obligatoire | Description |
|---|---|---|---|
| `id` | string | ✅ | Identifiant stable attribué par S4 (ex. `all-pat001-01`) |
| `substance` | string | ✅ | Substance en cause (ex. "Pénicilline") |
| `type` | code | ❌ | `allergy` \| `intolerance` |
| `criticality` | code | ✅ | `low` \| `high` \| `unable-to-assess` |
| `status` | code | ✅ | `active` \| `inactive` \| `resolved` |
| `manifestation` | string | ❌ | Symptômes observés (ex. "Urticaire") |
| `severity` | code | ❌ | `mild` \| `moderate` \| `severe` |
| `recordedDate` | date | ❌ | Date de l'enregistrement |

#### 2.1.3 `conditions[]` (antécédents, maladies chroniques)

| Sous-champ | Type | Obligatoire | Description |
|---|---|---|---|
| `id` | string | ✅ | Identifiant stable attribué par S4 (ex. `cond-pat001-01`) |
| `code` | string | ✅ | Code CIM-10 ou SNOMED |
| `text` | string | ✅ | Libellé (ex. "Hypertension artérielle") |
| `status` | code | ✅ | `active` \| `inactive` \| `resolved` |
| `onsetDate` | date | ❌ | Date de début (approximative acceptée) |

#### 2.1.4 `research_consent` (consentement à la réutilisation pour la recherche)

Opt-in explicite : par défaut `granted=false`. Le patient coche ou décoche la case depuis son portail en lecture seule. **Seul ce consentement conditionne la publication du dossier sur le topic Kafka destiné à Groupe A** (voir §4.4). Il ne conditionne ni les soins cliniques (G5) ni la facturation (G1), qui reçoivent le dossier indépendamment.

| Sous-champ | Type | Obligatoire | Description |
|---|---|---|---|
| `granted` | boolean | ✅ | État actuel du consentement (par défaut `false`) |
| `updated_at` | dateTime | ✅ | Horodatage de la dernière mise à jour |
| `updated_by` | string | ✅ | `patient` (via le portail) — seul acteur autorisé à modifier ce champ. Vaut `system` sur un dossier créé par une sortie (§4.5), avec `granted=false` |

---

### 2.2 Consultation

Tout ce qui se passe pendant une visite patient : identité du soignant, observations prises, diagnostics posés, actes réalisés, prescriptions émises, dispensations en pharmacie, documents attachés.

| Champ | Type | Obligatoire | Description |
|---|---|---|---|
| `id` | string | ✅ | Identifiant interne |
| `patient_id` | string | ✅ | Référence au Patient |
| `status` | code | ✅ | `planned` \| `arrived` \| `in-progress` \| `finished` \| `cancelled` |
| `class` | code | ✅ | `AMB` (ambulatoire) \| `IMP` (hospitalisation) \| `EMER` (urgence) |
| `type` | string | ❌ | Type de visite (ex. "Consultation de médecine générale") |
| `motif` | string | ❌ | Motif de la consultation |
| `startDate` | dateTime | ✅ | Début de la consultation |
| `endDate` | dateTime | ❌ | Fin de la consultation |
| `doctor` | object | ✅ | Médecin (voir 2.2.1). Absent à la création (`POST Encounter`), associé ensuite par la réception via `PATCH Encounter` (voir §4.2 et §4.3). |
| `organization` | object | ✅ | Établissement — voir 2.2.2 |
| `observations[]` | list | ❌ | Mesures cliniques — voir 2.2.3 |
| `diagnoses[]` | list | ❌ | Diagnostics posés pour cette visite — voir 2.2.4 |
| `procedures[]` | list | ❌ | Actes médicaux réalisés — voir 2.2.5 |
| `prescriptions[]` | list | ❌ | Prescriptions émises — voir 2.2.6 |
| `compte_rendu` | object | ❌ | Compte rendu structuré de la consultation (validé par le médecin) — voir 2.2.7 |
| `attached_documents[]` | list | ❌ | Fichiers attachés (PDFs, imagerie) — voir 2.2.8 |

Une consultation créée par une sortie (Topic B, §4.5) n'a ni `doctor` ni `organization`.

#### 2.2.1 `doctor` (médecin — minimal, dénormalisé)

| Sous-champ | Type | Obligatoire | Description |
|---|---|---|---|
| `inpe` | string | ✅ | Identifiant National des Professionnels Exerçants |
| `nom` | string | ✅ | Nom |
| `prenom` | string | ✅ | Prénom |
| `specialite` | string | ❌ | Spécialité (ex. "Cardiologue") |

#### 2.2.2 `organization` (établissement — minimal, dénormalisé)

| Sous-champ | Type | Obligatoire | Description |
|---|---|---|---|
| `id` | string | ✅ | Identifiant du référentiel partagé (ex. `CHU-RAB-01`) |
| `nom` | string | ✅ | Nom de l'établissement |
| `type` | code | ✅ | `hospital` \| `laboratory` \| `pharmacy` |

#### 2.2.3 `observations[]` (par mesure)

| Sous-champ | Type | Obligatoire | Description |
|---|---|---|---|
| `id` | string | ✅ | Identifiant stable attribué par S4 (ex. `obs-cons042-01`) |
| `code` | string | ✅ | Code LOINC |
| `display` | string | ✅ | Libellé lisible (ex. "Heart rate") |
| `category` | code | ✅ | `vital-signs` \| `laboratory` \| `exam` |
| `value` | number \| string | ✅ | Valeur mesurée |
| `unit` | string | ❌ | Unité UCUM (ex. `/min`, `mmHg`, `mg/dL`) |
| `dateTime` | dateTime | ✅ | Horodatage de la mesure |

#### 2.2.4 `diagnoses[]` (par diagnostic de la visite)

| Sous-champ | Type | Obligatoire | Description |
|---|---|---|---|
| `id` | string | ✅ | Identifiant attribué par S4 (ex. `dx-cons042-01`). **Pas encore stocké** : calculé d'après la position du diagnostic dans la liste |
| `code` | string | ✅ | Code CIM-10 |
| `text` | string | ✅ | Libellé |
| `rank` | integer | ❌ | `1` principal, `2` secondaire, etc. |

Note : si le diagnostic correspond à une condition chronique, elle sera créée ou mise à jour dans `patient.conditions[]` par la même opération. (Pas construit : aucune route n'écrit de diagnostic.)

#### 2.2.5 `procedures[]` (par acte réalisé)

| Sous-champ | Type | Obligatoire | Description |
|---|---|---|---|
| `id` | string | ✅ | Identifiant stable attribué par S4 (ex. `proc-cons042-01`) |
| `code` | string | ✅ | Code SNOMED (ou texte libre) |
| `text` | string | ✅ | Libellé (ex. "Suture de plaie superficielle") |
| `date` | dateTime | ✅ | Date de l'acte |
| `note` | string | ❌ | Note du praticien |

L'exécutant est par défaut `consultation.doctor`.

#### 2.2.6 `prescriptions[]` (par prescription)

| Sous-champ | Type | Obligatoire | Description |
|---|---|---|---|
| `id` | string | ✅ | Identifiant de la prescription |
| `medicament` | string | ✅ | Nom DCI + dosage (texte libre, ex. "Amlodipine 5 mg, comprimé") |
| `atc_code` | string | ❌ | Code ATC (ex. `C08CA01`) |
| `posologie` | string | ✅ | Instructions au patient (ex. "1 comprimé par jour le matin") |
| `quantite` | number | ❌ | Quantité à délivrer |
| `unite` | string | ❌ | Unité (ex. "comprimé") |
| `dureeTraitement` | integer | ❌ | Durée du traitement prescrit, en jours (ex. `30`) — renseignée par le médecin → FHIR `MedicationRequest.dispenseRequest.expectedSupplyDuration` |
| `repeats` | integer | ❌ | Nombre de renouvellements autorisés |
| `validityStart` | date | ✅ | Début de validité |
| `validityEnd` | date | ❌ | Fin de validité |
| `status` | code | ✅ | `active` \| `completed` \| `stopped` \| `cancelled` |
| `dispensations[]` | list | ❌ | Dispensations en pharmacie — voir ci-dessous |

**`dispensations[]`** (par dispensation effective, écrit par Groupe B) :

| Sous-champ | Type | Obligatoire | Description |
|---|---|---|---|
| `id` | string | ✅ | Identifiant stable attribué par S4 (ex. `disp-pres108-01`) |
| `identifier` | string | ✅ | Identifiant unique de la dispensation, attribué par G2 (ex. `40a97a7a-482b-4d83-89a4-2bb2cd69305c-1`). Sert à ignorer un message Kafka livré deux fois (§4.6). Exposé en `MedicationDispense.identifier`. |
| `pharmacien.inpe` | string | ✅ | INPE du pharmacien |
| `pharmacien.nom` | string | ❌ | Nom du pharmacien (optionnel — G2 n'envoie que les références) |
| `pharmacie.id` | string | ✅ | Identifiant du référentiel partagé (ex. `PHARM-RAB-012`) |
| `pharmacie.nom` | string | ❌ | Nom de la pharmacie (optionnel — G2 n'envoie que les références) |
| `whenHandedOver` | dateTime | ✅ | Date/heure de la remise au patient |
| `quantity` | number | ✅ | Quantité effectivement remise |
| `medicament` | string | ✅ | Médicament effectivement délivré (DCI + dosage) — **peut différer du prescrit** ; fourni par G2 dans l'événement (§4.6). Exposé en `MedicationDispense.medicationCodeableConcept` (obligatoire FHIR R4) |
| `atc_code` | string | ✅ | Code ATC du médicament délivré, fourni par G2 |
| `daysSupply` | integer | ✅ | Nombre de jours de traitement couverts (entier > 0), fourni par G2 |
| `status` | code | ✅ | `preparation` \| `in-progress` \| `completed` \| `declined`. Fixé à `completed` par S4 : l'événement de G2 signale une remise effectuée. |

**Permission d'écriture** : seule la dispensation est écrite à partir de G2, et **uniquement** dans `consultation.prescriptions[*].dispensations[]`. Depuis la décision du 6 décembre 2026, cette écriture se fait par un événement Kafka (§4.6), non par un appel REST : S4 ne modifie que ce tableau, et journalise chaque dispensation dans AuditEvent.

#### 2.2.7 `compte_rendu` (compte rendu structuré de la consultation)

Compte rendu narratif structuré en sections, écrit ou validé par le médecin (potentiellement assisté par le Medical Scribe de Groupe E). Expose un `Composition` FHIR R4 côté API. Un compte rendu attaché sous forme de PDF passe en plus par `attached_documents[]` (voir 2.2.8) avec un `DocumentReference` associé.

| Sous-champ | Type | Obligatoire | Description |
|---|---|---|---|
| `title` | string | ✅ | Titre du compte rendu (ex. "Compte rendu de consultation") |
| `status` | code | ✅ | `preliminary` \| `final` \| `amended` |
| `type` | code | ✅ | Type LOINC (ex. `11488-4` "Consult note", `18842-5` "Discharge summary") |
| `sections[]` | list | ✅ | Sections narratives — voir ci-dessous |
| `validated_by.inpe` | string | ✅ | INPE du médecin validateur |
| `validated_by.nom` | string | ✅ | Nom du médecin validateur |
| `validated_at` | dateTime | ✅ | Horodatage de la validation |
| `source` | code | ❌ | `manual` \| `scribe-assisted` — pour tracer l'assistance par Medical Scribe G5. `POST Composition` ne l'accepte pas encore |

**`sections[]`** (par section narrative) :

| Sous-champ | Type | Obligatoire | Description |
|---|---|---|---|
| `title` | string | ✅ | Titre de la section (ex. "Motif", "Examen clinique", "Conclusion") |
| `code` | string | ❌ | Code LOINC si disponible |
| `text` | string | ✅ | Contenu narratif (texte libre, possiblement riche) |

#### 2.2.8 `attached_documents[]` (fichiers attachés — références seulement)

Les fichiers binaires (comptes rendus PDF, scans, images) sont stockés dans un bucket MinIO sur Proxmox, voir §3. La consultation ne contient que la référence. Chaque entrée expose un `DocumentReference` FHIR R4 côté API.

| Sous-champ | Type | Obligatoire | Description |
|---|---|---|---|
| `id` | string | ✅ | Identifiant stable attribué par S4 (ex. `doc-cons042-01`) |
| `type` | code | ✅ | `lab_report` \| `imaging` \| `ordonnance_pdf` \| `compte_rendu_pdf` \| `other` |
| `format` | code | ✅ | `pdf` \| `dicom` \| `jpeg` \| `png` |
| `storage_key` | string | ✅ | Clé dans le bucket MinIO (ex. `patient-001/consult-042/scan.dcm`) |
| `uploaded_at` | dateTime | ✅ | Horodatage de l'upload |
| `uploaded_by` | string | ✅ | INPE de l'auteur ou identifiant de l'organisation |
| `description` | string | ❌ | Courte description |

---

### 2.3 AuditEvent — journal d'accès

Chaque écriture, chaque refus et chaque accès à un dossier génère un `AuditEvent` ; la lecture d'une consultation ou d'une ressource clinique isolée par un médecin ou la réception n'est pas journalisée (détail : `conventions.md` §4). Séparé des collections Patient / Consultation (c'est un journal, pas une donnée patient).

| Champ | Type | Obligatoire | Description |
|---|---|---|---|
| `id` | string | ✅ | Identifiant interne |
| `action` | code | ✅ | `C` (create) \| `R` (read) \| `U` (update) \| `D` (delete) \| `E` (execute) |
| `recorded` | dateTime | ✅ | Horodatage (ISO 8601 + fuseau) |
| `outcome` | code | ✅ | `0` (success) \| `4` (minor failure) \| `8` (serious failure) \| `12` (major failure) |
| `agent.type` | code | ✅ | `human` \| `system` |
| `agent.identity` | string | ✅ | **`uid` G1** du compte (identifiant stable, clé de recherche M4) ; identifiant système pour les appelants machine (ex. `groupe-b.pharmacy-sentinel`) |
| `agent.inpe` | string | ❌ | INPE du praticien quand présent (MEDECIN/PHARMACIEN) — identifiant métier secondaire |
| `agent.role` | string | ❌ | **Un seul** rôle : celui effectivement utilisé pour l'opération, parmi les rôles multi-valués portés par le JWT. C'est le rôle qui a permis de passer la matrice (le JWT ne lie aucun rôle à un établissement). Ex. `MEDECIN`, `PHARMACIEN`, `RECEPTIONNISTE`. |
| `agent.network` | string | ❌ | Adresse IP de l'appelant |
| `agent.etablissement` | string | ❌ | `etablissement_actif` du compte au moment de l'accès → exposé en FHIR `source.site` (M4) |
| `entity.resource` | string | ✅ | Type de ressource touchée (ex. `Patient`, `Consultation`, `MedicationDispense`) |
| `entity.id` | string | ❌ | Identifiant de la ressource (vide pour certains refus et certaines listes) |
| `entity.patient_id` | string | ❌ | Patient concerné (si applicable) |
| `scope` | string | ❌ | Portée accédée (ex. `prescriptions.active`, `allergies.read`) |
| `reason` | string | ❌ | Motif métier (ex. `consultation`, `dispensation`, `audit forensique`) |

**Règle stricte** : l'identité d'une IA n'apparaît **jamais** dans `agent.identity`. Les IA certifiées tournent en local sur le laptop du médecin et n'accèdent pas à S4. Seules des identités humaines ou systèmes sont enregistrées.

---

## 3. Stockage des fichiers volumineux (MinIO sur Proxmox)

Les fichiers binaires attachés aux consultations (comptes rendus PDF, images DICOM, scans) sont stockés dans un **bucket MinIO** hébergé dans un conteneur LXC sur Proxmox. Cela maintient la souveraineté des données (pilier du projet) tout en gardant la base principale légère.

**Principes** :
- Bucket privé, accès **uniquement via S4** — aucune URL publique, aucune URL signée directe exposée aux clients
- Le client appelle `GET /fhir/v1/mdp/files/{storage_key}` avec son JWT ; S4 valide le JWT + la matrice de permissions, récupère le binaire depuis MinIO côté serveur et streame les octets au client
- Chaque lecture ou écriture d'un fichier attaché génère un AuditEvent

**Chemin type** : `patient-{patient_id}/consult-{consultation_id}/{filename}`

*Note école* : chiffrement au repos et stratégie de sauvegarde volontairement non définis dans le cadre du projet école.

---

## 4. Contrat API — mapping FHIR R4

Bien que le stockage interne soit dénormalisé, l'API que S4 expose aux autres groupes est **conforme à FHIR R4**. S4 reconstruit les ressources FHIR à la volée à partir du modèle interne lors de chaque requête.

**Consommateurs de l'API HTTP (externes)** :
- Groupe E `ms-health-data-exchange`, `ms-medical-scribe`, `ms-hospital-discharge`, UI Réception / Médecin — lectures FHIR GET (voir §4.2)
- Groupe B `ms-pharmacy-sentinel` — lecture scopée des prescriptions actives (GET) ; la dispensation nous arrive par événement Kafka (§4.6)
- `ms-macert-soc` (S3) — recherche dans le journal d'audit (M4, §4.3)
- `ms-entrepot-omop` (Groupe A) — statistiques de supervision (`/stats`)
- Nous-mêmes — interface patient en lecture seule, interface d'administration

**Flux Kafka** :
- **Topic A** (G4-owned, §4.4) : S4 publie les dossiers des patients ayant accordé leur `research_consent` → `ms-entrepot-omop` (Groupe A) consomme
- **Topic B** (G5-owned, §4.5) : G5 publie le dossier de sortie d'une hospitalisation → S4 consomme (`ms-facturation-amo` (G1) aussi, comme prévu, de son côté)

Toutes les routes HTTP exposées via la gateway sous le préfixe `/fhir/v1/mdp/**` (port interne 8012).

### 4.1 Correspondance ressources ↔ modèle interne

| Ressource FHIR exposée | Source interne |
|---|---|
| `Patient` | Document Patient (sans les sous-collections) |
| `Practitioner` | Ni ressource ni route chez S4 : seulement des références `Practitioner/{inpe}` ; référentiel maître côté `ms-identite-ins` (G1) |
| `Organization` | Dérivé de `consultation.organization` et `dispensation.pharmacie` (dédoublonné par id) ; dans `$everything` et le Topic A, sans route propre |
| `Encounter` | Document Consultation (métadonnées : statut, class, période, motif, serviceProvider, participant) |
| `Observation` | Chaque entrée de `consultation.observations[]` |
| `Condition` | Chaque entrée de `patient.conditions[]` (antécédents / chroniques, `problem-list-item`) **et** chaque entrée de `consultation.diagnoses[]` (diagnostic de visite, `encounter-diagnosis`, lié à l'`Encounter`) |
| `Procedure` | Chaque entrée de `consultation.procedures[]` |
| `MedicationRequest` | Chaque entrée de `consultation.prescriptions[]` |
| `MedicationDispense` | Chaque entrée de `consultation.prescriptions[].dispensations[]` |
| `AllergyIntolerance` | Chaque entrée de `patient.allergies[]` |
| `Composition` | `consultation.compte_rendu` (mapping 1:1 — title, status, type, sections, author = `validated_by`, date = `validated_at`, encounter = `consultation.id`) |
| `DocumentReference` | Chaque entrée de `consultation.attached_documents[]` (mapping 1:1 — `content.attachment.url` pointe vers `GET /fhir/v1/mdp/files/{storage_key}`, streamé par S4 après auth) |
| `DiagnosticReport` | Agrégation : `consultation.observations[]` catégorie `laboratory` + `attached_documents[]` type `lab_report` |
| `AuditEvent` | Collection AuditEvent (mapping 1:1) |

**Identifiants des ressources** — ils sont attribués par S4 et ne changent jamais après création :

- Entrées embarquées : `{préfixe}-{id parent sans tiret}-{NN}`, avec les préfixes `all-`, `cond-`, `obs-`, `proc-`, `disp-`, `doc-`, `dx-` (ex. `DocumentReference/doc-cons042-01`, `Condition/dx-cons042-01` pour un diagnostic de visite). Les prescriptions gardent la forme `pres-108` ; celles issues d'une sortie (Topic B, §4.5) ont la forme `pres-g5-{dischargeId}-{NN}`.
- `Composition` : dérivé de la consultation (`comp-cons042`).
- `DiagnosticReport` : dérivé de la consultation, un par consultation (`diag-cons042`).

### 4.2 Endpoints exposés

**Convention** : routes FHIR-standard avec paramètres de recherche. L'INS est l'identifiant canonique du patient ; `{patientId}` accepte soit l'INS soit l'`id` interne S4. Les routes `research-consent` et `Patient?identifier=` prennent l'INS seulement.

#### Lecture

| Méthode + route | Description | Consommateurs |
|---|---|---|
| `GET /fhir/v1/mdp/Patient?identifier={ins}` | Résout un patient par INS → renvoie une `Patient` | G5 Exchange, G5 Reception, portail patient |
| `GET /fhir/v1/mdp/Patient/{patientId}` | Lecture directe d'une `Patient` par id | tous |
| `GET /fhir/v1/mdp/Patient/{patientId}/$everything` | Bundle complet du patient (Patient + Organization + Conditions + AllergyIntolerance + Encounters + Observations + Procedures + MedicationRequests + MedicationDispenses + DiagnosticReports + Compositions + DocumentReferences) | portail patient, G5 Exchange |
| `GET /fhir/v1/mdp/Encounter?patient={patientId}` | Liste des consultations d'un patient | G5 Exchange, G5 Reception, portail patient |
| `GET /fhir/v1/mdp/Encounter?practitioner={inpe}` | Consultations suivies par un médecin | G5 Medical Scribe, G5 Discharge |
| `GET /fhir/v1/mdp/Encounter/{encounterId}` | Lecture d'une `Encounter` | tous |
| `GET /fhir/v1/mdp/Observation?patient={patientId}[&category={cat}][&code={loinc}]` | Observations cliniques ou biologiques | G5 Exchange, G5 Discharge |
| `GET /fhir/v1/mdp/Condition?patient={patientId}` | Antécédents et conditions chroniques | G5 Exchange |
| `GET /fhir/v1/mdp/AllergyIntolerance?patient={patientId}` | Allergies | G5 Exchange, G2 Pharmacy Sentinel |
| `GET /fhir/v1/mdp/MedicationRequest?patient={patientId}[&status=active]` | Prescriptions (avec filtre `status=active` pour G2) | G5 Exchange, G2 Pharmacy Sentinel |
| `GET /fhir/v1/mdp/MedicationDispense?patient={patientId}` | Historique des dispensations | G5 Exchange, portail patient |
| `GET /fhir/v1/mdp/DiagnosticReport?patient={patientId}` | Rapports cliniques (labo + imagerie) | G5 Exchange, G5 Discharge |
| `GET /fhir/v1/mdp/DocumentReference?patient={patientId}[&type={code}]` | Catalogue des documents attachés | G5 Exchange, G5 Discharge |
| `GET /fhir/v1/mdp/Composition?patient={patientId}` | Comptes rendus structurés du patient | G5 Exchange, portail patient |
| `GET /fhir/v1/mdp/AuditEvent?agent={uid}&date=ge{from}&date=le{to}` | Journal d'accès d'un compte (`uid` G1) sur une fenêtre de dates ; `agent` et les deux bornes sont obligatoires (pour S3 lors d'un audit forensique) | S3 (via M4) |
| `GET /fhir/v1/mdp/patient/{ins}/research-consent` | Consentement recherche enregistré (JSON, non FHIR) | portail patient |
| `GET /fhir/v1/mdp/stats` | Compteurs de supervision (JSON, non FHIR ; scope de service `stats.read`) | `ms-entrepot-omop` (G3) |

#### Écriture

| Méthode + route | Description | Écrivain autorisé |
|---|---|---|
| `POST /fhir/v1/mdp/Encounter` | Crée une consultation (prise en charge) | G5 Reception |
| `PATCH /fhir/v1/mdp/Encounter/{encounterId}` | Met à jour une consultation (association médecin, `status`, `period.end`) | G5 Reception (association), Médecin (`status`, `period.end`), G5 Discharge (`status=finished` au départ réel), G5 Medical Scribe (clôture après CR) |
| `POST /fhir/v1/mdp/Composition` | Enregistre un compte rendu validé | Médecin, G5 Medical Scribe, G5 Discharge |
| `POST /fhir/v1/mdp/DocumentReference` | Référence un document attaché (après upload du binaire via `POST /fhir/v1/mdp/files`) | Médecin, G5 Exchange, G5 Medical Scribe |
| `POST /fhir/v1/mdp/MedicationRequest` | Enregistre une prescription (consultation ou sortie) | Médecin, G5 Discharge |
| `POST /fhir/v1/mdp/Observation` | Enregistre une observation clinique ou biologique | Médecin, G5 Medical Scribe, G5 Exchange (résultats labo entrants) |
| `POST /fhir/v1/mdp/AllergyIntolerance` | Enregistre une allergie | Médecin, G5 Medical Scribe |
| `PUT /fhir/v1/mdp/patient/{ins}/research-consent` | Enregistre le consentement recherche (`{"granted": true\|false}`) | Patient (portail) |

« Médecin » désigne un jeton utilisateur portant le rôle `MEDECIN`, transmis par G5 : les droits sont ceux de ce jeton (§4.3). La réception n'écrit aucun contenu clinique.

**Ce qui est construit** : seules les écritures faites avec un jeton utilisateur sont acceptées (`RECEPTIONNISTE`, `MEDECIN`, `PATIENT`). Les écrivains « système » de G5 (Medical Scribe, Discharge, Exchange), ici et en §4.3, ne le sont pas : G5 transmet le jeton de l'utilisateur et aucun client de service n'a été demandé.

Il n'existe pas de `POST /fhir/v1/mdp/MedicationDispense` : S4 écrit la dispensation à la réception d'un événement Kafka de G2 (§4.6).

#### Fichiers attachés

| Méthode + route | Description |
|---|---|
| `POST /fhir/v1/mdp/files` (multipart) | Upload d'un binaire dans MinIO → renvoie `storage_key` |
| `GET /fhir/v1/mdp/files/{storage_key}` | Streame les octets du fichier au client après contrôle JWT + matrice de permissions. Pas d'URL signée exposée. |

#### Événements Kafka

Les flux vers G3 (sortant) et depuis G5 (entrant) ne passent pas par HTTP mais par Kafka — voir §4.4 et §4.5.

### 4.3 Matrice de permissions par rôle

Chaque écriture et certaines lectures sont restreintes par rôle. Les rôles sont portés par le JWT (claim `roles`, **multi-valuée** depuis la V6 de `ms-identite-ins` — un utilisateur peut cumuler plusieurs rôles). Le middleware API applique la matrice pour chaque rôle présent dans le token et accorde l'**union** des permissions. La journalisation `AuditEvent.agent.role` enregistre un **seul** rôle, celui effectivement utilisé pour l'opération (voir 2.3). Chaque décision est journalisée dans `AuditEvent.outcome`.

Pour les utilisateurs humains, la matrice utilise directement les valeurs de la claim `roles` émises par `ms-identite-ins`, sans transformation (indiquées entre parenthèses ci-dessous).

| Rôle | Lecture | Écriture |
|---|---|---|
| **Médecin** (`MEDECIN`) | Toutes les ressources d'un patient avec lequel il a un `Encounter` actif ou passé | `Composition`, `Observation`, `AllergyIntolerance`, `MedicationRequest`, `DocumentReference` ; `PATCH Encounter` (statut, period.end) |
| **Réception** (`RECEPTIONNISTE`) | `Patient` (recherche par INS), `Encounter` (lecture métadonnées), `Practitioner` (liste) | `POST Encounter`, `PATCH Encounter` (association médecin uniquement) |
| **Patient** (`PATIENT`) | Ses propres ressources (`Patient/$everything` restreint à son INS) — **lecture seule** | aucune |
| **Pharmacien** (`PHARMACIEN`, via G2) | `MedicationRequest` actives par INS + `Patient` minimal + `AllergyIntolerance` | aucune écriture REST : la dispensation arrive par événement Kafka, liée à la `MedicationRequest` d'origine (§4.6) |
| **Système G5 Medical Scribe** | `Encounter`, `Patient` du contexte transmis | `POST Composition`, `POST Observation`, `POST DocumentReference` ; `PATCH Encounter.status` |
| **Système G5 Discharge** | `Encounter`, `Observation`, `DiagnosticReport`, `DocumentReference` du patient | `POST Composition` (compte rendu de sortie), `POST MedicationRequest` (sortie), `PATCH Encounter` (`status=finished`) |
| **Système G5 Exchange** | Toutes les ressources du patient si contexte autorisé (patient + médecin + établissement + motif) | `POST Observation`, `POST DocumentReference` (résultats labo entrants) |
| **Système G3 Entrepôt** | aucune (S4 pousse vers lui, pas l'inverse) | aucune |
| **Analyste CERT** (`ANALYSTE_CERT`, via S3, M4) | `AuditEvent` filtré par agent + fenêtre temporelle | aucune |

Pas encore construit : les trois lignes « Système G5 » (voir §4.2) et la liste `Practitioner` de la réception (aucune route).

Toute opération d'écriture passant la matrice est enregistrée avec `AuditEvent.scope` et `AuditEvent.reason` conformes au contexte ; un refus est enregistré avec `outcome=4` (minor failure) ou supérieur.

**M4 (accès au journal par S3)** : en pratique l'appelant est le **service S3**, pas un utilisateur. S4 accepte un jeton `client_credentials` `sub = ms-macert-soc` **uniquement** sur `GET AuditEvent` (recherche par `agent` = `uid` G1 + fenêtre de dates) ; toute autre ressource lui est refusée. La ligne « Analyste CERT » ci-dessus décrit l'acteur logique de l'enquête.

### 4.4 Topic A — sortant vers Groupe A (entrepôt OMOP)

**Topic Kafka détenu par G4.** Nom : `g4.dossier.research-consented`, clé de message : l'INS (réglé avec G3 le 9 décembre 2026).

**Déclencheur de publication** : tout changement durable dans le dossier d'un patient dont `research_consent.granted == true`. Les changements proviennent soit d'une écriture directe via notre API, soit d'une mise à jour ingérée depuis le Topic B de G5 (§4.5). Un patient qui change d'avis et décoche la case voit ses publications futures stoppées ; les messages déjà publiés ne sont pas rappelés (G3 pseudonymise à l'ingestion, il n'y a pas de retour arrière utile).

**Exception actuelle** : `POST` et `PATCH Encounter` ne publient rien ; leur changement part avec la publication suivante du patient (point non tranché).

**Producteur** : S4 uniquement.
**Consommateur attendu** : `ms-entrepot-omop` (G3), qui pseudonymise l'INS à l'entrée.

**Payload de chaque message** : le dossier complet du patient sérialisé en **Bundle FHIR R4** (JSON) — la même sérialisation que `GET …/$everything` (§4.2), **sauf le `Patient`, réduit au minimum** (INS, nom, sexe, date de naissance, `active` ; ni CIN, ni téléphone, ni e-mail, ni adresse). Les `Patient.identifier` portent `system = "urn:ma:ins"` et les `Organization.identifier` `system = "urn:ma:etablissement"`. Groupe A ingère le Bundle et convertit vers OMOP de son côté. (Format FHIR retenu à la demande de G3 et du cadrage pédagogique.)

**Non inclus dans le Bundle** : les binaires des fichiers attachés (seules les `DocumentReference` sont incluses, pas les octets), les `AuditEvent`, et le consentement lui-même (`research_consent` n'est pas exposé en FHIR ; la présence du message implique `granted=true`).

**Contrôle d'accès** : le topic est écrit uniquement par S4. G3 s'abonne via le broker partagé ; l'autorisation côté broker reste à définir par l'équipe infrastructure (hors scope de ce document).

### 4.5 Topic B — entrant depuis Groupe E (sortie hospitalière)

**Topic Kafka détenu par G5.** Nom : `g5.discharge.finalized` (contrat de G5, appliqué par S4 depuis le 10 décembre 2026). G5 publie un message quand le départ d'un patient hospitalisé est confirmé. Le contenu produit pendant une consultation arrive, lui, par les écritures REST de §4.2.

**Producteur** : G5 (`ms-hospital-discharge`).
**Consommateurs** : S4 (nous) ; `ms-facturation-amo` (G1) est prévu comme consommateur indépendant du même topic.

**Format du payload** : `{ eventId, eventType: "g5.discharge.final-bundle.finalized", schemaVersion: 1, occurredAt, dischargeId, bundle }`. `bundle` est un Bundle FHIR R4 `collection` : une copie du dossier (notre `$everything`) prise par G5 à la validation médicale, plus les documents de sortie (compte rendu, ordonnance, consignes, décision de sortie). S4 ne lit que `Patient`, `Encounter` et `DocumentReference`.

**Traitement côté S4** :
1. Créer le patient et les consultations que S4 ne détient pas. Sur ceux qu'il détient, **ses valeurs priment** : la copie ne remplit que les champs vides et ne change aucun statut (la clôture du séjour reste `PATCH Encounter`). `insurance`, `research_consent` et les dispensations ne sont jamais écrasés.
2. Ranger les documents : textes et JSON dans `compte_rendu` (le compte rendu remplacé est conservé dans `compte_rendu_history`), fichiers dans MinIO.
3. Ordonnance de sortie : chaque médicament devient en plus une prescription `active` du séjour (`pres-g5-{dischargeId}-{NN}`, sans code ATC ni quantité), lisible par le pharmacien et délivrable (§4.6).
4. Journaliser dans AuditEvent (`agent.type='system'`, `agent.identity='groupe-e.unknown'` : le message ne nomme pas de service).
5. Si le patient a `research_consent.granted == true`, publier le dossier à jour sur le Topic A (§4.4).

S4 ne renvoie aucune réponse à G5, qui n'en attend pas.

**Idempotence** : par `eventId` (livraison au moins une fois) ; un `eventId` déjà appliqué n'écrit rien.

**Rejet** : un message illisible ou incohérent part sur `<topic>.dlq` avec un AuditEvent `outcome=4` (`invalid_event`). Détail du mapping : `conventions.md` §6 (document interne S4).

### 4.6 Topic C — entrant depuis Groupe B (G2 Pharmacy Sentinel)

**Topic Kafka détenu par G2** (décision du 6 décembre 2026, acceptée par G2 et G1). Deux topics, un par secteur (arrêté le 11 décembre 2026) : `g2.dispensation.private.completed` (officines privées) et `g4.dispensation.public.completed` (pharmacies publiques). La dispensation n'est plus écrite par REST : quand le pharmacien a remis le médicament, G2 publie un événement. S4 le consomme pour remplir `prescriptions[].dispensations[]` ; `ms-facturation-amo` (G1) le consomme de son côté pour la facturation.

**Producteur** : G2. **Consommateurs** : S4 + G1, consommation indépendante. **Clé de message recommandée** : l'identifiant de la prescription, pour que les dispensations d'une même prescription soient traitées dans l'ordre.

**Format** : une ressource FHIR R4 `MedicationDispense` en JSON, celle que G2 construit déjà. Si G1 impose une enveloppe commune, S4 s'adapte, à condition que les valeurs ci-dessous y figurent.

**Champs obligatoires** (les neuf, sinon le message est rejeté) :

| Information | Chemin dans le `MedicationDispense` | Stocké dans |
|---|---|---|
| Identifiant unique de la dispensation | `identifier[0].value` | `dispensations[].identifier` |
| Prescription délivrée | `authorizingPrescription[0].reference`, forme `MedicationRequest/pres-108` : l'`id` renvoyé par notre `GET MedicationRequest` | retrouve la prescription |
| Pharmacien | `performer[0].actor.reference`, forme `Practitioner/{inpe}` | `pharmacien.inpe` |
| Pharmacie | `performer[0].onBehalfOf.reference`, forme `Organization/{id}` (ex. `PHARM-RAB-012`) | `pharmacie.id` |
| Date et heure de remise | `whenHandedOver`, ISO-8601 avec fuseau (ou `Z`) | `whenHandedOver` |
| Quantité remise | `quantity.value`, nombre strictement positif | `quantity` |
| Médicament réellement délivré (même s'il est identique au prescrit) | `medicationCodeableConcept.text`, non vide | `medicament` |
| Code ATC du médicament délivré | `medicationCodeableConcept.coding[0].code`, non vide (format non vérifié) | `atc_code` |
| Jours de traitement couverts | `daysSupply.value`, nombre entier strictement positif | `daysSupply` |

Tout le reste du message est ignoré (`status`, `subject`, noms, unités, système du code ATC…). Le patient est celui de la prescription. S4 attribue `id` (`disp-pres108-01`) et fixe `status` à `completed`.

**Ce que S4 ne contrôle pas** : l'état de la prescription, le nombre de renouvellements, la quantité par rapport au prescrit, les dates de validité (les services implémentés ne les suivent pas), le format de l'INPE (conservé tel quel, non vide), l'existence de la pharmacie.

**Traitement côté S4** :
1. Lire les neuf champs obligatoires.
2. Retrouver la consultation qui porte la prescription (`prescriptions.id`).
3. Ignorer le message si cet `identifier` est déjà enregistré (relecture).
4. Ajouter la dispensation, atomiquement, dans `dispensations[]` de cette prescription et nulle part ailleurs.
5. Journaliser dans AuditEvent : `action=C`, `outcome=0`, agent `type=system` / `identity=groupe-b.pharmacy-sentinel` / `inpe` du pharmacien (déclaratif, tiré du message) / `role=PHARMACIEN`, `scope=dispensation.write`, `reason=dispensation_recorded`.
6. Si le patient a `research_consent.granted == true`, publier le dossier mis à jour sur le Topic A (§4.4).

**Rejet** : seulement dans trois cas : message illisible ou qui n'est pas un `MedicationDispense` ; un des neuf champs obligatoires absent ou inutilisable ; prescription inconnue de S4. Le message part alors sur un topic de rebut (`<topic>.dlq`) et un AuditEvent `outcome=4` est écrit (`invalid_event` ou `prescription_not_found`).

**Contrôle d'accès** : le topic est écrit par G2 uniquement. L'autorisation côté broker reste à définir par l'équipe infrastructure. Sans jeton par message, le pharmacien n'est identifié que par l'`inpe` déclaré dans l'événement.

---

## 5. Exemple complet

Patient fictif : **Salma Alaoui**, 36 ans, résidant à Rabat, assurée CNSS, hypertendue reconnue en ALD, allergique à la pénicilline. Consultation de suivi avec mesure de constantes, prescription d'Amlodipine, suture d'une petite plaie, et dispensation ultérieure en pharmacie.

Les vues internes écrivent le médecin `INPE-000001`, l'ancienne forme : la forme réelle est `INPE` suivi de 9 chiffres (`INPE000000001`), comme dans la vue API (§5.5).

### 5.1 Vue interne — document Patient

```json
{
  "id": "pat-001",
  "ins": "INS-0000000001",
  "cin": "L123456",
  "active": true,
  "nom": "Alaoui",
  "prenom": "Salma",
  "gender": "F",
  "birthDate": "1990-05-14",
  "address": "12 rue des Orangers",
  "ville": "Rabat",
  "phone_number": "+212600000000",
  "email": "salma.alaoui@example.ma",
  "insurance": {
    "organisme": "CNSS",
    "numeroBeneficiaire": "CNSS-987654321",
    "statut": "actif",
    "dateDebut": "2015-03-01",
    "ald": {
      "actif": true,
      "pathologie": "Hypertension artérielle",
      "dateReconnaissance": "2024-03-01"
    }
  },
  "allergies": [
    {
      "id": "all-pat001-01",
      "substance": "Pénicilline",
      "type": "allergy",
      "criticality": "high",
      "status": "active",
      "manifestation": "Urticaire généralisée",
      "severity": "moderate",
      "recordedDate": "2024-07-15"
    }
  ],
  "conditions": [
    {
      "id": "cond-pat001-01",
      "code": "I10",
      "text": "Hypertension artérielle",
      "status": "active",
      "onsetDate": "2024-03-01"
    }
  ],
  "research_consent": {
    "granted": true,
    "updated_at": "2026-10-02T18:14:00+01:00",
    "updated_by": "patient"
  }
}
```

### 5.2 Vue interne — document Consultation

```json
{
  "id": "cons-042",
  "patient_id": "pat-001",
  "status": "finished",
  "class": "AMB",
  "type": "Consultation de médecine générale",
  "motif": "Contrôle de la tension artérielle",
  "startDate": "2026-11-20T09:00:00+01:00",
  "endDate": "2026-11-20T09:25:00+01:00",
  "doctor": {
    "inpe": "INPE-000001",
    "nom": "Bennani",
    "prenom": "Youssef",
    "specialite": "Médecine générale"
  },
  "organization": {
    "id": "CHU-RAB-01",
    "nom": "CHU Ibn Sina Rabat",
    "type": "hospital"
  },
  "observations": [
    {
      "id": "obs-cons042-01",
      "code": "8867-4",
      "display": "Heart rate",
      "category": "vital-signs",
      "value": 72,
      "unit": "/min",
      "dateTime": "2026-11-20T09:05:00+01:00"
    },
    {
      "id": "obs-cons042-02",
      "code": "85354-9",
      "display": "Blood pressure panel",
      "category": "vital-signs",
      "value": "140/90",
      "unit": "mmHg",
      "dateTime": "2026-11-20T09:06:00+01:00"
    }
  ],
  "diagnoses": [
    {
      "code": "I10",
      "text": "Hypertension artérielle",
      "rank": 1
    }
  ],
  "procedures": [
    {
      "id": "proc-cons042-01",
      "code": "18557009",
      "text": "Suture de plaie superficielle",
      "date": "2026-11-20T09:15:00+01:00",
      "note": "Plaie du doigt, 2 points"
    }
  ],
  "prescriptions": [
    {
      "id": "pres-108",
      "medicament": "Amlodipine 5 mg, comprimé",
      "atc_code": "C08CA01",
      "posologie": "1 comprimé par jour le matin",
      "quantite": 30,
      "unite": "comprimé",
      "repeats": 2,
      "validityStart": "2026-11-20",
      "validityEnd": "2027-02-20",
      "status": "active",
      "dispensations": [
        {
          "id": "disp-pres108-01",
          "identifier": "40a97a7a-482b-4d83-89a4-2bb2cd69305c-1",
          "pharmacien": {
            "inpe": "INPE-087654",
            "nom": "Idrissi, Nadia"
          },
          "pharmacie": {
            "id": "PHARM-RAB-012",
            "nom": "Pharmacie Al Andalous"
          },
          "whenHandedOver": "2026-11-21T11:30:00+01:00",
          "quantity": 30,
          "medicament": "Amlodipine 5 mg, comprimé",
          "atc_code": "C08CA01",
          "daysSupply": 30,
          "status": "completed"
        }
      ]
    }
  ],
  "attached_documents": [
    {
      "id": "doc-cons042-01",
      "type": "lab_report",
      "format": "pdf",
      "storage_key": "patient-001/consult-042/bilan-sanguin.pdf",
      "uploaded_at": "2026-11-20T14:00:00+01:00",
      "uploaded_by": "CHU-RAB-01",
      "description": "Numération formule sanguine — résultats normaux"
    }
  ]
}
```

### 5.3 Vue interne — AuditEvent (lecture par la réception)

```json
{
  "id": "aud-001",
  "action": "R",
  "recorded": "2026-11-20T08:58:00+01:00",
  "outcome": "0",
  "agent": {
    "type": "human",
    "identity": "142",
    "role": "RECEPTIONNISTE",
    "network": "10.0.0.12",
    "etablissement": "CHU-RAB-01"
  },
  "entity": {
    "resource": "Patient",
    "id": "pat-001",
    "patient_id": "pat-001"
  },
  "scope": "patient.read",
  "reason": "patient_read"
}
```

### 5.4 Vue interne — AuditEvent (lecture scopée par Groupe B pour dispensation)

```json
{
  "id": "aud-002",
  "action": "R",
  "recorded": "2026-11-21T11:25:00+01:00",
  "outcome": "0",
  "agent": {
    "type": "human",
    "identity": "8",
    "inpe": "INPE000000087",
    "role": "PHARMACIEN",
    "network": "10.1.2.42"
  },
  "entity": {
    "resource": "MedicationRequest",
    "patient_id": "pat-001"
  },
  "scope": "prescriptions.active",
  "reason": "pharmacy_read"
}
```

### 5.5 Vue API FHIR — extrait du Bundle `$everything` pour Salma

Serialization du même patient telle que renvoyée par `GET /fhir/v1/mdp/Patient/{patientId}/$everything` (utilisée par G5 Exchange et par le portail patient). Le payload publié sur Topic A (§4.4) suit **cette même serialization FHIR** (Bundle), avec un `Patient` réduit. Les horodatages sont émis en UTC.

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
          { "use": "official", "system": "urn:ma:ins", "value": "INS-0000000001" },
          { "use": "secondary", "system": "urn:ma:cin", "value": "L123456" }
        ],
        "active": true,
        "name": [{ "family": "Alaoui", "given": ["Salma"] }],
        "gender": "female",
        "birthDate": "1990-05-14"
      }
    },
    {
      "resource": {
        "resourceType": "Condition",
        "id": "cond-pat001-01",
        "subject": { "reference": "Patient/pat-001" },
        "clinicalStatus": { "coding": [{ "code": "active" }] },
        "code": { "coding": [{ "code": "I10" }], "text": "Hypertension artérielle" },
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
        "code": { "text": "Pénicilline" }
      }
    },
    {
      "resource": {
        "resourceType": "Encounter",
        "id": "cons-042",
        "status": "finished",
        "class": { "code": "AMB" },
        "subject": { "reference": "Patient/pat-001" },
        "period": {
          "start": "2026-11-20T08:00:00Z",
          "end": "2026-11-20T08:25:00Z"
        },
        "reasonCode": [{ "text": "Contrôle de la tension artérielle" }],
        "serviceProvider": { "reference": "Organization/CHU-RAB-01" },
        "participant": [
          { "individual": { "reference": "Practitioner/INPE000000001", "identifier": { "system": "urn:ma:inpe", "value": "INPE000000001" }, "nom": "Bennani", "prenom": "Youssef", "specialite": "Médecine générale" } }
        ]
      }
    },
    {
      "resource": {
        "resourceType": "Observation",
        "id": "obs-cons042-01",
        "status": "final",
        "category": [{ "coding": [{ "code": "vital-signs" }] }],
        "code": { "coding": [{ "code": "8867-4", "display": "Heart rate" }] },
        "subject": { "reference": "Patient/pat-001" },
        "encounter": { "reference": "Encounter/cons-042" },
        "effectiveDateTime": "2026-11-20T08:05:00Z",
        "valueQuantity": { "value": 72, "unit": "/min" }
      }
    },
    {
      "resource": {
        "resourceType": "Procedure",
        "id": "proc-cons042-01",
        "status": "completed",
        "code": { "coding": [{ "code": "18557009" }], "text": "Suture de plaie superficielle" },
        "subject": { "reference": "Patient/pat-001" },
        "encounter": { "reference": "Encounter/cons-042" },
        "performedDateTime": "2026-11-20T08:15:00Z"
      }
    },
    {
      "resource": {
        "resourceType": "MedicationRequest",
        "id": "pres-108",
        "status": "active",
        "intent": "order",
        "medicationCodeableConcept": { "text": "Amlodipine 5 mg, comprimé" },
        "subject": { "reference": "Patient/pat-001" },
        "encounter": { "reference": "Encounter/cons-042" },
        "authoredOn": "2026-11-20T08:00:00Z",
        "requester": { "reference": "Practitioner/INPE000000001" }
      }
    },
    {
      "resource": {
        "resourceType": "MedicationDispense",
        "id": "disp-pres108-01",
        "identifier": [{ "value": "40a97a7a-482b-4d83-89a4-2bb2cd69305c-1" }],
        "status": "completed",
        "medicationCodeableConcept": {
          "coding": [{ "system": "http://www.whocc.no/atc", "code": "C08CA01" }],
          "text": "Amlodipine 5 mg, comprimé"
        },
        "subject": { "reference": "Patient/pat-001" },
        "authorizingPrescription": [{ "reference": "MedicationRequest/pres-108" }],
        "performer": [{ "actor": { "reference": "Organization/PHARM-RAB-012" } }],
        "whenHandedOver": "2026-11-21T10:30:00Z",
        "quantity": { "value": 30 },
        "daysSupply": { "value": 30, "unit": "jours" }
      }
    }
  ]
}
```

---


## 6. Points ouverts

| # | Sujet | Statut |
|---|---|---|
| 1 | Finalisation du référentiel `etablissements.csv` avec Groupe A (contenu initial, dépôt partagé) | Résolu le 9 décembre 2026 pour les hôpitaux : `ms-entrepot-omop/data/etablissements.csv` (9 codes, Fès / Rabat / Tanger). Les pharmacies n'y figurent pas. |
| 2 | Nommage définitif des topics Kafka (Topic A chez nous, Topic B chez G5) + convention de clé de message | Réglé : Topic A le 9 décembre 2026 (`g4.dossier.research-consented`, clé INS), Topic B le 10 décembre 2026 (`g5.discharge.finalized`, clé fixée par G5) |
| 3 | Format exact du payload Kafka (Topic B entrant) | Réglé le 10 décembre 2026 : enveloppe de G5 et Bundle FHIR R4 (§4.5) |
| 4 | Résolution INS ↔ `patientId` interne dans les routes `?patient={patientId}` | Réglé : S4 accepte les deux (§4.2) |
| 5 | Contexte autorisé pour G5 Exchange sur les appels FHIR GET (patient + médecin + établissement + motif) | Réglé le 7 décembre 2026 : G5 transmet le jeton de l'utilisateur, la matrice §4.3 s'applique à ce jeton ; aucun contexte séparé |
| 6 | Précédence multi-rôle dans `AuditEvent.agent.role` quand un utilisateur cumule plusieurs rôles | Réglé le 7 décembre 2026 : le rôle qui a permis de passer la matrice (§2.3) |
| 7 | Recherche patient par CIN pour G2 | Clos le 7 décembre 2026 : G2 obtient l'INS auprès de G1 à partir du CIN, puis appelle S4 avec l'INS ; aucune recherche par CIN chez S4 |
| 8 | Topic C : `g2.dispensation.private.completed` et `g4.dispensation.public.completed`, leurs rebuts `<topic>.dlq` et l'autorisation côté broker (§4.6) | Noms arrêtés le 11 décembre 2026. Reste : créer les topics sur le broker et prévenir G1 (la clé de message est indifférente à S4) |

### Points résolus depuis la v2.4

- **Alignement sur le service construit** (10 décembre 2026) : routes écrites avec leur préfixe `/fhir/v1/mdp` (§4.2) ; routes `research-consent` et `stats` ajoutées ; `participant.individual.identifier` (`urn:ma:inpe`) sur `Encounter` ; `Patient` réduit sur le Topic A (§4.4) ; Topic B appliqué selon le contrat de G5 (§4.5).

### Points résolus le 6 décembre 2026

- **Écriture des dispensations** : par événement Kafka de G2 (Topic C, §4.6), consommé indépendamment par S4 et G1, et non par `POST MedicationDispense`. Champs minimaux fixés en §4.6.

### Points résolus depuis la v2.3

- **Écrivains de §4.2 alignés sur la matrice §4.3** : G5 Reception retiré de `POST MedicationRequest` et `POST AllergyIntolerance` ; le rôle Médecin apparaît sur les écritures que §4.3 lui accorde.

### Points résolus depuis la v2.2

- **Identifiants des sous-ressources** : chaque allergie, condition, observation, acte, dispensation et document attaché porte désormais un `id` stable ; les identifiants de `Composition` et `DiagnosticReport` sont dérivés de la consultation (voir §4.1).

### Points résolus depuis la v2.1

- **Consentement du patient** : stocké dans `patient.research_consent`, modifié uniquement par le patient via son portail, opt-in par défaut `false`. Gate la publication sur Topic A vers G3 ; sans effet sur Topic B (G5) et les flux cliniques.
- **URL signées MinIO** : abandonnées — accès aux fichiers via S4 directement avec streaming.
- **Chiffrement au repos / sauvegarde MinIO** : hors scope école.
- **Rétention AuditEvent (CNDP)** : hors scope école.
- **Ressource compte-rendu** : n'est plus un sujet FHIR — stocké comme champ `consultation.compte_rendu`, exposé en `Composition` ; à la sortie, les documents de G5 arrivent par le Topic B (§4.5).
- **Référentiel Practitioner** : G1 confirme l'ajout de la colonne `inpe` sur `medecin`/`pharmacien`, l'ajout de la claim `inpe` au JWT, et l'exposition dans `GET /api/v1/practitioners?hospitalId={id}`.
- **Permission d'écriture granulaire** sur les dispensations : S4 n'écrit que dans la prescription d'origine (depuis le 6 décembre 2026, à la réception d'un événement Kafka, §4.6).

---

*Fin du document — version 2.5, 10 décembre 2026.*
