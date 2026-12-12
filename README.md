# Smart-Health-Nation-Microservices

## Aperçu
**Smart-Health-Nation-Microservices** est une plateforme distribuée basée sur des microservices conçue pour l'urbanisation et l'implémentation du Système d'Information de Santé marocain (*Maroc Smart Health Nation 2030*). L'architecture repose sur des services indépendants communiquant via une passerelle API (`api-gateway`) et déployés sur des environnements **Proxmox VE (Salle TP4)**.

---

## Convention de Nommage
Afin de garantir la cohérence entre l'arborescence Git, le DNS interne Docker/Proxmox et les routes de l'API Gateway :
- **Dossiers Git & Services Docker :** `ms-<domaine-metier>` en minuscules avec tirets (`kebab-case`, sans accents).
- **Contrats d'interface (`doc/payloads/`) :** `g<numero>-ms-<nom-du-service>.json` (ex. `g1-ms-identite-ins.json`).
- **Branches Git :** `feat/g<numero>-ms-<domaine-metier>` (ex. `feat/g4-ms-mdp-clinique`).

---

## Architecture & Répartition par Groupe

> **Consigne aux équipes :** Dès que votre groupe *fork* ce dépôt, complétez les dossiers `ms-<nom>/` qui lui sont attribués et ouvrez une **Pull Request**. Mettez à jour vos IP Proxmox réelles si nécessaire.

| Service / Dossier | Groupe | Rôle & Domaine Fonctionnel | IP Proxmox | Port | Route API Gateway |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **`api-gateway`** | G1 (transversal) | Point d’entrée central, routage, validation des JWT émis par `ms-identite-ins` (Spring Authorization Server), CORS, limitation de débit et équilibrage de charge | `172.16.1.242` | `8080` | `/*` |
| **`ms-identite-ins`** | **G1** | Résolution de l'Identité Nationale de Santé (INS via CNIE/DGSN), droits AMO/ALD (CNSS/CNOPS) et JWT | `172.16.1.243` | `8001` | `/api/v1/ins/**` |
| **`ms-facturation-amo`** | **G1** | Génération et liquidation de la Feuille de Soins Électronique (FSE), codage NGAP, INPE et calcul TNR | `172.16.1.221` | `8002` | `/api/v1/fse/**` |
| **`ms-ia-fraude`** | **G1** | Audit médico-financier temps réel des FSE avant paiement et détection d'anomalies (Isolation Forest + GNN) | `172.16.1.221` | `8003` | `/api/v1/fraude/**` |
| **`ms-pharmacy-sentinel`** | **G2** | Collecte quotidienne des ventes d'officines par province/classe de produit et détection d'alertes sanitaires avec validation humaine | `172.16.1.222` | `8004` | `/api/v1/sentinel/**` |
| **`ms-citizen-multilingual`** | **G2** | Diffusion d'alertes territoriales validées et interfaces citoyennes multilingues (Arabe, Darija, Amazigh, Français) avec gestion du consentement (Frontend accueil sur port `80`, Backend API sur `8005`) | `172.16.1.222` | `80` (Front) / `8005` (API) | `/api/v1/citizen/**` |
| **`ms-entrepot-omop`** | **G3** | Health Data Hub : réception des données cliniques FHIR, pseudonymisation, conversion au standard OMOP et contrôle qualité | `172.16.1.223` | `8006` | `/api/v1/entrepot/**` |
| **`ms-recherche`** | **G3** | Health Data Hub : soumission et validation comité des projets de recherche, accès sécurisé aux données autorisées et registre du diabète | `172.16.1.223` | `8007` | `/api/v1/recherche/**` |
| **`ms-ia-complications`** | **G3** | Health Data Hub : modèle prédictif du risque de complication clinique avec explicabilité des facteurs | `172.16.1.223` | `8008` | `/api/v1/complications/**` |
| **`ms-ai-grc`** | **G4** | Registre national des IA en santé, classification par niveau de risque et suivi des analyses d'impact CNDP | `172.16.1.224` | `8009` | `/api/v1/ai-grc/**` |
| **`ms-certification-dm-ia`** | **G4** | Instruction des dossiers DM-IA, évaluation sur jeux de test scellés et registre public des IA certifiées | `172.16.1.224` | `8010` | `/api/v1/certification/**` |
| **`ms-macert-soc`** | **G4** | Guichet national de déclaration des incidents de cybersécurité en santé, SOC mutualisé et notification de re-certification IA | `172.16.1.224` | `8011` | `/api/v1/macert/**` |
| **`ms-mdp-clinique`** | **G4** | Dossier Médical Partagé / DPI centralisé basé sur l'INS (HL7 FHIR R4 / DICOM) couvrant consultations, prescriptions, biologie et consentement | `172.16.1.224` | `8012` | `/fhir/v1/mdp/**` |
| **`ms-health-data-exchange`** | **G5** | Plateforme d'interopérabilité interhospitalière FHIR R4, fédération des documents cliniques, consentements granulaires et traçabilité | `172.16.1.225` | `8013` | `/fhir/v1/exchange/**` |
| **`ms-hospital-discharge`** | **G5** | Orchestration du workflow de sortie hospitalière, préremplissage des comptes rendus et vérification des prérequis médicaux | `172.16.1.225` | `8014` | `/api/v1/discharge/**` |
| **`ms-medical-scribe`** | **G5** | Assistant de documentation clinique (Speech-to-Text, NLP, IA générative) avec validation humaine intégrée | `172.16.1.225` | `8015` | `/api/v1/scribe/**` |

