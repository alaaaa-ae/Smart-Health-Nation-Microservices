# ms-health-data-exchange — P1 et P2

Ce module regroupe le frontend professionnel, le contexte P1 et le workflow P2 de demandes de partage interhospitalier. P2 persiste uniquement les demandes et leur historique dans `exchange_db.exchange_requests` et `exchange_db.exchange_request_events`; il ne stocke jamais le contenu des documents. Les identifiants patient restent des références vers G4, propriétaire du DPI. P1 ne configure ni datasource ni stockage médical local.

## Bac à sable autonome Exchange (sans G1/G4)

Ce profil permet de tester les parcours Exchange sans démarrer ni appeler un service d'un autre groupe. Il utilise une authentification locale signée par G5, des adaptateurs DPI simulés avec des comptes/patients/documents entièrement fictifs et le vrai serveur SMTP local Mailpit. L'interface affiche explicitement qu'il s'agit d'une simulation; cela ne valide pas les intégrations réelles G1/G4 et ne doit jamais recevoir de données réelles.

Depuis `ms-health-data-exchange/p1-portal`, démarrez uniquement Exchange, MySQL et Mailpit :

```powershell
docker compose --env-file g5.env.local -f docker-compose.g5-local.yml up -d --build mailpit mysql portal
```

Le Compose autonome ne déclare que Exchange, MySQL isolé et Mailpit : il ne lance ni ne contacte G1, G4, Hospital Discharge, Medical Scribe ou Kafka. Le login `doctor-demo` utilise un JWT de démonstration signé localement par G5. Les données patient, médecin, établissements et documents sont entièrement fictives.

Le service crée un nouveau volume `g5_exchange_mysql_data` et une base limitée aux tables Exchange ; l'ancien volume local `g5_mysql_data` n'est pas supprimé ni modifié.

Pour le partage normal, créez une demande depuis le dossier fictif, ouvrez `http://localhost:8025`, puis le lien dans l'e-mail. La page publique permet l'acceptation ou le refus sans connexion ; seul le consentement explicite autorise la lecture de la catégorie demandée. Un refus, un lien expiré ou une erreur SMTP ne donne aucun accès. Pour l'urgence, utilisez le séjour fictif actif `encounter-fhir-demo-501` et fournissez un motif : aucun e-mail n'est envoyé et l'autorisation locale expire en cinq minutes.

Ouvrez `http://localhost:8013` et choisissez `doctor-demo`. Dans le bac à sable :

- la patiente fictive interhospitalière est `INS-DEMO-001` (source Casa, médecin de démonstration à Rabat) ; `INS-DEMO-002` est un autre dossier fictif ;
- l'adresse destinataire configurée par défaut est `patient.demo@example.test`; les messages SMTP se consultent dans Mailpit à `http://localhost:8025` ;
- pour tester l'urgence, choisissez le séjour fictif `encounter-fhir-demo-501` (en cours), saisissez un motif et soumettez ; l'autorisation simulée expire après 5 minutes ;
- Le Compose et son image sont isol?s ? Exchange ; les autres services et Kafka ne sont pas d?clar?s, et seules les tables `exchange_requests` / `exchange_request_events` sont cr??es.

Le DPI simulé applique un périmètre local (médecin, hôpital cible, catégorie, décision et expiration) à chaque lecture. Ce contrôle sert uniquement à valider le workflow fictif ; il ne représente ni ne remplace les contrôles médecin-patient de G4. L'application envoie le SMTP au conteneur Mailpit sur son réseau Docker. Il n'est pas nécessaire d'envoyer le message depuis PowerShell avec `Send-MailMessage`.

## G5 avec G1 et G4 réels, sur les données fictives de G4

Le mode autonome ci-dessus reste intact. Pour ouvrir la vraie chaîne après consentement, démarrez G1 et le stack local de G4, puis lancez le script PowerShell. Il garde le même MySQL G5 et Mailpit, arrête uniquement le conteneur du portail démo et lance le code G5 courant avec le JWT OIDC G1 et les API FHIR de G4 :

```powershell
# Depuis ms-health-data-exchange/p1-portal
.\run-g5-fhir-local.ps1
```

