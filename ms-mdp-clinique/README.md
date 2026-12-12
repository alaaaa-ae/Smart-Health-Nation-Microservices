# ms-mdp-clinique

| Information | Valeur |
| :--- | :--- |
| Service Name | `ms-mdp-clinique` |
| Groupe | G4 — Gouvernance IA, Cybersécurité & DPI |
| Rôle fonctionnel | Dossier Médical Partagé / DPI centralisé basé sur l'INS (HL7 FHIR R4 / DICOM) couvrant consultations, prescriptions, biologie et consentement. |
| IP Proxmox | `172.16.1.224` |
| Port | `8012` |
| Route API Gateway | `/fhir/v1/mdp/**` |

Stack : Spring Boot 3.5, Java 21, MongoDB. Façade FHIR R4 sur un modèle interne dénormalisé.

## 1. État d'avancement

| Disponible | Pas encore disponible |
| :--- | :--- |
| `POST /fhir/v1/mdp/Encounter` (rôle `RECEPTIONNISTE`) | Connexion au portail avec G1 sur le déploiement : le client `mdp-portal` est enregistré, l'envoi du code par e-mail et l'essai restent à faire |
| `PATCH /fhir/v1/mdp/Encounter/{id}` (association du médecin, statut et fin), `POST /fhir/v1/mdp/Observation` (médecin associé) | |
| `POST /fhir/v1/mdp/Composition`, `MedicationRequest`, `AllergyIntolerance` (médecin) | |
| Lectures FHIR (`GET`) et `$everything`, filtrées par rôle et par patient | |
| Consentement recherche (`GET` / `PUT /fhir/v1/mdp/patient/{ins}/research-consent`, le patient lui-même) | |
| Dépôt et téléchargement des fichiers attachés (MinIO), `POST DocumentReference` | |
| Matrice de permissions, refus journalisés | |
| `AuditEvent` (écritures, lectures sensibles, accès au dossier) et recherche forensique | |
| Modèle MongoDB et données de démonstration | |
| `/health`, `/metrics`, `/docs` | |
| `GET /fhir/v1/mdp/stats` (supervision, scope `stats.read`) | |
| Dispensations : consommation du Topic C (événement Kafka de G2), rejets sur `<topic>.dlq` | |
| Topic B : dossiers de sortie de G5 (`g5.discharge.finalized`), documents de sortie ajoutés au compte rendu, ordonnance de sortie enregistrée comme prescriptions actives | |
| Alertes vers S3 (`ms-macert-soc`) : accès anormal, accès hors établissement | |
| Portail patient (dossier, fichiers, consentement) avec connexion OIDC via G1 | |
| Topic A : publication du dossier complet (Bundle FHIR, clé = INS) après chaque écriture clinique, dispensation ou sortie d'un patient ayant consenti à la recherche (pas après la création ou la modification d'une consultation) | |

Le découpage par phase est dans [`implementation-plan.md`](implementation-plan.md).

## 2. Démarrage local

Prérequis : Docker avec Compose. Les commandes de ce README se lancent depuis `ms-mdp-clinique/`, dans un shell bash (Git Bash sous Windows).

```bash
MDP_DEV_TOKEN_MINT_ENABLED=true docker compose up -d --build
curl http://localhost:8012/health
```

| Adresse | Contenu |
| :--- | :--- |
| `http://localhost:5174` | Portail patient (voir §3) |
| `http://localhost:8012/docs` | Interface OpenAPI (spécification : `/docs/openapi.json`) |
| `http://localhost:8012/metrics` | Métriques Prometheus |
| `http://localhost:8761` | Eureka local |
| `http://localhost:8081` | Mongo Express (`admin` / `pass`, développement uniquement) |
| `http://localhost:9001` | Console MinIO (`minioadmin` / `minioadmin`, développement uniquement) ; API sur `9000`, bucket `s4-dossiers` |
| `localhost:27017` | MongoDB, base `mdp` |

Arrêt, en conservant les données :

```bash
docker compose down
```

