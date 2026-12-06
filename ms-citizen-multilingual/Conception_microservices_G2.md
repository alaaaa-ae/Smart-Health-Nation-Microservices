# Conception des microservices du groupe 2

**Projet :** Maroc Smart Health Nation 2030 — Urbanisation des SI (GI3, 2026/2027)
**Services :** `ms-pharmacy-sentinel` (Pharmacy Sentinel Network) et `ms-citizen-multilingual` (Multilingual Citizen Layer)
**Hôte Proxmox :** `192.168.1.12` — ports `8004` et `8005`

Ce document passe de la cartographie métier cible (chapitres 4 à 6 du rapport) aux blocs fonctionnels, puis aux deux microservices. Le détail des API se trouve dans les README des services ; les échanges avec les autres groupes sont décrits dans les contrats `doc/payloads/g2-*.json`.

| Fichier | Contenu |
| :--- | :--- |
| `ms-pharmacy-sentinel/README.md` | Modules, modèle de données, endpoints, règles de contrôle et d'alerte |
| `ms-citizen-multilingual/README.md` | Modules, modèle de données, endpoints, moteur d'intentions, canaux |
| `doc/payloads/g2-ms-pharmacy-sentinel.json` | Contrats d'interface de Sentinel |
| `doc/payloads/g2-ms-citizen-multilingual.json` | Contrats d'interface du Citizen Layer, dont l'échange A2 |

---

## 1. Principes de conception

Ils découlent directement des règles de transmission du chapitre 5 et des objectifs SI de l'Ishikawa.

| N° | Principe | Origine |
| :--- | :--- | :--- |
| P1 | Les logiciels d'officine sont conservés : Sentinel reçoit leurs exports dans un format CSV commun (ventes, stock, livraisons, fournisseurs) et des saisies simples ; il ne gère ni caisse, ni stock, ni commande. | Ch. 4, Ishikawa SI « Fonctionne avec les logiciels déjà utilisés » |
| P2 | Aucune donnée patient et **aucun prix** dans Sentinel : médicament, quantité, date, pharmacie, province, fournisseur. Les colonnes de prix, de lot et de péremption des exports sont ignorées à la lecture. | Règles de sécurité, ch. 5 règle 2 |
| P3 | Le réseau produit un **signal**, jamais une consigne médicale ni un réapprovisionnement automatique. | Ch. 5 « Points de contrôle » |
| P4 | **Seule une alerte validée par un responsable santé** atteint le citoyen (échange A2). | Ch. 5 règle 4, BPMN cible 2 |
| P5 | Le chatbot peut expliquer les fonctionnalités du site avec **Groq**, mais uniquement à partir d'un RAG borné sur des sources approuvées : documentation du portail, fonctionnalités exposées, contrats publics et contenus validés. Les alertes et conseils de santé publiés restent pré-rédigés et validés. | Exigence du groupe — chatbot fonctionnel et périmétré |
| P6 | Aucun diagnostic, aucune prescription, aucun dosage ; les questions médicales hors périmètre sont refusées ou orientées vers un professionnel. | Ch. 5 règle 6, Ishikawa |
| P7 | Le Citizen Layer ne conserve aucune donnée personnelle : sessions en mémoire, compteurs anonymes seulement. | Ishikawa SI « Aucune donnée personnelle conservée » |
| P8 | Chaque validation, rejet et diffusion est journalisé (qui, quoi, quand). | Ch. 5 règle 7 |
| P9 | Une base de données par service ; les services ne lisent jamais la base de l'autre, ils passent par l'API. | Principe microservices |
| P10 | Faible bande passante : réponses courtes (≤ 160 caractères pour le SMS), pas d'images lourdes. | Ishikawa « mauvaise connexion » |
| P11 | Le Citizen Layer est le portail d'entrée principal : accès public sans compte pour l'information citoyenne, bouton d'accès authentifié vers les espaces métier. L'authentification, les rôles et les droits viennent de G1 ; le portail ne les réimplémente pas. | Décision d'architecture du groupe |

