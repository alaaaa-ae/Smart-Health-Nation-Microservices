# G5 – Reproduire la démonstration locale (Scribe, Discharge, Exchange)

Pour : membres des groupes qui veulent tester G5 avec G1 (OIDC) et G4 (FHIR) réels sur leur machine Windows.
Aucun mot de passe, secret OAuth2, clé API ou jeton n'est écrit ici : chacun utilise ses propres valeurs locales.

**Ce qu'un `git clone` ne fournit pas** : `g5.env.local` (à créer depuis `g5.env.example`), les comptes G1, les affectations d'établissement, les séjours et documents G4, l'instance MySQL 3309 et ses schémas, la clé Groq. Les étapes ci-dessous les créent.

## 1. Prérequis

- Windows 10/11, PowerShell 5.1, Git.
- Docker Desktop (moteur démarré).
- JDK 21 (les `mvnw.cmd` téléchargent Maven).
- Node.js 22 (construction de l'interface Scribe intégrée au portail).
- Une clé Groq personnelle pour la génération IA de Scribe (facultatif : sans clé, Scribe reste en mode `mock`).
- Edge ou Chrome (fenêtres InPrivate/navigation privée pour changer d'utilisateur G1).

## 2. Ports

| Service | Port |
|---|---|
| G1 ms-identite-ins | 8001 (MySQL G1 : 3307) |
| Eureka service-registry | 8761 |
| Gateway G1 (admin-ui seulement) | 8080, ou 8090 si 8080 est occupé (ex. Oracle XE) |
| G1 admin-ui | 5178 |
| G4 ms-mdp-clinique | 8012 (Mongo 27017, MinIO 9000/9001, Kafka hôte 19092) |
| Portail G5 / Exchange | 8013 (MySQL Exchange : 3308) |
| Hospital Discharge | 8014 (MySQL Discharge/Scribe : 3309) |
| AI Medical Scribe | 8015 |
| Mailpit (e-mails de consentement) | 8025 (SMTP 1025) |

Vérifier qu'ils sont libres : `Get-NetTCPConnection -State Listen | ? LocalPort -In 8001,8012,8013,8014,8015,8025,8761,19092`.

## 3. Démarrage, dans l'ordre (un terminal PowerShell par service Java)

Depuis la racine du dépôt cloné.

**3.1 Eureka**
```powershell
cd service-registry; .\mvnw.cmd spring-boot:run
```

**3.2 G1** (MySQL puis service, profil `dev`)
```powershell
cd ms-identite-ins
$env:MYSQL_HOST_PORT = "3307"; docker compose up -d mysql
.\mvnw.cmd '-Dmaven.test.skip=true' spring-boot:run '-Dspring-boot.run.profiles=dev'
```
En dev, sans SMTP, les codes à usage unique (OTP) s'affichent dans ce terminal (`[DEV] One-time password for …`).

**3.3 G4 + Kafka + Mongo + MinIO** (G4 consomme `g5.discharge.finalized`)
```powershell
cd ms-mdp-clinique
$env:IDENTITY_ISSUER = "http://localhost:8001"
$env:IDENTITY_JWK_SET_URI = "http://host.docker.internal:8001/oauth2/jwks"
$env:EUREKA_CLIENT_SERVICE_URL_DEFAULTZONE = "http://host.docker.internal:8761/eureka/"
docker compose up -d --build
```
Si Eureka tourne déjà sur l'hôte, ne pas démarrer le `service-registry` du compose (conflit 8761) : utiliser `docker compose up -d --build --no-deps ms-mdp-clinique` après avoir démarré `mongo minio minio-init kafka kafka-init`.
Le dead-letter topic doit exister : `kafka-init` le crée ; sinon :
```powershell
docker exec ms-mdp-clinique-kafka-1 /opt/kafka/bin/kafka-topics.sh --bootstrap-server localhost:9092 --create --if-not-exists --topic g5.discharge.finalized.dlq --partitions 1 --replication-factor 1
```

**3.4 MySQL G5 (Exchange 3308) et Mailpit** : créés par le script du portail (3.7) depuis `ms-health-data-exchange/p1-portal/g5.env.local`
(copier `g5.env.example` en `g5.env.local` et renseigner vos valeurs ; ce fichier est ignoré par Git).

**3.5 MySQL Discharge/Scribe (3309)** : une instance MySQL 8 sur `localhost:3309` avec les bases `discharge_db` et `scribe_db`, et un compte applicatif que vous créez vous-même. Aucune instance n'est fournie par le dépôt pour ce port ; le schéma `scribe_db` est décrit dans `ms-medical-scribe` (à vérifier avec son README).
Schéma Discharge : suivre `ms-hospital-discharge/MYSQL_G4_INTEGRATION.md` (V1 à V5). Le service démarre en `ddl-auto=validate` et ne crée rien.

**3.6 Hospital Discharge** (profil `mysql`, Kafka activé)
```powershell
cd ms-hospital-discharge
$c = Get-Credential -Message "Compte MySQL de discharge_db"
$env:MYSQL_USER = $c.UserName; $env:MYSQL_PASSWORD = $c.GetNetworkCredential().Password
$env:MYSQL_HOST = "localhost"; $env:MYSQL_PORT = "3309"; $env:MYSQL_DB = "discharge_db"
$env:DISCHARGE_KAFKA_ENABLED = "true"; $env:KAFKA_BOOTSTRAP_SERVERS = "localhost:19092"
.\mvnw.cmd '-Dmaven.test.skip=true' spring-boot:run '-Dspring-boot.run.profiles=mysql'
```
G1, G4 (`http://localhost:8012/fhir/v1/mdp`) et Scribe (`http://localhost:8015`) utilisent les valeurs par défaut.
Ne pas fermer ce terminal pendant les tests.

**3.7 AI Medical Scribe** (profil `local`, G1 réel)
```powershell
cd ms-medical-scribe
$c = Get-Credential -Message "Compte MySQL de scribe_db"
$env:SCRIBE_DB_URL = "jdbc:mysql://localhost:3309/scribe_db"
$env:SCRIBE_DB_USER = $c.UserName; $env:SCRIBE_DB_PASSWORD = $c.GetNetworkCredential().Password
$env:SCRIBE_AI_MODE = "groq"          # ou "mock" sans clé
$env:GROQ_API_KEY = Read-Host "Cle Groq"   # ne jamais l'écrire dans un fichier suivi
.\mvnw.cmd '-Dmaven.test.skip=true' spring-boot:run '-Dspring-boot.run.profiles=local'
```

**3.8 Portail G5 / Health Data Exchange** (OIDC + FHIR réels ; construit aussi l'interface Scribe ; démarre MySQL 3308 et Mailpit)
```powershell
cd ms-health-data-exchange\p1-portal
.\run-g5-fhir-local.ps1
```
Sources Exchange par défaut : `CHU-RAB-01,HOP-RAB-02` (modifiable par `G5_FHIR_SOURCE_HOSPITAL_IDS`). Le portail fixe son fuseau JVM à UTC.

## 4. Santé des services

```powershell
curl.exe -s http://localhost:8001/actuator/health
curl.exe -s http://localhost:8012/health
curl.exe -s http://localhost:8014/actuator/health
curl.exe -s -o NUL -w "%{http_code}`n" http://localhost:8013/     # 200
curl.exe -s -o NUL -w "%{http_code}`n" http://localhost:8015/actuator/health
docker exec ms-mdp-clinique-kafka-1 /opt/kafka/bin/kafka-consumer-groups.sh --bootstrap-server localhost:9092 --describe --group ms-mdp-clinique
```
La dernière commande doit montrer `g5.discharge.finalized` assigné au groupe `ms-mdp-clinique`.

## 5. Comptes et données fictives (non transmis par Git : à recréer sur chaque machine)

**5.1 Comptes G1** via l'admin-ui (gateway requis) :
```powershell
cd api-gateway; $env:SERVER_PORT = "8090"; $env:IDENTITY_SERVICE_URI = "http://localhost:8001"; .\mvnw.cmd spring-boot:run
cd admin-ui;    $env:VITE_GATEWAY_URL = "http://localhost:8090"; npm install; npm run dev
```
Ouvrir http://localhost:5178, « Administrateur », compte super-admin de dev (voir `ms-identite-ins/README.md`). Créer, avec des CIN/e-mails fictifs :
- Médecin « Amine » `INPE000000002`, affectation `CHU-RAB-01`.
- Réceptionniste, affectation `CHU-RAB-01`.
- Médecin « Nadia BENALI » `INPE000000004`, affectation `HOP-RAB-02`.
- Réceptionniste, affectation `HOP-RAB-02`.

**5.2 Données G4** : la patiente fictive Salma Alaoui (`INS-0000000001`, `pat-001`) est fournie par le seed G4. Les séjours et le PDF se créent par l'API officielle G4 avec le script G5 (connexion G1 réelle CIN + OTP dans une fenêtre privée ; le script lit le secret du client de dev dans votre `application-dev.yml` local par la variable `G1_DEV_CLIENT_SECRET`) :
```powershell
cd ms-health-data-exchange\p1-portal
$line = Select-String -Path "..\..\ms-identite-ins\src\main\resources\application-dev.yml" -Pattern 'client-secret:\s*\$\{DEV_CLIENT_SECRET:([^}]*)\}'
$env:G1_DEV_CLIENT_SECRET = $line.Matches[0].Groups[1].Value
# Exchange : séjour HOP-RAB-02 (réceptionniste HOP-RAB-02), puis PDF lab_report (Nadia)
powershell -NoProfile -ExecutionPolicy Bypass -File .\demo\prepare-hop-rab-02-exchange.ps1 -Step Encounter -DoctorInpe INPE000000004 -DoctorNom BENALI -DoctorPrenom Nadia
powershell -NoProfile -ExecutionPolicy Bypass -File .\demo\prepare-hop-rab-02-exchange.ps1 -Step Document
# Scribe/Discharge : nouveau séjour CHU-RAB-01 attribué à Amine (réceptionniste CHU-RAB-01)
powershell -NoProfile -ExecutionPolicy Bypass -File .\demo\prepare-hop-rab-02-exchange.ps1 -Step NewStay -StayHospital CHU-RAB-01 -Count 1 -DoctorInpe INPE000000002 -DoctorNom Demo -DoctorPrenom Amine
```
Copier l'URL affichée dans une fenêtre InPrivate **hors VS Code** ; fermer toutes les fenêtres InPrivate entre deux comptes (sinon G1 réutilise la session précédente et le script s'arrête sans rien créer).

## 6. Tester les trois services G5

1. **Scribe** : portail 8013 → connexion Amine (`CHU-RAB-01`) → patiente `INS-0000000001` → nouveau séjour → AI Medical Scribe → confirmer « données fictives » → dictée → génération → valider → rouvrir le rapport validé.
2. **Discharge** : Sorties hospitalières → Préparer une sortie → séjour → compte rendu (Scribe) → ordonnance → consignes → Valider la sortie médicale → déconnexion → réceptionniste `CHU-RAB-01` → Facture → Départ effectif → bloc « Publication du Bundle » = `PUBLISHED`.
   Kafka : `docker exec ms-mdp-clinique-kafka-1 /opt/kafka/bin/kafka-get-offsets.sh --bootstrap-server localhost:9092 --topic g5.discharge.finalized` (le compteur augmente) ; G4 : le séjour passe `finished`.
3. **Exchange** : Amine → Exchange → nouvelle demande : Salma, source `HOP-RAB-02`, `lab_report`, séjour lié **Aucun** → Mailpit http://localhost:8025 → lien de consentement → Accepter (ou Refuser) → retour portail → ouvrir le PDF fictif → journal d'audit.

## 7. Limites connues

- L'autorisation Exchange dure 1 h ; pendant ce temps une nouvelle demande identique est refusée (anti-doublon).
- G4 autorise tout MEDECIN à lire les fichiers : le consentement n'est appliqué que par G5.
- L'allowlist IA de Scribe n'accepte que la patiente fictive Salma à `CHU-RAB-01` avec `INPE000000002`, en profil local et G4 local.
- Le statut `PUBLISHED` signifie l'ACK Kafka ; la clôture G4 se vérifie dans G4.
- Une sortie publiée avant une recréation du broker Kafka n'est pas rejouée automatiquement.
- Non validé : déploiement Docker complet de G5 (validé seulement en processus locaux), MySQL autre que 8.x, plusieurs utilisateurs simultanés, ce guide sur une machine vierge.