---

## Ports locaux et flux du portail citoyen

Pour le développement local, le microservice `ms-citizen-multilingual` utilise
les ports suivants :

| Composant | Adresse locale | Usage |
| :--- | :--- | :--- |
| Frontend Citizen Layer (Docker/Nginx) | `http://localhost` (`80:80`) | Interface d'accueil citoyenne |
| Frontend Citizen Layer (Vite) | `http://localhost:80` par défaut | Développement frontend ; configurable avec `CITIZEN_FRONTEND_PORT` |
| Backend `ms-citizen-multilingual` | `http://localhost:8005` | API FastAPI et documentation OpenAPI (`/docs`) |
| API Gateway | `http://localhost:8080` | Point d'entrée inter-microservices |
| Frontend d'authentification G1 | `http://localhost:5174` en local | Point d'entrée de la connexion et de la sélection d'espace |
| Gestion des comptes G1 (`admin-ui`) | `http://localhost:5178` en local | Création des comptes, rôles et affectations, réservé au `SUPER_ADMIN` (tuile « Gestion des comptes » du sélecteur) |

Le bouton « Se connecter » du Citizen Layer redirige vers le frontend G1.
Le groupe G1 prend en charge la connexion OAuth2/OIDC, le callback, les tokens
et les rôles. Après authentification, G1 redirige directement l'utilisateur
vers l'espace du microservice `ms-mdp-clinique` selon ses droits. Le Citizen
Layer ne reçoit donc pas de callback d'authentification et ne gère pas la
session OIDC.

## Prérequis
- **Proxmox VE** (Postes salle TP4) ou environnement local
- **Docker** et **Docker Compose**
- **Git**

---

## Démarrage

1. **Cloner le dépôt :**
   ```bash
   git clone https://github.com/alaaaa-ae/Smart-Health-Nation-Microservices.git
   cd Smart-Health-Nation-Microservices
   ```

2. **Configurer les variables d'environnement :**
   ```bash
   cp .env.example .env
   ```

3. **Démarrer les services en utilisant Docker Compose :**
   ```bash
   docker compose up -d --build
   ```
   La commande démarre MySQL et le microservice `ms-health-data-exchange` (`http://localhost:8013`). Les autres blocs de microservices restent commentés tant que leurs implémentations et Dockerfiles ne sont pas disponibles.

### Base MySQL locale G5

Le service `mysql` de Compose est un environnement de démonstration distinct et initialise
`exchange_db`, `discharge_db` et `scribe_db` avec le schéma de `database/init/001-g5-schema.sql`
au premier démarrage. Il contient sept tables de workflow ; le DPI patient reste la
responsabilité de G4. Pour le service P2 local sur XAMPP, les tables doivent déjà exister et
l'application valide le schéma sans le modifier. Configurez `MYSQL_ROOT_PASSWORD` et `MYSQL_PORT` dans `.env`,
puis lancez `docker compose up -d mysql`. L'initialisation ne se rejoue pas si le
volume `mysql_data` existe déjà. Ce socle est destiné au développement local, pas
à la production ; les migrations versionnées et les comptes applicatifs dédiés
restent à mettre en place avant tout déploiement.

### Microservice `ms-health-data-exchange` — P1 et P2

Le frontend, l'API P1 et le workflow P2 sont documentés dans
[`ms-health-data-exchange/p1-portal/README.md`](ms-health-data-exchange/p1-portal/README.md).
Le mode par défaut est une démonstration strictement fictive avec comptes de test,
connexion MySQL `exchange_db` pour le lancement direct, adaptateurs G4 mock et H2
en mémoire uniquement pour les tests. Compose utilise également MySQL `exchange_db`
pour la persistance P2. Ne pas utiliser le mode démo avec des données
réelles ; l'autorisation et la récupération de vrais documents nécessitent encore les
contrats G1/G4.
### Prototype Fraude G1
   Compose démarre le prototype fraude G1, son consommateur Kafka,
   un broker et PostgreSQL. Il initialise `db_ia_fraude` et le topic
   `fse.validee`. La démo est accessible sur [localhost:8003/demo](http://127.0.0.1:8003/demo).
   Les blocs commentés concernent les autres implémentations à intégrer.
   Voir les [commandes de vérification du lot 5](ms-ia-fraude/README.md#démo-avec-docker-compose).


## Développement

Chaque service est contenu dans son propre répertoire à la racine (`ms-<nom>/`). Pour développer un service spécifique :

1. Naviguer vers le répertoire du service.
2. Consulter les contrats d'échange JSON dans `doc/payloads/` pour aligner les entrées/sorties avec les autres groupes.
3. Suivre le `README.md` spécifique au service et exposer sa documentation OpenAPI/Swagger (`/docs`).

## Contribution

1. **Forker** le dépôt central.
2. **Créer une branche** préfixée par votre groupe (`git checkout -b feat/g2-ms-pharmacy-sentinel`).
3. **Commiter** vos changements (`git commit -m "feat(g2): ajout de ms-pharmacy-sentinel"`).
4. **Pousser** vers votre branche (`git push origin feat/g2-ms-pharmacy-sentinel`).
5. **Ouvrir une Pull Request** vers `main` en veillant à ne modifier que vos dossiers, vos routes dans `api-gateway/` et vos contrats dans `doc/payloads/`.
