# Pharmacie Sentinel — contrats G1 et G4

## Avant la remise — REST

- **G1** — `POST {PHARMACY_IDENTITY_URL}/api/v1/ins/match` avec `{"cnie":"DEMO123"}`. La réponse fournit l’INS et l’état des droits. Cet appel ne crée pas de FSE.
- **G4** — `GET {PHARMACY_DPI_URL}/fhir/v1/mdp/fhir/MedicationRequest?patient=INS-MA-2026-77120345&status=active`. G4 retourne un Bundle FHIR. Sentinel transmet le JWT du pharmacien et son officine.

## Après la remise — Kafka

Topic par défaut `g2.dispensation.completed`, clé `pres-108`. Le même événement est destiné à G1 et G4. Voici un exemple fictif.

```json
{
  "resourceType": "MedicationDispense",
  "identifier": [{
    "system": "urn:healthnation:pharmacy:dispensation",
    "value": "40a97a7a-482b-4d83-89a4-2bb2cd69305c-1"
  }],
  "status": "completed",
  "authorizingPrescription": [{"reference": "MedicationRequest/pres-108"}],
  "performer": [{
    "actor": {"reference": "Practitioner/INPE000000087"},
    "onBehalfOf": {"reference": "Organization/PHARM-TET-012"}
  }],
  "whenHandedOver": "2026-12-06T10:15:00Z",
  "quantity": {"value": 30},
  "medicationCodeableConcept": {
    "text": "Amlodipine 5 mg comprimé",
    "coding": [{"system": "http://www.whocc.no/atc", "code": "C08CA01"}]
  },
  "daysSupply": {"value": 30}
}
```

- **G4** — Retrouve le patient par la prescription, déduplique la délivrance et enregistre la quantité réellement remise.
- **G1** — Retrouve le bénéficiaire par la prescription avec un accès autorisé à G4, vérifie les droits et crée une FSE lorsque le patient est éligible. Le JSON ne transmet ni INS, ni CIN, ni code facturable, ni prix. Le mécanisme de résolution de l’INS et la provenance des données de facturation restent à valider avec G1 et G4.
- **Les deux groupes** — Utilisent des groupes de consommateurs distincts et dédupliquent `identifier[0].value`. Sentinel expose l’accusé de publication Kafka. Le résultat DPI et le résultat de facturation demandent chacun un retour du consommateur concerné.
