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
│   ├── main.py                # app FastAPI : /health, /ready, /info + routeur métier
│   ├── config.py              # config lue dans l'environnement (jamais en dur)
│   ├── security/              # JWT RS256 zero-trust (jwt_auth.py) + rôles (roles.py)
│   ├── routers/modeles.py     # /predict, /models, /models/train (sécurité + coquilles)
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
├── integration/               # config gateway + extrait docker-compose racine (à copier)
├── tests/                     # pytest, sur données synthétiques
├── Dockerfile                 # image minimale, utilisateur non-root
├── docker-compose.yml         # exécution autonome (env, réseau, healthcheck)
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
  `POST /models/train` exige `admin`. Jeton valide mais rôle insuffisant → **403**.
- **Eureka** : désactivé par défaut (`EUREKA_ENABLED=false`) ; s'enregistre sous
  `ms-ia-complications` (vipAddress attendu par la route gateway).
- **PostgreSQL** : le service se connecte toujours en lecture seule avec le rôle
  `complications_ro` (script `db/01_roles_readonly.sql`).
- **Gateway / compose partagé** : le service ne les modifie pas ; les extraits à
  copier sont dans `integration/`.

Variables d'environnement (voir `.env.example`) :
`SERVICE_PORT`, `IDENTITY_ISSUER`, `IDENTITY_JWK_SET_URI`, `JWT_AUDIENCE`,
`ROLES_CLAIM`, `ROLE_PREDICT`, `ROLE_MODELS_READ`, `ROLE_MODELS_TRAIN`,
`EUREKA_ENABLED`, `EUREKA_URL`, `EUREKA_INSTANCE_HOSTNAME`,
`EUREKA_INSTANCE_PREFER_IP_ADDRESS`, `EUREKA_HEARTBEAT_SECONDS`,
`DATABASE_URL_READONLY`, `MODELES_DIR`.
