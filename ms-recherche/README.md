# ms-recherche

| Information | Valeur |
| :--- | :--- |
| Service Name | `ms-recherche` |
| Groupe | G3 — Health Data Hub |
| Rôle fonctionnel | Soumission et validation comité des projets de recherche, accès sécurisé aux données autorisées et registre du diabète. |
| IP Proxmox | `192.168.1.13` |
| Port | `8007` |
| Route API Gateway | `/api/v1/recherche/**` |

G3 : ajoutez ici l'implémentation du service et exposez sa documentation OpenAPI à `/docs`.

## Structure

Backend Spring Boot 3.5 / Java 21 (`ms-recherche/`), frontend React + Vite (`ms-recherche/recherche-ui/`).
Le gateway ne retire pas le préfixe : toutes les routes sont sous `/api/v1/recherche`.

```
ms-recherche/src/main/java/com/g3/msrecherche
├── config/       SecurityConfig, CorsConfig, OpenApiConfig, EntrepotDataSourceConfig, RechercheProperties
├── security/     PlatformRole, PlatformJwtAuthenticationConverter (claim "roles" INS), CurrentUser
├── controller/   ProjetController (P1) · ComiteController (P2) · Cohorte/Extraction/Registre/AuditController (P3)
├── service/      ProjetService (P1) · ComiteService (P2) · Cohorte/Extraction/Registre/AuditService (P3)
├── repository/   ProjetRepository, DecisionComiteRepository, JournalAuditRepository,
│                 PerimetreRepository, EntrepotOmopRepository (entrepôt OMOP, lecture seule)
├── entity/       Projet, StatutProjet, DecisionComite, TypeDecision, JournalAudit
├── dto/          ErrorResponse · comite/ (P2) · un sous-package par fonctionnalité
├── mapper/       ComiteMapper (P2) : entités → DTO
├── requete/      RequeteOmopBuilder : périmètre → SQL paramétré sur les vues recherche_vues
└── exception/    GlobalExceptionHandler, ResourceNotFoundException, BusinessException
resources/db/migration   Flyway, schéma PostgreSQL "recherche"
```

```
recherche-ui/src
├── api/          client.ts (fetch + Bearer), projets.ts (P1), comite.ts (P2), cohortes.ts (P3)
├── auth/         token.ts (JWT INS), RequireRole.tsx
├── components/   layout/Layout.tsx
├── pages/chercheur/   P1 : accueil, soumission, suivi, détail · P3 : cohortes, extraction, registres
└── pages/comite/      P2 : accueil, demandes, détail, décision
```

## Base de données

ms-recherche a **sa propre base PostgreSQL** `recherche_db` (conteneur `recherche-postgres` du
`docker-compose.yml` racine), séparée de `data-hub-postgres` (ms-entrepot-omop).

Les données OMOP sont lues **directement** dans `data-hub-postgres`, par une deuxième source de données
(`EntrepotDataSourceConfig`, `EntrepotOmopRepository`) avec le rôle **`ms_recherche_ro`** : lecture seule,
uniquement les vues du schéma `recherche_vues` (créées par `ms-entrepot-omop/db/init/10_recherche_vues.sh`).
Variables : `ENTREPOT_DB_URL`, `ENTREPOT_DB_USER`, `ENTREPOT_DB_PASSWORD` (par défaut en local :
`localhost:5432/hdh`, rôle `ms_recherche_ro`, mot de passe `DATA_HUB_RECHERCHE_RO_PASSWORD` du `.env` racine).

Configuration : variables `RECHERCHE_POSTGRES_*` du `.env` **racine** (voir `.env.example` racine).
Lancé depuis `ms-recherche/`, Spring Boot lit ce fichier automatiquement (`../.env`).

## Cohortes, extractions et registres

- `GET /api/v1/recherche/projects/{id}/cohort/stats` calcule le total et les répartitions par région, sexe et tranche
  d'âge depuis le périmètre structuré du projet. Les effectifs ne sont pas masqués.
- `POST /api/v1/recherche/projects/{id}/extractions?format=JSON|CSV` extrait un domaine autorisé d'un projet accepté.
  Le corps contient uniquement `{"domaine":"CONDITION"}` ; le serveur applique le périmètre validé et limite le nombre
  de lignes. `GET /api/v1/recherche/projects/{id}/extractions` renvoie l'historique sans les données.
- `GET /api/v1/recherche/registres?pathologie=http%3A%2F%2Fsnomed.info%2Fsct%7C44054006` recherche un code SNOMED CT
  exact dans `recherche_vues.v_condition` et renvoie les effectifs agrégés par région. L'entrepôt n'exposant pas de
  vocabulaire de libellés, cette recherche utilise le code et non un nom de pathologie.
- Les consultations de cohortes, extractions, historiques, registres et décisions du comité sont tracées dans
  `journal_audit`.

## Lancer en local

```powershell
# À la racine du dépôt : la base seule, sur localhost:5433
docker compose up -d recherche-postgres

cd ms-recherche
.\mvnw.cmd spring-boot:run "-Dspring-boot.run.profiles=dev"   # http://localhost:8007/docs

cd recherche-ui; npm install; npm run dev     # http://localhost:5175/comite
```

Tout en conteneurs (backend, base et interface) : `docker compose up -d --build recherche-postgres ms-recherche`
à la racine. Le frontend est embarqué dans le jar Spring et servi sur http://localhost:8007.

pgAdmin : serveur `localhost`, port `5433`, base `recherche_db`, utilisateur `recherche`,
mot de passe `RECHERCHE_POSTGRES_PASSWORD`. Les tables sont dans *Schemas → recherche*.
