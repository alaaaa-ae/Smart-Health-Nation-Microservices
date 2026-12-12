# Validation locale G5 après le pull — 11 décembre 2026

## Ce qui a été vérifié

Correction : `DischargeFinalBundleService.enqueueFinalBundle` alloue un UUID v4 seulement lorsqu'aucune ligne d'outbox n'existe pour la sortie. Le verrou du workflow et les contraintes uniques de l'outbox restent en place. L'identifiant est enregistré dans `event_id` et dans le JSON, dans la transaction. Le relais réutilise ces valeurs comme clé Kafka, en-tête `event-id` et payload. Un rollback avant persistance peut allouer un autre UUID : aucun événement de cette transaction n'a alors été publié.

Les anciens identifiants `g5-discharge-…-finalized-v1` restent valides et inchangés. Pas de migration : la colonne VARCHAR(100) accepte les UUID de 36 caractères. Ne pas supprimer/recréer l'outbox pour rejouer un événement. Les snapshots et messages déjà persistés restent immuables, y compris leurs anciens titres ; cette correction concerne les nouvelles captures de documents.

Les deux titres corrompus du rapport Discharge sont corrigés. Le chemin Scribe utilisait déjà le bon titre. Jackson conserve les caractères Unicode ; l'attachment est encodé en UTF-8 avant Base64 ; Kafka utilise StringSerializer (UTF-8 par défaut). La table outbox V4 est utf8mb4. Aucun réglage global d'encodage ni changement de schéma.

Tests exécutés : `FinalBundleIdentityTest`, `FinalBundleOutboxRelayTest`, `ScribeDischargeHandoffIntegrationTest` : **7 tests réussis**. Couverture : UUID distincts (y compris même ID SQL après recréation simulée), payload cohérent, backfill idempotent, retry d'un événement historique inchangé, IDs FHIR distincts après réutilisation du numéro SQL, copie Encounter terminée sans mutation de la source, dates invalides et séjour annulé refusés, round-trip des accents avec les vrais serializers Kafka, persistance/relecture H2 du parcours Scribe→sortie. Le lancement de cette seconde série a nécessité un accès au cache Maven hors bac à sable ; les tentatives bloquées ont échoué avant compilation. Aucun test contre un broker ou MySQL réel, aucun appel Groq ni démarrage des services pendant cette intervention.

## G4 : clôture et limites de compatibilité

Le Bundle est une **collection de snapshots**, pas une transaction FHIR. Pour les nouveaux Bundles, `FinalDischargeBundleBuilder` prépare uniquement la copie de l'Encounter sélectionné avec `status=finished` et `period.end=departureConfirmedAt`. Son ID, ses références, son début et ses autres champs restent conservés, ainsi que les autres Encounters. La source G4 n'est pas modifiée. Un séjour annulé, une date de début illisible ou un départ antérieur au début sont refusés. La Composition porte la date de départ confirmé et l'extension `DEPARTURE_CONFIRMED_G5`. Ni cette copie, ni `Composition.status=final`, ni Kafka ACK ne signifient que le séjour officiel est terminé.

Contrat disponible : `ms-mdp-clinique/.../web/EncounterWriteController.java` et `service/EncounterUpdateService.java` autorisent `PATCH /fhir/v1/mdp/Encounter/{id}` avec le **JWT G1 du médecin affecté** :

```json
{"resourceType":"Encounter","status":"finished","period":{"end":"<date effective du départ confirmé>"}}
```

Proposition : après confirmation du départ, faire valider la clôture par ce médecin via cette API, puis relire l'Encounter et enregistrer séparément la confirmation G4. Ne pas enregistrer son JWT dans l'outbox. Une clôture automatique par le consommateur exige un contrat G4 explicite, avec autorisation du service, déduplication et résultat durable corrélé à eventId. Ce n'est pas implémenté ici. `FhirG4DpiReadClient.closeEncounter()` renvoie encore false. Le statut G5 `PUBLISHED` signifie uniquement acquittement du broker.

