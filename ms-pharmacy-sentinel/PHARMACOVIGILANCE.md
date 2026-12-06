# Pharmacovigilance et transmission simulée

## Parcours

Un pharmacien authentifié enregistre un signalement d'effet indésirable et sélectionne un destinataire (`AMMPS` ou `CAPM`). Pharmacy Sentinel conserve le dossier et appelle un adaptateur simulé. Le résultat et la référence de démonstration sont persistés avec le signalement.

La simulation n'effectue aucun appel réseau et n'envoie aucune notification réelle. Les pages publiques AMMPS/CAPM décrivent les canaux de notification, mais ne fournissent pas le contrat d'une API machine-à-machine utilisé ici. L'interface `PharmacovigilanceAuthorityClient` est le point de remplacement prévu quand les organismes fourniront leurs contrats techniques.

- AMMPS indique la notification électronique et les formulaires papier pour les effets indésirables : [AMMPS — notifier un effet indésirable](https://ammps.gov.ma/pages/notifier-un-effet-indesirable).
- La page CAPM décrit les rubriques du formulaire (patient, événement, produits, notificateur) ainsi que la confidentialité : [CAPM — pharmacovigilance](https://www.capm-sante.ma/pv-pharmacovigilance).

## API Pharmacy Sentinel

Préfixe : `/api/v1/sentinel/pharmacovigilance/reports`.

- `POST /api/v1/sentinel/pharmacovigilance/reports` — enregistrer et simuler la transmission (`201 Created`).
- `GET /api/v1/sentinel/pharmacovigilance/reports?limit=20` — lister les dossiers de l'auteur.
- `GET /api/v1/sentinel/pharmacovigilance/reports/{id}` — consulter le dossier et son statut de transmission.
- `POST /api/v1/sentinel/pharmacovigilance/reports/{id}/retry` — relancer une transmission en statut `FAILED`.

Toutes les routes exigent un JWT dont `roles` contient `PHARMACIEN`, ainsi que `uid` et `inpe`. Les dossiers restent accessibles à leur auteur seulement.

Exemple de création (destination AMMPS ; utiliser `CAPM` pour la simulation CAPM) :

```json
{
  "medicationSystem": "urn:demo:medications",
  "medicationCode": "MED-001",
  "suspectedProductName": "Produit de demonstration",
  "dosageAndRoute": "500 mg, voie orale",
  "treatmentStartedOn": "2026-11-20",
  "treatmentEndedOn": null,
  "reactionOnsetDate": "2026-12-01",
  "reactionDescription": "Description clinique de demonstration, sans donnee identifiante.",
  "reporterAssessedSeverity": "UNKNOWN",
  "reporterReportedOutcome": "UNKNOWN",
  "correctiveAction": null,
  "destination": "AMMPS"
}
```

Le résultat de transmission apparaît dans la réponse : `destination`, `submissionStatus`, `authorityReference`, `submittedAt` et `submissionMessage`. La référence porte le préfixe `SIM-` pour identifier la simulation. `ACCEPTED` signifie que le simulateur a accepté la requête, pas qu'une autorité a reçu ou validé une notification réelle.

## Simuler les réponses

Les variables `PHARMACOVIGILANCE_AMMPS_SIMULATION_OUTCOME` et `PHARMACOVIGILANCE_CAPM_SIMULATION_OUTCOME` configurent indépendamment le résultat des deux simulateurs :

- `ACCEPTED` (défaut) — retourne une référence `SIM-AMMPS-...` ou `SIM-CAPM-...`.
- `REJECTED` — simule un rejet et conserve un message de rejet.
- `FAILED` — simule l'indisponibilité ; le dossier reste enregistré et peut être relancé avec `/retry`.

Après avoir enregistré un dossier en échec, modifier la variable correspondante en `ACCEPTED`, redémarrer le service, puis appeler `POST /{id}/retry` avec le même JWT pour démontrer une nouvelle tentative.

## Limites métier et confidentialité

- Cette version traite les effets indésirables médicamenteux. La destination est choisie par le pharmacien pour la démonstration ; aucune règle officielle de routage n'est affirmée.
- Les structures de données actuelles ne couvrent pas toutes les rubriques affichées par le CAPM, notamment les informations détaillées du patient et les coordonnées/signature du notificateur. L'adaptateur simulé accepte le modèle Sentinel actuel : ce n'est pas un formulaire CAPM complet ni un format officiel de soumission.
- Ne pas inclure de nom, adresse, téléphone, CIN, INS, numéro de dossier ou autre donnée directement identifiante dans les champs texte. Le contrat ne contient pas de champs d'identification patient.
- La description et l'action corrective sont du texte libre et restent des données de santé confidentielles.
- Le statut local du rapport reste `LOCAL_RECORDED`; l'état d'envoi est séparé (`NOT_SUBMITTED`, `ACCEPTED`, `REJECTED`, `FAILED`).
- Les détails des dossiers ne sont pas exposés dans l'API agrégée de statistiques Health Hub. La supervision peut recevoir des nombres agrégés, pas les rapports individuels.

## Stockage

`V5__pharmacovigilance_reports.sql` crée les dossiers locaux. `V6__pharmacovigilance_authority_submission.sql` ajoute le destinataire et le suivi de transmission. Les dossiers antérieurs à V6 restent lisibles avec `destination = null` et `submissionStatus = NOT_SUBMITTED`.