La pile locale ne contient ni `ms-identite-ins`, ni la gateway. Elle a son propre broker Kafka (`apache/kafka:4.4.0`, comme le compose racine, un seul nœud KRaft) ; `kafka-init` y crée le Topic A (`g4.dossier.research-consented`), le Topic B (`g5.discharge.finalized`), les deux topics du Topic C (`g2.dispensation.private.completed`, `g4.dispensation.public.completed`) et les topics de rebut (`.dlq`) de B et C, car le broker ne crée pas de topic tout seul.

L'image `minio/minio` n'est plus téléchargeable : la pile utilise la version de Chainguard (`cgr.dev/chainguard/minio`), figée par son empreinte. La signature de l'éditeur n'a pas été vérifiée : à réserver au développement local.

## 3. Authentification

Toutes les routes `/fhir/**` exigent un JWT RS256 (`aud` = `platform-api`), revalidé par le service. En fonctionnement normal, il vient de `ms-identite-ins` (`IDENTITY_ISSUER`, `IDENTITY_JWK_SET_URI`). Testé avec de vrais jetons le 8 décembre 2026 : lecture de `Patient` par un `RECEPTIONNISTE` ; dossier, fichier et consentement par un `PATIENT` ; `/stats` par le client `entrepot-omop`. Le 9 décembre 2026, avec le vrai `ms-macert-soc` (sans la gateway) : un `RECEPTIONNISTE` de `CHU-RAB-01` lit des dossiers, les deux alertes sont acceptées (`202`) et l'enquête de S3 lit notre journal d'audit.

### Jeton de développement

Avec `MDP_DEV_TOKEN_MINT_ENABLED=true` (profil `dev` uniquement), `POST /dev/mint-token` signe un jeton local valable 15 minutes. Champs : `uid`, `roles`, et selon le rôle `inpe` (médecin), `ins` (patient), `etablissement_actif` pour un utilisateur ; `scopes` ou `sub` (seul) pour un client machine.

> ⚠️ Le point d'accès délivre n'importe quel rôle à n'importe qui. Tant qu'il est actif, les jetons de `ms-identite-ins` sont refusés. Ne jamais l'activer hors d'un poste de développement.

### Rôles

La matrice utilise les valeurs de la claim `roles` telles que G1 les émet : `RECEPTIONNISTE`, `MEDECIN`, `PHARMACIEN`, `PATIENT`, `ANALYSTE_CERT`. La matrice complète est dans [`DPI_Reference.md`](DPI_Reference.md) §4.3 ; son application aux lectures est détaillée dans [`conventions.md`](conventions.md) §3.

| Lecteur | Peut lire |
| :--- | :--- |
| `MEDECIN` | Tout le dossier d'un patient qu'il suit (une consultation non annulée à son `inpe`) |
| `RECEPTIONNISTE` | `Patient` et `Encounter` |
| `PATIENT` | Son propre dossier (claim `ins`, émise par `ms-identite-ins`) |
| `PHARMACIEN` | `MedicationRequest?status=active`, `AllergyIntolerance`, `Patient` réduit |
| `ANALYSTE_CERT` ou service `ms-macert-soc` | `AuditEvent` uniquement |

### Connexion au portail patient

Le portail ([`portal/`](portal/)) a deux modes, choisis à la construction (variables Vite) :

| Mode | Quand | Connexion |
| :--- | :--- | :--- |
| OIDC (réel) | `VITE_OIDC_AUTHORITY` renseignée | Le visiteur est envoyé sur la page de G1 (CIN + code), revient sur `/auth/callback` ; jeton renouvelé automatiquement, bouton « Déconnexion » |
| Développement | `VITE_OIDC_AUTHORITY` absente | `http://localhost:5174/consent?token=<jeton PATIENT>` (jeton de développement ci-dessus) |

| Variable | Valeur par défaut |
| :--- | :--- |
| `VITE_OIDC_AUTHORITY` | aucune (OIDC désactivé) ; l'adresse de la gateway, `http://localhost:8080` en local |
| `VITE_OIDC_CLIENT_ID` | `mdp-portal` |
| `VITE_OIDC_SCOPE` | `openid profile` |