---

## 2. Du métier au fonctionnel : zones, quartiers, îlots

Cette table sert directement à la **cartographie fonctionnelle** demandée par l'énoncé (étape b). Chaque îlot devient un module applicatif d'un des deux services.

| Zone | Quartier | Îlot (bloc fonctionnel) | Service | Processus cible servi |
| :--- | :--- | :--- | :--- | :--- |
| **Veille pharmaceutique** | Référentiels | Référentiel des médicaments (code, DCI, classe ATC, ordonnance, essentiel) | Sentinel | Support « Référentiel des médicaments et des pharmacies » |
| | | Référentiel des pharmacies et du territoire (région, province, rural, population) | Sentinel | idem |
| | | Référentiel des fournisseurs et rapprochement des codes locaux | Sentinel | idem |
| | Collecte | Signalement de rupture (saisie + contrôles) | Sentinel | Déclaration d'une rupture |
| | | Import des ventes et du stock quotidiens (format CSV commun) | Sentinel | Dispensation (export quotidien) |
| | | Import des livraisons et des fournisseurs (format CSV commun) | Sentinel | Approvisionnement (export des livraisons) |
| | | Déclaration simplifiée d'effet indésirable + export | Sentinel | Pharmacovigilance (modifiée) |
| | Analyse | Agrégation médicament × province × jour | Sentinel | Consolidation et alerte régionale |
| | | Détection par seuil (règles paramétrables) | Sentinel | idem |
| | Gestion des alertes | Cycle de vie des alertes et validation humaine | Sentinel | idem + Gestion nationale des ruptures |
| | Pilotage | Tableau de bord régional et indicateurs | Sentinel | Pilotage « Suivi des indicateurs » |
| **Relation citoyen** | Accès multicanal | Sessions, langue, consentement | Citizen | Information et orientation citoyenne |
| | | Canaux web, SMS simulé, vocal simulé | Citizen | idem |
| | Dialogue | Identification d'intention et garde-fous | Citizen | idem |
| | | Orientation (pharmacie, médecin, urgences, service officiel) | Citizen | idem + Orientation et accès aux médicaments |
| | Contenus validés | Base de réponses multilingue et circuit de validation | Citizen | Support « Base de réponses multilingue validée » |
| | Diffusion | Alertes publiques reçues de Sentinel (A2) | Citizen | Consolidation (fin) + Information citoyenne |
| | Porte d'entrée | Annuaire des services des autres groupes | Citizen | Ishikawa « Se brancher sur les autres services » |
| **Transverse** | Sécurité | Authentification (Keycloak, fourni par G1), contrôle des rôles et redirection vers l'espace autorisé | Les deux | Support « Sécurité et traçabilité des accès » |
| | Traçabilité | Journal d'audit | Les deux | idem |
| | Gouvernance | Paramétrage des seuils et des règles d'alerte | Sentinel | Pilotage « Gouvernance des données et des alertes » |

---

## 3. Architecture d'ensemble

```mermaid
flowchart LR
  subgraph Clients
    PH[Pharmacien<br/>portail web / connecteur]
    RS[Responsable santé<br/>portail web]
    CI[Citoyen<br/>web, SMS, vocal]
    AD[Administrateur G2]
  end

  GW[api-gateway G1<br/>:8080 + Keycloak]
  EU[(service-registry<br/>Eureka :8761)]

  subgraph VM 192.168.1.12
    SE[ms-pharmacy-sentinel<br/>:8004]
    CL[ms-citizen-multilingual<br/>:8005]
    DB1[(PostgreSQL<br/>sentinel_db)]
    DB2[(PostgreSQL<br/>citizen_db)]
  end

  PH -->|/api/v1/sentinel/signalements, /imports| GW
  RS -->|/api/v1/sentinel/alertes/*/validation| GW
  AD --> GW
  CI -->|/api/v1/citizen/**| GW
  GW --> SE
  GW --> CL
  SE --- DB1
  CL --- DB2
  SE -->|A2 : POST /api/v1/citizen/alertes| CL
  CL -->|GET /api/v1/sentinel/pharmacies, /provinces| SE
  SE -. enregistrement + heartbeat .-> EU
  CL -. enregistrement + heartbeat .-> EU
```