**Mise à jour (11 décembre 2026, après le pull G4)** : la version G4 actuelle consomme `g5.discharge.finalized` par défaut (`KAFKA_TOPIC_B`) avec l'enveloppe `eventId/bundle` (`TopicBMessage`, `DischargeBundleMapper`), déduplique par `eventId`, applique `status`/`period.end` de l'Encounter et envoie les refus vers `g5.discharge.finalized.dlq`. Le paragraphe historique ci-après décrivait l'ancienne version (`g5.dossier.updated`, contrat `patient` + `consultations`). Ne pas rediriger notre Bundle vers Topic B pour contourner cette différence. Leur consommateur doit traiter eventId comme une chaîne opaque (anciens IDs et UUID), dédupliquer durablement, et confirmer l'intégration métier séparément.

Les nouveaux Bundle, Composition et DocumentReference utilisent désormais un espace UUID aléatoire indépendant du numéro SQL. Les IDs, fullUrl et identifiants métier G5 sont cohérents entre eux et conservés durablement dans `final_bundle_json`, puis dans le payload outbox. Une reprise lit ces JSON sans reconstruire les ressources. Les identifiants/references Patient et Encounter de G4 ne changent pas. `DocumentReference.identifier` est émis comme tableau FHIR ; le consommateur doit accepter cette représentation pour les nouveaux événements. Les historiques ne sont ni reconstruits ni réécrits : leurs anciens identifiants et leur ancien état Encounter restent inchangés lors des replays. Aucune migration nécessaire.

## Démarrage : règles communes

Commandes à exécuter par l'utilisateur, pas exécutées pendant cet audit. Utiliser un terminal distinct pour chaque JVM. Dans **chaque terminal**, commencer par :

```powershell
$repo = (git rev-parse --show-toplevel)
Set-Location $repo
```

Java 21, Docker Desktop et le wrapper Maven sont nécessaires. Les identifiants ci-dessous sont ceux du développement local G1 ; si votre volume a d'autres mots de passe, utiliser ses identifiants existants. Ne pas copier `g5.env.example` par-dessus `g5.env.local`. Ne pas utiliser `down -v`, `volume rm`, `--renew-anon-volumes`, ni le profil Discharge `local` (H2 create-drop).

Inventaire préalable, sans arrêter les processus :

```powershell
docker ps -a --format 'table {{.Names}}\t{{.Status}}\t{{.Ports}}'
docker volume ls
Get-NetTCPConnection -State Listen -ErrorAction SilentlyContinue |
  Where-Object LocalPort -In 8001,8012,8013,8014,8015,8080,8081,8761,3307,3308,19092 |
  Select-Object LocalPort,OwningProcess
```

8761 appartient déjà au conteneur `service-registry` dans l'installation montrée. Le réutiliser. Gateway sera sur **8080** ; 8081 appartient à mongo-express G4. Le script G5 utilise directement G1 **8001**, pas la Gateway.

### Terminal 1 — G1

```powershell
Set-Location "$repo\ms-identite-ins"
$env:MYSQL_HOST_PORT='3307'
docker compose up -d --wait mysql
if ($LASTEXITCODE -ne 0) { throw 'MySQL G1 indisponible' }
$env:SERVER_PORT='8001'
$env:DB_URL='jdbc:mysql://localhost:3307/identity_db?preserveInstants=true&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true'
$env:DB_USERNAME='identity'
$env:DB_PASSWORD='identity'
$env:EUREKA_CLIENT_ENABLED='false'
$env:G1_PORTAL_REDIRECT_URIS='http://localhost:5174/auth/callback,http://localhost:8013/oauth2/callback'
$env:G1_PORTAL_POST_LOGOUT_REDIRECT_URIS='http://localhost:5174/,http://localhost:8013'
.\mvnw.cmd '-Dmaven.test.skip=true' spring-boot:run '-Dspring-boot.run.profiles=dev'
```