G1 a enregistré `mdp-portal` comme client public (PKCE) le 10 décembre 2026, pour `http://localhost:5174` et `http://172.16.1.224:5174` : ouvrir le portail à l'une de ces adresses exactes (pas `127.0.0.1`). Pour une autre adresse, G1 doit l'ajouter, suivie de `/auth/callback` (retour) et de `/` (après déconnexion), et l'autoriser en CORS sur la gateway.

Le conteneur `mdp-portal` du `docker-compose.yml` reçoit ces trois variables **à la construction de l'image** (depuis l'environnement ou `.env`). Vides par défaut : il reste en mode développement. Pour l'activer, puis reconstruire à chaque changement :

```bash
VITE_OIDC_AUTHORITY=http://localhost:8080 docker compose up -d --build mdp-portal
```

Sans Docker, depuis `portal/` :

```bash
npm install
VITE_OIDC_AUTHORITY=http://localhost:8080 npm run dev
```

## 4. Exemple : créer une consultation

```bash
TOKEN=$(curl -s -X POST http://localhost:8012/dev/mint-token \
  -H 'content-type: application/json' \
  -d '{"uid":"42","roles":["RECEPTIONNISTE"]}' \
  | sed -E 's/.*"access_token":"([^"]+)".*/\1/')

curl -i -X POST http://localhost:8012/fhir/v1/mdp/Encounter \
  -H "authorization: Bearer $TOKEN" \
  -H 'content-type: application/fhir+json' \
  -d '{
        "resourceType": "Encounter",
        "status": "arrived",
        "class": { "code": "AMB" },
        "subject": { "reference": "Patient/pat-001" },
        "period": { "start": "2026-12-04T10:00:00+01:00" },
        "serviceProvider": { "reference": "Organization/CHU-RAB-01" }
      }'
```

| Cas | Réponse | `AuditEvent` |
| :--- | :--- | :--- |
| Rôle `RECEPTIONNISTE` | `201`, en-tête `Location` | `outcome=0` |
| Autre rôle | `403 FORBIDDEN` | `outcome=4` |
| Patient inconnu | `404 RESOURCE_NOT_FOUND` | `outcome=4` |
| Établissement inconnu | `400 MALFORMED_REQUEST` | aucun |
| Jeton absent ou invalide | `401 UNAUTHENTICATED` | aucun |

Les erreurs suivent le format commun de la plateforme (`status`, `error`, `code`, `message`, `path`, `timestamp`, `correlation_id`, `details`). L'en-tête `X-Correlation-ID` est repris s'il est fourni, généré sinon.

### Mettre à jour une consultation (`PATCH`)

Une requête porte une seule intention. G5 transmet la requête ; les droits sont ceux du jeton de l'utilisateur.

| Intention | Rôle | Corps |
| :--- | :--- | :--- |
| Associer le médecin | `RECEPTIONNISTE` | `participant` |
| Changer `status` et/ou `period.end` | `MEDECIN`, uniquement le médecin associé (claim `inpe`) | `status`, `period.end` |

En reprenant `TOKEN` (réception) de l'exemple ci-dessus, avec l'identifiant reçu à la création (`cons-043` sur une base neuve) :

```bash
curl -i -X PATCH http://localhost:8012/fhir/v1/mdp/Encounter/cons-043 \
  -H "authorization: Bearer $TOKEN" -H 'content-type: application/fhir+json' \
  -d '{"resourceType":"Encounter","participant":[{"individual":{"reference":"Practitioner/INPE000000042","nom":"Benali","prenom":"Nadia"}}]}'

DOCTOR=$(curl -s -X POST http://localhost:8012/dev/mint-token \
  -H 'content-type: application/json' \
  -d '{"uid":"9","roles":["MEDECIN"],"inpe":"INPE000000042"}' \
  | sed -E 's/.*"access_token":"([^"]+)".*/\1/')

curl -i -X PATCH http://localhost:8012/fhir/v1/mdp/Encounter/cons-043 \
  -H "authorization: Bearer $DOCTOR" -H 'content-type: application/fhir+json' \
  -d '{"resourceType":"Encounter","status":"finished","period":{"end":"2026-12-05T11:00:00+01:00"}}'
```

