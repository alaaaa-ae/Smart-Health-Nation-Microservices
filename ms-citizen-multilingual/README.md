# ms-citizen-multilingual

| Information | Valeur |
| :--- | :--- |
| Service Name | `ms-citizen-multilingual` |
| Groupe | G2 — Veille Sanitaire & Citoyens |
| Rôle fonctionnel | Diffusion d'alertes territoriales validées et interfaces citoyennes multilingues (Arabe, Darija, Amazigh, Français) avec gestion du consentement. |
| IP Proxmox | `192.168.1.12` |
| Port | `8005` |
| Route API Gateway | `/api/v1/citizen/**` |

## Stack

- Python 3.12+ / FastAPI / Pydantic Settings / Uvicorn
- PostgreSQL 16 + pgvector (`vector(384)`, similarité cosinus), driver `pg8000`
- React + TypeScript + Vite pour le portail citoyen
- Docker Compose : service applicatif + `citizen-postgres` + frontend

## Démarrage local

```powershell
Copy-Item .env.example .env
py -3.13 -m venv .venv
\.venv\Scripts\python -m pip install -r requirements-dev.txt
\.venv\Scripts\python -m uvicorn app.main:app --reload --port 8005
```

Sans `DATABASE_URL`, le service utilise des stores mémoire : tests et démo
fonctionnent hors ligne. Documentation OpenAPI : `http://localhost:8005/docs`.
Portail frontend Docker : `http://localhost`. En développement Vite, le port
est configurable avec `CITIZEN_FRONTEND_PORT` (80 par défaut). Au démarrage, le log indique le
stockage retenu (`storage: in-memory` ou `storage: PostgreSQL ...`, sans mot de
passe).

## Connexion déléguée à G1

Le bouton « Se connecter » redirige vers le frontend d'authentification G1
(`VITE_G1_PORTAL_URL`). G1 possède le callback OAuth2/PKCE, les tokens, le
refresh, la déconnexion et la redirection vers l'espace correspondant aux rôles.
Le Citizen Layer ne reçoit donc aucun callback et ne stocke aucun token de
connexion.

### Démo sans Groq (mode local)

Aucune clé et aucun appel externe ne sont nécessaires : le provider extractif
local répond à partir des documents indexés. Forcer le mode local, même si un
`.env` contient une clé :

```powershell
$env:AI_PROVIDER = "local-fallback"
$env:GROQ_API_KEY = ""
\.venv\Scripts\python -m uvicorn app.main:app --port 8005
```

```bash
AI_PROVIDER=local-fallback GROQ_API_KEY= \
  .venv/Scripts/python.exe -m uvicorn app.main:app --port 8005
```

Poser par exemple « Comment s'abonner aux alertes ? » : la réponse renvoie
`"provider": "local-fallback"`, `"grounded": true` et des `sources` non vides.
Si Groq est demandé mais répond une erreur (quota HTTP 429, réseau), la requête
bascule sur cette même réponse locale après **un seul** appel Groq, avec un
avertissement dans les logs ; aucun nouvel essai n'est fait pour ce message.

## Démarrage Docker

```powershell
Copy-Item .env.example .env
docker compose up --build
```

`citizen-postgres` applique `db/init.sql` au premier démarrage. Le service y est
raccordé automatiquement via `DATABASE_URL` ; en cas d'échec PostgreSQL, il
retombe sur la mémoire avec un avertissement dans les logs.

### Registre Eureka (api-gateway)

Le service s'enregistre comme `MS-CITIZEN-MULTILINGUAL`, le service ID que la
route `lb://ms-citizen-multilingual` de l'api-gateway attend. Désactivé par
défaut : sans registre, `uvicorn` fonctionne comme avant.

```powershell
$env:EUREKA_ENABLED = "true"
$env:EUREKA_URL = "http://192.168.1.10:8761/eureka/"
$env:EUREKA_INSTANCE_HOSTNAME = "192.168.1.12"   # adresse joignable par la gateway
\.venv\Scripts\python -m uvicorn app.main:app --port 8005
```

L'instance apparaît `UP` au registre en moins de 30 s, puis la gateway résout
`/api/v1/citizen/**`. À l'arrêt, l'instance est retirée du registre.

## Endpoints