Attendre le démarrage 8001 et les migrations Flyway sans erreur. Les OTP dev apparaissent dans ce terminal. Une base G1 existante garde ses comptes/affectations ; le démarrage ne prouve pas leur présence.

### Terminal 2 — Gateway

```powershell
Set-Location "$repo\api-gateway"
docker compose up -d --wait redis
if ($LASTEXITCODE -ne 0) { throw 'Redis indisponible' }
$env:SERVER_PORT='8080'
$env:IDENTITY_SERVICE_URI='http://localhost:8001'
$env:IDENTITY_ISSUER='http://localhost:8001'
$env:IDENTITY_JWK_SET_URI='http://localhost:8001/oauth2/jwks'
$env:REDIS_HOST='localhost'
$env:REDIS_PORT='6379'
$env:EUREKA_CLIENT_ENABLED='false'
.\mvnw.cmd '-Dmaven.test.skip=true' spring-boot:run '-Dspring-boot.run.profiles=dev'
```

Si Redis est protégé, fournir son `REDIS_PASSWORD` existant au processus Gateway également. Ce démarrage valide la route G1 ; les routes métiers `lb://…` nécessitent la découverte et ne sont pas utilisées par les connexions directes du script G5.

### Terminal 3 — G4, MongoDB, MinIO, Kafka

Le Kafka G4 actuel n'expose aucun port hôte. L'overlay temporaire suivant ajoute un listener 19092 pour Discharge lancé sur Windows, conserve `kafka:9092` pour G4 et réutilise les volumes du même projet Compose. Il ne modifie aucun fichier G4.

```powershell
Set-Location "$repo\ms-mdp-clinique"
$g4Overlay = Join-Path $env:TEMP 'g5-g4-kafka-host.yml'
@'
services:
  kafka:
    ports:
      - "127.0.0.1:19092:9094"
    environment:
      KAFKA_LISTENERS: "PLAINTEXT://:9092,CONTROLLER://:9093,HOST://:9094"
      KAFKA_ADVERTISED_LISTENERS: "PLAINTEXT://kafka:9092,HOST://localhost:19092"
      KAFKA_LISTENER_SECURITY_PROTOCOL_MAP: "PLAINTEXT:PLAINTEXT,CONTROLLER:PLAINTEXT,HOST:PLAINTEXT"
'@ | Set-Content -LiteralPath $g4Overlay -Encoding ascii

docker start service-registry
Invoke-RestMethod http://localhost:8761/actuator/health
# Si ce conteneur n'existe pas : démarrer le registre du Compose G4 seulement si 8761 est libre.
# docker compose up -d service-registry

$env:IDENTITY_ISSUER='http://localhost:8001'
$env:IDENTITY_JWK_SET_URI='http://host.docker.internal:8001/oauth2/jwks'
$env:IDENTITY_AUDIENCE='platform-api'
$env:EUREKA_CLIENT_SERVICE_URL_DEFAULTZONE='http://host.docker.internal:8761/eureka/'
$env:MDP_DEV_TOKEN_MINT_ENABLED='false'

docker compose -f docker-compose.yml -f $g4Overlay up -d --wait mongo minio kafka
if ($LASTEXITCODE -ne 0) { throw 'Infrastructure G4 indisponible' }
docker compose -f docker-compose.yml -f $g4Overlay run --rm --no-deps minio-init
if ($LASTEXITCODE -ne 0) { throw 'Initialisation MinIO en echec' }
docker compose -f docker-compose.yml -f $g4Overlay run --rm --no-deps kafka-init
if ($LASTEXITCODE -ne 0) { throw 'Initialisation Kafka en echec' }
docker compose -f docker-compose.yml -f $g4Overlay up -d --no-deps ms-mdp-clinique
docker compose logs --tail 80 ms-mdp-clinique
```