| Cas | Réponse |
| :--- | :--- |
| Changement accepté | `200` |
| Autre rôle, ou médecin non associé | `403 FORBIDDEN` |
| Consultation inconnue | `404 RESOURCE_NOT_FOUND` |
| Correction de `period.end` d'une consultation `finished`, par son médecin | `200` |
| Tout autre changement d'une consultation `finished`, ou tout changement d'une `cancelled` | `409 DATA_CONFLICT` |
| Corps invalide ou champ non modifiable | `400 MALFORMED_REQUEST` |

`period.end` ne peut pas précéder le début de la consultation.

### Ajouter une observation (`POST`)

Réservé au médecin associé à la consultation. Avec `DOCTOR` et `cons-043` de l'exemple précédent (une consultation `finished` accepte encore un résultat tardif) :

```bash
curl -i -X POST http://localhost:8012/fhir/v1/mdp/Observation \
  -H "authorization: Bearer $DOCTOR" -H 'content-type: application/fhir+json' \
  -d '{
        "resourceType": "Observation",
        "category": [ { "coding": [ { "code": "vital-signs" } ] } ],
        "code": { "coding": [ { "code": "8867-4", "display": "Heart rate" } ] },
        "subject": { "reference": "Patient/pat-001" },
        "encounter": { "reference": "Encounter/cons-043" },
        "effectiveDateTime": "2026-12-05T10:05:00+01:00",
        "valueQuantity": { "value": 72, "unit": "/min" }
      }'
```

| Cas | Réponse |
| :--- | :--- |
| Médecin associé, consultation non annulée | `201`, en-tête `Location` (`obs-cons043-01`) |
| Autre rôle, ou médecin non associé | `403 FORBIDDEN` |
| Consultation inconnue | `404 RESOURCE_NOT_FOUND` |
| Consultation `cancelled` | `409 DATA_CONFLICT` |
| Corps invalide, ou `subject` d'un autre patient | `400 MALFORMED_REQUEST` |

Une observation n'est ni modifiée ni supprimée : une correction est une nouvelle observation. Le médecin de la consultation de démonstration `cons-042` est écrit `INPE-000001` dans le fichier de démonstration et chargé en base sous la forme `INPE000000001` : un jeton portant cet `inpe` peut y écrire.

### Compte rendu, prescription et allergie (`POST`)

Avec `DOCTOR` et `cons-043` des exemples précédents :