Le script n'efface aucune donnée. Il expose le MySQL G5 sur le port local 3308 et laisse Mailpit sur `http://localhost:8025`; garde la fenêtre PowerShell ouverte pendant l'essai. Pour revenir au bac à sable, arrête le processus G5 avec `Ctrl+C`, puis redémarre `portal` avec le Compose de base.

Avant de lancer G1, enregistrez `http://localhost:8013/oauth2/callback` comme URI de retour du client public `g1-portal` (dans le profil dev : `G1_PORTAL_REDIRECT_URIS`). G1 doit rester joignable sur `localhost:8001`; le stack G4 doit publier son API sur `localhost:8012`. Si le profil G4 est lancé avec son issuer local `http://localhost:8001`, configurez `IDENTITY_ISSUER=http://localhost:8001` et `IDENTITY_JWK_SET_URI=http://host.docker.internal:8001/oauth2/jwks` avant de démarrer G4. L'URL JWKS configurée pour G5 utilise le même service G1 depuis le conteneur.

Le jeu de données G4 local est fictif. Pour le scénario interhospitalier de démonstration, son patient `INS-0000000001` (`pat-001`) possède l'adresse de test `salma.alaoui@example.ma`, et son document FHIR de catégorie `lab_report` est lié à une consultation du médecin `INPE000000001` au `CHU-RAB-01`. Le médecin doit se connecter avec un vrai compte G1 portant cet INPE et sélectionner un établissement actif différent de `CHU-RAB-01`; G4 exige une consultation non annulée entre le médecin et le patient. L'adresse est lue dans `Patient.telecom` après l'accès G4 autorisé; si aucune adresse n'est fournie par G4, la demande ne part pas par e-mail.