### 3.1 Choix techniques

| Élément | Choix | Justification |
| :--- | :--- | :--- |
| Langage et framework | Python 3.12 + **FastAPI** | OpenAPI généré automatiquement sur `/docs` ; adapté à l'API citoyenne, au traitement multilingue et à l'intégration IA. |
| Persistance | **PostgreSQL 16 + pgvector**, une base par service, SQLAlchemy 2 + Alembic | Base par service (P9), migrations versionnées et recherche vectorielle RAG sans ajouter un moteur spécialisé au MVP. |
| Chatbot | **Groq** pour l'inférence LLM + RAG borné | Groq génère uniquement à partir des passages récupérés dans la base de connaissances approuvée ; le chatbot répond d'abord aux questions sur le portail et ses fonctionnalités. |
| Tâches planifiées | APScheduler intégré à Sentinel | Lot d'analyse quotidien (déclencheur minuteur du BPMN cible 2). |
| Appels entre services | REST/JSON via `httpx`, résolution par Eureka (`lb://`) ou par l'IP Proxmox | Le document de travail retient REST pour le MVP ; une file de messages reste une évolution. |
| Fiabilité de A2 | Table *outbox* dans Sentinel + réessais | Une alerte validée n'est jamais perdue si le Citizen Layer est indisponible. |
| Découverte | `py-eureka-client` vers `service-registry` de G1 | Convention du dépôt (`MS-PHARMACY-SENTINEL`, `MS-CITIZEN-MULTILINGUAL`). |
| Sécurité | JWT Keycloak validé par la gateway **et** revérifié dans chaque service (JWKS) | Défense en profondeur ; les rôles sont contrôlés au plus près de la donnée. |
| Supervision | `/health`, `/metrics` (format Prometheus) | `prometheus.yml` du dépôt scrute déjà `ms-pharmacy-sentinel:8004` et `ms-citizen-multilingual:8005`. |
| Interfaces web | React + TypeScript + Vite, frontend du portail citoyen | Le Citizen Layer fournit l'accueil public, les alertes, la recherche de pharmacies et le chatbot flottant ; l'authentification redirige vers l'espace métier correspondant. |
| Tests | pytest + base de test | Contrôles, règles de seuil, garde-fous et échange A2 testés unitairement. |

---

## 4. Déroulement des processus cibles dans les services

### 4.1 Déclaration d'une rupture (BPMN cible 1)

```mermaid
sequenceDiagram
  actor P as Pharmacien
  participant G as api-gateway
  participant S as ms-pharmacy-sentinel
  P->>G: POST /api/v1/sentinel/signalements (JWT rôle PHARMACIAN)
  G->>S: requête + JWT
  S->>S: contrôles C1..C6 (médicament, province, complétude, date, doublon, pharmacie active)
  alt valide
    S->>S: statut ACCEPTE, regroupement, journal
    S->>S: évaluation immédiate de la règle R1 (rupture) pour médicament × province
  else à vérifier
    S->>S: statut EN_ATTENTE (médicament inconnu du référentiel…)
  else non valide
    S->>S: statut REJETE + motif
  end
  S-->>P: 201 {id, statut, controles[], motif}
```

### 4.2 Consolidation et alerte régionale (BPMN cible 2, échanges A1 et A2)

