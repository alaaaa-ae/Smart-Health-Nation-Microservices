# Référence des API P3/P4

Référence du code de `ms-hospital-discharge`, distincte de tout contrat G1 ou G4. Les champs complets, types et contraintes structurelles des requêtes/réponses sont exposés par `/v3/api-docs` et `/docs`. Dates : instants ISO 8601 UTC, dates de filtre `YYYY-MM-DD`. Aucune donnée clinique ne doit être placée dans les événements administratifs.

## Identité et autorisations

Hors profil `local`, Bearer JWT G1 vérifié par le resource server (signature/JWKS, `iss`, `aud`, expiration et `nbf`). Les claims utilisateur sont `uid`, `roles`, `etablissements`, `etablissement_actif`, et `inpe` pour le médecin. L'établissement actif doit figurer dans les affectations. Les requêtes P3 exigent `MEDECIN` et l'INPE et l'établissement du dossier ; les requêtes P4 exigent `RECEPTIONNISTE` et l'établissement actif du dossier ou de la facture. Les en-têtes utilisateur ne constituent pas une preuve hors local. Le filtrage des patients P4 exige un séjour connu dans l'établissement ; absence de séjour vérifiable ou INS inconnu donne `403 PATIENT_ACCESS_UNCONFIRMED`. Le profil `local` utilise un filtre d'identité fictive isolé.

## Médecin — `/api/v1/discharge`

| Méthode et chemin | Entrée / résultat |
|---|---|
| `POST /` | `CreateDischargeRequest {encounterId}` ; `201 DischargeDetailsResponse` avec workflow et quatre étapes. Vérifie l'hospitalisation et les droits ; unicité par séjour. |
| `GET /my?page=0&size=20` | Page `DischargeResponse`, tri création décroissante ; taille 1 à 100. |
| `GET /my/summary?page=0&size=20` | Page `{workflow, summary}` ; synthèse de statuts, blocage approfondi non vérifié. |
| `GET /my/tracking` | `query`, `searchBy=all\|name\|ins\|encounter`, `department`, `status=all\|blocked\|<DischargeStatus>`, `from`, `to`, `direction=asc\|desc`, `page`, `size` ; réponse `Tracking` avec `content`, pagination, statistiques et `dpiUnavailable`. Date de création UTC inclusive ; statistiques après les autres filtres mais avant le filtre de statut. Recherche nom/service dépend du DPI. |
| `GET /{id}` | `DischargeDetailsResponse` : `workflow`, `steps`, `administrative` (statut/référence de facture et départ). |
| `GET /{id}/context` | Identité patient minimale et séjour depuis le DPI, après vérification. |
| `GET /{id}/tracking` | Métadonnées administratives : `departureConfirmedAt`, `invoiceStatus`, `invoiceId`. |
| `GET /{id}/checklist` | Prérequis, progression, motifs de blocage et éligibilité à la décision. Une anomalie ou dépendance indisponible peut bloquer la checklist. |
| `GET /{id}/report` ; `PUT /{id}/report` ; `POST /{id}/report/complete` | Lecture, brouillon `DischargeReportRequest` et finalisation `DischargeReportResponse`. |
| `GET /{id}/prescription` ; `PUT /{id}/prescription` ; `POST /{id}/prescription/complete` | Lecture, brouillon `PrescriptionDraftRequest` et finalisation `PrescriptionResponse`. |
| `POST /{id}/prescription/not-applicable` | `{justification, confirmReplacement}` ; justification requise par les règles métier et confirmation du remplacement le cas échéant. |
| `GET /{id}/instructions` ; `PUT /{id}/instructions` ; `POST /{id}/instructions/complete` | Lecture, brouillon `InstructionsDraftRequest` et finalisation `InstructionsResponse`. |
| `POST /{id}/validate` ; `GET /{id}/decision` | `{confirmed:true, observations}` puis lecture `MedicalValidationResponse`. La validation revérifie la checklist sous verrou, complète la décision et passe à `WAITING_DEPARTURE`. |
| `POST /{id}/final-bundle` ; `GET /{id}/final-bundle` | Apres `DEPARTURE_CONFIRMED_G5`, le Bundle est prepare et stocke dans `discharge_workflows.final_bundle_json`, avec une intention outbox atomique. Producteur opt-in (`DISCHARGE_KAFKA_ENABLED=true`) : publication at-least-once sur `g5.discharge.finalized`, cle `eventId` stable et deduplication cote consommateurs. Le workflow reste `WAITING_PUBLICATION` jusqu'a l'ack Kafka, puis passe a `PUBLISHED`. `PUBLISHED` confirme uniquement l'ack broker, jamais le traitement ou l'enregistrement dans le DPI G4. |