Les images G4 déjà construites sont réutilisées. Si ses sources ont changé, un build unique du service est nécessaire avant `up` : `docker compose build ms-mdp-clinique`. Ne pas lancer le Compose complet : il essaierait de démarrer un deuxième registre 8761. Conserver cet overlay pour les prochains `up` de Kafka.

Le bucket créé par minio-init ne garantit pas la présence des fichiers des dossiers. Vérifier dans http://localhost:9001 que les objets référencés existent, puis tester leur téléchargement autorisé. Ne pas remplacer un PDF manquant par du texte nommé `.pdf`.

### Terminal 4 — MySQL G5 / Mailpit et schémas

```powershell
Set-Location "$repo\ms-health-data-exchange\p1-portal"
$g5 = @('--env-file','g5.env.local','-f','docker-compose.g5-local.yml','-f','docker-compose.g5-fhir-local.yml')
docker compose @g5 up -d --wait mysql mailpit
if ($LASTEXITCODE -ne 0) { throw 'Infrastructure G5 indisponible' }
$g5Mysql = docker compose @g5 ps -q mysql
docker inspect $g5Mysql | ConvertFrom-Json | ForEach-Object { $_.Mounts | Select-Object Name,Destination }
docker compose @g5 exec mysql mysql -uroot -p --default-character-set=utf8mb4 -e 'SHOW DATABASES;'
```

Le mot de passe demandé est celui de `G5_MYSQL_ROOT_PASSWORD` de votre volume. Le Compose actuel monte `g5_exchange_mysql_data` et initialise **seulement Exchange**. L'ancien `g5_mysql_data` peut contenir vos dossiers Scribe/Discharge : il n'est ni supprimé ni transféré par le nouveau Compose. Choisir cette ancienne instance via les variables JDBC si vous voulez reprendre ses dossiers ; ne pas interpréter le nouveau volume vide comme une perte des anciens dossiers.

Sur l'instance choisie, vérifier :

```powershell
docker compose @g5 exec mysql mysql -uroot -p --default-character-set=utf8mb4 -e "SELECT TABLE_SCHEMA,TABLE_NAME,TABLE_COLLATION FROM information_schema.TABLES WHERE TABLE_SCHEMA IN ('exchange_db','scribe_db','discharge_db');"
```

Si `discharge_db` est **absente**, initialisation locale additive (ne pas appliquer à une base partiellement migrée) :

```powershell
$scripts = @(
  'ms-hospital-discharge/sql/001_discharge_official_local.sql',
  'ms-hospital-discharge/sql/migrations/V1__durable_discharge_documents_and_invoices.sql',
  'ms-hospital-discharge/sql/migrations/V4__final_bundle_kafka_outbox.sql',
  'ms-hospital-discharge/sql/migrations/V5__bundle_publication_statuses.sql'
)
foreach ($script in $scripts) {
  docker cp (Join-Path $repo $script) "${g5Mysql}:/tmp/g5-migration.sql"
  if ($LASTEXITCODE -ne 0) { throw 'Copie SQL en echec' }
  docker compose @g5 exec mysql mysql -uroot -p --default-character-set=utf8mb4 -e 'source /tmp/g5-migration.sql'
  if ($LASTEXITCODE -ne 0) { throw "Migration en echec : $script" }
}
docker compose @g5 exec mysql mysql -uroot -p --default-character-set=utf8mb4 -e 'CREATE DATABASE IF NOT EXISTS scribe_db CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;'
```

V2/V3 sont déjà inclus dans ce snapshot initial. Sur une base existante, contrôler `SHOW CREATE TABLE discharge_db.discharge_workflows`, `discharge_steps`, `discharge_final_bundle_outbox` avant toute migration ; V1/V4 ne sont pas rejouables aveuglément. Discharge n'a pas de Flyway : le profil mysql valide le schéma au démarrage. Scribe utilise Flyway et refuse un schéma existant sans historique compatible (ne pas forcer baseline-on-migrate). Exchange possède `sql/upgrade-exchange-consent.sql` pour son ancien schéma ; ne l'appliquer qu'après inspection. Aucun de ces changements SQL n'a été exécuté par cet audit.