| Méthode | Chemin | Rôle |
| :--- | :--- | :--- |
| GET | `/health`, `/ready`, `/info` | Supervision |
| GET | `/api/v1/citizen/pharmacies` | Contrat Pharmacy Sentinel (liste vide tant que l'adaptateur n'est pas branché) |
| GET | `/api/v1/citizen/medications?query=...` | Catalogue public (idem) |
| GET | `/api/v1/citizen/pharmacy-integration-requests/referentials` | Régions, provinces et communes proposées par le formulaire |
| POST | `/api/v1/citizen/pharmacy-integration-requests` | Demande publique d'intégration d'une pharmacie privée (`202`, validation finale par Sentinel) |
| GET | `/api/v1/citizen/alerts` | Alertes validées et publiées uniquement |
| POST | `/api/v1/citizen/subscriptions` | Abonnement consenti : `ACTIVE` immédiat sur SMS et e-mail (canaux web et push hérités encore acceptés côté serveur) |
| DELETE | `/api/v1/citizen/subscriptions/{id}` | Retrait du consentement (`204` / `404`) |
| POST | `/api/v1/citizen/channels/sms` | Envoi SMS **simulé**, numéro validé mais jamais conservé |
| POST | `/api/v1/citizen/channels/notifications` | Notifications **simulées** vers les abonnements de la province |
| POST | `/api/v1/citizen/assistant/chat` | Assistant RAG avec refus et sources citées |
| GET | `/api/v1/citizen/assistant/sources` | Documents indexés (APPROVED_CANDIDATE / VALIDATED_PUBLIC) |

Les canaux sont volontairement simulés (`status = SIMULATED`) : aucun SMS ou
e-mail réel n'est envoyé. Les endpoints pharmacies, médicaments et alertes lisent
l'adaptateur `app/sentinel.py` ; tant que le contrat Pharmacy Sentinel n'est pas
accordé, l'adaptateur nul renvoie une liste vide plutôt que des données inventées.

### Demande d'intégration d'une pharmacie privée

Le formulaire public transmet uniquement au Citizen Layer. Celui-ci valide et
conserve la demande, puis appelle Sentinel côté serveur si
`PHARMACY_SENTINEL_BASE_URL` est configuré. Il ne crée ni officine ni compte
G1 : l'administration de Sentinel doit d'abord examiner et accepter la demande.
Le contrat complet (payload, idempotence, réponse attendue et statuts) se trouve
dans [`docs/pharmacy-integration-contract.md`](docs/pharmacy-integration-contract.md).
Pour activer la transmission, définir `PHARMACY_SENTINEL_BASE_URL` (par exemple
`http://ms-pharmacy-sentinel:8004`) et, si nécessaire,
`PHARMACY_SENTINEL_API_TOKEN` dans `.env`.

## IA et RAG

Chaîne de l'assistant (`app/ai/`) :

1. **Garde-fou** : mots entiers (diagnostic, prescription, posologie, dosage,
   traitement, darija latin `dwa`, `chhal`, `3ilaj`…) → refus multilingue, sans
   appel au modèle. Les expressions du portail qui contiennent un mot médical
   (« traitement des alertes ») sont autorisées.
2. **Petit-talk** : salutations, remerciements et demande de capacités.
3. **Anonymisation** : numéros de téléphone, e-mails et numéros d'identité sont
   remplacés par `[TEL]`, `[EMAIL]`, `[ID]` avant la recherche et avant Groq.
4. **Embedding** de la question (384 dimensions).
5. **Recherche vectorielle** dans les documents `docs/rag/` approuvés
   (`knowledge-manifest.json`), avec `RAG_TOP_K` et `RAG_MIN_SCORE`.
6. **Génération** Groq si `AI_PROVIDER=groq` et `GROQ_API_KEY` sont définis,
   sinon provider extractif local hors ligne.
7. **Sources citées** renvoyées par l'API et affichées dans l'assistant.

Les documents de conception (`status: DESIGN`) sont exclus de l'ingestion. Un
score insuffisant produit un refus explicite plutôt qu'une réponse inventée.

Embeddings :

- `EMBEDDING_PROVIDER=hashing` (défaut) : déterministe, hors ligne, sans
  dépendance ; `RAG_MIN_SCORE=0.15`.
- `EMBEDDING_PROVIDER=fastembed` : modèle multilingue réel
  (`intfloat/multilingual-e5-small`), à installer avec l'extra
  `.[embeddings]` ; remonter alors `RAG_MIN_SCORE` vers `0.70`.

## Tests

```powershell
\.venv\Scripts\python -m pytest -q
```

Les tests couvrent la santé du service, le contrat OpenAPI, les garde-fous,
la recherche avec sources, le refus hors périmètre, le cycle de vie des
abonnements, les canaux simulés et le déterminisme des embeddings.

## Documentation du projet et du RAG

- [Catalogue des endpoints](docs/rag/source-catalog.md)
- [Capacités du portail](docs/rag/site-capabilities.md)
- [Périmètre du chatbot Groq + RAG](docs/rag/chatbot-scope.md)
- [Manifest des sources RAG](docs/rag/knowledge-manifest.json)
