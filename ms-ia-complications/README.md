# ms-ia-complications

| Information | Valeur |
| :--- | :--- |
| Service Name | `ms-ia-complications` |
| Groupe | G3 — Health Data Hub |
| Rôle fonctionnel | Modèle prédictif du risque de complication clinique avec explicabilité des facteurs. |
| IP Proxmox | `192.168.1.13` |
| Port | `8008` |
| Route API Gateway | `/api/v1/complications/**` |

G3 : ajoutez ici l'implémentation du service et exposez sa documentation OpenAPI à `/docs`.

## Structure

```
ms-ia-complications/
├── app/
│   ├── main.py                # app FastAPI : /health,/ready,/info + endpoints métier (JWT + rôles)
│   ├── config.py              # config lue dans l'environnement (jamais en dur)
│   ├── security/              # JWT RS256 zero-trust (jwt_auth.py) + rôles (roles.py)
│   ├── registry.py            # registre et versionnage des modèles
│   ├── schemas.py             # schémas Pydantic de l'API
│   ├── trainer.py             # entraînement des modèles (POST /models/train)
│   ├── explainer.py           # explicabilité des prédictions
│   ├── eureka.py              # register / heartbeat / deregister
│   ├── db.py                  # accès PostgreSQL en lecture seule (complications_ro)
│   └── features/              # M2 : construction des features
│       ├── colonnes.py        #   noms des tables et colonnes lues par les calculs
│       ├── source_m1.py       #   lecture des CSV de M1 (dataset/output) vers ce format
│       ├── catalogue.py       #   codes LOINC / SNOMED / RxNorm utilisés
│       ├── fenetre.py         #   fenêtre d'observation (règle anti-fuite)
│       ├── demographie.py     #   âge, sexe
│       ├── analyses.py        #   statistiques des analyses, visites
│       ├── medicaments.py     #   classes de traitement, renouvellements, observance (PDC)
│       ├── comorbidites.py    #   antécédents, ancienneté du diabète
│       ├── pipeline.py        #   construire_features() : assemblage, une ligne par patient
│       ├── valeurs_manquantes.py  # préparateur (médianes, indicateurs) appris sur l'entraînement
│       ├── cible_simulee.py   #   cible semi-synthétique (démonstration, résultats non cliniques)
│       └── construire.py      #   python -m app.features.construire -> dataset/output/features.csv
├── db/                        # rôles PostgreSQL lecture seule (01_) et vérification
├── integration/               # route gateway à copier (gateway-route.complications.yml)
├── tests/                     # pytest, sur données synthétiques
├── Dockerfile                 # image minimale, utilisateur non-root
├── .env.example               # variables d'environnement attendues
├── docs/features.md           # référence technique des features
└── docs/rapport-m2.md         # compte rendu détaillé du travail de M2
```

Tests : `python -m pip install -r requirements-dev.txt` puis `python -m pytest`.

## Sécurité et intégration

- **JWT (zero-trust)** : chaque requête vers `/api/v1/complications/**` présente un
  JWT RS256 vérifié par le service (signature via JWKS, `exp`, `nbf`, `iss`, `aud`).
  Jeton absent ou invalide → **401**.
- **Rôles** : `POST /predict` et `GET /models` exigent le rôle `medecin` ;
  `POST /models/train` exige `SUPER_ADMIN`. Jeton valide mais rôle insuffisant → **403**.
- **Eureka** : désactivé par défaut (`EUREKA_ENABLED=false`) ; s'enregistre sous
  `ms-ia-complications` (vipAddress attendu par la route gateway).
- **PostgreSQL** : le service se connecte toujours en lecture seule avec le rôle
  `complications_ro` (script `db/01_roles_readonly.sql`).
- **Gateway** : le service ne la modifie pas ; la route à copier est dans
  `integration/gateway-route.complications.yml`.
- **Compose** : le service n'a pas de fichier compose propre, il est déclaré dans le
  `docker-compose.yml` de la racine du dépôt (projet `health-data-hub`).

Variables d'environnement (voir `.env.example`) :
`SERVICE_PORT`, `DOCS_ENABLED`, `IDENTITY_ISSUER`, `IDENTITY_JWK_SET_URI`, `JWT_AUDIENCE`,
`ROLES_CLAIM`, `ROLE_PREDICT`, `ROLE_MODELS_READ`, `ROLE_MODELS_TRAIN`,
`EUREKA_ENABLED`, `EUREKA_URL`, `EUREKA_INSTANCE_HOSTNAME`,
`EUREKA_INSTANCE_PREFER_IP_ADDRESS`, `EUREKA_HEARTBEAT_SECONDS`,
`DATABASE_URL_READONLY`, `MODELS_DIR`.

`DOCS_ENABLED=false` désactive `/docs`, `/redoc` et `/openapi.json` (utile en production).

## Déploiement

Le service n'a pas de fichier compose propre : il est déclaré dans le
`docker-compose.yml` de la **racine** du dépôt (projet `health-data-hub`), avec le
réseau `smart-health-net` déjà partagé par les autres services. Toutes les commandes
ci-dessous se lancent **depuis la racine du dépôt**.

**1. Build**

```bash
docker compose build ms-ia-complications
```

**2. Lancement**

```bash
docker compose up -d ms-ia-complications
```

Si `service-registry` ou `data-hub-postgres` tourne déjà et a été créé par son **propre**
fichier compose (cas d'un lancement depuis `service-registry/`), son nom de conteneur est
déjà pris et Compose s'arrête sur
`Conflict. The container name "/service-registry" is already in use`. Ajouter alors
`--no-deps` : le service s'enregistre lui-même auprès du registre déjà en place.

```bash
docker compose up -d --no-deps ms-ia-complications
```

Le service démarre après `data-hub-postgres` (`condition: service_healthy`) et rejoint
`service-registry` (`condition: service_started`, ce service n'a pas de healthcheck).
La variable `DATA_HUB_COMPLICATIONS_READONLY_URL` du `.env` racine alimente
`DATABASE_URL_READONLY`.

**3. Vérification**

```bash
curl http://localhost:8008/health    # {"status":"UP","modele_actif":...}
curl http://localhost:8008/ready     # {"status":"READY",...}
curl http://localhost:8008/info
curl http://localhost:8008/docs      # documentation OpenAPI
```

Les endpoints métier exigent un JWT RS256 valide (rôle `medecin` pour `/predict` et
`/models`, `SUPER_ADMIN` pour `/models/train`) :

```bash
curl -H "Authorization: Bearer $TOKEN" \
  http://localhost:8008/api/v1/complications/models
```

Si `EUREKA_ENABLED=true`, l'instance `MS-IA-COMPLICATIONS` doit apparaître UP dans le
registre : `http://localhost:8761`.