```bash
curl -i -X POST http://localhost:8012/fhir/v1/mdp/Composition \
  -H "authorization: Bearer $DOCTOR" -H 'content-type: application/fhir+json' \
  -d '{
        "resourceType": "Composition", "status": "final",
        "type": { "coding": [ { "system": "http://loinc.org", "code": "11488-4" } ] },
        "subject": { "reference": "Patient/pat-001" },
        "encounter": { "reference": "Encounter/cons-043" },
        "author": [ { "reference": "Practitioner/INPE000000042", "display": "Nadia Benali" } ],
        "title": "Compte rendu de consultation",
        "section": [ { "title": "Conclusion", "text": { "status": "generated", "div": "Tension stable." } } ]
      }'

# Corps lu sur l'entrée standard : sous Git Bash (Windows), des accents passés à -d arrivent mal encodés.
curl -i -X POST http://localhost:8012/fhir/v1/mdp/MedicationRequest \
  -H "authorization: Bearer $DOCTOR" -H 'content-type: application/fhir+json' \
  --data-binary @- <<'JSON'
{
  "resourceType": "MedicationRequest", "status": "active", "intent": "order",
  "medicationCodeableConcept": { "text": "Amlodipine 5 mg",
    "coding": [ { "system": "http://www.whocc.no/atc", "code": "C08CA01" } ] },
  "subject": { "reference": "Patient/pat-001" },
  "encounter": { "reference": "Encounter/cons-043" },
  "dosageInstruction": [ { "text": "1 comprimé par jour" } ],
  "dispenseRequest": { "validityPeriod": { "start": "2026-12-05", "end": "2027-03-05" },
    "numberOfRepeatsAllowed": 2, "quantity": { "value": 30, "unit": "comprimé" },
    "expectedSupplyDuration": { "value": 30, "unit": "jours" } }
}
JSON

curl -i -X POST http://localhost:8012/fhir/v1/mdp/AllergyIntolerance \
  -H "authorization: Bearer $DOCTOR" -H 'content-type: application/fhir+json' \
  -d '{
        "resourceType": "AllergyIntolerance",
        "clinicalStatus": { "coding": [ { "code": "active" } ] },
        "type": "allergy", "criticality": "high",
        "code": { "text": "Aspirine" },
        "patient": { "reference": "Patient/pat-001" },
        "reaction": [ { "manifestation": [ { "text": "Urticaire" } ], "severity": "moderate" } ]
      }'

# Relecture
curl -s "http://localhost:8012/fhir/v1/mdp/Composition?patient=pat-001" -H "authorization: Bearer $DOCTOR"
curl -s "http://localhost:8012/fhir/v1/mdp/MedicationRequest?patient=pat-001" -H "authorization: Bearer $DOCTOR"
curl -s "http://localhost:8012/fhir/v1/mdp/AllergyIntolerance?patient=pat-001" -H "authorization: Bearer $DOCTOR"
```

| Cas | Réponse |
| :--- | :--- |
| Écriture acceptée | `201`, en-tête `Location` (`comp-cons043`, `pres-109`, `all-pat001-02` sur une base neuve) |
| Autre rôle, médecin non associé, ou aucun suivi du patient (allergie) | `403 FORBIDDEN` |
| Second compte rendu sans `status=amended`, ou consultation `cancelled` | `409 DATA_CONFLICT` |
| Corps invalide | `400 MALFORMED_REQUEST` |

Un compte rendu `amended` remplace le précédent, qui reste conservé dans `compte_rendu_history`. Une prescription n'est pas modifiée.

### Lectures, journal d'audit et fichiers

Après les exemples précédents (`cons-043` est associée au médecin `INPE000000042`). Les jetons expirent au bout de 15 minutes.

```bash
mint() {
  curl -s -X POST http://localhost:8012/dev/mint-token -H 'content-type: application/json' -d "$1" \
    | sed -E 's/.*"access_token":"([^"]+)".*/\1/'
}
DOCTOR=$(mint '{"uid":"9","roles":["MEDECIN"],"inpe":"INPE000000042","etablissement_actif":"CHU-RAB-01"}')
AUTRE=$(mint '{"uid":"10","roles":["MEDECIN"],"inpe":"INPE000000099"}')
PATIENT=$(mint '{"uid":"7","roles":["PATIENT"],"ins":"INS-0000000001"}')
PHARMACIEN=$(mint '{"uid":"8","roles":["PHARMACIEN"]}')
CERT=$(mint '{"sub":"ms-macert-soc"}')
BASE=http://localhost:8012/fhir/v1/mdp

curl -i "$BASE/Patient/pat-001/\$everything" -H "authorization: Bearer $DOCTOR"          # 200
curl -i "$BASE/Patient/pat-001/\$everything" -H "authorization: Bearer $AUTRE"           # 403, patient non suivi
curl -i "$BASE/Patient/pat-001/\$everything" -H "authorization: Bearer $PATIENT"         # 200, son dossier
curl -i "$BASE/MedicationRequest?patient=INS-0000000001&status=active" -H "authorization: Bearer $PHARMACIEN"  # 200
curl -i "$BASE/Patient/pat-001" -H "authorization: Bearer $PHARMACIEN"                   # 200, sans CIN ni adresse
curl -i "$BASE/Observation?patient=pat-001" -H "authorization: Bearer $PHARMACIEN"       # 403

# Journal d'un compte (uid), sur une période : les deux sont obligatoires.
curl -s "$BASE/AuditEvent?agent=9&date=ge2026-01-01&date=le2030-12-31" -H "authorization: Bearer $CERT"
```

