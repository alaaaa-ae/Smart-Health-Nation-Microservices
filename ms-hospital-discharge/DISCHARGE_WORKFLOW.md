# Contrat partagé du workflow de sortie

Ce document décrit la politique de transition et les contrôles actuels. Les permissions et conditions médicales sont contrôlées par les services ; les contrats G4 réels restent à confirmer. La référence des routes est [API_REFERENCE.md](API_REFERENCE.md).

## Statuts

- `PREPARING` : préparation médicale en cours ; statut initial.
- `WAITING_MEDICAL_VALIDATION` : préparation terminée, en attente de validation médicale.
- `WAITING_DEPARTURE` : sortie médicalement validée, en attente du départ effectif.
- `WAITING_PUBLICATION` : depart confirme dans G5 ; Bundle/outbox en attente de publication Kafka, avec reprise automatique.
- `PUBLISHED` : Kafka a acquitte la diffusion du Bundle ; terminal. Cela ne confirme ni traitement ni enregistrement dans le DPI G4. `WAITING_G4_SYNC` et `COMPLETED` restent lisibles pour les anciennes lignes, mais aucun nouveau parcours ne les utilise.
- `CANCELLED` : workflow annulé ; terminal.

## Étapes et facturation

Les quatre étapes sont `REPORT` (compte rendu validé), `PRESCRIPTION` (prescription validée si nécessaire), `MEDICAL_DECISION` (décision médicale de sortie) et `INSTRUCTIONS` (consignes expliquées ou remises). Leurs statuts sont `PENDING`, `COMPLETED` et `NOT_APPLICABLE` ; initialement `PENDING`. Seule `PRESCRIPTION` peut être déclarée `NOT_APPLICABLE` à ce stade, sur décision médicale justifiée ; voir `DISCHARGE_PRESCRIPTION.md`.

Le workflow utilise `NOT_CREATED`, `CREATED` et `FAILED`. La facture P4 utilise séparément `GENERATED` et des tarifs de démonstration ; sa propriété et son contrat restent à confirmer avec G1/P4.

## Transitions autorisées

```mermaid
stateDiagram-v2
    [*] --> PREPARING
    PREPARING --> WAITING_MEDICAL_VALIDATION: P3
    WAITING_MEDICAL_VALIDATION --> PREPARING: P3, à confirmer
    WAITING_MEDICAL_VALIDATION --> WAITING_DEPARTURE: P3
    PREPARING --> CANCELLED: P3, à confirmer
    WAITING_MEDICAL_VALIDATION --> CANCELLED: P3, à confirmer
WAITING_DEPARTURE --> WAITING_PUBLICATION: confirmation receptionniste
WAITING_PUBLICATION --> PUBLISHED: ack Kafka
PUBLISHED --> [*]
    COMPLETED --> [*]
    CANCELLED --> [*]
```

| Statut actuel | Statuts cibles autorisés | Responsable |
|---|---|---|
| `PREPARING` | `WAITING_MEDICAL_VALIDATION`, `CANCELLED` | P3 |
| `WAITING_MEDICAL_VALIDATION` | `PREPARING`, `WAITING_DEPARTURE`, `CANCELLED` | P3 |
| `WAITING_DEPARTURE` | `WAITING_PUBLICATION` | Receptionniste |
| `WAITING_PUBLICATION` | `PUBLISHED` apres ack Kafka | Outbox G5 |
| `PUBLISHED` | Aucun | Terminal apres ack broker |
| `CANCELLED` | Aucun | Terminal |

Toutes les autres transitions sont interdites, y compris vers le même statut : une répétition ne constitue pas une nouvelle transition métier et est rejetée par la politique. Les valeurs nulles sont rejetées. La gestion des requêtes répétées et de leur éventuelle idempotence relève des futurs services. Les retours vers `PREPARING` et les annulations sont des propositions à confirmer avec P4. Aucun passage vers `CANCELLED` n'est autorisé après le départ effectif.

## Règles actuelles

**Création.** Un seul workflow par `encounter_id`, conformément à l'unicité SQL ; le service initialise le workflow à `PREPARING`, les quatre étapes à `PENDING` et la facturation à `NOT_CREATED`. Le compte, l'INPE et l'établissement proviennent du JWT G1 ; l'INS et le séjour proviennent de G4. L'accès est provisoirement limité au médecin référencé pour le séjour et à son établissement. Le workflow, les étapes et l'événement `WORKFLOW_CREATED` sont enregistrés dans une transaction d'écriture ; la validation réelle du rollback sur MySQL reste à effectuer.

**Préparation médicale — P3.** Le médecin prépare et vérifie les documents nécessaires, dont les versions officielles sont gérées par G4. Une prescription peut être non nécessaire. La préparation peut être corrigée avant validation.

**Validation médicale — P3.** La validation locale vérifie à nouveau la checklist sous verrou, puis effectue les transitions autorisées et complète la décision médicale. La publication documentaire réelle chez G4 reste non implémentée et bloque la validation hors profil local. Voir `DISCHARGE_MEDICAL_VALIDATION.md`.

**Depart et publication (G5).** La receptionniste confirme le depart ; G5 le persiste avant toute tentative asynchrone. Le Bundle et l'intention outbox sont conserves. Une panne Kafka laisse `WAITING_PUBLICATION`; la reprise automatique ne repete ni n'annule le depart. `PUBLISHED` signifie seulement que le broker a acquitte la diffusion. G4 ne fournit pas d'accuse de traitement et aucun statut ne pretend le contraire.

## Décisions à confirmer

- Avec P4 : conditions, autorisations et traçabilité du retour en préparation et de l'annulation ; règles administratives et traitement des répétitions ; modalités du passage direct à `COMPLETED`.
- Avec G4 : confirmer les contrats de recherche, profils FHIR, contenu et autorisations. Aucun accuse de traitement n'est fourni ou attendu pour les Bundles publies par G5.
- Avec G1 et P4 : rôles et permissions, contexte établissement et contrat de facturation.
