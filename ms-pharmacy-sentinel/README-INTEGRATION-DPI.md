# Pharmacie Sentinel — exemples REST pour G1 et G4

Les exemples utilisent des données fictives. Chaque appel transmet `Authorization: Bearer <JWT>`.

## G1 — identité et droits AMO

`POST {PHARMACY_IDENTITY_URL}/api/v1/ins/match`

```json
{
  "cnie": "DEMO123"
}
```

À la confirmation, Sentinel revérifie les droits à la même URL avec `{"ins":"INS-MA-2026-77120345"}`.

## G4 — lecture de la prescription

`GET {PHARMACY_DPI_URL}/fhir/v1/mdp/fhir/MedicationRequest?patient=INS-MA-2026-77120345&status=active`

Le GET a un corps vide. G4 renvoie un Bundle FHIR contenant les prescriptions actives.

## G4 — écriture dans le DPI

`POST {PHARMACY_DPI_URL}/fhir/v1/mdp/fhir/MedicationDispense`

- `Content-Type: application/fhir+json`
- `If-None-Exist: identifier=urn:healthnation:pharmacy:dispensation%7C40a97a7a-482b-4d83-89a4-2bb2cd69305c-1`

```json
{
  "resourceType": "MedicationDispense",
  "identifier": [
    {
      "system": "urn:healthnation:pharmacy:dispensation",
      "value": "40a97a7a-482b-4d83-89a4-2bb2cd69305c-1"
    }
  ],
  "status": "completed",
  "medicationCodeableConcept": {
    "text": "Produit de demonstration"
  },
  "subject": {
    "reference": "Patient/demo-patient"
  },
  "authorizingPrescription": [
    {
      "reference": "MedicationRequest/ORD-2026-00318"
    }
  ],
  "performer": [
    {
      "actor": {
        "reference": "Practitioner/INPE-PH-00881"
      },
      "onBehalfOf": {
        "reference": "Organization/PHARM-TET-012"
      }
    }
  ],
  "whenHandedOver": "2026-12-05T10:15:00Z",
  "quantity": {
    "value": 1,
    "unit": "boite"
  }
}
```

## G1 — facturation AMO

`POST {PHARMACY_BILLING_URL}/api/v1/fse/pharmacy`

Après confirmation du DPI (HTTP 200 ou 201), Sentinel envoie la FSE si les droits AMO sont ouverts.

- `Content-Type: application/json`
- `Idempotency-Key: 40a97a7a-482b-4d83-89a4-2bb2cd69305c-1`

```json
{
  "dispensation_id": "40a97a7a-482b-4d83-89a4-2bb2cd69305c-1",
  "fse_id": "FSE-40a97a7a-482b-4d83-89a4-2bb2cd69305c-1",
  "ins": "INS-MA-2026-77120345",
  "prescription_reference": "ORD-2026-00318",
  "date_dispensation": "2026-12-05",
  "code_produit": "CIP-3400930123456",
  "quantite": 1,
  "montant_facture": 12.25,
  "establishment_code": "PHARM-TET-012",
  "organisme_amo": "CNOPS",
  "inpe_pharmacien": "INPE-PH-00881"
}
```