### Terminal 5 — Exchange / portail 8013

```powershell
Set-Location "$repo\ms-health-data-exchange\p1-portal"
$env:SERVER_PORT='8013'
$env:SCRIBE_BASE_URL='http://localhost:8015'
$env:DISCHARGE_BASE_URL='http://localhost:8014'
.\run-g5-fhir-local.ps1
```

Le script démarre seulement MySQL/Mailpit, arrête son conteneur portail et lance le portail Maven sur l'hôte. Il configure OIDC G1 direct 8001, FHIR G4 127.0.0.1:8012, MySQL3308 et Mailpit1025. Il ne démarre pas Scribe/Discharge/G1/G4/Kafka. Si un portail Java occupe déjà 8013, arrêter ce terminal avec Ctrl+C avant cette commande.

### Terminal 6 — Scribe 8015 / Groq réel

```powershell
Set-Location $repo
$env:SERVER_PORT='8015'
$env:SCRIBE_AUTH_MODE='g1'
$env:SCRIBE_AI_MODE='real'
$env:SCRIBE_EXCHANGE_ENABLED='true'
$env:HEALTH_DATA_EXCHANGE_URL='http://localhost:8013'
$env:G1_ISSUER_URI='http://localhost:8001'
$env:G1_JWKS_URI='http://localhost:8001/oauth2/jwks'
$env:G1_AUDIENCE='platform-api'
$env:SCRIBE_DB_URL='jdbc:mysql://localhost:3308/scribe_db?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true'
$env:SCRIBE_DB_USER='root'
$secret=Read-Host 'Mot de passe MySQL G5 existant' -AsSecureString
$env:SCRIBE_DB_PASSWORD=[Net.NetworkCredential]::new('', $secret).Password
$secret=Read-Host 'Cle Groq' -AsSecureString
$env:GROQ_API_KEY=[Net.NetworkCredential]::new('', $secret).Password
Remove-Variable secret
.\api-gateway\mvnw.cmd -f ms-medical-scribe/pom.xml '-Dmaven.test.skip=true' spring-boot:run '-Dspring-boot.run.profiles=local'
```

Le profil local Scribe ne force pas de mock ; il permet les essais IA synthétiques. L'allowlist actuelle exige exactement Salma Alaoui, `INS-0000000001`, `cons-043`, `INPE000000002`, `CHU-RAB-01`, source FHIR locale8012. Le fait qu'un autre dossier soit déclaré fictif ne suffit pas. Ne pas désactiver cette protection. Accès réseau Groq, clé valide, modèles autorisés et confirmation de données fictives dans l'UI restent nécessaires.

### Terminal 7 — Discharge 8014 / MySQL / Kafka réel

```powershell
Set-Location "$repo\ms-hospital-discharge"
$env:SERVER_PORT='8014'
$env:DISCHARGE_AUTH_MODE='g1'
$env:DISCHARGE_G4_MODE='fhir'
$env:G4_DPI_BASE_URL='http://localhost:8012/fhir/v1/mdp'
$env:IDENTITY_ISSUER='http://localhost:8001'
$env:IDENTITY_JWK_SET_URI='http://localhost:8001/oauth2/jwks'
$env:JWT_AUDIENCE='platform-api'
$env:DISCHARGE_SCRIBE_ENABLED='true'
$env:SCRIBE_BASE_URL='http://localhost:8015'
$env:MYSQL_URL='jdbc:mysql://localhost:3308/discharge_db?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true'
$env:MYSQL_USER='root'
$secret=Read-Host 'Mot de passe MySQL G5 existant' -AsSecureString
$env:MYSQL_PASSWORD=[Net.NetworkCredential]::new('', $secret).Password
Remove-Variable secret
$env:DISCHARGE_KAFKA_ENABLED='true'
$env:KAFKA_BOOTSTRAP_SERVERS='localhost:19092'
$env:DISCHARGE_FINAL_BUNDLE_TOPIC='g5.discharge.finalized'
$env:EUREKA_CLIENT_ENABLED='false'
.\mvnw.cmd '-Dmaven.test.skip=true' spring-boot:run '-Dspring-boot.run.profiles=mysql'
```

