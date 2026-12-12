# ms-citizen-multilingual

| Information | Valeur |
| :--- | :--- |
| Service Name | `ms-citizen-multilingual` |
| Groupe | G2 — Veille Sanitaire & Citoyens |
| Rôle fonctionnel | Portail d'entrée citoyen multilingue : accueil public centralisé, diffusion d'alertes territoriales validées, recherche de pharmacies et orientation vers les espaces authentifiés selon les rôles. |
| IP Proxmox | `192.168.1.12` |
| Port | `8005` |
| Route API Gateway | `/api/v1/citizen/**` |
| Nom Eureka | `MS-CITIZEN-MULTILINGUAL` |
| Stack | Python 3.12, FastAPI, React + TypeScript + Vite, SQLAlchemy 2, Alembic, PostgreSQL 16 + pgvector, Groq |
| Documentation OpenAPI | `/docs` |
| Contrat d'interface | [`doc/payloads/g2-ms-citizen-multilingual.json`](../doc/payloads/g2-ms-citizen-multilingual.json) |

Le **Multilingual Citizen Layer** est le portail d'entrée principal de la plateforme. Il reste accessible sans compte pour les informations publiques, les alertes et l'orientation citoyenne. Il propose aussi un accès authentifié fourni par G1 : après connexion, le portail redirige l'utilisateur vers l'espace correspondant à ses rôles. Un utilisateur multirôle pourra choisir son rôle actif ; la décision d'autorisation reste toujours portée par G1 et vérifiée par le service cible.

Le chatbot utilise **Groq** pour générer ses réponses et un **RAG borné** pour limiter ses connaissances aux fonctionnalités effectivement exposées par le site, à sa documentation, aux contrats publics et aux contenus validés. Il sert d'abord à expliquer comment utiliser le portail, consulter une alerte, rechercher une pharmacie ou accéder à un espace. Il ne doit pas devenir un chatbot médical généraliste.

Trois règles ne souffrent aucune exception :

1. **Il ne pose aucun diagnostic, ne prescrit rien et ne donne aucun dosage.**
2. **Le chatbot ne répond qu'à partir de sources récupérées par le RAG** : les alertes et conseils de santé restent pré-rédigés et validés ; les questions sur le fonctionnement du site peuvent être reformulées par Groq, avec une réponse limitée aux sources citées.
3. **Il ne conserve aucune donnée personnelle** : la conversation vit en mémoire et disparaît à la fin de la session.

### Parcours d'entrée centralisé

Le portail commence par une page d'accueil commune à la plateforme :

```text
Accueil public
  ├── Alertes, pharmacies, langues et chatbot (sans compte)
  └── « Accéder à mon espace »
        └── Authentification G1 / Keycloak
              ├── un rôle  → redirection directe vers l'espace autorisé
              └── plusieurs rôles → choix du rôle actif puis redirection
```

Le Citizen Layer ne stocke pas les mots de passe et ne crée pas de rôles. G1 émet les claims d'identité et de rôles ; le portail les utilise seulement pour afficher les choix autorisés. Chaque service cible revérifie ensuite le JWT et l'autorisation métier. Les rôles pressentis sont `PHARMACIAN`, `RESPONSABLE_SANTE`, `ADMIN_SENTINEL`, `MEDECIN`, `REDACTEUR_CONTENU` et les rôles citoyens définis par G1.

---

## 1. Modules internes

| Module | Responsabilité |
| :--- | :--- |
| `sessions` | Langue, canal, consentement, état de conversation en mémoire (durée de vie 15 min) |
| `dialogue` | Normalisation du texte, garde-fous, identification d'intention, construction de la réponse |
| `rag` | Ingestion de documents approuvés, découpage, recherche vectorielle et assemblage du contexte envoyé à Groq |
| `contenus` | Base de réponses multilingue, mots-clés, modèles d'alerte, circuit rédaction → validation |
| `alertes` | Réception des alertes validées de Sentinel (A2), levée, consultation publique |
| `canaux` | Adaptateurs web, SMS simulé (≤ 160 caractères), serveur vocal simulé (menu à touches) |
| `services` | Annuaire des services des autres groupes proposés dans le menu |
| `statistiques` | Compteurs anonymes d'usage |
| `audit` | Journal des validations de contenus et des alertes reçues |
| `portail` | Accueil centralisé, accès public, bouton de connexion G1, redirection vers les espaces selon le rôle actif |