```mermaid
sequenceDiagram
  participant T as Minuteur (02:00) / nouveau signalement
  participant S as ms-pharmacy-sentinel
  actor R as Responsable santé (région)
  participant C as ms-citizen-multilingual
  T->>S: lancer l'analyse
  S->>S: agréger ventes, stock et livraisons par médicament/classe × province × jour
  S->>S: appliquer R1 (rupture), R2 (hausse inhabituelle) et R3 (tension fournisseur)
  alt seuil dépassé
    S->>S: créer ou mettre à jour l'alerte (statut A_VALIDER) — A1
    R->>S: GET /alertes?statut=A_VALIDER (filtré sur sa région)
    R->>S: POST /alertes/{id}/validation {VALIDER | CLOTURER, résumé public}
    alt VALIDER
      S->>S: statut VALIDEE + journal + écriture outbox
      S->>C: POST /api/v1/citizen/alertes (A2, jeton de service)
      C-->>S: 201 (ou 200 si déjà reçue : idempotent)
      S->>S: statut DIFFUSEE
    else CLOTURER
      S->>S: statut CLOTUREE + motif + journal
    end
  else pas de dépassement
    S->>S: fin « aucune alerte »
  end
```

### 4.3 Information et orientation citoyenne (BPMN cible 3, échanges A3 et A4)

```mermaid
sequenceDiagram
  actor U as Citoyen
  participant C as ms-citizen-multilingual
  participant S as ms-pharmacy-sentinel
  U->>C: POST /sessions {langue, canal, consentement}
  C-->>U: message d'accueil + menu dans la langue
  U->>C: POST /sessions/{id}/messages {texte | choix, province?} (A3)
  C->>C: normaliser le texte
  C->>C: garde-fou URGENCE ? → orientation urgences
  C->>C: garde-fou HORS_PERIMETRE ? → message standard + médecin
  C->>C: récupérer les passages pertinents dans le RAG
  C->>C: Groq génère une réponse limitée aux passages récupérés
  C->>C: vérifier la réponse, la langue et les limites de sécurité
  opt intention ALERTES ou DISPONIBILITE
    C->>C: alertes publiques actives de la province
  end
  opt intention PHARMACIE
    C->>S: GET /api/v1/sentinel/pharmacies?province=
  end
  C-->>U: réponse sourcée + orientation (A4)
```

---

## 5. Traçabilité BPMN → API

Chaque tâche des diagrammes cibles du chapitre 6 correspond à un endpoint ou à un traitement. Cette table relie la couche métier à la couche applicative dans le rapport.

| BPMN cible | Tâche | Type BPMN | Réalisation |
| :--- | :--- | :--- | :--- |
| 1 | Saisir le signalement | Utilisateur | `/ui` pharmacien → `POST /api/v1/sentinel/signalements` |
| 1 | Contrôler les données | Service | Contrôles C1 à C6 (README Sentinel §6.1) |
| 1 | Signalement valide ? | Passerelle | Statut `ACCEPTE` / `REJETE` / `EN_ATTENTE` |
| 1 | Enregistrer et regrouper | Service | Insertion + `groupe_cle` médicament × province |
| 1 | Réponse du système reçue | Message | Réponse HTTP 201 avec statut et motif |
| 2 | Signalement reçu / Lot quotidien | Début message / minuteur | Signalement accepté / tâche APScheduler 02:00 + `POST /analyses/executions` |
| 2 | Agréger par médicament, région, période | Service | Table `agregat_journalier` |
| 2 | Calculer le seuil | Service | Règles R1 (signalements + stock nul), R2 (ventes) et R3 (livraisons partielles), table `regle_alerte` |
| 2 | Seuil dépassé ? | Passerelle | Résultat de l'évaluation |
| 2 | Créer l'alerte régionale | Service | Alerte `A_VALIDER` (déduplication) |
| 2 | Transmettre l'alerte à valider (A1) | Envoi | Alerte visible dans la file du responsable de la région |
| 2 | Consulter et valider l'alerte | Utilisateur | `POST /api/v1/sentinel/alertes/{id}/validation` |
| 2 | Transmettre l'alerte validée (A2) | Envoi | Outbox → `POST /api/v1/citizen/alertes` |
| 2 | Publier le résumé public | Service | Alerte publique `ACTIVE` dans le Citizen Layer |
| 3 | Choisir la langue (+ consentement) | Utilisateur | `POST /api/v1/citizen/sessions` |
| 3 | Saisir la question (A3) | Utilisateur | `POST /api/v1/citizen/sessions/{id}/messages` |
| 3 | Identifier l'intention | Service | Moteur d'intentions (README Citizen §5) |
| 3 | Intention reconnue et dans le périmètre ? | Passerelle | Garde-fous URGENCE et HORS_PERIMETRE |
| 3 | Chercher une réponse dans la base validée | Service | Table `reponse` (statut `VALIDEE`) |
| 3 | Envoyer la réponse et l'orientation (A4) | Envoi | Corps de la réponse HTTP |
| 3 | Orienter vers un professionnel de santé | Envoi | `type_reponse = ORIENTATION` |

