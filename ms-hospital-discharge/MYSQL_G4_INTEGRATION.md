# MySQL local et préparation G4 — étape 13

Le schéma et la migration G5 ont été appliqués à un conteneur jetable MySQL 8.4.13, jamais à une base partagée. Le test opt-in `MySqlPersistenceRestartIntegrationTest` a démarré deux contextes avec le profil `mysql` et `ddl-auto=validate`, puis vérifié la relecture des workflows, documents, décisions et factures après fermeture du premier contexte. Cela ne valide pas G4. Le profil `mysql` utilise `MYSQL_USER` et `MYSQL_PASSWORD`, sans valeur par défaut ; `MYSQL_HOST`, `MYSQL_PORT` et `MYSQL_DB` sont facultatifs et `MYSQL_URL` peut remplacer l'URL complète. La configuration par défaut demande une session UTC. `MySqlProfileGuard` exige `ddl-auto=validate` et interdit de combiner `local` et `mysql`.

## Schéma et décisions en attente

Le fichier [001_discharge_official_local.sql](sql/001_discharge_official_local.sql) contient uniquement la création de `discharge_db` et un extrait des trois tables officielles `discharge_workflows`, `discharge_steps` et `discharge_events`, sans modifier le fichier SQL officiel. Il utilise `CREATE ... IF NOT EXISTS` : il ne met pas à niveau une base existante et ne vérifie pas qu'une table préexistante correspond au schéma. Ne pas supprimer une base ni réutiliser aveuglément une base déjà remplie.

Le schéma initial racine ne crée pas `document_content`, les tables facture ni les colonnes/sorties Bundle ; lui appliquer V1 à V4 dans l'ordre. Le snapshot local `sql/001_discharge_official_local.sql` inclut déjà les colonnes V2/V3 ; lui appliquer V1 puis V4 seulement. La facture garde sa référence scalaire `discharge_id` ; les lignes possèdent une FK vers la facture. Le fichier historique [002_p4_invoice_local_proposal.sql](sql/002_p4_invoice_local_proposal.sql) ne doit pas être utilisé comme procédure de déploiement.

La compatibilité du dialecte MySQL, des enums, de la colonne JSON et des dates `DATETIME(3)` a été vérifiée par démarrage réel avec `ddl-auto=validate` sur MySQL 8.4.13. Le test de redémarrage confirme aussi l'écriture puis la relecture de documents JSON et de facture/lignes. Ce test ne couvre pas les permissions de production, les accès concurrents, la politique de sauvegarde ni une autre version ou distribution MySQL. `discharge_workflows.invoice_status` conserve `NOT_CREATED`, `CREATED`, `FAILED` ; le statut propre à la facture est `GENERATED`.

Les brouillons, documents de sortie, décision, snapshot source et Bundle final sont persistés dans les tables G5 correspondantes. V4 ajoute l'outbox de publication. L'envoi Kafka est opt-in ; il ne clôt pas le workflow. Aucun contrat consommateur G1/G2/G3/G4 pour le Bundle nominatif final n'est fourni dans le dépôt. Les identités fictives et l'adaptateur G4 local ne sont pas activés avec `mysql`. Un JWT G1 valide et un contrat G4 restent nécessaires aux fonctionnalités correspondantes.

## Création manuelle depuis PowerShell

Depuis `ms-hospital-discharge`, avec MySQL 8 déjà installé et démarré par l'utilisateur et `mysql.exe` disponible dans le `PATH` :

```powershell
$env:MYSQL_ADMIN_USER = Read-Host 'Utilisateur administrateur MySQL'
mysql --user=$env:MYSQL_ADMIN_USER --password --default-character-set=utf8mb4 --execute="source sql/001_discharge_official_local.sql"
```

Le client demande le mot de passe administrateur. Ce script crée la base et les trois tables officielles. Appliquer ensuite une seule fois chaque migration G5, dans l'ordre :

```powershell
foreach ($migration in @(
  'V1__durable_discharge_documents_and_invoices.sql',
  'V4__final_bundle_kafka_outbox.sql'
)) {
  mysql --user=$env:MYSQL_ADMIN_USER --password --default-character-set=utf8mb4 --execute="source sql/migrations/$migration"
}
```

Pour lancer le service, ouvrir un autre terminal dans `ms-hospital-discharge` :

```powershell
$mysqlCredential = Get-Credential -Message 'Compte applicatif MySQL pour discharge_db'
$env:MYSQL_USER = $mysqlCredential.UserName
$env:MYSQL_PASSWORD = $mysqlCredential.GetNetworkCredential().Password
$env:MYSQL_HOST = 'localhost'
$env:MYSQL_PORT = '3306'
$env:MYSQL_DB = 'discharge_db'
$env:EUREKA_CLIENT_ENABLED = 'false'
mvn spring-boot:run "-Dspring-boot.run.profiles=mysql"
```

Adapter le compte, l'hôte, le port, le certificat et l'URL JDBC à l'installation. La valeur par défaut n'active pas explicitement `useSSL=false` ni `allowPublicKeyRetrieval=true` ; une configuration TLS/authentification MySQL peut être nécessaire via `MYSQL_URL`. Configurer aussi `IDENTITY_JWK_SET_URI`, `IDENTITY_ISSUER`, `JWT_AUDIENCE` et `G4_DPI_BASE_URL` selon les contrats réellement fournis. Les variables de mot de passe restent dans le processus PowerShell : à la fin, retirer `Env:MYSQL_PASSWORD`, supprimer la variable `mysqlCredential` et fermer le terminal. Ne jamais associer le profil `local` au profil `mysql`.

## Contrat G4

Le dépôt `ms-mdp-clinique` ne contient qu'un README et une route de gateway envisagée `/fhir/v1/mdp/**`, sans implémentation ni OpenAPI confirmant les opérations. `doc/payloads/EXPECTED-services-transversaux.json` décrit une attente G1, pas un accord de contrat ni un service disponible. Les appels existants `HttpG4DpiClient` vers `/fhir/Patient/{ins}` et `/fhir/Encounter?patient={ins}` sont des hypothèses historiques non validées ; ils ne sont pas une intégration confirmée. Aucun nouvel endpoint n'a été inventé ou implémenté.

À confirmer avec G4 : recherche patient par INS et autorisations ; lecture du séjour par identifiant, classe, statut, établissement et médecin ; résumé clinique ; création, lecture, modification et reprise des brouillons de compte rendu, ordonnance et consignes ; décision médicale et justification de non-applicabilité ; publication définitive, accusé durable et idempotence ; clôture du séjour, erreurs et reprise ; version FHIR, profils, identifiants, URL, authentification et délais. `findEncounterById` de l'adaptateur HTTP renvoie actuellement `Optional.empty()` parce que la route n'est pas implémentée : ce résultat ne prouve pas que le séjour est absent. En particulier, la facturation P4 existante applique un forfait de démonstration lorsqu'aucun séjour n'est fourni ; elle ne doit pas être considérée comme une facturation réelle fiable dans cette situation. `closeEncounter` renvoie `false` tant que la clôture n'est pas confirmée ; les opérations médicales non implémentées échouent explicitement. Le garde de validation médicale hors local empêche d'annoncer une publication réelle fictive.

Avec G1/P4 : décider la propriété des factures, le schéma et les migrations, l'idempotence concurrente et le contrat de facturation, ainsi que les identités, établissements, rôles et droits. Avec G4 : confirmer l'intégralité des contrats ci-dessus avant de remplacer les adaptateurs provisoires et d'autoriser une validation réelle.