---

## 2. Langues et écritures

| Code | Langue | Web | SMS | Sens |
| :--- | :--- | :--- | :--- | :--- |
| `fr` | Français | Latin | Latin | gauche → droite |
| `ar` | Arabe standard | Arabe | Arabe | droite → gauche |
| `darija` | Darija marocaine | Arabe | Latin (« arabizi », ex. `sokhana`, `3ndi`) accepté en entrée et utilisé en sortie | droite → gauche sur le web |
| `zgh` | Amazigh standard marocain | Tifinagh | Latin (les téléphones simples affichent mal le Tifinagh) | gauche → droite |

Les textes de l'interface sont dans des fichiers de langue séparés du code (`app/i18n/<code>.json`), comme le demande l'Ishikawa SI. Le choix de langue est gardé pour la session et peut être changé à tout moment.

---

## 3. Modèle de données

| Table | Champs principaux | Remarques |
| :--- | :--- | :--- |
| `intention` | `code` (PK, ex. `FIEVRE`), `categorie` (`INFO_SANTE`, `ALERTE`, `ORIENTATION`, `NAVIGATION`), `numero_menu`, `actif` | Liste fermée |
| `reponse` | `id`, `code_intention`, `langue`, `format` (`WEB`, `SMS`), `texte`, `orientation` (`PHARMACIE`, `MEDECIN`, `URGENCES`, `SERVICE_OFFICIEL`, `AUCUNE`), `version`, `statut` (`BROUILLON`, `VALIDEE`, `RETIREE`), `redige_par`, `valide_par`, `valide_le` | Seules les réponses `VALIDEE` sont servies ; `format = SMS` ⇒ texte ≤ 160 caractères |
| `expression` | `id`, `code_intention`, `langue`, `motif`, `poids` | Mots-clés et expressions déclenchant une intention |
| `document_connaissance` | `id`, `titre`, `type`, `source`, `version`, `statut`, `valide_par`, `valide_le` | Documentation du portail, fonctionnalités exposées, FAQ et contrats publics ; seuls les documents `VALIDE` sont indexés |
| `chunk_connaissance` | `id`, `document_id`, `contenu`, `langue`, `embedding`, `metadata` | Fragments vectorisés dans PostgreSQL/pgvector ; les métadonnées indiquent la page, la fonctionnalité et la version |
| `garde_fou` | `id`, `type` (`URGENCE`, `HORS_PERIMETRE`, `TRAITEMENT`), `langue`, `motif` | Évalués **avant** les intentions |
| `modele_alerte` | `type_alerte`, `conseil_code`, `langue`, `format`, `texte` (avec `{medicament}`, `{province}`) | Validés à l'avance : une alerte reçue est publiée dans les 4 langues sans traduction automatique |
| `alerte_publique` | `alerte_id` (PK, id Sentinel), `type` (`RUPTURE`, `HAUSSE_INHABITUELLE`, `TENSION_FOURNISSEUR`), `niveau`, `code_region`, `code_province` (vide pour une alerte régionale), `province_noms` (JSON par langue : nom de la province, ou de la région pour une alerte régionale), `medicament_dci`, `conseil_code`, `resume_fr`, `periode_debut`, `statut` (`ACTIVE`, `LEVEE`), `recue_le`, `levee_le` | Alimentée uniquement par A2. Un citoyen d'une province voit les alertes de sa province **et** les alertes régionales de sa région. Aucun nom de fournisseur |
| `service_plateforme` | `code` (PK), `groupe`, `libelles` (JSON par langue), `route`, `numero_menu`, `actif` | Inscrits par les autres groupes |
| `compteur_usage` | `date`, `langue`, `canal`, `code_intention`, `type_reponse`, `nombre` | Seule trace des conversations : aucun texte, aucun numéro |
| `journal_audit` | `id`, `horodatage`, `acteur`, `role`, `action`, `ressource`, `ressource_id`, `details` | Validations, retraits, alertes reçues ou levées |