Le broker doit être celui du consommateur G4 convenu. L'overlay ci-dessus ne fournit pas le consommateur manquant. Arrêter au message d'erreur de validation SQL plutôt que basculer sur H2/mock.

## Contrôles et scénario manuel

Dans un terminal libre :

```powershell
Invoke-RestMethod http://localhost:8001/oauth2/jwks
Invoke-RestMethod http://localhost:8080/oauth2/jwks
Invoke-RestMethod http://localhost:8012/health
Invoke-RestMethod http://localhost:8014/actuator/health
Get-NetTCPConnection -State Listen -LocalPort 8013,8015,19092
Start-Process http://localhost:8013
Start-Process http://localhost:8025
```

JWKS attend `keys`, health attend UP. Un port ouvert ne valide pas l'authentification, une migration ni un parcours métier. Vérifier les logs Scribe/Flyway et Discharge/Hibernate. Les comptes G1 et données G4 actuels n'ont pas été consultés pendant cette intervention.

1. G1 : vérifier `/api/v1/auth/me` dans le portail. Médecin INPE000000002 et réceptionniste doivent disposer de CHU-RAB-01 actif. Utiliser vos CIN existants, pas des JWT fabriqués. G4 doit avoir un séjour actif attribué au même INPE, patient INS-0000000001 ; l'allowlist IA attend cons-043. Le seed initial cons-042 terminé avec un autre médecin ne suffit pas.
2. Exchange : demander un document d'un établissement source différent de l'établissement actif du médecin, vérifier le mail dans Mailpit, accepter/refuser depuis le lien, puis vérifier téléchargement/refus/expiration. Vérifier l'adresse du patient G4 et l'objet MinIO. L'urgence doit être autorisée côté G4, justifiée et auditée ; la présence du bouton ne prouve pas l'autorisation.
3. Scribe : ouvrir le patient/séjour autorisé, confirmer les données synthétiques, dicter, transcrire, relire, générer et valider. Pas de fallback mock en cas d'échec Groq. Conserver le jobId validé.
4. Discharge : préparer la sortie de ce même séjour, vérifier le rapport Scribe en lecture seule, compléter ordonnance/consignes/décision médicale. Avec la réceptionniste du même établissement, générer la facture puis confirmer le départ réel de la simulation. Attendre `WAITING_PUBLICATION` puis `PUBLISHED` si Kafka acquitte.
5. Contrôler l'outbox sans afficher les contenus cliniques : `SELECT discharge_id,event_id,attempts,published_at,last_error FROM discharge_db.discharge_final_bundle_outbox ORDER BY id DESC;`. Deux nouvelles sorties ont deux UUID ; une reprise conserve celui déjà stocké. Ne pas réinitialiser les bases pour tester cela sur vos données.
6. Chez G4, vérifier séparément l'intégration des documents, leurs titres, le rattachement au patient/séjour, la déduplication et le résultat métier. Faire effectuer la clôture via le contrat autorisé décrit plus haut ; relire `Encounter.status` et `period.end`. Kafka ACK seul n'est pas ce contrôle.

**Blocages restants :** version du consommateur final G4 non présente ici ; fermeture officielle non automatisée ; schémas/volumes et comptes locaux à vérifier ; objets MinIO, accès Groq et fixture synthétique exacte requis. Les statistiques G3 et alertes MACERT nécessitent leurs services et contrats, non démarrés par cette procédure. Aucune validation réelle complète n'est revendiquée.
