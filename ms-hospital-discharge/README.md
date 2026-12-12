# ms-hospital-discharge

Microservice G5 de préparation médicale P3 et de finalisation administrative P4. Java 21, Maven, Spring Boot 3.5 ; port `8014` par défaut. [API_REFERENCE.md](API_REFERENCE.md) décrit les routes, DTO, erreurs, rôles, transitions et dépendances. Swagger UI : `http://localhost:8014/docs` ; OpenAPI JSON : `http://localhost:8014/v3/api-docs`.

Les opérations médicales nécessitent le rôle `MEDECIN`, le même INPE et le même établissement actif que le dossier ; la réception nécessite `RECEPTIONNISTE` et le même établissement actif. Hors profil local, le service valide un JWT G1. La page P4 est accessible, mais son navigateur ne propage pas encore de Bearer ni aux liens PDF : un client/proxy authentifié est nécessaire hors local. Voir [SECURITE_G1.md](SECURITE_G1.md).

## Démarrage H2 local

Dans PowerShell, à partir de la racine du dépôt :

```powershell
cd ms-hospital-discharge
mvn spring-boot:run '-Dspring-boot.run.profiles=local'
```

Le profil `local` utilise H2 en mémoire et `create-drop` : données perdues à l'arrêt. Identités, DPI et documents médicaux sont fictifs ; le filtre local attribue par défaut le rôle réceptionniste, et `X-Local-Role: MEDECIN` sélectionne le médecin de démonstration. Ne pas exposer ce profil sur un réseau non fiable. L'interface P3 est intégrée au portail P1 ; son mode fictif exige aussi son profil `local`. H2 ne valide pas MySQL.

## Démarrage MySQL

Creer la base avec le schema initial de [MYSQL_G4_INTEGRATION.md](MYSQL_G4_INTEGRATION.md). Depuis le schema racine, appliquer V1 a V5 dans l'ordre ; depuis le snapshot local G5 contenant V2/V3, appliquer V1, V4 et V5. Le service garde `ddl-auto=validate` et n'execute aucune migration au demarrage.

### Publication du Bundle final

Le producteur est desactive par defaut. Apres activation (`DISCHARGE_KAFKA_ENABLED=true`), Discharge publie `g5.discharge.final-bundle.finalized` sur `DISCHARGE_FINAL_BUNDLE_TOPIC` (defaut `g5.discharge.finalized`). L'enveloppe contient `eventId`, `eventType`, `schemaVersion`, `occurredAt`, `dischargeId` et le Bundle FHIR complet. La cle Kafka est stable ; la livraison at-least-once impose une deduplication par `eventId`. `acks=all` et l'idempotence limitent les doublons internes. Une panne conserve l'outbox et `WAITING_PUBLICATION`; apres ack broker, le workflow devient `PUBLISHED`. Cela ne confirme jamais un traitement ou un enregistrement dans G4.

Ce topic est un contrat emis par G5. Depuis la version G4 de `ms-mdp-clinique` integree en decembre 2026, G4 consomme `g5.discharge.finalized` (groupe `ms-mdp-clinique`, variable `KAFKA_TOPIC_B`) : enveloppe `eventId`/`bundle`, deduplication par `eventId`, rejets vers `g5.discharge.finalized.dlq`, application du statut `finished` de l'Encounter. Un conteneur G4 construit avant cette version ecoute encore `g5.dossier.updated` : le reconstruire. Aucun consommateur G1, G2 ou G3 n'est concerne. Le topic G3 `g4.dossier.research-consented` ne doit pas recevoir ce Bundle. `discharge.dossier.updated` est uniquement l'apercu historique de reception. Selon la decision intergroupes, G4 ne fournit pas d'accuse de traitement ; `PUBLISHED` signifie uniquement ack Kafka.

```powershell
cd ms-hospital-discharge
$dischargeCredential = Get-Credential -Message 'Compte MySQL de discharge_db'
$env:MYSQL_USER = $dischargeCredential.UserName
$env:MYSQL_PASSWORD = $dischargeCredential.GetNetworkCredential().Password
$env:MYSQL_HOST = 'localhost'
$env:MYSQL_PORT = '3306'
$env:MYSQL_DB = 'discharge_db'
$env:EUREKA_CLIENT_ENABLED = 'false'
mvn spring-boot:run '-Dspring-boot.run.profiles=mysql'
```

Configurer également les paramètres G1 et G4 ci-dessous. Retirer ensuite `Env:MYSQL_PASSWORD` et fermer le terminal. Les brouillons médicaux et la validation finale hors local restent indisponibles faute de contrat de stockage/publication G4 ; l'adaptateur HTTP de réception utilise des routes de lecture historiques non confirmées, sans clôture réelle confirmée. La facturation existante utilise des tarifs de démonstration et n'est pas un contrat G1 de facturation.

## Configuration par environnement

| Variable | Usage |
|---|---|
| `SERVER_PORT` | Port HTTP, défaut `8014`. |
| `MYSQL_USER`, `MYSQL_PASSWORD` | Identifiants obligatoires du profil `mysql`, sans valeur par défaut. |
| `MYSQL_HOST`, `MYSQL_PORT`, `MYSQL_DB` | Hôte, port et base ; défauts `localhost`, `3306`, `discharge_db`. |
| `MYSQL_URL` | Remplace l'URL JDBC complète ; la valeur par défaut utilise UTC. |
| `IDENTITY_JWK_SET_URI`, `IDENTITY_ISSUER`, `JWT_AUDIENCE` | JWKS, émetteur et audience du JWT G1 ; défauts de développement dans `application.yml`. |
| `G4_DPI_BASE_URL` | URL de base de l'adaptateur HTTP historique, défaut `http://localhost:8012` ; routes non confirmées. |
| `EUREKA_URL`, `EUREKA_PREFER_IP_ADDRESS`, `EUREKA_CLIENT_ENABLED` | Découverte Eureka ; le profil local désactive le client. |

Les propriétés `discharge.billing.*`, `discharge.g4.*` et `discharge.kafka.*` sont configurables par les conventions Spring Boot. Les tarifs sont fictifs ; l'aperçu Kafka de réception n'est pas publié. Seul le Bundle final dispose du producteur/outbox opt-in décrit ci-dessus. L'adaptateur HTTP utilise les délais `discharge.g4.connect-timeout-ms` et `read-timeout-ms`.

Pour les décisions ouvertes G1/G4 et la liste des contrats déjà constatés, consulter [API_REFERENCE.md](API_REFERENCE.md) et [SECURITE_G1.md](SECURITE_G1.md). Les documents de passation et audits sont historiques ; la référence actuelle fait foi.