La **session** n'est pas une table : elle est gardée en mémoire (`session_id` aléatoire, langue, canal, consentement, province éventuelle, étape du menu vocal, expiration) et effacée à la fin ou après 15 minutes d'inactivité.

---

## 4. Endpoints

Préfixe : `/api/v1/citizen`.

### 4.1 Parcours citoyen (public, sans compte, débit limité à la gateway)

| Méthode | Chemin | Description | Échange |
| :--- | :--- | :--- | :--- |
| GET | `/langues` | Langues disponibles avec sens d'écriture | — |
| POST | `/sessions` | Ouvrir une session : langue, canal, consentement ; renvoie l'accueil et le menu | — |
| PATCH | `/sessions/{id}` | Changer de langue ou indiquer la province | — |
| DELETE | `/sessions/{id}` | Terminer la session (effacement immédiat) | — |
| POST | `/sessions/{id}/messages` | Envoyer une question en texte libre ou un choix de menu ; renvoie la réponse et l'orientation | A3 → A4 |
| GET | `/alertes?province=&langue=` | Alertes actives de la province, dans la langue demandée | A4 |
| GET | `/services?langue=` | Services de la plateforme proposés dans le menu | — |

### 4.1.1 Portail centralisé et authentification déléguée à G1

| Méthode | Chemin | Description |
| :--- | :--- | :--- |
| GET | `/portal` | Accueil public centralisé : alertes, pharmacies, langues et assistant |
| GET | `/auth/login` | Redirection vers le fournisseur d'identité de G1 ; le Citizen Layer ne collecte aucun mot de passe |
| GET | `/auth/callback` | Réception du résultat d'authentification et lecture des claims validés |
| GET | `/auth/redirect` | Redirection vers l'espace autorisé selon le rôle actif |
| POST | `/auth/active-role` | Demande de changement de rôle lorsque l'utilisateur possède plusieurs rôles ; le serveur vérifie les rôles émis par G1 |

Le portail ne décide jamais seul qu'un utilisateur est pharmacien, responsable de santé ou administrateur. Il consomme les claims et les routes déclarées par G1, puis laisse le service métier vérifier l'autorisation.

### 4.1.2 Demande publique d'intégration d'une pharmacie privée

La page Pharmacies propose un formulaire public aux pharmaciens. Le formulaire
ne crée ni pharmacie ni compte : il envoie une demande au Citizen Layer, qui la
valide, la conserve et la transmet ensuite à Sentinel côté serveur. La décision
finale est prise par l'administration Sentinel.

| Méthode | Chemin | Description |
| :--- | :--- | :--- |
| GET | `/pharmacy-integration-requests/referentials` | Régions, provinces et communes affichées dans le formulaire |
| POST | `/pharmacy-integration-requests` | Enregistrer et transmettre une demande privée, idempotente par `externalRequestId` |

Le payload comprend `applicant`, `pharmacy`, `responsiblePharmacist`,
`documents` et `consent: true`. Le Citizen Layer appelle ensuite
`POST /api/v1/sentinel/pharmacy-integration-requests` avec un
`Idempotency-Key`. Le navigateur ne contacte jamais Sentinel ou G1. Voir le
[contrat détaillé](docs/pharmacy-integration-contract.md).

### 4.1.3 Chatbot Groq + RAG

| Méthode | Chemin | Description |
| :--- | :--- | :--- |
| POST | `/assistant/chat` | Question sur le portail ou ses fonctionnalités ; récupération des passages RAG, génération Groq, réponse avec sources et limites |
| GET | `/assistant/sources` | Sources publiques utilisées pour expliquer une fonctionnalité ; jamais de secret ni de prompt interne |

