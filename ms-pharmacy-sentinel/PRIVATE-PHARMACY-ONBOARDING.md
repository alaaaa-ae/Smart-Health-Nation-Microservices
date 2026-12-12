# Demande de rattachement d'une pharmacie privée

Le formulaire public multilingue est en attente de coordination avec son groupe propriétaire. Aucun endpoint de soumission n'est exposé avant accord sur le contrat du formulaire.

La migration V17 prépare `private_pharmacy_application` pour recevoir le payload convenu (`form_payload` JSONB), un identifiant de demande externe, le statut de revue, l'identifiant G1 de l'administrateur ayant traité la demande et le code de pharmacie créé après approbation. Les champs métier détaillés restent ceux du formulaire à confirmer.

Flux à raccorder après accord : `RECEIVED` → `UNDER_REVIEW` → `APPROVED` ou `REJECTED`. Une approbation créera une pharmacie `PRIVATE`; elle ne doit pas utiliser la création directe des pharmacies publiques.

La surveillance expose les consolidations privées agrégées. Les fiches nominatives, coordonnées détaillées, affectations et opérations d'administration restent réservées aux pharmacies publiques dans les API d'administration actuelles.

## Topics de dispensation

`PHARMACY_DISPENSATION_PRIVATE_TOPIC` et `PHARMACY_DISPENSATION_PUBLIC_TOPIC` configurent les destinations. Le secteur est figé dans l'outbox à la confirmation, puis le publisher choisit le topic à partir de cette valeur et ajoute l'en-tête Kafka `pharmacy-sector`. Le payload FHIR `MedicationDispense` reste inchangé.

Les valeurs par défaut sont `g2.dispensation.private.completed` et `g4.dispensation.public.completed`. Les groupes consommateurs doivent confirmer les noms et le contrat final avant un déploiement partagé.