Les brouillons acceptent des champs incomplets ; leur finalisation applique les règles métier. Les limites et champs complets figurent dans les schémas OpenAPI et les documents spécialisés [compte rendu](DISCHARGE_REPORT.md), [ordonnance](DISCHARGE_PRESCRIPTION.md), [consignes](DISCHARGE_INSTRUCTIONS.md), [checklist](DISCHARGE_CHECKLIST.md) et [validation](DISCHARGE_MEDICAL_VALIDATION.md). Les documents et le Bundle préparé sont conservés dans le stockage G5 prévu par le profil actif ; `publishedToG4` reste faux.

## Réception — `/api/reception`

| Méthode et chemin | Entrée / résultat |
|---|---|
| `GET /patients/{ins}` ; `GET /patients/{ins}/encounters` | Patient ou séjours administratifs, limités à l'établissement actif ; données via l'adaptateur DPI. |
| `POST /encounters` | `{patientIns, encounterClass, doctorInpe, motif}` ; `201 EncounterSummaryDto` localement. L'adaptateur HTTP renvoie `501` : création G4 non confirmée. |
| `GET /discharges?status=...` ; `GET /discharges/{id}` | Liste `DischargeSummaryDto` ou détail avec étapes, facture, événements et aperçu Kafka ; `dpiContextAvailable` signale un contexte incomplet. |
| `POST /discharges/{id}/invoice` | Corps facultatif `{additionalItems:[{itemCode,label,category,quantity,unitPrice}]}` ; retourne la facture existante ou la génère après validation médicale. Les lignes doivent être non nulles, avoir une quantité positive, un prix non négatif et des libellés compatibles avec les colonnes ; les montants supérieurs à la capacité de persistance sont refusés. Les tarifs sont fictifs. |
| `GET /discharges/{id}/invoice` ; `GET /invoices` ; `GET /invoices/{invoiceId}` | `InvoiceResponseDto` ou liste. |
| `GET /discharges/{id}/invoice/pdf` ; `GET /invoices/{invoiceId}/pdf` | Facture `application/pdf`. |
| `POST /discharges/{id}/confirm-departure` | `DepartureConfirmationResponse` : le depart est confirme et persiste dans G5. La reponse indique `WAITING_PUBLICATION`, `publicationAcknowledged=false` et precise qu'aucun enregistrement G4 n'est confirme. L'outbox reprend automatiquement la preparation et la publication. |

Le workflow stocke `invoiceStatus=NOT_CREATED\|CREATED\|FAILED`. La facture utilise `GENERATED` ; l'ancien champ P4 `invoiceStatus` traduit `CREATED` en `GENERATED`, et `workflowInvoiceStatus` expose le statut commun. `invoiceId` du workflow est le numéro de facture. `kafkaEventPreview` n'est pas un événement publié.

## Statuts et transitions

Statuts : `PREPARING`, `WAITING_MEDICAL_VALIDATION`, `WAITING_DEPARTURE`, `WAITING_PUBLICATION`, `PUBLISHED`, `COMPLETED`, `CANCELLED`. `WAITING_G4_SYNC` est conserve uniquement pour lire et reprendre les anciennes lignes. Transitions : `WAITING_DEPARTURE -> WAITING_PUBLICATION -> PUBLISHED`; le dernier passage n'a lieu qu'apres ack Kafka. `PUBLISHED`, `COMPLETED` et `CANCELLED` sont terminaux. Aucune confirmation DPI G4 n'est attendue ni representee.

Le statut `WAITING_PUBLICATION` concerne la diffusion Kafka du Bundle ; `PUBLISHED` signifie ack broker uniquement et ne confirme pas son enregistrement dans le DPI G4.

## Erreurs

Selon l'operation : erreurs de validation, authentification, autorisation, conflit ou dependance indisponible. Une panne Kafka conserve le depart confirme et garde le Bundle/outbox a reprendre sous `WAITING_PUBLICATION`; apres ack broker, le workflow devient `PUBLISHED`. Aucun accuse de traitement G4 n'est attendu.

## Dépendances et décisions ouvertes

- **G1** : les noms de claims et le choix `etablissement_id` sont présents dans `ms-identite-ins` ; configurer et valider les URL, certificats, client OAuth, redirections, audience et routage avec G1. Confirmer délégations, remplacement et droits sur les patients, ainsi que le parcours Bearer de la réception et des PDF.
- **G4** : confirmer recherche patient/sejour, identifiants, autorisations et contenu clinique. La decision intergroupes confirme que G4 ne fournit pas d'accuse de traitement ; aucun contrat d'accuse ni statut d'enregistrement DPI n'est attendu. Les mocks et l'adaptateur local ne constituent pas des contrats supplementaires.
- **G1/P4** : confirmer propriété des factures, schéma/migrations, tarifs, idempotence et contrats de facturation. Les tables P4 sont absentes du SQL officiel ; la proposition locale séparée n'est pas une migration approuvée.
- **MySQL** : valider en environnement dédié les mappings, enums, dates, contraintes et verrouillages ; H2 ne démontre pas leur compatibilité. Voir [MYSQL_G4_INTEGRATION.md](MYSQL_G4_INTEGRATION.md).