### 4.2 Canaux simulés

| Méthode | Chemin | Description |
| :--- | :--- | :--- |
| POST | `/canaux/sms/entrant` | Simule l'opérateur : reçoit `{texte}` et renvoie le SMS de réponse (≤ 160 caractères). La session SMS est indexée par un jeton temporaire, jamais par le numéro. |
| POST | `/canaux/vocal/entrant` | Simule le serveur vocal : reçoit `{appel_id, touche}` et renvoie l'étape suivante (texte lu + fichier audio préenregistré). |

### 4.3 Échanges avec Pharmacy Sentinel (client technique `SERVICE_SENTINEL`)

| Méthode | Chemin | Description | Échange |
| :--- | :--- | :--- | :--- |
| POST | `/alertes` | Recevoir une alerte **validée**. Idempotent sur `alerte_id` : 201 à la création, 200 si déjà reçue. Refuse (422) toute alerte sans `validation.decision = VALIDEE`. | A2 |
| POST | `/alertes/{alerte_id}/levee` | Passer une alerte en `LEVEE` ; elle n'est plus proposée aux citoyens | A2 (fin) |

### 4.4 Back-office des contenus

| Méthode | Chemin | Rôle | Description |
| :--- | :--- | :--- | :--- |
| GET | `/admin/reponses?langue=&intention=&statut=` | `REDACTEUR_CONTENU`, `MEDECIN` | Lister les réponses |
| POST | `/admin/reponses` | `REDACTEUR_CONTENU` | Créer ou traduire une réponse (`BROUILLON`) |
| POST | `/admin/reponses/{id}/validation` | `MEDECIN` | Valider (`VALIDEE`, nouvelle version) ou renvoyer en brouillon avec commentaire |
| POST | `/admin/reponses/{id}/retrait` | `MEDECIN` | Retirer une réponse |
| GET / POST | `/admin/expressions`, `/admin/garde-fous`, `/admin/modeles-alerte` | `REDACTEUR_CONTENU` (écriture), `MEDECIN` (validation des modèles) | Maintenir le moteur |
| POST | `/services` | `ADMIN_SENTINEL` ou client technique d'un groupe | Inscrire le service d'un autre groupe dans le menu |
| GET | `/statistiques?du=&au=` | `ADMIN_SENTINEL`, `RESPONSABLE_SANTE` | Compteurs anonymes (questions par intention, langue, canal ; orientations vers les urgences) |

### 4.5 Technique

`GET /health`, `GET /metrics`, `GET /docs`, `GET /ui` (chat citoyen, simulateur SMS « téléphone à touches », simulateur vocal).

---

## 5. Moteur de dialogue

Le traitement d'un message suit toujours le même ordre. Les garde-fous passent **avant** la recherche d'intention, pour qu'aucune question dangereuse ne reçoive une réponse ordinaire.

```mermaid
flowchart TD
  A[Message reçu] --> B{Consentement donné ?}
  B -- non --> M[Mode restreint : menu seulement<br/>alertes, urgences, pharmacies]
  B -- oui --> C[Normaliser le texte]
  C --> D{Garde-fou URGENCE ?}
  D -- oui --> U[Orientation URGENCES<br/>141 SAMU, 150 Protection civile]
  D -- non --> E{Garde-fou HORS_PERIMETRE ?<br/>diagnostic, dose, prescription}
  E -- oui --> H[Réponse standard : consultez un médecin]
  E -- non --> F{Question sur une fonctionnalité du portail ?}
  F -- oui --> RAG[Récupérer les passages approuvés<br/>dans le RAG]
  RAG --> G[Groq formule une réponse limitée au contexte]
  F -- non --> I{Intention métier reconnue ?<br/>score ≥ seuil ou n° de menu}
  I -- non --> N[Je n'ai pas compris + menu<br/>+ orientation pharmacien]
  I -- oui --> G2[Réponse VALIDEE ou donnée métier autorisée]
  G --> T{Garde-fou TRAITEMENT ?}
  G2 --> T
  T -- oui --> R[Ajouter : ne jamais arrêter un traitement sans avis médical]
  T -- non --> S[Réponse + orientation]
  R --> S
```