> **À corriger dans le rapport :** le BPMN cible 3 ne montre pas le consentement, alors que la cartographie cible (« Choix de la langue et consentement ») et le chapitre 4 le mentionnent. Il suffit d'ajouter la tâche « Accepter les conditions d'usage » après « Choisir la langue ».

---

## 6. Sécurité, rôles et données

### 6.1 Rôles Keycloak

L'enum `ROLE` de `ms-identite-ins` (G1) contient déjà `PHARMACIAN`, `PATIENT` et `MEDECIN`. Il manque les rôles nécessaires à la validation et à l'administration : **à demander à G1**.

| Rôle | Existe chez G1 ? | Usage dans G2 |
| :--- | :--- | :--- |
| `PHARMACIAN` | Oui | Déclarer une rupture, importer ventes, stock, livraisons et fournisseurs, déclarer un effet indésirable, consulter ses envois |
| `RESPONSABLE_SANTE` | **Non — à ajouter** | Valider ou clôturer les alertes **de sa région** (claim `region` dans le JWT) |
| `ADMIN_SENTINEL` | **Non — à ajouter** | Référentiels, signalements en attente, règles d'alerte, audit |
| `MEDECIN` | Oui | Valider le contenu médical des réponses du Citizen Layer |
| `REDACTEUR_CONTENU` | **Non — à ajouter** | Rédiger et traduire les réponses (avant validation) |
| `SERVICE_SENTINEL` | **Non — client technique** | Jeton *client credentials* de Sentinel pour l'échange A2 |
| *(aucun)* | — | Citoyen : endpoints publics, sans compte (limitation de débit à la gateway) |

### 6.2 Données manipulées

| Service | Données conservées | Données jamais conservées |
| :--- | :--- | :--- |
| Sentinel | Pharmacies (identifiant, province), médicaments, signalements, lignes de vente agrégeables (code, quantité, date), alertes, décisions, journal | Nom, téléphone, INS ou ordonnance d'un patient |
| Citizen | Réponses validées, mots-clés, alertes publiques, compteurs anonymes (date × langue × canal × intention), journal des validations | Texte des questions, numéro de téléphone, identité, historique de conversation |

Durées de conservation proposées : signalements, ventes, stock et livraisons 24 mois, alertes et journal 5 ans, sessions citoyennes 15 minutes en mémoire.

---

## 7. Interactions avec les autres groupes

