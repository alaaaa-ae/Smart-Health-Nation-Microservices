# Dispensation — parcours G1, G4 et Kafka

| Étape | Contrat |
|---|---|
| Identification | Sentinel appelle G1 par `POST /api/v1/ins/match` avec `{"cnie":"DEMO123"}`. Il conserve l’INS dans un contexte temporaire et affiche l’état des droits. |
| Lecture | Sentinel appelle G4 par `GET /fhir/v1/mdp/fhir/MedicationRequest?patient={INS}&status=active`. Le navigateur reçoit les prescriptions actives sélectionnables sans INS. Le GET ne transmet aucune CIN. |
| Remise | Le pharmacien confirme le produit réel du catalogue, la quantité et les jours de traitement. Sentinel requiert un code ATC, contrôle la quantité prescrite si renseignée et débite le stock de l’officine. |
| Publication | Le débit et l’événement sont enregistrés dans la même transaction PostgreSQL. Le secteur est figé dans l’outbox. Sentinel publie ensuite le `MedicationDispense` au topic privé ou public configuré, avec l’ID de prescription comme clé Kafka et le secteur en header. |
| Traitements | G4 enregistre la délivrance. G1 résout le bénéficiaire, vérifie les droits et crée la FSE si applicable. Chaque groupe consomme avec son propre groupe de consommateurs. |

Les droits affichés au comptoir sont informatifs pour la remise. Une délivrance hors AMO est publiée de la même manière. Sans remise effective, le pharmacien ne confirme aucune délivrance.

## Écran et API Sentinel

L’écran se trouve dans **Espace pharmacien → Dispensation** (`/pharmacien/dispensation`). Il réutilise la connexion G1, l’officine sélectionnée et les produits en stock.

Préfixe de l’API `/api/v1/sentinel/dispensation`. Envoyer le JWT et, si nécessaire, `X-Pharmacy-Code`.

1. `POST /identification` avec la CIN. La réponse fournit `contextId` et `droitsOuverts`.
2. `GET /{contextId}/prescriptions` pour présenter les prescriptions actives. La lecture par référence via `GET /{contextId}/prescription?reference=…` reste disponible. Une liste paginée signalée par G4 exige encore la prise en charge des pages suivantes.
3. `POST /confirm` avec un `dispensationId` stable, le `contextId`, `prescriptionRef` et une entrée dans `lines` contenant `lineRef`, `medicationId`, `quantity` et `daysSupply`.
4. `GET /{dispensationId}` pour suivre `publication` (`EN_ATTENTE` ou `PUBLIEE`). Pour les nouveaux événements, `dpi` et `facturation` valent `NON_COMMUNIQUE`. Seuls G4 et G1 peuvent confirmer ces traitements.

## Broker et reprise

Configurer `KAFKA_BOOTSTRAP_SERVERS` avec l’adresse du broker partagé, `PHARMACY_DISPENSATION_PRIVATE_TOPIC` pour les pharmacies privées et `PHARMACY_DISPENSATION_PUBLIC_TOPIC` pour les pharmacies publiques. Les valeurs par défaut sont `g2.dispensation.private.completed` et `g4.dispensation.public.completed`; les groupes consommateurs doivent confirmer ces noms avant l'intégration partagée. Depuis Docker, l’adresse annoncée par Kafka doit être accessible au conteneur. Le profil `dpi-demo` simule la lecture de l’ordonnance. Il faut un broker joignable pour tester la publication.

En cas de panne Kafka, l’événement reste en attente et est repris automatiquement. Une panne après l’accusé du broker peut provoquer un rejeu avec le même `identifier[0].value`. Chaque consommateur doit dédupliquer cette valeur. Les anciennes transactions REST restent consultables et ne sont pas republiées automatiquement.

Les consommateurs Kafka de cette dispensation ne figurent pas dans le dépôt actuel côté G1 ou G4. Le contrat d’intégration, notamment la résolution de l’INS et des données nécessaires au remboursement par G1, est détaillé dans [README-INTEGRATION-DPI.md](README-INTEGRATION-DPI.md).