**Consentement.** À l'ouverture de session, le citoyen accepte les conditions d'usage : information générale seulement, pas de diagnostic, rien n'est conservé. S'il refuse, aucune question libre n'est analysée ; il garde l'accès au menu (alertes de sa province, numéros d'urgence, pharmacies). Le consentement n'est valable que pour la session.

**Normalisation.** Minuscules ; suppression des accents latins ; unification des variantes arabes (أ إ آ → ا, ة → ه, ى → ي, suppression du tatweel et des voyelles brèves) ; en darija latine, conservation des chiffres-lettres (`3`, `7`, `9`) ; suppression de la ponctuation.

**RAG.** Le retriever ne consulte que les documents `VALIDE` associés au portail, aux fonctionnalités effectivement disponibles, aux contrats publics et aux contenus approuvés. Le prompt Groq interdit d'inventer une fonctionnalité, un endpoint, une pharmacie, une alerte ou une information médicale. La réponse reste dans le contexte récupéré et retourne les références utilisées. Si le score de récupération est insuffisant, le chatbot indique qu'il ne dispose pas de l'information et propose la navigation vers une page officielle.

**Intention.** Pour les demandes métier (alertes, pharmacies, services, urgences), le score est la somme des poids des expressions trouvées dans la langue de la session. L'intention retenue est celle de score maximal si ce score atteint le seuil (1,0 par défaut). Un message composé uniquement d'un numéro de menu sélectionne directement l'intention correspondante. Le RAG n'est pas une autorisation : toute donnée privée ou opération sensible reste soumise à l'authentification et aux rôles de G1.

### 5.1 Intentions du MVP

| N° menu | Code | Réponse |
| :--- | :--- | :--- |
| 1 | `ALERTES_REGION` | Alertes actives de la province (modèles d'alerte dans la langue) |
| 2 | `DISPONIBILITE_MEDICAMENT` | Alerte de rupture ou de tension d'approvisionnement de la province ou de la région s'il y en a une, sinon « aucune tension signalée, vérifiez auprès de votre pharmacien » |
| 3 | `PHARMACIES_PROVINCE` | Pharmacies de la province (via Sentinel), avec rappel d'appeler avant de se déplacer |
| 4 | `FIEVRE` | Conseils généraux et seuil de consultation |
| 5 | `GRIPPE_RHUME` | idem |
| 6 | `DIARRHEE_HYDRATATION` | idem |
| 7 | `HYGIENE_PREVENTION` | idem |
| 8 | `SERVICES_PLATEFORME` | Services des autres groupes inscrits |
| 9 | `CHANGER_LANGUE` | Retour au choix de langue |
| 0 | `AIDE` | Menu complet |

### 5.2 Exemples de garde-fous (extraits)

| Type | `fr` | `darija` | Effet |
| :--- | :--- | :--- | :--- |
| `URGENCE` | douleur poitrine, du mal à respirer, perte de connaissance, convulsion | `ما كنقدرش نتنفس`, `ma kan9derch ntneffes`, `sder kayderni` | Orientation immédiate vers les urgences |
| `HORS_PERIMETRE` | est-ce que j'ai, quelle maladie, combien de comprimés, quelle dose, mg | `chhal mn 7ebba`, `wach 3ndi` | « Je ne peux pas répondre à cette question, consultez un médecin. » |
| `TRAITEMENT` | traitement, arrêter, antibiotique | `dwa`, `n7bes dwa` | Ajout du rappel de non-arrêt du traitement |

Les listes complètes sont rédigées puis validées dans les 4 langues avec la même procédure que les réponses.

---

## 6. Exemples

**Ouvrir une session puis poser une question**

```http
POST /api/v1/citizen/sessions
{ "langue": "darija", "canal": "WEB", "consentement": true, "code_province": "P-TETOUAN" }
```

```json
{
  "session_id": "s_7f3a9c21e0",
  "expire_le": "2026-11-28T10:15:00Z",
  "langue": "darija",
  "sens": "rtl",
  "accueil": "مرحبا! أنا مساعد للمعلومات الصحية العامة. ما كنعطيش تشخيص.",
  "menu": [
    { "numero": 1, "libelle": "التنبيهات ف الإقليم ديالك" },
    { "numero": 4, "libelle": "السخانة" }
  ]
}
```

```http
POST /api/v1/citizen/sessions/s_7f3a9c21e0/messages
{ "texte": "3ndi sokhana mn lbare7" }
```

```json
{
  "intention": "FIEVRE",
  "type_reponse": "REPONSE",
  "texte": "…réponse validée en darija…",
  "orientation": { "type": "MEDECIN", "condition": "si la fièvre dure plus de 3 jours" },
  "alertes": [],
  "rappel_traitement": false,
  "source": { "reponse_id": 41, "version": 3 }
}
```

**SMS simulé** (exemple de l'Ishikawa, menu ou mots-clés)

```http
POST /api/v1/citizen/canaux/sms/entrant
{ "texte": "Grippe Tetouan" }
```

```json
{ "reponse_sms": "Alerte grippe a Tetouan. Reposez-vous, buvez beaucoup. Si fievre plus de 3 jours, consultez un medecin. 0=menu", "longueur": 104 }
```

Le payload de l'échange **A2** (réception d'une alerte validée) est décrit dans le contrat JSON.

---

## 7. Configuration

| Variable | Exemple | Rôle |
| :--- | :--- | :--- |
| `DATABASE_URL` | `postgresql+psycopg://citizen:***@postgres-g2:5432/citizen_db` | Base du service |
| `EUREKA_URL` | `http://192.168.1.10:8761/eureka/` | Registre de G1 |
| `KEYCLOAK_JWKS_URL` | `http://<keycloak>/realms/smart-health/protocol/openid-connect/certs` | Vérification des JWT (back-office, A2) |
| `SENTINEL_BASE_URL` | `http://ms-pharmacy-sentinel:8004` | Pharmacies et provinces |
| `SESSION_TTL_MINUTES` | `15` | Durée de vie d'une session |
| `SEUIL_INTENTION` | `1.0` | Score minimal de reconnaissance |
| `GROQ_API_KEY` | `***` | Clé du fournisseur Groq ; jamais commitée dans Git |
| `GROQ_MODEL` | `llama-3.3-70b-versatile` | Modèle Groq utilisé pour la génération contrôlée |
| `RAG_TOP_K` | `5` | Nombre maximal de passages récupérés avant l'appel Groq |
| `RAG_MIN_SCORE` | `0.70` | Score minimal de récupération ; en dessous, réponse « information indisponible » |
| `PGVECTOR_ENABLED` | `true` | Active la recherche vectorielle PostgreSQL du RAG |
| `SERVICE_PORT` | `8005` | Port HTTP |

## 8. Arborescence prévue

```
ms-citizen-multilingual/
├── app/
│   ├── main.py              # FastAPI, routers, /health, /metrics, Eureka
│   ├── config.py
│   ├── securite.py          # JWT pour le back-office et A2
│   ├── sessions/  dialogue/  contenus/  alertes/  rag/
│   ├── canaux/  services/  statistiques/  audit/
│   ├── i18n/                # fr.json, ar.json, darija.json, zgh.json
│   ├── portail/             # accueil, auth G1 et redirection par rôle
│   └── ui/                  # chat citoyen, simulateurs SMS et vocal
├── migrations/
├── seed/                    # réponses, expressions, garde-fous, modèles d'alerte
├── audio/                   # messages vocaux préenregistrés
├── tests/
├── Dockerfile
└── requirements.txt
```