Après acceptation sur le lien reçu dans Mailpit (`http://localhost:8025`), G5 accorde une autorisation temporaire limitée à la catégorie demandée et récupère le contenu par FHIR/DocumentReference puis `/files/{storage_key}`. G5 retransmet le Bearer JWT du médecin à G4 à chaque lecture. Un refus G4 (y compris l'absence de relation médecin-patient), une indisponibilité ou une erreur d'intégration n'est pas contourné par le consentement G5. Les refus et lectures sont audités par les services concernés.

L'accès d'urgence reste volontairement désactivé dans ce mode. G4 n'a pas de contrat break-glass approuvé pour permettre à un médecin sans relation existante d'ouvrir le dossier; le consentement du patient ne peut pas remplacer cette règle. Le mode d'urgence visible et testable sans autres groupes est uniquement la simulation explicitement étiquetée du bac à sable.

## Démarrage local

Prérequis : JDK 17, XAMPP/MariaDB sur `localhost:3306` et le schéma `exchange_db` déjà installé. Depuis la racine du dépôt, définissez la connexion par environnement puis lancez :

```powershell
$env:DATABASE_URL = "jdbc:mysql://localhost:3306/exchange_db?useUnicode=true&serverTimezone=UTC"
$env:DATABASE_USERNAME = "root"
$env:DATABASE_PASSWORD = ""
.\api-gateway\mvnw.cmd -f ms-health-data-exchange\p1-portal\pom.xml spring-boot:run
```

Le service est accessible sur `http://localhost:8013`. Les tables doivent déjà exister dans MariaDB/XAMPP sous `exchange_db`; le service ne crée, ne modifie et ne supprime aucune table. Hibernate utilise `ddl-auto=validate`, la connexion est en UTC et l'initialisation SQL est désactivée hors tests. Dans la configuration IntelliJ ou PowerShell, définissez `DATABASE_URL=jdbc:mysql://localhost:3306/exchange_db?useUnicode=true&serverTimezone=UTC`, `DATABASE_USERNAME=root` et `DATABASE_PASSWORD=` (vide pour XAMPP par défaut). Le compte et le mot de passe sont fournis par variables d'environnement, jamais codés dans l'application.

Pour Compose, le conteneur MySQL est distinct de XAMPP et son script d'initialisation local constitue un environnement de démonstration séparé. Ne lancez pas ce conteneur contre la base XAMPP existante. Les tests utilisent uniquement H2 en mémoire.

Les tests automatisés utilisent H2 en mémoire et ne modifient pas MySQL. Le script `G5_MySQL_Schema_Final.sql` place `exchange_requests` et `exchange_request_events` dans `exchange_db`; `scribe_db` est réservé aux tables de transcription.

Pour Compose, créez d'abord le fichier `.env` racine à partir de `.env.example`; Compose référence également les paramètres du service OMOP, même si vous ne démarrez que MySQL et G5.

- `doctor-demo` : médecin fictif, affecté à Rabat et Casablanca ;
- `receptionist-demo` : réceptionniste fictive, affectée uniquement à Rabat.

INS de démonstration : `INS-DEMO-001` et `INS-DEMO-002`. Les comptes, patients, établissements, décisions mock et documents du mode démo sont fictifs. Ne jamais utiliser ce mode avec des données réelles.

## API interne G5

Ces routes sont des endpoints internes G5, pas des routes de G1 ou G4 :

```text
GET  /api/v1/auth/config
POST /api/v1/auth/mock-login
GET  /api/v1/auth/me
GET  /api/v1/patients/search?ins={INS}
GET  /api/v1/patients/{INS}
GET  /api/v1/patients/{INS}/encounters
GET  /api/v1/patients/{INS}/clinical-summary
GET  /api/v1/encounters/{encounterId}?patientIns={INS}&patientReference={g4PatientId}

GET  /api/v1/exchange/options
POST /api/v1/exchange/requests
GET  /api/v1/exchange/requests?status=&patientIns=&sourceHospitalId=&createdFrom=&createdTo=
GET  /api/v1/exchange/requests/{requestId}
GET  /api/v1/exchange/requests/{requestId}/events
GET  /api/v1/exchange/requests/{requestId}/documents?documentCategory={category}
GET  /api/v1/exchange/requests/{requestId}/documents/{documentId}/content?documentCategory={category}
```

Les appels protégés nécessitent un jeton Bearer et l'en-tête `X-Active-Hospital-Id`. Les demandes P2 sont réservées aux médecins, limitées au médecin demandeur et à son établissement actif. Patient, médecin demandeur et établissement cible sont dérivés ou vérifiés côté serveur; le client ne peut pas choisir le statut.

## Workflow P2

Depuis un dossier P1, un médecin peut ouvrir « Demander un document externe ». Le patient et sa référence G4 sont vérifiés auprès du connecteur G4; l'Encounter facultatif est aussi vérifié. Les demandes, décisions et consultations sont historisées dans `exchange_requests` et `exchange_request_events`. Le document lui-même n'est jamais stocké dans MySQL.

En mode mock uniquement, la liste fictive des établissements et catégories est fournie pour la démonstration. En mode OIDC, les options sont vides tant que les listes issues des référentiels réels ne sont pas configurées par `APP_EXCHANGE_HOSPITAL_IDS` et `APP_EXCHANGE_DOCUMENT_CATEGORIES`.

En mode autonome, le connecteur retourne uniquement un texte fictif après autorisation locale. En mode G4 réel, le consentement explicite autorise temporairement la catégorie demandée côté G5, puis chaque lecture reste soumise à la matrice médecin-patient de G4. Un refus G4 fait échouer la consultation du document et est conservé dans l'audit G5/G4.

Les demandes en attente expirent automatiquement après 72 heures par défaut (`APP_EXCHANGE_EXPIRY_HOURS`), calculées depuis `created_at` puisque le schéma ne contient pas `expires_at`; ce délai est une proposition technique, à confirmer par les responsables métier. Le balayage se fait chaque minute (`APP_EXCHANGE_EXPIRY_CHECK_MS`). Seules les demandes en attente d'autorisation expirent automatiquement; aucune durée d'autorisation des documents n'est définie.

La catégorie de document est transmise dans les DTO et les appels de lecture (`documentCategory`), mais n'est pas persistée parce qu'aucune colonne correspondante n'existe dans le schéma approuvé. Le navigateur la conserve en `sessionStorage` pour l'interface de la session; elle n'est pas récupérable à partir d'une autre session.

L'identité locale G5 utilise `uid` comme clé du médecin et conserve `inpe` comme identifiant professionnel. Les rôles proviennent de la liste G1 `roles`; l'établissement actif est lu dans `etablissement_actif` et doit appartenir à `etablissements`. En mode OIDC, l'en-tête fourni par le navigateur ne peut pas remplacer l'établissement signé dans le jeton.

Le parcours navigateur G1 utilise Authorization Code + PKCE. Configurez `G1_CLIENT_ID`, `G1_CLIENT_SECRET` et `G1_REDIRECT_URI`; en local, enregistrez exactement `http://localhost:8013/oauth2/callback` dans le client G1 (variable G1 `DEV_CLIENT_REDIRECT_URI`). Le secret reste côté serveur. `G1_AUTHORIZATION_ENDPOINT` est l'URL de navigateur (par défaut le port 8001 en lancement direct; via Compose, le gateway `localhost:8080`), tandis que `G1_TOKEN_ENDPOINT` et `G1_JWKS_URI` doivent être joignables depuis le backend. `G1_ISSUER_URI` doit correspondre exactement au `iss` signé par G1 (par défaut `http://localhost:8001`). Si plusieurs établissements sont affectés, le professionnel indique l'identifiant transmis comme `etablissement_id` à G1. G5 valide ensuite localement la signature RS256, l'issuer et l'audience `platform-api`.

G4 expose les routes `/fhir/v1/mdp` de recherche Patient, Encounter, DocumentReference et lecture du fichier. Le client transmet le jeton utilisateur G1, vérifie l'établissement source à partir de l'Encounter, puis relaie les octets via G5; la `storage_key` n'est jamais envoyée au navigateur. L'accès de lecture G4 exige toujours une relation médecin-patient valide et ne connaît pas l'autorisation de consentement G5 comme dérogation.

Les tables attendues sont celles du schéma G5 déjà installé. Le service ne possède aucune migration Flyway/Liquibase ni script de création au démarrage; les divergences de schéma provoquent une erreur de validation au lancement au lieu de modifier la base.

## Authentification G1 et DPI G4

Par défaut, `APP_AUTH_MODE=oidc` valide les jetons G1 à l'aide du JWKS, de `iss`, `exp`/`nbf` et de `aud=platform-api`; le login navigateur PKCE est activé quand le client et son secret sont configurés. Les comptes fictifs exigent explicitement le profil Spring `local`, sans `mysql`, `prod` ni `production` : démarrer avec `-Dspring-boot.run.profiles=local`. Le mode `mock` est refusé hors de ce profil. Voir [la sécurité G1 des sorties](../../ms-hospital-discharge/SECURITE_G1.md).

Par défaut, `APP_G4_MODE=mock`. `APP_G4_MODE=fhir` utilise les routes confirmées par S4 sous `${G4_BASE_URL}` (par défaut `http://localhost:8080/fhir/v1/mdp`) : `GET /Patient?identifier={ins}`, `GET /Patient/{patientId}/$everything`, `GET /Encounter?patient={patientId}`, `GET /MedicationRequest?patient={patientId}&status=active`, `GET /DocumentReference?patient={patientId}&type={code}` et `GET /files/{storage_key}`. Il transmet le jeton utilisateur G1. Le mode FHIR exige `APP_AUTH_MODE=oidc`, `G1_ISSUER_URI`, `G1_AUDIENCE` et une liste réelle d'établissements sources dans `APP_EXCHANGE_HOSPITAL_IDS`.

## Tests

```powershell
.\api-gateway\mvnw.cmd -f ms-health-data-exchange\p1-portal\pom.xml test
```

Pour le parcours manuel P2 dans IntelliJ, ouvrir `requests/p2-exchange-test.http`. Par défaut, la demande reste en attente et l'accès documentaire doit retourner `403`. Pour le parcours complet fictif, définir `APP_EXCHANGE_MOCK_DECISION=AUTHORIZED` dans la configuration de lancement IntelliJ, redémarrer et rejouer les requêtes.

Après une création, vérifiez dans phpMyAdmin que la demande et son audit sont écrits, sans données médicales:

```sql
SELECT id, patient_ins, encounter_id, requesting_doctor_inpe, source_hospital_id,
       target_hospital_id, document_reference, reason, status, created_at, updated_at
FROM exchange_db.exchange_requests
ORDER BY id DESC;

SELECT id, request_id, event_type, actor_id, details, created_at
FROM exchange_db.exchange_request_events
ORDER BY id DESC;
```

Pour tester le parcours d'authentification G1 en local, configurer le client G1 avec la redirection `http://localhost:8013/oauth2/callback`, démarrer G1 et sa base, puis renseigner les paramètres `G1_*` du `.env` ou de la configuration IntelliJ. L'intégration réelle G4 ne sera testable qu'après le déploiement des routes GET côté S4.
