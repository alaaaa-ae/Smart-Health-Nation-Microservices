# Pharmacy Sentinel Network

Spring Boot API and React web application for the Pharmacy Sentinel Network. This repository directory is owned by the pharmacy service team.

## Stack

- Java 21, Spring Boot 3.5, Spring Cloud Netflix Eureka Client
- React 18 and Vite
- Docker Compose for the service-local development environment

The Spring Boot and Spring Cloud versions follow the existing `service-registry` project. The pharmacy API registers with that Eureka server as `ms-pharmacy-sentinel`.

## Démarrage local

Depuis ce dossier, copiez `.env.example` vers `.env`, puis exécutez
`docker compose up --build`. Le Compose démarre l’API, PostgreSQL et l’interface
web. Démarrez Eureka séparément ou désactivez-le pour appeler l’API directement
sur le port 8004. G1 identité et G1 facturation démarrent séparément.

Consultez [Dispensation pharmacie et DPI](DISPENSATION-DPI.md) pour les routes,
le profil de démonstration, les dépendances et les étapes d’intégration.

Consultez [Gestion des signalements de rupture](SHORTAGE-MANAGEMENT.md) pour le
premier module de rupture, son API et les contrats restant à valider.

Consultez [Consolidation territoriale des ruptures](SHORTAGE-CONSOLIDATION.md)
pour l'API, le mode de démonstration et le raccordement futur au référentiel M1.

Consultez [Pharmacovigilance](PHARMACOVIGILANCE.md) pour les déclarations locales,
les règles de confidentialité et la frontière avec la notification officielle.

Consultez [Base commune des entités](ENTITY-BASELINE.md) pour les modèles proposés
aux équipes et les frontières de données à respecter avant d'ajouter des migrations.

Consultez [Secteurs et rattachement des pharmacies](PRIVATE-PHARMACY-ONBOARDING.md)
pour les parcours public/privé, les droits de surveillance et le routage des topics.

## Catalogue des médicaments

L’espace `/admin/medicaments` permet au rôle `ADMIN_PHARMACIE` de gérer les fiches.
L’API `/api/v1/sentinel/medications` propose la recherche par code exact (`code`), nom commercial ou principe actif (`q`), classe (`productClass`), ordonnance requise (`ordonnanceRequise`) et activité (`active`).

La dispensation peut lire `GET /api/v1/sentinel/medications/reference?system=...&code=...`
avec un JWT `PHARMACIEN` ou `ADMIN_PHARMACIE`. La réponse indique `ordonnanceRequise` et `active`.
Le système et le code sont immuables, sensibles à la casse et doivent être transmis ensemble. Une référence désactivée reste consultable pour l’historique. Le parcours de dispensation applique ses propres règles d’éligibilité à la délivrance.