| Groupe / service | Sens | Échange | Statut |
| :--- | :--- | :--- | :--- |
| G1 `api-gateway` | G2 → G1 | Déclarer nos routes `/api/v1/sentinel/**` et `/api/v1/citizen/**` (la gateway n'en a encore aucune) | À faire par G2 dans `api-gateway/` (autorisé par les règles du dépôt) |
| G1 Keycloak / `ms-identite-ins` | G2 → G1 | Rôles du §6.1 et claim `region` | À demander à G1 |
| G1 `service-registry` | G2 → G1 | Enregistrement Eureka `MS-PHARMACY-SENTINEL`, `MS-CITIZEN-MULTILINGUAL` | Protocole documenté par G1 |
| G3 `ms-entrepot-omop` | G3 → G2 | `GET /api/v1/sentinel/export/agregats` : agrégats anonymisés par province pour le Health Data Hub | Proposition |
| G4 `ms-ai-grc` | G2 → G4 | Enregistrer la détection d'anomalies (statistique) et l'assistant citoyen (à base de règles, sans IA générative) au registre national | Proposition, contrat G4 à aligner |
| G4 `ms-macert-soc` | G2 → G4 | Déclarer un incident de sécurité (pics de jetons invalides, export anormal) | Proposition, contrat G4 à aligner |
| G3, G4, G5 | Autres → G2 | `POST /api/v1/citizen/services` : chaque groupe inscrit son service dans le menu citoyen (point d'accès unique) | Proposition |
| G4 `ms-mdp-clinique` | — | Suivi individuel des traitements (diagramme explicatif) | **Hors MVP** : Sentinel ne suit l'observance qu'en agrégé |

---

## 8. Déploiement sur Proxmox

| Élément | Valeur |
| :--- | :--- |
| Machine | VM ou conteneur LXC `g2-sante`, IP `192.168.1.12`, Debian 12, 2 vCPU, 4 Go RAM, 20 Go disque |
| Conteneurs | `ms-pharmacy-sentinel` (8004), `ms-citizen-multilingual` (8005), `postgres-g2` (5432, deux bases `sentinel_db` et `citizen_db`, non exposé) |
| Variables | `DATABASE_URL`, `EUREKA_URL`, `KEYCLOAK_JWKS_URL`, `CITIZEN_BASE_URL`, `SERVICE_CLIENT_ID/SECRET`, `ANALYSE_CRON=0 2 * * *` |
| Docker Compose | Décommenter les deux blocs G2 du `docker-compose.yml` racine une fois les Dockerfiles ajoutés |
| Données de démonstration | Script d'amorçage : 12 régions, provinces de la région pilote Tanger-Tétouan-Al Hoceïma, 40 pharmacies fictives, 60 médicaments, 60 jours de ventes, stocks et livraisons simulés (format CSV commun), avec un pic grippal, des stocks à zéro et des livraisons partielles injectés |

---

## 9. Périmètre du MVP et évolutions

| Fonction | MVP | Évolution |
| :--- | :--- | :--- |
| Signalement de rupture | Oui | Bouton intégré au logiciel d'officine |
| Imports (ventes, stock, livraisons, fournisseurs) | Fichiers CSV du format commun, simulés | Connecteurs réels par éditeur (banc de test) |
| Détection | Règles R1, R2 et R3 à seuil simple | Séries temporelles, prévision des ruptures à partir du stock et des livraisons |
| Alerte | Validation humaine obligatoire | Workflow institutionnel complet (AMMPS) |
| Indicateurs | Tableau de bord régional, part des ventes sans ordonnance | Observance agrégée par traitement chronique |
| Pharmacovigilance | Formulaire simplifié + export CSV | Interopérabilité avec le circuit officiel (CAPM) |
| Assistant citoyen | Chatbot Groq + RAG borné sur les fonctionnalités du portail, 4 langues et garde-fous | Enrichissement progressif de la base documentaire, réponses métier validées et modèle souverain éventuel |
| SMS et vocal | Simulés (page de conversation, audio préenregistré) | Passerelle opérateur réelle |
| Diagnostic, prescription, dosage | Exclus | Exclus |

## 10. Ordre de réalisation proposé

1. Squelette commun des deux services : FastAPI, PostgreSQL + pgvector, Alembic, `/health`, `/metrics`, enregistrement Eureka, Dockerfile.
2. Sentinel : référentiels + amorçage → signalements + contrôles → alertes + validation.
3. Citizen : portail d'accueil React/TypeScript → base documentaire RAG → chatbot Groq borné → réception A2 → simulateurs SMS et vocal.
4. Liaison A2 avec outbox, puis imports CSV et règles R2 et R3 sur les données simulées.
5. Routes dans la gateway, authentification et rôles Keycloak avec G1, redirection des utilisateurs vers leur espace, puis déploiement sur `192.168.1.12`.
6. Tests, puis scénario de la vidéo : pic de signalements → alerte → validation → le citoyen la reçoit en darija par SMS simulé.

---

## 11. Répercussions sur le rapport (couche métier)

L'import du stock et des livraisons (document « Données importées depuis les logiciels d'officine ») modifie légèrement la cible décrite aux chapitres 4 à 7 :

| Chapitre | Modification à apporter |
| :--- | :--- |
| 4 — Cartographie cible | Approvisionnement des officines : ajouter l'activité bleue « Export des livraisons reçues ». Dispensation : « Export quotidien des ventes et du stock ». Support : le référentiel couvre aussi les fournisseurs. |
| 4 — Description | Déclaration d'une rupture : une rupture peut aussi être détectée sans déclaration, quand le stock exporté tombe à zéro. Consolidation : trois sources (signalements et stock, ventes, livraisons). |
| 5 — Liens cibles | Ajouter un lien « Approvisionnement → Consolidation » portant les livraisons (quantités commandée et livrée, sans prix). |
| 6 — BPMN cible 2 | Le début « Lot quotidien » couvre ventes, stock et livraisons ; l'annotation du seuil cite R1, R2 et R3. |
| 7 — Matrice | Les processus cibles Approvisionnement et Consolidation contribuent à O5 (visibilité globale des ruptures). |

---

## 12. Plan de réalisation pour trois personnes

Le travail est organisé par verticales qui peuvent être développées en parallèle, avec des contrats stabilisés en début de sprint.

| Personne | Responsabilité principale | Livrables |
| :--- | :--- | :--- |
| Personne A — Portail | Frontend React/TypeScript, accueil centralisé, langues, alertes et carte pharmacies | Maquettes intégrées, navigation, RTL, filtres, écran « Accéder à mon espace », contrat frontend/backend |
| Personne B — Assistant IA | RAG, Groq, garde-fous et chatbot flottant | Schéma des documents, ingestion et recherche pgvector, prompt Groq, citations de sources, refus hors périmètre, tests multilingues |
| Personne C — Backend métier | FastAPI, PostgreSQL, alertes, contrats Sentinel et sécurité | Modèles/migrations, endpoints publics, réception A2 idempotente, adaptateur Sentinel, JWT/G1, tests et Docker |

### Découpage en quatre étapes

1. **Fondations — semaine 1** : Personne A stabilise les parcours et les contrats d'écran ; Personne B définit le périmètre documentaire et les règles de réponse ; Personne C met en place PostgreSQL/pgvector, FastAPI, migrations et modèles de base.
2. **MVP fonctionnel — semaines 2 et 3** : A livre accueil, alertes, carte et changement de langue ; B livre le RAG sur une petite base de documents validés et le fallback Groq ; C livre les endpoints d'alertes, pharmacies et sources, avec données synthétiques.
3. **Intégration — semaine 4** : A branche le frontend sur les endpoints ; B ajoute les réponses sourcées et les garde-fous ; C branche l'adaptateur Pharmacy Sentinel, l'idempotence A2, les erreurs et la validation JWT.
4. **Portail central et démonstration — semaine 5** : intégration du bouton d'authentification G1, redirection par rôle, scénario multirôle simulé si G1 n'est pas prêt, tests E2E et déploiement Docker.

### Règles de collaboration

- Aucune personne ne développe une authentification locale ou ne stocke de mot de passe.
- Les documents RAG sont versionnés, relus et marqués `VALIDE` avant indexation.
- Groq ne reçoit que les passages RAG nécessaires et aucune donnée personnelle citoyenne.
- Les données de démonstration sont synthétiques et clairement identifiées.
- Toute dépendance externe non contractualisée reste derrière un adapter ou un mock.
- Chaque personne fournit des tests et documente les variables d'environnement nécessaires.
