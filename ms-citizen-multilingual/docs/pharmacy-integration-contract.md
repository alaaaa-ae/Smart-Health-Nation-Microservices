# Contrat Citizen Layer → Pharmacy Sentinel

## Principe

Le formulaire citoyen appelle uniquement :

```text
POST /api/v1/citizen/pharmacy-integration-requests
```

Le Citizen Layer valide le payload, le conserve dans `pharmacy_integration_requests`
et le transmet à Sentinel par un appel serveur-à-serveur. Le navigateur ne contacte
jamais Sentinel ni G1. La demande ne crée pas immédiatement une officine et ne
crée aucun compte d'identité : la validation finale appartient à l'administration
de `ms-pharmacy-sentinel`.

## Référentiels

```text
GET /api/v1/citizen/pharmacy-integration-requests/referentials
```

Le catalogue actuel est explicitement une démonstration. Il devra être remplacé
par le référentiel officiel exposé par Sentinel avant la mise en production.

## Payload transmis à Sentinel

```json
{
  "externalRequestId": "7b9c1b55-1a78-4e0a-a1ee-fd0f9a332001",
  "formLanguage": "fr",
  "applicant": {
    "nom": "Exemple",
    "prenom": "Nadia",
    "email": "nadia@example.ma",
    "telephone": "+212600000000",
    "qualite": "PHARMACIEN_RESPONSABLE"
  },
  "pharmacy": {
    "name": "Pharmacie Exemple",
    "address": "12 rue Exemple",
    "regionCode": "RABAT_SALE_KENITRA",
    "provinceCode": "RABAT",
    "communeCode": "RABAT",
    "phone": "+212500000000",
    "latitude": 34.02,
    "longitude": -6.84,
    "authorizationNumber": null
  },
  "responsiblePharmacist": {
    "nom": "Exemple",
    "prenom": "Nadia",
    "cin": "AB123456",
    "email": "nadia@example.ma",
    "telephone": "+212600000000"
  },
  "documents": [],
  "consent": true
}
```

## Endpoint attendu côté Sentinel

Le groupe Sentinel doit exposer, derrière la gateway et avec authentification
technique, un endpoint serveur-à-serveur :

```text
POST /api/v1/sentinel/pharmacy-integration-requests
```

Le Citizen Layer envoie l'en-tête `Idempotency-Key` égal à
`externalRequestId`, et éventuellement `Authorization: Bearer ...` si
`PHARMACY_SENTINEL_API_TOKEN` est configuré. Sentinel doit répondre `202` avec
un identifiant de suivi :

```json
{
  "requestId": "sentinel-request-123",
  "status": "PENDING_REVIEW"
}
```

Un replay du même `externalRequestId` doit être idempotent et retourner le même
identifiant. Les réponses `200`, `201`, `202` et `409` sont acceptées côté
Citizen Layer. Une indisponibilité de Sentinel conserve la demande avec le
statut `RETRY_REQUIRED` au lieu de perdre la demande ou d'afficher une erreur
interne au citoyen.

## Statuts Citizen Layer

| Statut | Signification |
| --- | --- |
| `RECEIVED` | Demande conservée ; Sentinel n'est pas encore configuré |
| `PENDING_SENTINEL_REVIEW` | Demande transmise, en attente de validation administrative |
| `RETRY_REQUIRED` | Demande conservée, transmission à réessayer |

Les champs de numéro et justificatif d'autorisation sont acceptés par le Citizen
Layer, mais leur traitement métier reste à confirmer avec le DTO de Sentinel.