Le médecin associé à la consultation envoie un fichier (`pdf`, `dicom`, `jpeg` ou `png`), puis le rattache au dossier avec un `DocumentReference` : sans lui, le fichier n'en fait pas partie.

```bash
printf '%%PDF-1.4\nCompte rendu de demonstration\n' > compte-rendu.pdf

curl -i -X POST $BASE/files -H "authorization: Bearer $DOCTOR" \
  -F "file=@compte-rendu.pdf;type=application/pdf" -F patient=pat-001 -F encounter=cons-043   # 201

curl -i -X POST $BASE/DocumentReference \
  -H "authorization: Bearer $DOCTOR" -H 'content-type: application/fhir+json' \
  -d '{"resourceType":"DocumentReference","status":"current",
       "type":{"coding":[{"code":"other"}]},"subject":{"reference":"Patient/pat-001"},
       "description":"Compte rendu",
       "content":[{"attachment":{"contentType":"application/pdf",
         "url":"/fhir/v1/mdp/files/patient-pat-001/consult-cons-043/compte-rendu.pdf"}}],
       "context":{"encounter":[{"reference":"Encounter/cons-043"}]}}'                        # 201

curl -i $BASE/files/patient-pat-001/consult-cons-043/compte-rendu.pdf -H "authorization: Bearer $PATIENT"   # 200
```

Le fichier que référence la consultation de démonstration `cons-042` n'est pas dans le bucket. Pour le télécharger, le placer à la main :

```bash
echo "Bilan de démonstration" | docker exec -i mdp-minio sh -c \
  'mc alias set s4 http://localhost:9000 minioadmin minioadmin >/dev/null && mc pipe s4/s4-dossiers/patient-001/consult-042/bilan-sanguin.pdf'

curl -i $BASE/files/patient-001/consult-042/bilan-sanguin.pdf -H "authorization: Bearer $PATIENT"     # 200
curl -i $BASE/files/patient-001/consult-042/bilan-sanguin.pdf -H "authorization: Bearer $PHARMACIEN"  # 403
```

### Consentement à la recherche (`GET` / `PUT /fhir/v1/mdp/patient/{ins}/research-consent`)

Réservé au rôle `PATIENT`, sur son propre dossier (claim `ins` égale à `{ins}`). La lecture et la modification sont journalisées ; la modification ne publie rien sur le Topic A par elle-même.

```bash
TOKEN=$(curl -s -X POST http://localhost:8012/dev/mint-token \
  -H 'content-type: application/json' -d '{"uid":"7","roles":["PATIENT"],"ins":"INS-0000000001"}' | sed 's/.*"access_token":"\([^"]*\)".*/\1/')
curl -i -X PUT http://localhost:8012/fhir/v1/mdp/patient/INS-0000000001/research-consent \
  -H "authorization: Bearer $TOKEN" -H 'content-type: application/json' -d '{"granted":false}'
curl -i http://localhost:8012/fhir/v1/mdp/patient/INS-0000000001/research-consent \
  -H "authorization: Bearer $TOKEN"          # valeur enregistrée, même corps que la réponse du PUT
```

### Supervision (`GET /fhir/v1/mdp/stats`)

Appelé par le Health Data Hub (`ms-entrepot-omop`). Réservé au scope de service `stats.read` : un rôle utilisateur ne suffit pas. G1 l'a donné à son client `entrepot-omop` (testé le 8 décembre 2026). En local, l'exemple ci-dessous utilise un jeton de développement.

```bash
TOKEN=$(curl -s -X POST http://localhost:8012/dev/mint-token \
  -H 'content-type: application/json' \
  -d '{"scopes":["stats.read"]}' \
  | sed -E 's/.*"access_token":"([^"]+)".*/\1/')

curl -i http://localhost:8012/fhir/v1/mdp/stats -H "authorization: Bearer $TOKEN"
```

Réponse `200` avec le scope, `403` sans le scope, `401` sans jeton. Le corps ne contient que des compteurs (consultations, documents attachés, écritures refusées ; les lectures refusées ne sont pas comptées) ; exemple dans [`doc/payloads/stats.json`](doc/payloads/stats.json).

## 5. Données

Collections : `patients`, `consultations`, `audit_events`, plus trois collections techniques : `counters` (numérotation), `topic_b_events` (sorties de G5 déjà appliquées) et `macert_alerts` (alertes à envoyer à S3).

Au démarrage en profil `dev`, la patiente de démonstration Salma Alaoui (`pat-001`) et sa consultation `cons-042` sont insérées. Les documents existants ne sont pas écrasés.

Trois patients de test communs à la classe (`seed/mysql/01-identite-ins-demo.sql`) sont aussi insérés, avec leur identité seule : sans consultation, allergie, numéro de bénéficiaire AMO ni date d'ouverture des droits.

| `id` | INS | Patient |
|---|---|---|
| `pat-ins-88492014` | `INS-MA-2026-88492014` | Alami Youssef |
| `pat-ins-66310982` | `INS-MA-2026-66310982` | Tazi Karim |
| `pat-ins-55901122` | `INS-MA-2026-55901122` | Mansouri Nadia |

La quatrième, Benali Salma (`INS-MA-2026-77120345`), n'est pas dans le seed : les scripts `verify/` et `demo/` la créent (`pat-900`).

La couverture AMO (`Patient.insurance`) appartient à S4 : elle n'est pas lue depuis `ms-identite-ins`, et tout dossier patient doit la contenir.

```bash
# Consulter le journal d'audit
docker exec mdp-mongo mongosh mdp --quiet --eval 'db.audit_events.find()'

# Réinitialiser la base (supprime toutes les données locales)
docker compose down -v
```

## 6. Tests

Les tests d'intégration démarrent un MongoDB avec Testcontainers : Docker doit tourner.

Avec un JDK 21 installé :

```bash
./mvnw verify        # Windows : mvnw.cmd verify
```

Sans JDK, dans un conteneur (Docker Desktop) :

```bash
MSYS_NO_PATHCONV=1 docker run --rm \
  -v "$(pwd):/app" -w /app \
  -v mdp-m2:/root/.m2 \
  -v /var/run/docker.sock:/var/run/docker.sock \
  -e TESTCONTAINERS_HOST_OVERRIDE=host.docker.internal \
  maven:3.9-eclipse-temurin-21 mvn -B verify
```

## 7. Configuration

La liste des variables d'environnement, avec leurs valeurs par défaut, est dans [`conventions.md`](conventions.md) §12. [`.env.example`](.env.example) peut être copié en `.env`.

## 8. Documentation

| Fichier | Contenu |
| :--- | :--- |
| [`DPI_Reference.md`](DPI_Reference.md) | Modèle de données, API FHIR, matrice de permissions |
| [`conventions.md`](conventions.md) | Règles internes (Mongo, sécurité, HTTP, Kafka, configuration) |
| [`implementation-plan.md`](implementation-plan.md) | Phases et répartition du travail |
| [`topic-a-fhir-bundle.md`](topic-a-fhir-bundle.md) | Contenu des messages du Topic A (pour Groupe A) |
| [`scenarios.md`](scenarios.md) | Scénarios de bout en bout |
| [`USI_Project_Truth.md`](USI_Project_Truth.md) | Décisions inter-groupes |
| [`BACKLOG.md`](BACKLOG.md) | État actuel, points ouverts avec les autres groupes |
| [`verify/README.md`](verify/README.md) | Vérifications de bout en bout en local |
| [`demo/README.md`](demo/README.md) | Vidéos de démonstration du groupe G4 : ce qu'elles montrent et comment les relancer (en anglais) |
| [`demo/RUNBOOK.md`](demo/RUNBOOK.md) | Déroulé clic par clic de chaque prise (en anglais) |
