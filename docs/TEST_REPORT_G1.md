# Rapport de tests d’intégration de bout en bout — Groupe 1

Plan initialisé le 9 décembre 2026. Exécution séquentielle, avec accord préalable pour chaque phase, y compris la phase 0. Une anomalie est consignée avant toute demande d’autorisation de correction du code applicatif.

## Guide de démonstration et contournements

- Se connecter avec `AGENT_AMO` (`QA260001`) sur le sélecteur `http://localhost:5174`, puis ouvrir **Inspecteur AMO**. La session OIDC est transmise par SSO au portail sur `http://localhost:5173/inspecteur-amo`.
- Préparer deux FSE synthétiques via HTTP avec `curl` avant d’ouvrir la file de fraude. Montrer les contributions SHAP, puis approuver un dossier et rejeter l’autre avec une justification. Pour permettre le dépôt de FSE directement depuis le navigateur, autoriser `Idempotency-Key` dans les en-têtes CORS de `api-gateway` et vérifier la prérequête.
- Groupe 4, régler `KAFKA_TOPIC_B` sur `g5.discharge.finalized` pour aligner le consommateur sur le contrat partagé. Le code utilise actuellement `g5.dossier.updated` par défaut.

## Synthèse exécutive — campagne clôturée le 10 décembre 2026

**18 cas exécutés : 13 `PASS`, 3 `WARN — Conforme` et 2 `FAIL (Backlog d’intégration)`.** Les avertissements signalent un écart entre le plan initial et le comportement conforme sur le périmètre vérifié. La phase 0 a réussi les trois contrôles d’infrastructure après relance. Ces contrôles sont hors du total TC-01 à TC-18.

| Cas | Verdict | Résultat déterminant |
| --- | --- | --- |
| TC-01 | `PASS` | Les quatre rôles obtiennent un JWT OIDC valide. |
| TC-02 | `PASS` | Parcours citoyen CIN et OTP, puis `VALID`, `STOLEN` et `NOT_FOUND` sur le simulateur DGSN. |
| TC-03 | `PASS` | Accès à la file fraude contrôlé par `401` avec défi Bearer, `403` et `200`. |
| TC-04 | `WARN — Conforme` | Le plan visait la mauvaise route pour la création. `/api/v1/ins/**` assure la recherche et la résolution, avec `409` pour la CNIE ambiguë et `200` pour le rapprochement IPP confirmé par TC-05. La route cible d’inscription indiquée, `POST /api/v1/auth/register`, reste à vérifier. TC-02 a vérifié la création d’un compte lié à un INS existant. |
| TC-05 | `PASS` | IPP rattaché, résolu par établissement et retrouvé dans la fiche INS. |
| TC-06 | `PASS` | Droits CNOPS ouverts et consentement de secours G1 confirmés. Contrat simulé côté G1. |
| TC-07 | `PASS` | FSE nominale `201`, TNR 150 MAD, taux 70 %, remboursement 105 MAD et message d’outbox publié. |
| TC-08 | `PASS` | Droits AMO fermés en `422`, sans événement de validation corrélé. |
| TC-09 | `WARN — Conforme` | Le plan attendait `montant_facture` et `tnr`. Le contrat Kafka G1 applique `montant_total` et `base_tnr`, consommés par le worker de fraude jusqu’au paiement de TC-10. Le consentement est vérifié séparément auprès de G5. |
| TC-10 | `PASS` | Score 0,13, approbation automatique et état `PAID` confirmé de bout en bout. |
| TC-11 | `PASS` | Score 0,72, cinq facteurs SHAP et mise en revue sans paiement avant décision. |
| TC-12 | `WARN — Conforme` | Le plan attendait `score = null`. Après refus du consentement, l’inférence ML et le paiement automatique sont bloqués. Le dossier passe en `PENDING_REVIEW` avec un seuil numérique de routage de `0,40` issu de la règle. |
| TC-13 | `PASS` | Les deux décisions atteignent la facturation via Kafka. États `PAID` et `REJECTED`. |
| TC-14 | `PASS` | Deux `200` publics après enregistrement Eureka et en-têtes Redis conformes. |
| TC-15 | `PASS` | Canal SMS protégé, `401` et défi Bearer sans JWT. |
| TC-16 | `FAIL (Backlog d’intégration)` | Dispensation enregistrée dans le DPI synthétique. Facturation `A_REPRENDRE`, aucun événement FSE corrélé. |
| TC-17 | `FAIL (Backlog d’intégration)` | JWT valide pour les quatre rôles. Carte et transfert SSO disponibles uniquement pour `AGENT_AMO`. |
| TC-18 | `PASS` | Indicateurs, file, SHAP, deux décisions et deux audits visibles. Paiement et rejet confirmés en facturation. |

### Constats d’architecture

- Le parcours consultation → liquidation TNR → outbox → Kafka → fraude → décision → facturation a fonctionné avec des fixtures synthétiques. Les deux décisions humaines et le paiement automatique ont été confirmés par Kafka et PostgreSQL. Les états `statut_fse` évoluent alors que `statut_liquidation` reste `EN_COURS_ANALYSE_IA`.
- L’identité assure la recherche INS, la qualification visible et le rattachement IPP. Le dépôt ne fournit pas de route de création MPI pour le cas testé.
- Le résumé du contrat Kafka doit refléter les champs sérialisés et préciser le consentement d’audit. Les trois familles de sujets partagés et leurs `.dlq` étaient absentes du broker local. Le sujet G1 de rebut existant est `paiement.ordonne.DLT`. Le réglage G4 `KAFKA_TOPIC_B` utilise par défaut `g5.dossier.updated`, différent du nom ratifié `g5.discharge.finalized`.
- Le refus de consentement a empêché l’appel au DPI et le calcul du modèle dans TC-12. Le score de routage de 0,40 vient d’une règle applicative. En pharmacie, la dispensation DPI peut aboutir alors que la vérification d’ordonnance requise pour facturer manque en mode réel.
- L’authentification des quatre rôles fonctionne. Le sélecteur ne propose que l’espace AMO parmi ces profils. La prérequête CORS refuse `Idempotency-Key` pour un dépôt de FSE depuis `5174`. Les actions de revue depuis le portail ont réussi.

### Préparation Proxmox — vendredi 11 décembre 2026

**Démonstration synthétique G1 possible après une vérification sur le cluster.** Les deux échecs d’intégration à traiter avant de valider le périmètre complet portent sur la facturation de la dispensation et le SSO des rôles sans carte. Les preuves de cette campagne proviennent de Docker Desktop, Maven et Vite sur Windows. Le registre, les hôtes et les accès Proxmox restent à vérifier dans la salle TP4.

| Point de décision | Preuve à obtenir sur Proxmox |
| --- | --- |
| Démarrage G1 | Déployer et vérifier les images/services d’identité, de facturation et de fraude, le worker, leurs bases et Redis. Le Compose G1 de déploiement contient les interfaces. La configuration d’exécution locale documentée ne constitue pas le déploiement backend du cluster. |
| Routage, identité et interfaces | Vérifier les adresses annoncées dans Eureka, les callbacks OIDC, l’issuer et les JWKS du déploiement, le CORS et le transfert SSO depuis les origines réseau. Rejouer Phase 0 et TC-17 pour les rôles retenus. |
| Kafka | Vérifier `fse.validee`, `fraude.alerte`, `paiement.ordonne`, `paiement.ordonne.DLT`, les sujets partagés du script de déploiement et leurs `.dlq`. Aligner le topic B G4 avec G5 et vérifier les groupes et la compatibilité du schéma. |
| Consentement et dispensation | Tester avec les implémentations G4, G5 et INPE prévues pour le cluster. Vérifier qu’un refus bloque l’inférence ML et le paiement automatique tout en orientant vers la revue. Fournir à la facturation un adaptateur de vérification d’ordonnance. Rejouer TC-12 et TC-16. |
| Comptes et données | Utiliser des comptes et fixtures du cluster de test. Les comptes, OTP du journal, dossiers synthétiques et ports `localhost` de cette campagne sont propres à l’environnement de test Windows. |

Références de déploiement : [Compose G1 (frontends)](../deploy-compose.g1-frontends.yml), [Compose du plan de contrôle](../deploy-compose.control.yml), [guide d’environnement](../ENV-GUIDE.md) et [script de création des sujets](../scripts/create-kafka-topics.sh).

## Synthèse par phase

| Phase | Périmètre | Cas | État |
| --- | --- | --- | --- |
| 0 | Infrastructure, registre Eureka et santé de la passerelle | 3 contrôles d’infrastructure | `PASS` · 3/3 après relance backend · interfaces reportées en phase 6 |
| 1 | Authentification, IAM et habilitations via la passerelle | TC-01 à TC-03 | `PASS` · 3/3 |
| 2 | Identité et contrats synchrones partenaires | TC-04 à TC-06 | 2 `PASS`, 1 `WARN — Conforme` |
| 3 | Facturation et liquidation AMO | TC-07 à TC-09 | 2 `PASS`, 1 `WARN — Conforme` |
| 4 | Détection de fraude et boucle de décision Kafka | TC-10 à TC-13 | 3 `PASS`, 1 `WARN — Conforme` |
| 5 | Intégration avec les partenaires G2 et G4 | TC-14 à TC-16 | 2 `PASS`, 1 `FAIL (Backlog d’intégration)` |
| 6 | Parcours des interfaces dans le navigateur | TC-17 à TC-18 | 1 `PASS`, 1 `FAIL (Backlog d’intégration)` |

Après exécution, consigner la commande exacte, le code HTTP, les en-têtes utiles, le corps et les événements Kafka observés, selon le cas. Le statut reste « Non exécuté » jusqu’au contrôle, puis devient `PASS` ou `FAIL`. En cas d’échec, renseigner la cause établie ou indiquer qu’elle reste à déterminer.

## Phase 0 — Infrastructure et état des services

Commandes exécutées après accord le 9 décembre 2026 depuis la racine du dépôt, sur l’environnement local. Aucun événement Kafka n’a été produit ni consommé par ces contrôles.

| Contrôle | Commande / cible | Entrée | Résultat attendu | Résultat réel | Statut | Cause racine si échec |
| --- | --- | --- | --- | --- | --- | --- |
| Inventaire Docker | `docker ps -a --format 'table {{.Names}}\t{{.Image}}\t{{.Status}}\t{{.Ports}}'` · moteur Docker du contexte courant | Tous les conteneurs visibles | Services attendus en cours d’exécution pour la topologie locale, avec état sain lorsqu’une sonde est configurée. Les tâches d’initialisation ponctuelles peuvent être en `Exited (0)`. | PowerShell `CommandNotFoundException`, inventaire indisponible. | `FAIL` | La commande `docker` est introuvable dans le shell utilisé. L’état du moteur et des conteneurs reste inconnu. |
| Tableau de bord et inscriptions Eureka | `curl.exe --silent --show-error --include --max-time 10 http://localhost:8761/` puis `curl.exe --silent --show-error --include --max-time 10 --header 'Accept: application/json' http://localhost:8761/eureka/apps` | GET anonymes | Tableau HTML et registre JSON en HTTP `200`. Au moins une instance `UP` pour chacun de `MS-IDENTITE-INS`, `MS-FACTURATION-AMO` et `MS-IA-FRAUDE`. | Deux erreurs de connexion curl `(7)`. Aucun code HTTP, corps HTML ou registre JSON reçu. | `FAIL` | `localhost:8761` injoignable depuis le poste de test. La cause de l’absence de réponse reste à déterminer. |
| Santé de la passerelle | `curl.exe --silent --show-error --include --max-time 10 http://localhost:8080/actuator/health` | GET anonyme | HTTP `200` et `status` égal à `UP`. | Erreur de connexion curl `(7)`. Aucun code HTTP ou corps reçu. | `FAIL` | `localhost:8080` injoignable depuis le poste de test. La cause de l’absence de réponse reste à déterminer. |

### Sorties brutes de la phase 0

#### Inventaire des conteneurs

```text
docker : Le terme «docker» n'est pas reconnu comme nom d'applet de commande, fonction, fichier de script ou programme 
exécutable. Vérifiez l'orthographe du nom, ou si un chemin d'accès existe, vérifiez que le chemin d'accès est correct 
et réessayez.
Au caractère Ligne:2 : 1
+ docker ps -a --format 'table {{.Names}}\t{{.Image}}\t{{.Status}}\t{{. ...
+ ~~~~~~
    + CategoryInfo          : ObjectNotFound: (docker:String) [], CommandNotFoundException
    + FullyQualifiedErrorId : CommandNotFoundException
 
```

#### Tableau de bord Eureka

```text
curl: (7) Failed to connect to localhost:8761 after 2 ms: Could not connect to server
```

#### Registre Eureka JSON

```text
curl: (7) Failed to connect to localhost:8761 after 2 ms: Could not connect to server
```

#### Santé de la passerelle

```text
curl: (7) Failed to connect to localhost:8080 after 2 ms: Could not connect to server
```

### Configuration relevée avant exécution

- `service-registry` (Eureka) publie `8761`. `api-gateway` publie `8080` et s’appuie sur `api-gateway-redis` (Redis `6379`, publié en boucle locale par le Compose de la passerelle).
- `ms-identite-ins` publie `8001` et utilise MySQL. La procédure locale de `ms-facturation-amo` lance Spring Boot via Maven sur `8002`, avec PostgreSQL et Kafka sous Docker. Vérifier son inscription Eureka même en l’absence de conteneur applicatif.
- Le Compose racine déclare `ms-ia-fraude` sur `127.0.0.1:8003` par défaut, `postgres-fraude` et Kafka. Le plan de déploiement prévoit Kafka sur `9092`. Les configurations Kafka G1 lues utilisent KRaft, sans service ZooKeeper.
- `deploy-compose.g1-frontends.yml` publie `space-selector-ui` sur `5174` et `g1-portal-ui` sur `5173`. Vérifier le nom du conteneur qui publie `5173`, car le frontend pharmacie utilise aussi ce port par défaut dans le Compose racine.
- Le plan de déploiement distribué place Eureka sur `172.16.1.241:8761` et la passerelle sur `172.16.1.242:8080`. Les commandes proposées ciblent `localhost`, conformément au plan de test. L’inventaire Docker couvre le moteur du contexte courant.

### Relance après démarrage — périmètre backend

Relance à `23:09:37 UTC`, après le démarrage de Docker et des trois processus Spring Boot. Les interfaces sont reportées à la phase 6 sur instruction de l’utilisateur.

| Contrôle | Commande / cible | Entrée | Résultat attendu | Résultat réel | Statut | Cause racine si échec |
| --- | --- | --- | --- | --- | --- | --- |
| Inventaire Docker | `& "$env:LOCALAPPDATA\Programs\DockerDesktop\resources\bin\docker.exe" ps -a --format 'table {{.Names}}\t{{.Image}}\t{{.Status}}\t{{.Ports}}'` | Contexte `desktop-linux`, liste complète. | Bases de données, Redis, Kafka, Eureka, API et consommateur de fraude actifs. | Tous les conteneurs attendus sont actifs, les deux tâches d’initialisation sont en `Exited (0)`. Les anciens conteneurs arrêtés apparaissent dans l’inventaire. Identité, facturation et passerelle tournent sous Maven. | `PASS` | — |
| Tableau de bord et inscriptions Eureka | `curl.exe --silent --show-error --include --max-time 10 http://localhost:8761/` puis `curl.exe --silent --show-error --include --max-time 10 --header 'Accept: application/json' http://localhost:8761/eureka/apps` | GET anonymes. | HTTP `200` pour le tableau et le registre. Une instance `UP` par service métier G1. | Deux réponses HTTP `200`. `MS-IDENTITE-INS`, `MS-FACTURATION-AMO`, `MS-IA-FRAUDE` et `API-GATEWAY` sont `UP`. | `PASS` | — |
| Santé de la passerelle | `curl.exe --silent --show-error --include --max-time 10 http://localhost:8080/actuator/health` | GET anonyme. | HTTP `200` et `status` égal à `UP`. | HTTP `200 OK`, `status` égal à `UP`. | `PASS` | — |

Aucun événement Kafka n’a été produit ou consommé par les quatre contrôles. Les sujets ont été initialisés pendant le démarrage.

#### Observations de démarrage

- Les ports hôte `3306` et `5432` étaient déjà occupés. Les bases G1 publient `13306` et `15432`. Kafka expose `9092` sur la boucle locale et conserve son adresse interne `kafka:9092`.
- Le premier build du Compose racine a échoué avec `error from sender: open D:\GI3\Smart-Health-Nation-Microservices\.pytest_cache: Access is denied.` La relance a réussi avec une copie des entrées de build dans un dossier temporaire et une surcharge Compose en mémoire.
- La recherche Windows a uniquement trouvé Temurin 17. Les trois services Spring ont été démarrés avec Temurin 21.0.13.1 portable après vérification SHA-256. `JAVA_HOME` et `PATH` ont été définis dans les processus de lancement.

#### Sortie brute de la relance — inventaire Docker

```text
NAMES                                                    IMAGE                                                  STATUS                          PORTS
smart-health-nation-microservices-ms-ia-fraude-1         smart-health-nation-microservices-ms-ia-fraude         Up About a minute (healthy)     127.0.0.1:8003->8003/tcp
smart-health-nation-microservices-kafka-1                apache/kafka:4.4.0                                     Up About a minute (healthy)     127.0.0.1:9092->29092/tcp
smart-health-nation-microservices-ms-ia-fraude-kafka-1   smart-health-nation-microservices-ms-ia-fraude-kafka   Up About a minute               8003/tcp
service-registry                                         smart-health-nation-microservices-service-registry     Up About a minute (healthy)     0.0.0.0:8761->8761/tcp, [::]:8761->8761/tcp
api-gateway-redis                                        redis:7-alpine                                         Up 5 minutes (healthy)          127.0.0.1:6379->6379/tcp
ms-facturation-amo-postgres                              postgres:16                                            Up 5 minutes (healthy)          0.0.0.0:15432->5432/tcp, [::]:15432->5432/tcp
ms-identite-ins-mysql                                    mysql:8.4                                              Up 5 minutes (healthy)          127.0.0.1:13306->3306/tcp
smart-health-nation-microservices-ms-identite-ins-1      smart-health-nation-microservices-ms-identite-ins      Exited (143) 4 days ago         
smart-health-nation-microservices-kafka-fraude-init-1    apache/kafka:4.4.0                                     Exited (0) About a minute ago   
smart-health-nation-microservices-api-gateway-1          smart-health-nation-microservices-api-gateway          Exited (143) 4 days ago         
smart-health-nation-microservices-ms-facturation-amo-1   smart-health-nation-microservices-ms-facturation-amo   Exited (143) 4 days ago         
smart-health-nation-microservices-fraude-db-init-1       postgres:16                                            Exited (0) About a minute ago   
ms-entrepot-omop                                         smart-health-nation-microservices-ms-entrepot-omop     Exited (0) 4 days ago           
smart-health-nation-microservices-postgres-amo-1         postgres:16                                            Exited (0) 4 days ago           
smart-health-nation-microservices-postgres-fraude-1      postgres:16                                            Up About a minute (healthy)     5432/tcp
data-hub-postgres                                        postgres:16                                            Exited (0) 4 days ago           
smart-health-nation-microservices-redis-verification-1   redis:7-alpine                                         Exited (0) 4 days ago           
smart-health-nation-microservices-mysql-identite-1       mysql:8.4                                              Exited (137) 4 days ago         
g1-ms-ia-fraude                                          smarthealth-g1-fraude:local                            Exited (0) 7 days ago           
```

#### Sortie brute de la relance — tableau de bord Eureka

```text
HTTP/1.1 200 
Content-Type: text/html;charset=UTF-8
Content-Language: en-US
Transfer-Encoding: chunked
Date: Wed, 09 Dec 2026 23:09:37 GMT

<!doctype html>
<html lang="en">
  <head>
    <base href="/">
    <meta charset="utf-8">
    <title>Eureka</title>
    <meta name="description" content="">
    <meta name="viewport" content="width=device-width">

    <link rel="stylesheet" href="eureka/css/wro.css">

  </head>

  <body id="one">
    <script type="text/javascript">
      if ( document.documentMode ) {
         document.write('<p>You are using an <strong>outdated</strong> browser. Please upgrade your browser to improve your experience.</p>');
      }
    </script>

<nav class="navbar navbar-expand-md navbar-dark" role="navigation">
  <div class="container">
    <a class="navbar-brand my-auto" href=""><span></span></a>
    <button type="button" class="navbar-toggler" data-bs-toggle="collapse" data-bs-target="#navbarContent" aria-controls="navbarSupportedContent" aria-expanded="false" aria-label="Toggle navigation">
      <span class="navbar-toggler-icon"></span>
    </button>
    <div class="collapse navbar-collapse" id="navbarContent">
      <ul class="navbar-nav ms-auto">
        <li class="nav-item">
          <a class="nav-link px-2" href="">Home</a>
        </li>
        <li class="nav-item">
          <a class="nav-link px-2" href="/lastn">Last 1000 since startup</a>
        </li>
      </ul>
    </div>
  </div>
</nav>


    <div class="container-fluid xd-container">
<h1>System Status</h1>
<div class="row">
  <div class="col-md-6">
    <table id='instances' class="table table-condensed table-striped table-hover">
            <tr>
        <td>Environment</td>
        <td>test</td>
      </tr>
      <tr>
        <td>Data center</td>
        <td>default</td>
      </tr>
    </table>
  </div>
  <div class="col-md-6">
    <table id='instances' class="table table-condensed table-striped table-hover">
      <tr>
        <td>Current time</td>
        <td>2026-12-09T23:09:37 +0000</td>
      </tr>
      <tr>
        <td>Uptime</td>
        <td>00:01</td>
      </tr>
      <tr>
        <td>Lease expiration enabled</td>
        <td>false</td>
      </tr>
      <tr>
        <td>Renews threshold</td>
        <td>8</td>
      </tr>
      <tr>
        <td>Renews (last min)</td>
        <td>2</td>
      </tr>
    </table>
  </div>
</div>


<h1>DS Replicas</h1>
<ul class="list-group mb-3">
</ul>

      <h1>Instances currently registered with Eureka</h1>
      <table id='instances' class="table table-striped table-hover">
        <thead>
          <tr><th>Application</th><th>AMIs</th><th>Availability Zones</th><th>Status</th></tr>
        </thead>
        <tbody>
              <tr>
                <td><b>API-GATEWAY</b></td>
                <td>
                    <b>n/a</b> (1)
                </td>
                <td>
                    <b></b> (1)
                </td>
                <td>
                    <b>UP</b> (1) -
                        <a href="http://127.0.0.1:8080/actuator/info" target="_blank">api-gateway:127.0.0.1:8080</a>

                </td>
              </tr>
              <tr>
                <td><b>MS-FACTURATION-AMO</b></td>
                <td>
                    <b>n/a</b> (1)
                </td>
                <td>
                    <b></b> (1)
                </td>
                <td>
                    <b>UP</b> (1) -
                        <a href="http://127.0.0.1:8002/actuator/info" target="_blank">ALAE.mshome.net:ms-facturation-amo:8002</a>

                </td>
              </tr>
              <tr>
                <td><b>MS-IA-FRAUDE</b></td>
                <td>
                    <b>n/a</b> (1)
                </td>
                <td>
                    <b></b> (1)
                </td>
                <td>
                    <b>UP</b> (1) -
                        <a href="http://127.0.0.1:8003/docs" target="_blank">ms-ia-fraude:127.0.0.1:8003</a>

                </td>
              </tr>
              <tr>
                <td><b>MS-IDENTITE-INS</b></td>
                <td>
                    <b>n/a</b> (1)
                </td>
                <td>
                    <b></b> (1)
                </td>
                <td>
                    <b>UP</b> (1) -
                        <a href="http://127.0.0.1:8001/actuator/info" target="_blank">ms-identite-ins:127.0.0.1:8001</a>

                </td>
              </tr>

        </tbody>
      </table>

      <h1>General Info</h1>

      <table id='generalInfo' class="table table-striped table-hover">
        <thead>
          <tr><th>Name</th><th>Value</th></tr>
        </thead>
        <tbody>
            <tr>
              <td>total-avail-memory</td><td>104mb</td>
            </tr>
            <tr>
              <td>num-of-cpus</td><td>12</td>
            </tr>
            <tr>
              <td>current-memory-usage</td><td>51mb (49%)</td>
            </tr>
            <tr>
              <td>server-uptime</td><td>00:01</td>
            </tr>
            <tr>
              <td>registered-replicas</td><td></td>
            </tr>
            <tr>
              <td>unavailable-replicas</td><td></td>
            </tr>
            <tr>
              <td>available-replicas</td><td></td>
            </tr>
        </tbody>
      </table>

      <h1>Instance Info</h1>

      <table id='instanceInfo' class="table table-striped table-hover">
        <thead>
          <tr><th>Name</th><th>Value</th></tr>
        <thead>
        <tbody>
            <tr>
              <td>ipAddr</td><td>172.18.0.4</td>
            </tr>
            <tr>
              <td>status</td><td>UP</td>
            </tr>
        </tbody>
      </table>
    </div>
    <script type="text/javascript" src="eureka/js/wro.js" ></script>
  </body>
</html>
```

#### Sortie brute de la relance — registre Eureka JSON

```text
HTTP/1.1 200 
Content-Type: application/json
Content-Length: 3972
Date: Wed, 09 Dec 2026 23:09:37 GMT

{"applications":{"versions__delta":"1","apps__hashcode":"UP_4_","application":[{"name":"MS-FACTURATION-AMO","instance":[{"instanceId":"ALAE.mshome.net:ms-facturation-amo:8002","hostName":"127.0.0.1","app":"MS-FACTURATION-AMO","ipAddr":"127.0.0.1","status":"UP","overriddenStatus":"UNKNOWN","port":{"$":8002,"@enabled":"true"},"securePort":{"$":443,"@enabled":"false"},"countryId":1,"dataCenterInfo":{"@class":"com.netflix.appinfo.InstanceInfo$DefaultDataCenterInfo","name":"MyOwn"},"leaseInfo":{"renewalIntervalInSecs":30,"durationInSecs":90,"registrationTimestamp":1796857736399,"lastRenewalTimestamp":1796857856362,"evictionTimestamp":0,"serviceUpTimestamp":1796857736400},"metadata":{"management.port":"8002"},"homePageUrl":"http://127.0.0.1:8002/","statusPageUrl":"http://127.0.0.1:8002/actuator/info","healthCheckUrl":"http://127.0.0.1:8002/actuator/health","vipAddress":"ms-facturation-amo","secureVipAddress":"ms-facturation-amo","isCoordinatingDiscoveryServer":"false","lastUpdatedTimestamp":"1796857736400","lastDirtyTimestamp":"1796857736342","actionType":"ADDED"}]},{"name":"API-GATEWAY","instance":[{"instanceId":"api-gateway:127.0.0.1:8080","hostName":"127.0.0.1","app":"API-GATEWAY","ipAddr":"127.0.0.1","status":"UP","overriddenStatus":"UNKNOWN","port":{"$":8080,"@enabled":"true"},"securePort":{"$":443,"@enabled":"false"},"countryId":1,"dataCenterInfo":{"@class":"com.netflix.appinfo.InstanceInfo$DefaultDataCenterInfo","name":"MyOwn"},"leaseInfo":{"renewalIntervalInSecs":30,"durationInSecs":90,"registrationTimestamp":1796857759036,"lastRenewalTimestamp":1796857759036,"evictionTimestamp":0,"serviceUpTimestamp":1796857759036},"metadata":{"management.port":"8080"},"homePageUrl":"http://127.0.0.1:8080/","statusPageUrl":"http://127.0.0.1:8080/actuator/info","healthCheckUrl":"http://127.0.0.1:8080/actuator/health","vipAddress":"api-gateway","secureVipAddress":"api-gateway","isCoordinatingDiscoveryServer":"false","lastUpdatedTimestamp":"1796857759036","lastDirtyTimestamp":"1796857758960","actionType":"ADDED"}]},{"name":"MS-IA-FRAUDE","instance":[{"instanceId":"ms-ia-fraude:127.0.0.1:8003","hostName":"localhost","app":"MS-IA-FRAUDE","ipAddr":"127.0.0.1","status":"UP","overriddenStatus":"UNKNOWN","port":{"$":8003,"@enabled":"true"},"securePort":{"$":443,"@enabled":"false"},"countryId":1,"dataCenterInfo":{"@class":"com.netflix.appinfo.InstanceInfo$DefaultDataCenterInfo","name":"MyOwn"},"leaseInfo":{"renewalIntervalInSecs":30,"durationInSecs":90,"registrationTimestamp":1796857712286,"lastRenewalTimestamp":1796857832306,"evictionTimestamp":0,"serviceUpTimestamp":1796857712286},"metadata":{"framework":"fastapi"},"homePageUrl":"http://127.0.0.1:8003/","statusPageUrl":"http://127.0.0.1:8003/docs","healthCheckUrl":"http://127.0.0.1:8003/health","vipAddress":"ms-ia-fraude","secureVipAddress":"ms-ia-fraude","isCoordinatingDiscoveryServer":"false","lastUpdatedTimestamp":"1796857712286","lastDirtyTimestamp":"1796857712285","actionType":"ADDED"}]},{"name":"MS-IDENTITE-INS","instance":[{"instanceId":"ms-identite-ins:127.0.0.1:8001","hostName":"127.0.0.1","app":"MS-IDENTITE-INS","ipAddr":"127.0.0.1","status":"UP","overriddenStatus":"UNKNOWN","port":{"$":8001,"@enabled":"true"},"securePort":{"$":443,"@enabled":"false"},"countryId":1,"dataCenterInfo":{"@class":"com.netflix.appinfo.InstanceInfo$DefaultDataCenterInfo","name":"MyOwn"},"leaseInfo":{"renewalIntervalInSecs":30,"durationInSecs":90,"registrationTimestamp":1796857704974,"lastRenewalTimestamp":1796857854733,"evictionTimestamp":0,"serviceUpTimestamp":1796857704977},"metadata":{"management.port":"8001","version":"1.0.0"},"homePageUrl":"http://127.0.0.1:8001/","statusPageUrl":"http://127.0.0.1:8001/actuator/info","healthCheckUrl":"http://127.0.0.1:8001/actuator/health","vipAddress":"ms-identite-ins","secureVipAddress":"ms-identite-ins","isCoordinatingDiscoveryServer":"false","lastUpdatedTimestamp":"1796857704978","lastDirtyTimestamp":"1796857704657","actionType":"ADDED"}]}]}}
```

#### Sortie brute de la relance — santé de la passerelle

```text
HTTP/1.1 200 OK
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
Content-Type: application/vnd.spring-boot.actuator.v3+json
Content-Length: 60
X-Correlation-ID: 7090b542-add4-43eb-a45f-8f90ad8b4c28
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Content-Type-Options: nosniff
X-Frame-Options: DENY
X-XSS-Protection: 0
Referrer-Policy: same-origin

{"status":"UP","groups":["liveness","readiness","services"]}
```

## Phase 1 — Authentification, IAM et habilitations

Périmètre approuvé pour TC-02 : connexion citoyenne par CIN et code à usage unique, puis vérification indépendante des trois statuts DGSN. Le scénario initial avec fichier de clé et PIN reste hors de cette exécution.

| Cas | Commande / point d’accès | Entrée | Résultat attendu | Résultat réel | Statut | Cause racine si échec |
| --- | --- | --- | --- | --- | --- | --- |
| TC-01 — Connexion par rôle | Passerelle `:8080`, OIDC `/oauth2/authorize`, `/login`, `/login/otp/**`, `/oauth2/token` | `SUPER_ADMIN`, `QA260001`, `QA260002`, `QA260003` | JWT obtenu et `sub`, rôle et `exp` vérifiés pour chaque rôle. | Quatre échanges HTTP `200`. Rôles émis : `SUPER_ADMIN`, `AGENT_AMO`, `ANALYSTE_FRAUDE`, `ADMIN_PHARMACIE`. | `PASS` | — |
| TC-02 — Connexion citoyenne et simulateur DGSN | CIN et OTP, puis `GET /api/v1/ins/mock-dgsn/verify?cnie=…` via `:8080` | Citoyen `CD789012` puis DGSN avec `AB123456`, `ST999999`, `ZZ000000` sous `AGENT_AMO` | JWT `PATIENT`, trois réponses HTTP `200` avec `VALID`, `STOLEN`, `NOT_FOUND`. | Les quatre résultats attendus ont été observés. | `PASS` | — |
| TC-03 — Contrôle des habilitations | `GET /api/v1/fraud/cases` via `:8080` | Aucun JWT, `ADMIN_PHARMACIE`, puis `AGENT_AMO` | `401` avec `WWW-Authenticate: Bearer`, `403` et `200`. | HTTP `401 Unauthorized` avec `WWW-Authenticate: Bearer`, `403 Forbidden` et `200 OK`. | `PASS` | — |

### Exécution via la passerelle locale

Les interfaces étaient à l’arrêt. Le client public `g1-portal` a utilisé PKCE S256 et l’adresse de retour enregistrée `http://localhost:5174/auth/callback`. Le harnais a lu cette adresse dans l’en-tête `Location`, vérifié `state` et échangé le code via la passerelle.

La base locale ne contenait que `SUPER_ADMIN`. Les créations des comptes synthétiques `QA260001`, `QA260002`, `QA260003` et du compte citoyen lié à `CD789012` ont toutes renvoyé HTTP `201`. Le compte `superadmin@smart-health.local` a utilisé le mot de passe du profil `dev`. Les autres comptes se sont authentifiés par CIN et code à usage unique, lu dans le journal local de développement.

Les valeurs des jetons, cookies, codes de connexion, paramètres PKCE sensibles et champs CSRF sont masquées dans les traces. Les codes HTTP et les autres en-têtes et données reçues sont reproduits. Aucun événement Kafka n’a été produit ni consommé.

| Cas | `sub` | `roles` | `authorities` | `exp` (Unix) |
| --- | --- | --- | --- | --- |
| TC-01 | `superadmin@smart-health.local` | `SUPER_ADMIN` | Non présent | `1796859268` |
| TC-01 | `g1-tc01-amo@example.test` | `AGENT_AMO` | Non présent | `1796859271` |
| TC-01 | `g1-tc01-fraude@example.test` | `ANALYSTE_FRAUDE` | Non présent | `1796859272` |
| TC-01 | `g1-tc01-pharmacie@example.test` | `ADMIN_PHARMACIE` | Non présent | `1796859273` |
| TC-02 | `g1-tc02-citoyen@example.test` | `PATIENT` | Non présent | `1796859274` |

#### TC-03 — appel anonyme

```powershell
curl.exe --silent --show-error --include --max-time 10 http://localhost:8080/api/v1/fraud/cases
```

```http
HTTP/1.1 401 Unauthorized
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
WWW-Authenticate: Bearer
Content-Type: application/json
Content-Length: 265
X-Correlation-ID: 1b247917-ce1c-4c6e-96d4-573c5d43e64d
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Content-Type-Options: nosniff
X-Frame-Options: DENY
X-XSS-Protection: 0
Referrer-Policy: same-origin

{"status":401,"error":"Unauthorized","code":"UNAUTHENTICATED","message":"Authentification requise (jeton Bearer valide).","path":"/api/v1/fraud/cases","timestamp":"2026-12-09T23:15:07.999507200Z","correlation_id":"1b247917-ce1c-4c6e-96d4-573c5d43e64d","details":[]}
```

#### Traces des requêtes OIDC, DGSN et RBAC

Pour chaque requête ci-dessous, les options sont passées sur l’entrée standard de `curl.exe --config -`. Les champs des formulaires sensibles sont présentés sous forme décodée pour rendre visibles les paramètres envoyés et les valeurs masquées.

##### 1. TC-01 · GET /oauth2/authorize · HTTP 302

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/oauth2/authorize?response_type=code&client_id=g1-portal&scope=openid&redirect_uri=http%3A%2F%2Flocalhost%3A5174%2Fauth%2Fcallback&state=[masqué]&code_challenge=[masqué]&code_challenge_method=S256"
request = "GET"
header = "Accept: text/html"
```

```http
HTTP/1.1 302 Found
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 19
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Set-Cookie: SESSION=[masqué]; Path=/; HttpOnly; SameSite=Lax
Location: http://localhost:8080/login
Content-Length: 0
Date: Wed, 09 Dec 2026 23:19:27 GMT
X-Correlation-ID: 3432b03a-e815-456e-ad61-360730a8a09e
Referrer-Policy: same-origin

```

##### 2. TC-01 · GET /login · HTTP 200

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/login"
request = "GET"
header = "Accept: text/html"
header = "Cookie: [session de ce parcours]"
```

```http
HTTP/1.1 200 OK
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 19
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: text/html;charset=UTF-8
Content-Length: 1726
Date: Wed, 09 Dec 2026 23:19:27 GMT
X-Correlation-ID: f0cb40f3-98a8-46b8-a1d4-5d06436a5b2c
Referrer-Policy: same-origin

<!doctype html>
<html lang="fr">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <title>Connexion · Smart Health</title>
  <style>
    body { font-family: system-ui, sans-serif; max-width: 26rem; margin: 3rem auto; padding: 0 1rem; }
    label { display: block; margin-top: .75rem; }
    input { width: 100%; padding: .5rem; box-sizing: border-box; }
    button { margin-top: 1rem; padding: .5rem 1rem; }
    button.link { background: none; border: none; color: #0645ad; padding: 0; cursor: pointer; }
    details { margin-top: 2rem; }
    .error { color: #b00020; } .info { color: #1b5e20; }
  </style>
</head>
<body>
<h1>Connexion</h1>
<form method="post" action="login/otp/send">
  <label for="cin">Numéro de CIN</label>
  <input id="cin" name="cin" type="text" required autofocus autocomplete="username"
         placeholder="AB123456" maxlength="16" />
  <input name="_csrf" type="hidden" value="[masqué]" />
  <button type="submit">Recevoir un code par e-mail</button>
</form>
<details>
  <summary>Administrateur</summary>
  <form method="post" action="login">
    <label for="username">E-mail</label>
    <input id="username" name="username" type="email" required autocomplete="email" />
    <label for="password">Mot de passe</label>
    <input id="password" name="password" type="password" required autocomplete="current-password" />
    <input name="_csrf" type="hidden" value="[masqué]" />
    <button type="submit">Se connecter</button>
  </form>
</details>

</body>
</html>
```

##### 3. TC-01 · POST /login · HTTP 302

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/login"
request = "POST"
header = "Accept: text/html"
header = "Cookie: [session de ce parcours]"
header = "Content-Type: application/x-www-form-urlencoded"
data-binary = "username=superadmin@smart-health.local&password=[configuration dev]&_csrf=[masqué]"
```

```http
HTTP/1.1 302 Found
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 18
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Set-Cookie: SESSION=[masqué]; Path=/; HttpOnly; SameSite=Lax
Location: http://localhost:8080/oauth2/authorize?response_type=code&client_id=g1-portal&scope=openid&redirect_uri=http%3A%2F%2Flocalhost%3A5174%2Fauth%2Fcallback&state=[masqué]&code_challenge=[masqué]&code_challenge_method=S256&continue
Content-Length: 0
Date: Wed, 09 Dec 2026 23:19:28 GMT
X-Correlation-ID: 9ae3319b-d6c1-4d52-b010-c434a9279f29
Referrer-Policy: same-origin

```

##### 4. TC-01 · GET /oauth2/authorize · HTTP 302

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/oauth2/authorize?response_type=code&client_id=g1-portal&scope=openid&redirect_uri=http%3A%2F%2Flocalhost%3A5174%2Fauth%2Fcallback&state=[masqué]&code_challenge=[masqué]&code_challenge_method=S256&continue"
request = "GET"
header = "Accept: text/html"
header = "Cookie: [session de ce parcours]"
```

```http
HTTP/1.1 302 Found
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 19
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Location: http://localhost:5174/auth/callback?code=[masqué]&state=[masqué]
Content-Length: 0
Date: Wed, 09 Dec 2026 23:19:28 GMT
X-Correlation-ID: 84b53565-3cd8-49b2-bef5-152b48a6a0df
Referrer-Policy: same-origin

```

##### 5. TC-01 · POST /oauth2/token · HTTP 200

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/oauth2/token"
request = "POST"
header = "Accept: application/json"
header = "Content-Type: application/x-www-form-urlencoded"
data-binary = "grant_type=authorization_code&client_id=g1-portal&code=[masqué]&redirect_uri=http://localhost:5174/auth/callback&code_verifier=[masqué]"
```

```http
HTTP/1.1 200 OK
transfer-encoding: chunked
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 9
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 10
X-RateLimit-Replenish-Rate: 1
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: application/json;charset=UTF-8
Date: Wed, 09 Dec 2026 23:19:29 GMT
X-Correlation-ID: 9971cfca-0721-4187-b6d2-6135a0854a12
Referrer-Policy: same-origin

{"access_token":"[masqué]","refresh_token":"[masqué]","scope":"openid","id_token":"[masqué]","token_type":"Bearer","expires_in":899}
```

##### 6. TC-01 préparation · POST /api/v1/ins/comptes/agents-amo · HTTP 201

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/api/v1/ins/comptes/agents-amo"
request = "POST"
header = "Accept: application/json"
header = "Authorization: Bearer [jeton du compte de test]"
header = "Content-Type: application/json"
data-binary = "{\"nom\":\"TestG1\",\"prenom\":\"agents-amo\",\"cin\":\"QA260001\",\"email\":\"g1-tc01-amo@example.test\"}"
```

```http
HTTP/1.1 201 Created
transfer-encoding: chunked
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 39
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 40
X-RateLimit-Replenish-Rate: 20
Location: http://localhost:8080/api/v1/ins/comptes/agents-amo/2
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: application/json
Date: Wed, 09 Dec 2026 23:19:29 GMT
X-Correlation-ID: 915e4076-65d3-4e95-b61b-3528b593e11b
Referrer-Policy: same-origin

{"id":2,"nom":"TestG1","prenom":"agents-amo","cin":"QA260001","email":"g1-tc01-amo@example.test","telephone":null,"roles":["AGENT_AMO"],"statut_compte":"ACTIF","created_at":"2026-12-09T23:19:29.801948100Z","updated_at":"2026-12-09T23:19:29.801948100Z","created_by":"superadmin@smart-health.local","updated_by":"superadmin@smart-health.local"}
```

##### 7. TC-01 préparation · POST /api/v1/ins/comptes/analystes-fraude · HTTP 201

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/api/v1/ins/comptes/analystes-fraude"
request = "POST"
header = "Accept: application/json"
header = "Authorization: Bearer [jeton du compte de test]"
header = "Content-Type: application/json"
data-binary = "{\"nom\":\"TestG1\",\"prenom\":\"analystes-fraude\",\"cin\":\"QA260002\",\"email\":\"g1-tc01-fraude@example.test\"}"
```

```http
HTTP/1.1 201 Created
transfer-encoding: chunked
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 38
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 40
X-RateLimit-Replenish-Rate: 20
Location: http://localhost:8080/api/v1/ins/comptes/analystes-fraude/3
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: application/json
Date: Wed, 09 Dec 2026 23:19:29 GMT
X-Correlation-ID: e13732a2-9e2c-4316-b6dd-27d999a9e2c5
Referrer-Policy: same-origin

{"id":3,"nom":"TestG1","prenom":"analystes-fraude","cin":"QA260002","email":"g1-tc01-fraude@example.test","telephone":null,"roles":["ANALYSTE_FRAUDE"],"statut_compte":"ACTIF","created_at":"2026-12-09T23:19:29.926442100Z","updated_at":"2026-12-09T23:19:29.926442100Z","created_by":"superadmin@smart-health.local","updated_by":"superadmin@smart-health.local"}
```

##### 8. TC-01 préparation · POST /api/v1/ins/comptes/admins-pharmacie · HTTP 201

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/api/v1/ins/comptes/admins-pharmacie"
request = "POST"
header = "Accept: application/json"
header = "Authorization: Bearer [jeton du compte de test]"
header = "Content-Type: application/json"
data-binary = "{\"nom\":\"TestG1\",\"prenom\":\"admins-pharmacie\",\"cin\":\"QA260003\",\"email\":\"g1-tc01-pharmacie@example.test\"}"
```

```http
HTTP/1.1 201 Created
transfer-encoding: chunked
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 39
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 40
X-RateLimit-Replenish-Rate: 20
Location: http://localhost:8080/api/v1/ins/comptes/admins-pharmacie/4
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: application/json
Date: Wed, 09 Dec 2026 23:19:30 GMT
X-Correlation-ID: 5b37cf71-69a7-4bba-833e-442e7a658727
Referrer-Policy: same-origin

{"id":4,"nom":"TestG1","prenom":"admins-pharmacie","cin":"QA260003","email":"g1-tc01-pharmacie@example.test","telephone":null,"roles":["ADMIN_PHARMACIE"],"statut_compte":"ACTIF","created_at":"2026-12-09T23:19:30.055583200Z","updated_at":"2026-12-09T23:19:30.055583200Z","created_by":"superadmin@smart-health.local","updated_by":"superadmin@smart-health.local"}
```

##### 9. TC-02 préparation · POST /api/v1/ins/comptes/patients · HTTP 201

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/api/v1/ins/comptes/patients"
request = "POST"
header = "Accept: application/json"
header = "Authorization: Bearer [jeton du compte de test]"
header = "Content-Type: application/json"
data-binary = "{\"ins\":\"INS-MA-2026-77120345\",\"email\":\"g1-tc02-citoyen@example.test\"}"
```

```http
HTTP/1.1 201 Created
transfer-encoding: chunked
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 38
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 40
X-RateLimit-Replenish-Rate: 20
Location: http://localhost:8080/api/v1/ins/comptes/patients/5
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: application/json
Date: Wed, 09 Dec 2026 23:19:30 GMT
X-Correlation-ID: 303346e3-c0e8-49b2-b11a-5d97a22ca949
Referrer-Policy: same-origin

{"compte":{"id":5,"nom":"BENALI","prenom":"Salma","cin":"CD789012","email":"g1-tc02-citoyen@example.test","telephone":null,"roles":["PATIENT"],"statut_compte":"ACTIF","created_at":"2026-12-09T23:19:30.216111700Z","updated_at":"2026-12-09T23:19:30.216111700Z","created_by":"superadmin@smart-health.local","updated_by":"superadmin@smart-health.local"},"ins":"INS-MA-2026-77120345"}
```

##### 10. TC-01 · GET /oauth2/authorize · HTTP 302

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/oauth2/authorize?response_type=code&client_id=g1-portal&scope=openid&redirect_uri=http%3A%2F%2Flocalhost%3A5174%2Fauth%2Fcallback&state=[masqué]&code_challenge=[masqué]&code_challenge_method=S256"
request = "GET"
header = "Accept: text/html"
```

```http
HTTP/1.1 302 Found
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 19
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Set-Cookie: SESSION=[masqué]; Path=/; HttpOnly; SameSite=Lax
Location: http://localhost:8080/login
Content-Length: 0
Date: Wed, 09 Dec 2026 23:19:30 GMT
X-Correlation-ID: f228b411-caf1-4467-a4e2-c85565c39686
Referrer-Policy: same-origin

```

##### 11. TC-01 · GET /login · HTTP 200

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/login"
request = "GET"
header = "Accept: text/html"
header = "Cookie: [session de ce parcours]"
```

```http
HTTP/1.1 200 OK
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 18
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: text/html;charset=UTF-8
Content-Length: 1726
Date: Wed, 09 Dec 2026 23:19:30 GMT
X-Correlation-ID: 3b939d9c-3249-4eb8-ad61-8a32c464d1a8
Referrer-Policy: same-origin

<!doctype html>
<html lang="fr">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <title>Connexion · Smart Health</title>
  <style>
    body { font-family: system-ui, sans-serif; max-width: 26rem; margin: 3rem auto; padding: 0 1rem; }
    label { display: block; margin-top: .75rem; }
    input { width: 100%; padding: .5rem; box-sizing: border-box; }
    button { margin-top: 1rem; padding: .5rem 1rem; }
    button.link { background: none; border: none; color: #0645ad; padding: 0; cursor: pointer; }
    details { margin-top: 2rem; }
    .error { color: #b00020; } .info { color: #1b5e20; }
  </style>
</head>
<body>
<h1>Connexion</h1>
<form method="post" action="login/otp/send">
  <label for="cin">Numéro de CIN</label>
  <input id="cin" name="cin" type="text" required autofocus autocomplete="username"
         placeholder="AB123456" maxlength="16" />
  <input name="_csrf" type="hidden" value="[masqué]" />
  <button type="submit">Recevoir un code par e-mail</button>
</form>
<details>
  <summary>Administrateur</summary>
  <form method="post" action="login">
    <label for="username">E-mail</label>
    <input id="username" name="username" type="email" required autocomplete="email" />
    <label for="password">Mot de passe</label>
    <input id="password" name="password" type="password" required autocomplete="current-password" />
    <input name="_csrf" type="hidden" value="[masqué]" />
    <button type="submit">Se connecter</button>
  </form>
</details>

</body>
</html>
```

##### 12. TC-01 · POST /login/otp/send · HTTP 302

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/login/otp/send"
request = "POST"
header = "Accept: text/html"
header = "Cookie: [session de ce parcours]"
header = "Content-Type: application/x-www-form-urlencoded"
data-binary = "cin=QA260001&_csrf=[masqué]"
```

```http
HTTP/1.1 302 Found
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 17
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Location: http://localhost:8080/login/otp
Content-Language: en-US
Content-Length: 0
Date: Wed, 09 Dec 2026 23:19:30 GMT
X-Correlation-ID: 0119f9e0-abf8-4b08-90a3-a589e93b6a02
Referrer-Policy: same-origin

```

##### 13. TC-01 · GET /login/otp · HTTP 200

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/login/otp"
request = "GET"
header = "Accept: text/html"
header = "Cookie: [session de ce parcours]"
```

```http
HTTP/1.1 200 OK
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 16
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: text/html;charset=UTF-8
Content-Length: 1630
Date: Wed, 09 Dec 2026 23:19:30 GMT
X-Correlation-ID: 7d79d15a-b7a0-4a31-88af-d9601af713c5
Referrer-Policy: same-origin

<!doctype html>
<html lang="fr">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <title>Code de connexion · Smart Health</title>
  <style>
    body { font-family: system-ui, sans-serif; max-width: 26rem; margin: 3rem auto; padding: 0 1rem; }
    label { display: block; margin-top: .75rem; }
    input { width: 100%; padding: .5rem; box-sizing: border-box; }
    button { margin-top: 1rem; padding: .5rem 1rem; }
    button.link { background: none; border: none; color: #0645ad; padding: 0; cursor: pointer; }
    details { margin-top: 2rem; }
    .error { color: #b00020; } .info { color: #1b5e20; }
  </style>
</head>
<body>
<p class="info">Si un compte correspond au CIN QA260001, un code a été envoyé à son adresse e-mail.</p><h1>Code de connexion</h1>
<form method="post" action="otp">
  <label for="code">Code reçu par e-mail</label>
  <input id="code" name="code" type="text" inputmode="numeric" pattern="[0-9]*" required autofocus
         autocomplete="one-time-code" maxlength="10" />
  <input name="_csrf" type="hidden" value="[masqué]" />
  <button type="submit">Se connecter</button>
</form>
<form method="post" action="otp/send">
  <input name="cin" type="hidden" value="QA260001" />
  <input name="_csrf" type="hidden" value="[masqué]" />
  <button type="submit" class="link">Renvoyer un code</button>
</form>
<p><a href="../login">Changer de CIN</a></p>

</body>
</html>
```

##### 14. TC-01 · POST /login/otp · HTTP 302

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/login/otp"
request = "POST"
header = "Accept: text/html"
header = "Cookie: [session de ce parcours]"
header = "Content-Type: application/x-www-form-urlencoded"
data-binary = "code=[journal dev]&cin=QA260001&_csrf=[masqué]"
```

```http
HTTP/1.1 302 Found
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 19
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Set-Cookie: SESSION=[masqué]; Path=/; HttpOnly; SameSite=Lax
Location: http://localhost:8080/oauth2/authorize?response_type=code&client_id=g1-portal&scope=openid&redirect_uri=http%3A%2F%2Flocalhost%3A5174%2Fauth%2Fcallback&state=[masqué]&code_challenge=[masqué]&code_challenge_method=S256&continue
Content-Length: 0
Date: Wed, 09 Dec 2026 23:19:31 GMT
X-Correlation-ID: 6bef336b-ea57-448b-b9ee-8c3de8a85feb
Referrer-Policy: same-origin

```

##### 15. TC-01 · GET /oauth2/authorize · HTTP 302

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/oauth2/authorize?response_type=code&client_id=g1-portal&scope=openid&redirect_uri=http%3A%2F%2Flocalhost%3A5174%2Fauth%2Fcallback&state=[masqué]&code_challenge=[masqué]&code_challenge_method=S256&continue"
request = "GET"
header = "Accept: text/html"
header = "Cookie: [session de ce parcours]"
```

```http
HTTP/1.1 302 Found
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 18
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Location: http://localhost:5174/auth/callback?code=[masqué]&state=[masqué]
Content-Length: 0
Date: Wed, 09 Dec 2026 23:19:31 GMT
X-Correlation-ID: 2e748249-364a-410f-b734-5d80ffab058b
Referrer-Policy: same-origin

```

##### 16. TC-01 · POST /oauth2/token · HTTP 200

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/oauth2/token"
request = "POST"
header = "Accept: application/json"
header = "Content-Type: application/x-www-form-urlencoded"
data-binary = "grant_type=authorization_code&client_id=g1-portal&code=[masqué]&redirect_uri=http://localhost:5174/auth/callback&code_verifier=[masqué]"
```

```http
HTTP/1.1 200 OK
transfer-encoding: chunked
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 9
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 10
X-RateLimit-Replenish-Rate: 1
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: application/json;charset=UTF-8
Date: Wed, 09 Dec 2026 23:19:31 GMT
X-Correlation-ID: 8fa31d24-764a-45fa-b2b3-019ce56f2cec
Referrer-Policy: same-origin

{"access_token":"[masqué]","refresh_token":"[masqué]","scope":"openid","id_token":"[masqué]","token_type":"Bearer","expires_in":900}
```

##### 17. TC-01 · GET /oauth2/authorize · HTTP 302

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/oauth2/authorize?response_type=code&client_id=g1-portal&scope=openid&redirect_uri=http%3A%2F%2Flocalhost%3A5174%2Fauth%2Fcallback&state=[masqué]&code_challenge=[masqué]&code_challenge_method=S256"
request = "GET"
header = "Accept: text/html"
```

```http
HTTP/1.1 302 Found
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 17
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Set-Cookie: SESSION=[masqué]; Path=/; HttpOnly; SameSite=Lax
Location: http://localhost:8080/login
Content-Length: 0
Date: Wed, 09 Dec 2026 23:19:31 GMT
X-Correlation-ID: e80c23db-dcc8-483a-9821-0b304d9ffce0
Referrer-Policy: same-origin

```

##### 18. TC-01 · GET /login · HTTP 200

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/login"
request = "GET"
header = "Accept: text/html"
header = "Cookie: [session de ce parcours]"
```

```http
HTTP/1.1 200 OK
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 16
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: text/html;charset=UTF-8
Content-Length: 1726
Date: Wed, 09 Dec 2026 23:19:31 GMT
X-Correlation-ID: 250300d4-f9a0-4516-9946-d31034932352
Referrer-Policy: same-origin

<!doctype html>
<html lang="fr">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <title>Connexion · Smart Health</title>
  <style>
    body { font-family: system-ui, sans-serif; max-width: 26rem; margin: 3rem auto; padding: 0 1rem; }
    label { display: block; margin-top: .75rem; }
    input { width: 100%; padding: .5rem; box-sizing: border-box; }
    button { margin-top: 1rem; padding: .5rem 1rem; }
    button.link { background: none; border: none; color: #0645ad; padding: 0; cursor: pointer; }
    details { margin-top: 2rem; }
    .error { color: #b00020; } .info { color: #1b5e20; }
  </style>
</head>
<body>
<h1>Connexion</h1>
<form method="post" action="login/otp/send">
  <label for="cin">Numéro de CIN</label>
  <input id="cin" name="cin" type="text" required autofocus autocomplete="username"
         placeholder="AB123456" maxlength="16" />
  <input name="_csrf" type="hidden" value="[masqué]" />
  <button type="submit">Recevoir un code par e-mail</button>
</form>
<details>
  <summary>Administrateur</summary>
  <form method="post" action="login">
    <label for="username">E-mail</label>
    <input id="username" name="username" type="email" required autocomplete="email" />
    <label for="password">Mot de passe</label>
    <input id="password" name="password" type="password" required autocomplete="current-password" />
    <input name="_csrf" type="hidden" value="[masqué]" />
    <button type="submit">Se connecter</button>
  </form>
</details>

</body>
</html>
```

##### 19. TC-01 · POST /login/otp/send · HTTP 302

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/login/otp/send"
request = "POST"
header = "Accept: text/html"
header = "Cookie: [session de ce parcours]"
header = "Content-Type: application/x-www-form-urlencoded"
data-binary = "cin=QA260002&_csrf=[masqué]"
```

```http
HTTP/1.1 302 Found
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 15
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Location: http://localhost:8080/login/otp
Content-Language: en-US
Content-Length: 0
Date: Wed, 09 Dec 2026 23:19:31 GMT
X-Correlation-ID: 1ec9579f-2b0b-4610-b41c-de4ba61fd9df
Referrer-Policy: same-origin

```

##### 20. TC-01 · GET /login/otp · HTTP 200

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/login/otp"
request = "GET"
header = "Accept: text/html"
header = "Cookie: [session de ce parcours]"
```

```http
HTTP/1.1 200 OK
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 19
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: text/html;charset=UTF-8
Content-Length: 1630
Date: Wed, 09 Dec 2026 23:19:32 GMT
X-Correlation-ID: 3c98a904-361f-46e8-ad0d-16f87ebbd5f9
Referrer-Policy: same-origin

<!doctype html>
<html lang="fr">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <title>Code de connexion · Smart Health</title>
  <style>
    body { font-family: system-ui, sans-serif; max-width: 26rem; margin: 3rem auto; padding: 0 1rem; }
    label { display: block; margin-top: .75rem; }
    input { width: 100%; padding: .5rem; box-sizing: border-box; }
    button { margin-top: 1rem; padding: .5rem 1rem; }
    button.link { background: none; border: none; color: #0645ad; padding: 0; cursor: pointer; }
    details { margin-top: 2rem; }
    .error { color: #b00020; } .info { color: #1b5e20; }
  </style>
</head>
<body>
<p class="info">Si un compte correspond au CIN QA260002, un code a été envoyé à son adresse e-mail.</p><h1>Code de connexion</h1>
<form method="post" action="otp">
  <label for="code">Code reçu par e-mail</label>
  <input id="code" name="code" type="text" inputmode="numeric" pattern="[0-9]*" required autofocus
         autocomplete="one-time-code" maxlength="10" />
  <input name="_csrf" type="hidden" value="[masqué]" />
  <button type="submit">Se connecter</button>
</form>
<form method="post" action="otp/send">
  <input name="cin" type="hidden" value="QA260002" />
  <input name="_csrf" type="hidden" value="[masqué]" />
  <button type="submit" class="link">Renvoyer un code</button>
</form>
<p><a href="../login">Changer de CIN</a></p>

</body>
</html>
```

##### 21. TC-01 · POST /login/otp · HTTP 302

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/login/otp"
request = "POST"
header = "Accept: text/html"
header = "Cookie: [session de ce parcours]"
header = "Content-Type: application/x-www-form-urlencoded"
data-binary = "code=[journal dev]&cin=QA260002&_csrf=[masqué]"
```

```http
HTTP/1.1 302 Found
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 18
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Set-Cookie: SESSION=[masqué]; Path=/; HttpOnly; SameSite=Lax
Location: http://localhost:8080/oauth2/authorize?response_type=code&client_id=g1-portal&scope=openid&redirect_uri=http%3A%2F%2Flocalhost%3A5174%2Fauth%2Fcallback&state=[masqué]&code_challenge=[masqué]&code_challenge_method=S256&continue
Content-Length: 0
Date: Wed, 09 Dec 2026 23:19:32 GMT
X-Correlation-ID: 4e7af541-df05-4b2b-a116-9cdc19ba1211
Referrer-Policy: same-origin

```

##### 22. TC-01 · GET /oauth2/authorize · HTTP 302

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/oauth2/authorize?response_type=code&client_id=g1-portal&scope=openid&redirect_uri=http%3A%2F%2Flocalhost%3A5174%2Fauth%2Fcallback&state=[masqué]&code_challenge=[masqué]&code_challenge_method=S256&continue"
request = "GET"
header = "Accept: text/html"
header = "Cookie: [session de ce parcours]"
```

```http
HTTP/1.1 302 Found
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 17
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Location: http://localhost:5174/auth/callback?code=[masqué]&state=[masqué]
Content-Length: 0
Date: Wed, 09 Dec 2026 23:19:32 GMT
X-Correlation-ID: ad420d71-0ade-4d5d-9336-c79f58d64a54
Referrer-Policy: same-origin

```

##### 23. TC-01 · POST /oauth2/token · HTTP 200

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/oauth2/token"
request = "POST"
header = "Accept: application/json"
header = "Content-Type: application/x-www-form-urlencoded"
data-binary = "grant_type=authorization_code&client_id=g1-portal&code=[masqué]&redirect_uri=http://localhost:5174/auth/callback&code_verifier=[masqué]"
```

```http
HTTP/1.1 200 OK
transfer-encoding: chunked
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 9
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 10
X-RateLimit-Replenish-Rate: 1
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: application/json;charset=UTF-8
Date: Wed, 09 Dec 2026 23:19:32 GMT
X-Correlation-ID: fe0b21f6-8c1b-4606-b675-8ba750b6d26f
Referrer-Policy: same-origin

{"access_token":"[masqué]","refresh_token":"[masqué]","scope":"openid","id_token":"[masqué]","token_type":"Bearer","expires_in":900}
```

##### 24. TC-01 · GET /oauth2/authorize · HTTP 302

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/oauth2/authorize?response_type=code&client_id=g1-portal&scope=openid&redirect_uri=http%3A%2F%2Flocalhost%3A5174%2Fauth%2Fcallback&state=[masqué]&code_challenge=[masqué]&code_challenge_method=S256"
request = "GET"
header = "Accept: text/html"
```

```http
HTTP/1.1 302 Found
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 16
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Set-Cookie: SESSION=[masqué]; Path=/; HttpOnly; SameSite=Lax
Location: http://localhost:8080/login
Content-Length: 0
Date: Wed, 09 Dec 2026 23:19:32 GMT
X-Correlation-ID: e1de7951-a2d8-4870-903a-92fec81c3b0b
Referrer-Policy: same-origin

```

##### 25. TC-01 · GET /login · HTTP 200

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/login"
request = "GET"
header = "Accept: text/html"
header = "Cookie: [session de ce parcours]"
```

```http
HTTP/1.1 200 OK
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 15
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: text/html;charset=UTF-8
Content-Length: 1726
Date: Wed, 09 Dec 2026 23:19:32 GMT
X-Correlation-ID: 829d08db-82d5-43d4-bb6b-07dbf235c95b
Referrer-Policy: same-origin

<!doctype html>
<html lang="fr">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <title>Connexion · Smart Health</title>
  <style>
    body { font-family: system-ui, sans-serif; max-width: 26rem; margin: 3rem auto; padding: 0 1rem; }
    label { display: block; margin-top: .75rem; }
    input { width: 100%; padding: .5rem; box-sizing: border-box; }
    button { margin-top: 1rem; padding: .5rem 1rem; }
    button.link { background: none; border: none; color: #0645ad; padding: 0; cursor: pointer; }
    details { margin-top: 2rem; }
    .error { color: #b00020; } .info { color: #1b5e20; }
  </style>
</head>
<body>
<h1>Connexion</h1>
<form method="post" action="login/otp/send">
  <label for="cin">Numéro de CIN</label>
  <input id="cin" name="cin" type="text" required autofocus autocomplete="username"
         placeholder="AB123456" maxlength="16" />
  <input name="_csrf" type="hidden" value="[masqué]" />
  <button type="submit">Recevoir un code par e-mail</button>
</form>
<details>
  <summary>Administrateur</summary>
  <form method="post" action="login">
    <label for="username">E-mail</label>
    <input id="username" name="username" type="email" required autocomplete="email" />
    <label for="password">Mot de passe</label>
    <input id="password" name="password" type="password" required autocomplete="current-password" />
    <input name="_csrf" type="hidden" value="[masqué]" />
    <button type="submit">Se connecter</button>
  </form>
</details>

</body>
</html>
```

##### 26. TC-01 · POST /login/otp/send · HTTP 302

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/login/otp/send"
request = "POST"
header = "Accept: text/html"
header = "Cookie: [session de ce parcours]"
header = "Content-Type: application/x-www-form-urlencoded"
data-binary = "cin=QA260003&_csrf=[masqué]"
```

```http
HTTP/1.1 302 Found
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 14
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Location: http://localhost:8080/login/otp
Content-Language: en-US
Content-Length: 0
Date: Wed, 09 Dec 2026 23:19:33 GMT
X-Correlation-ID: 1dc52307-dd68-4461-b8c7-e2d4089fe9ed
Referrer-Policy: same-origin

```

##### 27. TC-01 · GET /login/otp · HTTP 200

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/login/otp"
request = "GET"
header = "Accept: text/html"
header = "Cookie: [session de ce parcours]"
```

```http
HTTP/1.1 200 OK
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 19
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: text/html;charset=UTF-8
Content-Length: 1630
Date: Wed, 09 Dec 2026 23:19:33 GMT
X-Correlation-ID: cccf769c-fd5a-4172-91af-3c16e47322b8
Referrer-Policy: same-origin

<!doctype html>
<html lang="fr">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <title>Code de connexion · Smart Health</title>
  <style>
    body { font-family: system-ui, sans-serif; max-width: 26rem; margin: 3rem auto; padding: 0 1rem; }
    label { display: block; margin-top: .75rem; }
    input { width: 100%; padding: .5rem; box-sizing: border-box; }
    button { margin-top: 1rem; padding: .5rem 1rem; }
    button.link { background: none; border: none; color: #0645ad; padding: 0; cursor: pointer; }
    details { margin-top: 2rem; }
    .error { color: #b00020; } .info { color: #1b5e20; }
  </style>
</head>
<body>
<p class="info">Si un compte correspond au CIN QA260003, un code a été envoyé à son adresse e-mail.</p><h1>Code de connexion</h1>
<form method="post" action="otp">
  <label for="code">Code reçu par e-mail</label>
  <input id="code" name="code" type="text" inputmode="numeric" pattern="[0-9]*" required autofocus
         autocomplete="one-time-code" maxlength="10" />
  <input name="_csrf" type="hidden" value="[masqué]" />
  <button type="submit">Se connecter</button>
</form>
<form method="post" action="otp/send">
  <input name="cin" type="hidden" value="QA260003" />
  <input name="_csrf" type="hidden" value="[masqué]" />
  <button type="submit" class="link">Renvoyer un code</button>
</form>
<p><a href="../login">Changer de CIN</a></p>

</body>
</html>
```

##### 28. TC-01 · POST /login/otp · HTTP 302

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/login/otp"
request = "POST"
header = "Accept: text/html"
header = "Cookie: [session de ce parcours]"
header = "Content-Type: application/x-www-form-urlencoded"
data-binary = "code=[journal dev]&cin=QA260003&_csrf=[masqué]"
```

```http
HTTP/1.1 302 Found
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 18
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Set-Cookie: SESSION=[masqué]; Path=/; HttpOnly; SameSite=Lax
Location: http://localhost:8080/oauth2/authorize?response_type=code&client_id=g1-portal&scope=openid&redirect_uri=http%3A%2F%2Flocalhost%3A5174%2Fauth%2Fcallback&state=[masqué]&code_challenge=[masqué]&code_challenge_method=S256&continue
Content-Length: 0
Date: Wed, 09 Dec 2026 23:19:33 GMT
X-Correlation-ID: 2455c55e-08ae-4b49-b889-bce355f99ce9
Referrer-Policy: same-origin

```

##### 29. TC-01 · GET /oauth2/authorize · HTTP 302

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/oauth2/authorize?response_type=code&client_id=g1-portal&scope=openid&redirect_uri=http%3A%2F%2Flocalhost%3A5174%2Fauth%2Fcallback&state=[masqué]&code_challenge=[masqué]&code_challenge_method=S256&continue"
request = "GET"
header = "Accept: text/html"
header = "Cookie: [session de ce parcours]"
```

```http
HTTP/1.1 302 Found
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 17
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Location: http://localhost:5174/auth/callback?code=[masqué]&state=[masqué]
Content-Length: 0
Date: Wed, 09 Dec 2026 23:19:33 GMT
X-Correlation-ID: 5b066b52-8198-416d-9150-6e7ce8bd75fc
Referrer-Policy: same-origin

```

##### 30. TC-01 · POST /oauth2/token · HTTP 200

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/oauth2/token"
request = "POST"
header = "Accept: application/json"
header = "Content-Type: application/x-www-form-urlencoded"
data-binary = "grant_type=authorization_code&client_id=g1-portal&code=[masqué]&redirect_uri=http://localhost:5174/auth/callback&code_verifier=[masqué]"
```

```http
HTTP/1.1 200 OK
transfer-encoding: chunked
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 9
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 10
X-RateLimit-Replenish-Rate: 1
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: application/json;charset=UTF-8
Date: Wed, 09 Dec 2026 23:19:33 GMT
X-Correlation-ID: 00b70d04-679a-461b-be75-a5f270b2baa9
Referrer-Policy: same-origin

{"access_token":"[masqué]","refresh_token":"[masqué]","scope":"openid","id_token":"[masqué]","token_type":"Bearer","expires_in":899}
```

##### 31. TC-02 · GET /oauth2/authorize · HTTP 302

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/oauth2/authorize?response_type=code&client_id=g1-portal&scope=openid&redirect_uri=http%3A%2F%2Flocalhost%3A5174%2Fauth%2Fcallback&state=[masqué]&code_challenge=[masqué]&code_challenge_method=S256"
request = "GET"
header = "Accept: text/html"
```

```http
HTTP/1.1 302 Found
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 16
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Set-Cookie: SESSION=[masqué]; Path=/; HttpOnly; SameSite=Lax
Location: http://localhost:8080/login
Content-Length: 0
Date: Wed, 09 Dec 2026 23:19:33 GMT
X-Correlation-ID: e09e2ef8-339f-4e14-acf1-048d0dc69865
Referrer-Policy: same-origin

```

##### 32. TC-02 · GET /login · HTTP 200

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/login"
request = "GET"
header = "Accept: text/html"
header = "Cookie: [session de ce parcours]"
```

```http
HTTP/1.1 200 OK
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 15
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: text/html;charset=UTF-8
Content-Length: 1726
Date: Wed, 09 Dec 2026 23:19:33 GMT
X-Correlation-ID: cd15696a-c2f6-4876-9f87-184f76648f3d
Referrer-Policy: same-origin

<!doctype html>
<html lang="fr">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <title>Connexion · Smart Health</title>
  <style>
    body { font-family: system-ui, sans-serif; max-width: 26rem; margin: 3rem auto; padding: 0 1rem; }
    label { display: block; margin-top: .75rem; }
    input { width: 100%; padding: .5rem; box-sizing: border-box; }
    button { margin-top: 1rem; padding: .5rem 1rem; }
    button.link { background: none; border: none; color: #0645ad; padding: 0; cursor: pointer; }
    details { margin-top: 2rem; }
    .error { color: #b00020; } .info { color: #1b5e20; }
  </style>
</head>
<body>
<h1>Connexion</h1>
<form method="post" action="login/otp/send">
  <label for="cin">Numéro de CIN</label>
  <input id="cin" name="cin" type="text" required autofocus autocomplete="username"
         placeholder="AB123456" maxlength="16" />
  <input name="_csrf" type="hidden" value="[masqué]" />
  <button type="submit">Recevoir un code par e-mail</button>
</form>
<details>
  <summary>Administrateur</summary>
  <form method="post" action="login">
    <label for="username">E-mail</label>
    <input id="username" name="username" type="email" required autocomplete="email" />
    <label for="password">Mot de passe</label>
    <input id="password" name="password" type="password" required autocomplete="current-password" />
    <input name="_csrf" type="hidden" value="[masqué]" />
    <button type="submit">Se connecter</button>
  </form>
</details>

</body>
</html>
```

##### 33. TC-02 · POST /login/otp/send · HTTP 302

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/login/otp/send"
request = "POST"
header = "Accept: text/html"
header = "Cookie: [session de ce parcours]"
header = "Content-Type: application/x-www-form-urlencoded"
data-binary = "cin=CD789012&_csrf=[masqué]"
```

```http
HTTP/1.1 302 Found
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 14
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Location: http://localhost:8080/login/otp
Content-Language: en-US
Content-Length: 0
Date: Wed, 09 Dec 2026 23:19:34 GMT
X-Correlation-ID: 7e86b8f0-1b83-4545-90a6-edcb933757a1
Referrer-Policy: same-origin

```

##### 34. TC-02 · GET /login/otp · HTTP 200

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/login/otp"
request = "GET"
header = "Accept: text/html"
header = "Cookie: [session de ce parcours]"
```

```http
HTTP/1.1 200 OK
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 19
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: text/html;charset=UTF-8
Content-Length: 1630
Date: Wed, 09 Dec 2026 23:19:34 GMT
X-Correlation-ID: 761412b6-6392-42ad-802f-78cf2e4c059c
Referrer-Policy: same-origin

<!doctype html>
<html lang="fr">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <title>Code de connexion · Smart Health</title>
  <style>
    body { font-family: system-ui, sans-serif; max-width: 26rem; margin: 3rem auto; padding: 0 1rem; }
    label { display: block; margin-top: .75rem; }
    input { width: 100%; padding: .5rem; box-sizing: border-box; }
    button { margin-top: 1rem; padding: .5rem 1rem; }
    button.link { background: none; border: none; color: #0645ad; padding: 0; cursor: pointer; }
    details { margin-top: 2rem; }
    .error { color: #b00020; } .info { color: #1b5e20; }
  </style>
</head>
<body>
<p class="info">Si un compte correspond au CIN CD789012, un code a été envoyé à son adresse e-mail.</p><h1>Code de connexion</h1>
<form method="post" action="otp">
  <label for="code">Code reçu par e-mail</label>
  <input id="code" name="code" type="text" inputmode="numeric" pattern="[0-9]*" required autofocus
         autocomplete="one-time-code" maxlength="10" />
  <input name="_csrf" type="hidden" value="[masqué]" />
  <button type="submit">Se connecter</button>
</form>
<form method="post" action="otp/send">
  <input name="cin" type="hidden" value="CD789012" />
  <input name="_csrf" type="hidden" value="[masqué]" />
  <button type="submit" class="link">Renvoyer un code</button>
</form>
<p><a href="../login">Changer de CIN</a></p>

</body>
</html>
```

##### 35. TC-02 · POST /login/otp · HTTP 302

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/login/otp"
request = "POST"
header = "Accept: text/html"
header = "Cookie: [session de ce parcours]"
header = "Content-Type: application/x-www-form-urlencoded"
data-binary = "code=[journal dev]&cin=CD789012&_csrf=[masqué]"
```

```http
HTTP/1.1 302 Found
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 18
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Set-Cookie: SESSION=[masqué]; Path=/; HttpOnly; SameSite=Lax
Location: http://localhost:8080/oauth2/authorize?response_type=code&client_id=g1-portal&scope=openid&redirect_uri=http%3A%2F%2Flocalhost%3A5174%2Fauth%2Fcallback&state=[masqué]&code_challenge=[masqué]&code_challenge_method=S256&continue
Content-Length: 0
Date: Wed, 09 Dec 2026 23:19:34 GMT
X-Correlation-ID: a48dc629-3e38-47e2-8183-ee6d12e141cb
Referrer-Policy: same-origin

```

##### 36. TC-02 · GET /oauth2/authorize · HTTP 302

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/oauth2/authorize?response_type=code&client_id=g1-portal&scope=openid&redirect_uri=http%3A%2F%2Flocalhost%3A5174%2Fauth%2Fcallback&state=[masqué]&code_challenge=[masqué]&code_challenge_method=S256&continue"
request = "GET"
header = "Accept: text/html"
header = "Cookie: [session de ce parcours]"
```

```http
HTTP/1.1 302 Found
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 17
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Location: http://localhost:5174/auth/callback?code=[masqué]&state=[masqué]
Content-Length: 0
Date: Wed, 09 Dec 2026 23:19:34 GMT
X-Correlation-ID: b20350f1-9169-4f1b-8b41-253d1b77a3dc
Referrer-Policy: same-origin

```

##### 37. TC-02 · POST /oauth2/token · HTTP 200

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/oauth2/token"
request = "POST"
header = "Accept: application/json"
header = "Content-Type: application/x-www-form-urlencoded"
data-binary = "grant_type=authorization_code&client_id=g1-portal&code=[masqué]&redirect_uri=http://localhost:5174/auth/callback&code_verifier=[masqué]"
```

```http
HTTP/1.1 200 OK
transfer-encoding: chunked
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 9
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 10
X-RateLimit-Replenish-Rate: 1
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: application/json;charset=UTF-8
Date: Wed, 09 Dec 2026 23:19:34 GMT
X-Correlation-ID: c18932aa-05f2-44c1-b8f6-33ff48bbe14f
Referrer-Policy: same-origin

{"access_token":"[masqué]","refresh_token":"[masqué]","scope":"openid","id_token":"[masqué]","token_type":"Bearer","expires_in":900}
```

##### 38. TC-02 · GET /api/v1/ins/mock-dgsn/verify · HTTP 200

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/api/v1/ins/mock-dgsn/verify?cnie=AB123456"
request = "GET"
header = "Accept: application/json"
header = "Authorization: Bearer [jeton du compte de test]"
```

Entrée : cnie=AB123456.

```http
HTTP/1.1 200 OK
transfer-encoding: chunked
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 39
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 40
X-RateLimit-Replenish-Rate: 20
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: application/json
Date: Wed, 09 Dec 2026 23:19:34 GMT
X-Correlation-ID: bc02f947-dc6f-4cd6-a22e-d6e32a294833
Referrer-Policy: same-origin

{"cnie":"AB123456","status":"VALID","nom":"ALAMI","prenom":"Youssef","date_naissance":"1988-04-12","sexe":"M","message":"Identité vérifiée et qualifiée auprès du simulateur DGSN."}
```

##### 39. TC-02 · GET /api/v1/ins/mock-dgsn/verify · HTTP 200

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/api/v1/ins/mock-dgsn/verify?cnie=ST999999"
request = "GET"
header = "Accept: application/json"
header = "Authorization: Bearer [jeton du compte de test]"
```

Entrée : cnie=ST999999.

```http
HTTP/1.1 200 OK
transfer-encoding: chunked
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 38
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 40
X-RateLimit-Replenish-Rate: 20
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: application/json
Date: Wed, 09 Dec 2026 23:19:34 GMT
X-Correlation-ID: 98e6902e-0ca9-4af9-8c48-0f11bd895ee7
Referrer-Policy: same-origin

{"cnie":"ST999999","status":"STOLEN","nom":"ZIANI","prenom":"Omar","date_naissance":"1985-06-30","sexe":"M","message":"ALERTE DGSN : CNIE déclarée volée ou révoquée. Vérification physique renforcée requise."}
```

##### 40. TC-02 · GET /api/v1/ins/mock-dgsn/verify · HTTP 200

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/api/v1/ins/mock-dgsn/verify?cnie=ZZ000000"
request = "GET"
header = "Accept: application/json"
header = "Authorization: Bearer [jeton du compte de test]"
```

Entrée : cnie=ZZ000000.

```http
HTTP/1.1 200 OK
transfer-encoding: chunked
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 39
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 40
X-RateLimit-Replenish-Rate: 20
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: application/json
Date: Wed, 09 Dec 2026 23:19:35 GMT
X-Correlation-ID: 91fefa2b-c9d8-43ec-8bdc-82bf14035dd3
Referrer-Policy: same-origin

{"cnie":"ZZ000000","status":"NOT_FOUND","nom":null,"prenom":null,"date_naissance":null,"sexe":null,"message":"CNIE introuvable dans le référentiel simulé DGSN."}
```

##### 41. TC-03 · GET /api/v1/fraud/cases · HTTP 403

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/api/v1/fraud/cases"
request = "GET"
header = "Accept: application/json"
header = "Authorization: Bearer [jeton du compte de test]"
```

Entrée : rôle=ADMIN_PHARMACIE.

```http
HTTP/1.1 403 Forbidden
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
WWW-Authenticate: Bearer error="insufficient_scope", error_description="The request requires higher privileges than provided by the access token.", error_uri="https://tools.ietf.org/html/rfc6750#section-3.1"
Content-Type: application/json
Content-Length: 224
X-Correlation-ID: 1023efec-b3d5-43f5-a3c8-7a82e964e063
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Content-Type-Options: nosniff
X-Frame-Options: DENY
X-XSS-Protection: 0
Referrer-Policy: same-origin

{"status":403,"error":"Forbidden","code":"FORBIDDEN","message":"Accès refusé.","path":"/api/v1/fraud/cases","timestamp":"2026-12-09T23:19:35.114093300Z","correlation_id":"1023efec-b3d5-43f5-a3c8-7a82e964e063","details":[]}
```

##### 42. TC-03 · GET /api/v1/fraud/cases · HTTP 200

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/api/v1/fraud/cases"
request = "GET"
header = "Accept: application/json"
header = "Authorization: Bearer [jeton du compte de test]"
```

Entrée : rôle=AGENT_AMO.

```http
HTTP/1.1 200 OK
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
date: Wed, 09 Dec 2026 23:19:34 GMT
server: uvicorn
content-length: 2
content-type: application/json
X-Correlation-ID: 370126e3-5da5-4ce5-91b0-a4ff28c95208
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Content-Type-Options: nosniff
X-Frame-Options: DENY
X-XSS-Protection: 0
Referrer-Policy: same-origin

[]
```

## Phase 2 — Identité et contrats synchrones partenaires

| Cas | Commande / point d’accès | Entrée | Résultat attendu | Résultat réel | Statut | Cause racine si échec |
| --- | --- | --- | --- | --- | --- | --- |
| TC-04 — Création et recherche d’INS | `GET /api/v1/ins/{ins}`, `GET /api/v1/ins/by-cnie/{cnie}`, `POST /api/v1/ins` | INS `INS-MA-2026-77120345`, CNIE `AB123456`, identité synthétique nouvelle | Plan initial : créer et retrouver l’identité, détecter le doublon et vérifier la qualification. | Lecture `200 QUALIFIEE`, doublon `409 CNIE_AMBIGU`, `POST` hors périmètre en `404 RESOURCE_NOT_FOUND`. Rapprochement IPP en `200` confirmé par TC-05. | `WARN — Conforme` | Écart de spécification sur le point d’entrée de la création. La création d’un nouvel INS reste à vérifier séparément. |
| TC-05 — Liaison INS–IPP | Deux `POST /api/v1/ins/match`, puis `GET /api/v1/ins/{ins}` | INS `INS-MA-2026-77120345`, établissement `CHU-FES-01`, IPP `IPP-G1-TC05-20261209` | Rattachement enregistré et retrouvé par l’IPP et dans la fiche INS. | Trois `200`. Le rapprochement `MATCH_DETERMINISTE_IPP` renvoie le même INS. Le nouvel IPP figure dans la fiche. | `PASS` | — |
| TC-06 — Contrat synchrone, simulation côté G1 | `POST /api/v1/ins/match` puis `GET /api/v1/ins/{ins}/consent` | INS `INS-MA-2026-77120345`, JWT `AGENT_AMO` | INS valide, organisme et droits AMO, consentement au schéma G1, latences relevées. | Deux `200`. `CNOPS`, droits ouverts, consentement `G1_FALLBACK`, soins autorisés, entraînement IA refusé. Schémas vérifiés. | `PASS` | — |

### Commandes approuvées pour la phase 2

Les commandes supposent un nouveau JWT `AGENT_AMO` obtenu avec le flux OIDC de TC-01 et conservé en mémoire dans `$g1AgentJwt`. Toutes ciblent `localhost:8080`. Aucun événement Kafka n’est attendu.

#### TC-04 — Lecture, doublon et disponibilité de la création

Le domaine `/api/v1/ins/**` testé couvre la lecture, la détection des CNIE ambiguës et le rapprochement déterministe INS–IPP. Le `404` à la tentative de création est cohérent avec ce périmètre, tandis que les réponses `200 QUALIFIEE`, `409 CNIE_AMBIGU` et `200 MATCH_DETERMINISTE_IPP` valident les opérations de recherche et de rapprochement. Le parcours cible d’inscription indiqué est `POST /api/v1/auth/register`. Cette route ne figure pas dans les traces TC-02 ni dans les routes relevées du dépôt. TC-02 montre un `201` sur `POST /api/v1/ins/comptes/patients` pour un compte rattaché à un INS déjà existant, puis la connexion CIN et OTP. La création d’une nouvelle identité MPI reste à tester sur son point d’entrée.

Le premier `GET` doit répondre HTTP `200` et inclure `statut`. Le second doit répondre `409` avec `CNIE_AMBIGU`, car la CNIE de démonstration `AB123456` figure sur deux identités. L’inspection du dépôt n’a pas trouvé de route de création d’identité MPI. Le `POST` vérifie la disponibilité de la route attendue, avec `404` ou `405` prévu. Ces codes laisseraient le volet création non validé.

```powershell
$g1 = "http://localhost:8080"
$g1Auth = "Authorization: Bearer $g1AgentJwt"
$g1Ins = "INS-MA-2026-77120345"
curl.exe -sS -i --max-time 10 -H $g1Auth "$g1/api/v1/ins/$g1Ins"
curl.exe -sS -i --max-time 10 -H $g1Auth "$g1/api/v1/ins/by-cnie/AB123456"
'{"nom":"TestG1","prenom":"Creation","date_naissance":"1992-09-23","sexe":"F"}' | curl.exe -sS -i --max-time 10 -H $g1Auth -H 'Content-Type: application/json' --data-binary '@-' "$g1/api/v1/ins"
```

#### TC-05 — Rattachement et résolution d’un IPP

Le premier `POST` doit rattacher le nouvel IPP de test à l’INS de démonstration. Le deuxième doit renvoyer HTTP `200`, le même INS et `MATCH_DETERMINISTE_IPP`. Le `GET` confirme le lien dans la fiche.

```powershell
'{"ins":"INS-MA-2026-77120345","local_identifier":{"establishment_code":"CHU-FES-01","ipp":"IPP-G1-TC05-20261209"}}' | curl.exe -sS -i --max-time 10 -H $g1Auth -H 'Content-Type: application/json' --data-binary '@-' "$g1/api/v1/ins/match"
'{"local_identifier":{"establishment_code":"CHU-FES-01","ipp":"IPP-G1-TC05-20261209"}}' | curl.exe -sS -i --max-time 10 -H $g1Auth -H 'Content-Type: application/json' --data-binary '@-' "$g1/api/v1/ins/match"
curl.exe -sS -i --max-time 10 -H $g1Auth "$g1/api/v1/ins/$g1Ins"
```

#### TC-06 — Contrat synchrone d’identité, AMO et consentement

Le client G2 implémente `POST /api/v1/ins/match`. Vérifier `ins`, `organisme_amo` et `droits_ouverts` dans la réponse HTTP `200`. Vérifier ensuite `ins`, `care_allowed`, `ai_training_allowed`, `source`, `updated_by` et `updated_at` dans la réponse de consentement G1. Mesurer le temps de chaque appel et consigner la portée de la simulation du contrat côté G1. Les services partenaires restent hors du périmètre de ces commandes.

```powershell
'{"ins":"INS-MA-2026-77120345"}' | curl.exe -sS -i --max-time 10 -H $g1Auth -H 'Content-Type: application/json' --data-binary '@-' --write-out '\nTemps total : %{time_total} s\n' "$g1/api/v1/ins/match"
curl.exe -sS -i --max-time 10 -H $g1Auth --write-out '\nTemps total : %{time_total} s\n' "$g1/api/v1/ins/$g1Ins/consent"
```

### Exécution de la phase 2

Le JWT `AGENT_AMO` a été renouvelé par OIDC sans lancer les interfaces. Les latences sont celles de `%{time_total}` mesurées par `curl` sur la passerelle. Les valeurs d’authentification rejouables sont masquées. Aucun événement Kafka n’était attendu ni n’a été observé par les appels de cette phase.

| Cas | Requête | HTTP | Latence (ms) |
| --- | --- | --- | --- |
| TC-04 | `GET /api/v1/ins/INS-MA-2026-77120345` | 200 | 150,565 |
| TC-04 | `GET /api/v1/ins/by-cnie/AB123456` | 409 | 98,231 |
| TC-04 | `POST /api/v1/ins` | 404 | 48,714 |
| TC-05 | `POST /api/v1/ins/match` | 200 | 143,619 |
| TC-05 | `POST /api/v1/ins/match` | 200 | 97,097 |
| TC-05 | `GET /api/v1/ins/INS-MA-2026-77120345` | 200 | 38,978 |
| TC-06 | `POST /api/v1/ins/match` | 200 | 39,937 |
| TC-06 | `GET /api/v1/ins/INS-MA-2026-77120345/consent` | 200 | 55,229 |

#### Traces HTTP de la phase 2

Chaque appel a utilisé `curl.exe --config -`. Pour les huit appels métier, la dernière ligne de chaque bloc est la mesure de `curl`. Les champs sensibles des formulaires sont présentés sous forme décodée avec leurs valeurs masquées.

##### 1. Phase 2 préparation · GET /oauth2/authorize · HTTP 302

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/oauth2/authorize?response_type=code&client_id=g1-portal&scope=openid&redirect_uri=http%3A%2F%2Flocalhost%3A5174%2Fauth%2Fcallback&state=[masqué]&code_challenge=[masqué]&code_challenge_method=S256"
request = "GET"
header = "Accept: text/html"
```

```http
HTTP/1.1 302 Found
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 19
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Set-Cookie: SESSION=[masqué]; Path=/; HttpOnly; SameSite=Lax
Location: http://localhost:8080/login
Content-Length: 0
Date: Wed, 09 Dec 2026 23:26:08 GMT
X-Correlation-ID: 2a7825e8-0bdb-43d4-96e4-3b85df6145af
Referrer-Policy: same-origin

```

##### 2. Phase 2 préparation · GET /login · HTTP 200

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/login"
request = "GET"
header = "Accept: text/html"
header = "Cookie: [session du parcours]"
```

```http
HTTP/1.1 200 OK
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 18
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: text/html;charset=UTF-8
Content-Length: 1726
Date: Wed, 09 Dec 2026 23:26:08 GMT
X-Correlation-ID: 2980b9b6-e725-476f-933f-41b67f928664
Referrer-Policy: same-origin

<!doctype html>
<html lang="fr">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <title>Connexion · Smart Health</title>
  <style>
    body { font-family: system-ui, sans-serif; max-width: 26rem; margin: 3rem auto; padding: 0 1rem; }
    label { display: block; margin-top: .75rem; }
    input { width: 100%; padding: .5rem; box-sizing: border-box; }
    button { margin-top: 1rem; padding: .5rem 1rem; }
    button.link { background: none; border: none; color: #0645ad; padding: 0; cursor: pointer; }
    details { margin-top: 2rem; }
    .error { color: #b00020; } .info { color: #1b5e20; }
  </style>
</head>
<body>
<h1>Connexion</h1>
<form method="post" action="login/otp/send">
  <label for="cin">Numéro de CIN</label>
  <input id="cin" name="cin" type="text" required autofocus autocomplete="username"
         placeholder="AB123456" maxlength="16" />
  <input name="_csrf" type="hidden" value="[masqué]" />
  <button type="submit">Recevoir un code par e-mail</button>
</form>
<details>
  <summary>Administrateur</summary>
  <form method="post" action="login">
    <label for="username">E-mail</label>
    <input id="username" name="username" type="email" required autocomplete="email" />
    <label for="password">Mot de passe</label>
    <input id="password" name="password" type="password" required autocomplete="current-password" />
    <input name="_csrf" type="hidden" value="[masqué]" />
    <button type="submit">Se connecter</button>
  </form>
</details>

</body>
</html>
```

##### 3. Phase 2 préparation · POST /login/otp/send · HTTP 302

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/login/otp/send"
request = "POST"
header = "Accept: text/html"
header = "Cookie: [session du parcours]"
header = "Content-Type: application/x-www-form-urlencoded"
data-binary = "cin=QA260001&_csrf=[masqué]"
```

```http
HTTP/1.1 302 Found
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 17
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Location: http://localhost:8080/login/otp
Content-Language: en-US
Content-Length: 0
Date: Wed, 09 Dec 2026 23:26:08 GMT
X-Correlation-ID: 99820714-61b9-42dc-bd72-af66d5dfd117
Referrer-Policy: same-origin

```

##### 4. Phase 2 préparation · GET /login/otp · HTTP 200

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/login/otp"
request = "GET"
header = "Accept: text/html"
header = "Cookie: [session du parcours]"
```

```http
HTTP/1.1 200 OK
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 19
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: text/html;charset=UTF-8
Content-Length: 1630
Date: Wed, 09 Dec 2026 23:26:09 GMT
X-Correlation-ID: 52bcfd05-6dee-4ee6-b414-9b09a6c24f27
Referrer-Policy: same-origin

<!doctype html>
<html lang="fr">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <title>Code de connexion · Smart Health</title>
  <style>
    body { font-family: system-ui, sans-serif; max-width: 26rem; margin: 3rem auto; padding: 0 1rem; }
    label { display: block; margin-top: .75rem; }
    input { width: 100%; padding: .5rem; box-sizing: border-box; }
    button { margin-top: 1rem; padding: .5rem 1rem; }
    button.link { background: none; border: none; color: #0645ad; padding: 0; cursor: pointer; }
    details { margin-top: 2rem; }
    .error { color: #b00020; } .info { color: #1b5e20; }
  </style>
</head>
<body>
<p class="info">Si un compte correspond au CIN QA260001, un code a été envoyé à son adresse e-mail.</p><h1>Code de connexion</h1>
<form method="post" action="otp">
  <label for="code">Code reçu par e-mail</label>
  <input id="code" name="code" type="text" inputmode="numeric" pattern="[0-9]*" required autofocus
         autocomplete="one-time-code" maxlength="10" />
  <input name="_csrf" type="hidden" value="[masqué]" />
  <button type="submit">Se connecter</button>
</form>
<form method="post" action="otp/send">
  <input name="cin" type="hidden" value="QA260001" />
  <input name="_csrf" type="hidden" value="[masqué]" />
  <button type="submit" class="link">Renvoyer un code</button>
</form>
<p><a href="../login">Changer de CIN</a></p>

</body>
</html>
```

##### 5. Phase 2 préparation · POST /login/otp · HTTP 302

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/login/otp"
request = "POST"
header = "Accept: text/html"
header = "Cookie: [session du parcours]"
header = "Content-Type: application/x-www-form-urlencoded"
data-binary = "code=[journal dev]&cin=QA260001&_csrf=[masqué]"
```

```http
HTTP/1.1 302 Found
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 18
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Set-Cookie: SESSION=[masqué]; Path=/; HttpOnly; SameSite=Lax
Location: http://localhost:8080/oauth2/authorize?response_type=code&client_id=g1-portal&scope=openid&redirect_uri=http%3A%2F%2Flocalhost%3A5174%2Fauth%2Fcallback&state=[masqué]&code_challenge=[masqué]&code_challenge_method=S256&continue
Content-Length: 0
Date: Wed, 09 Dec 2026 23:26:09 GMT
X-Correlation-ID: 920d9396-0f22-49f3-8290-03c75cfae4fb
Referrer-Policy: same-origin

```

##### 6. Phase 2 préparation · GET /oauth2/authorize · HTTP 302

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/oauth2/authorize?response_type=code&client_id=g1-portal&scope=openid&redirect_uri=http%3A%2F%2Flocalhost%3A5174%2Fauth%2Fcallback&state=[masqué]&code_challenge=[masqué]&code_challenge_method=S256&continue"
request = "GET"
header = "Accept: text/html"
header = "Cookie: [session du parcours]"
```

```http
HTTP/1.1 302 Found
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 17
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Location: http://localhost:5174/auth/callback?code=[masqué]&state=[masqué]
Content-Length: 0
Date: Wed, 09 Dec 2026 23:26:09 GMT
X-Correlation-ID: 6ae445c5-4c7a-4708-93fa-3ac59070c2ac
Referrer-Policy: same-origin

```

##### 7. Phase 2 préparation · POST /oauth2/token · HTTP 200

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/oauth2/token"
request = "POST"
header = "Accept: application/json"
header = "Content-Type: application/x-www-form-urlencoded"
data-binary = "grant_type=authorization_code&client_id=g1-portal&code=[masqué]&redirect_uri=http://localhost:5174/auth/callback&code_verifier=[masqué]"
```

```http
HTTP/1.1 200 OK
transfer-encoding: chunked
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 9
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 10
X-RateLimit-Replenish-Rate: 1
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: application/json;charset=UTF-8
Date: Wed, 09 Dec 2026 23:26:09 GMT
X-Correlation-ID: 2f22a6fd-bd34-425a-84fe-03035ca031b5
Referrer-Policy: same-origin

{"access_token":"[masqué]","refresh_token":"[masqué]","scope":"openid","id_token":"[masqué]","token_type":"Bearer","expires_in":900}
```

##### 8. TC-04 · GET /api/v1/ins/INS-MA-2026-77120345 · HTTP 200

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/api/v1/ins/INS-MA-2026-77120345"
request = "GET"
header = "Accept: application/json"
header = "Authorization: Bearer [jeton AGENT_AMO]"
write-out = "\nTemps total : %{time_total} s\n"
```

```http
HTTP/1.1 200 OK
transfer-encoding: chunked
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 39
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 40
X-RateLimit-Replenish-Rate: 20
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: application/json
Date: Wed, 09 Dec 2026 23:26:10 GMT
X-Correlation-ID: 05617796-0866-4601-b131-fc72b50626e9
Referrer-Policy: same-origin

{"ins":"INS-MA-2026-77120345","cnie":"CD789012","nom":"BENALI","prenom":"Salma","nom_complet":"BENALI Salma","date_naissance":"1992-09-23","sexe":"F","statut":"QUALIFIEE","merged_into_ins":null,"organisme_amo":"CNOPS","droits_ouverts":true,"statut_ald":true,"ipps":[{"establishment_code":"CHU-FES-01","ipp":"IPP-512"}],"match_status":"RESOLUTION_INS","match_score":null}
Temps total : 0.150565 s
```

##### 9. TC-04 · GET /api/v1/ins/by-cnie/AB123456 · HTTP 409

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/api/v1/ins/by-cnie/AB123456"
request = "GET"
header = "Accept: application/json"
header = "Authorization: Bearer [jeton AGENT_AMO]"
write-out = "\nTemps total : %{time_total} s\n"
```

```http
HTTP/1.1 409 Conflict
transfer-encoding: chunked
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 39
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 40
X-RateLimit-Replenish-Rate: 20
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: application/json
Date: Wed, 09 Dec 2026 23:26:10 GMT
X-Correlation-ID: ca181a9a-6ca3-4ef8-88fb-a6875ba24c26
Referrer-Policy: same-origin

{"status":409,"error":"Conflict","code":"CNIE_AMBIGU","message":"Plusieurs identités partagent ce CNIE","path":"/api/v1/ins/by-cnie/AB123456","timestamp":"2026-12-09T23:26:10.236197900Z","correlation_id":"ca181a9a-6ca3-4ef8-88fb-a6875ba24c26","details":[]}
Temps total : 0.098231 s
```

##### 10. TC-04 · POST /api/v1/ins · HTTP 404

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/api/v1/ins"
request = "POST"
header = "Accept: application/json"
header = "Authorization: Bearer [jeton AGENT_AMO]"
header = "Content-Type: application/json"
data-binary = "{\"nom\":\"TestG1\",\"prenom\":\"Creation\",\"date_naissance\":\"1992-09-23\",\"sexe\":\"F\"}"
write-out = "\nTemps total : %{time_total} s\n"
```

```http
HTTP/1.1 404 Not Found
transfer-encoding: chunked
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 38
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 40
X-RateLimit-Replenish-Rate: 20
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: application/json
Date: Wed, 09 Dec 2026 23:26:10 GMT
X-Correlation-ID: e0ac5980-6d3c-4484-86fa-e97a68d4a6de
Referrer-Policy: same-origin

{"status":404,"error":"Not Found","code":"RESOURCE_NOT_FOUND","message":"Ressource introuvable.","path":"/api/v1/ins","timestamp":"2026-12-09T23:26:10.331571900Z","correlation_id":"e0ac5980-6d3c-4484-86fa-e97a68d4a6de","details":[]}
Temps total : 0.048714 s
```

##### 11. TC-05 · POST /api/v1/ins/match · HTTP 200

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/api/v1/ins/match"
request = "POST"
header = "Accept: application/json"
header = "Authorization: Bearer [jeton AGENT_AMO]"
header = "Content-Type: application/json"
data-binary = "{\"ins\":\"INS-MA-2026-77120345\",\"local_identifier\":{\"establishment_code\":\"CHU-FES-01\",\"ipp\":\"IPP-G1-TC05-20261209\"}}"
write-out = "\nTemps total : %{time_total} s\n"
```

```http
HTTP/1.1 200 OK
transfer-encoding: chunked
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 37
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 40
X-RateLimit-Replenish-Rate: 20
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: application/json
Date: Wed, 09 Dec 2026 23:26:10 GMT
X-Correlation-ID: fd5d2857-342e-490f-b8f9-4db2d5e1b37d
Referrer-Policy: same-origin

{"ins":"INS-MA-2026-77120345","cnie":"CD789012","nom":"BENALI","prenom":"Salma","nom_complet":"BENALI Salma","date_naissance":"1992-09-23","sexe":"F","statut":"QUALIFIEE","merged_into_ins":null,"organisme_amo":"CNOPS","droits_ouverts":true,"statut_ald":true,"ipps":[{"establishment_code":"CHU-FES-01","ipp":"IPP-512"},{"establishment_code":"CHU-FES-01","ipp":"IPP-G1-TC05-20261209"}],"match_status":"MATCH_DETERMINISTE_INS","match_score":1.0}
Temps total : 0.143619 s
```

##### 12. TC-05 · POST /api/v1/ins/match · HTTP 200

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/api/v1/ins/match"
request = "POST"
header = "Accept: application/json"
header = "Authorization: Bearer [jeton AGENT_AMO]"
header = "Content-Type: application/json"
data-binary = "{\"local_identifier\":{\"establishment_code\":\"CHU-FES-01\",\"ipp\":\"IPP-G1-TC05-20261209\"}}"
write-out = "\nTemps total : %{time_total} s\n"
```

```http
HTTP/1.1 200 OK
transfer-encoding: chunked
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 36
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 40
X-RateLimit-Replenish-Rate: 20
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: application/json
Date: Wed, 09 Dec 2026 23:26:10 GMT
X-Correlation-ID: ecde0731-a618-4fb7-b1ef-6e6f4cdce4e5
Referrer-Policy: same-origin

{"ins":"INS-MA-2026-77120345","cnie":"CD789012","nom":"BENALI","prenom":"Salma","nom_complet":"BENALI Salma","date_naissance":"1992-09-23","sexe":"F","statut":"QUALIFIEE","merged_into_ins":null,"organisme_amo":"CNOPS","droits_ouverts":true,"statut_ald":true,"ipps":[{"establishment_code":"CHU-FES-01","ipp":"IPP-512"},{"establishment_code":"CHU-FES-01","ipp":"IPP-G1-TC05-20261209"}],"match_status":"MATCH_DETERMINISTE_IPP","match_score":1.0}
Temps total : 0.097097 s
```

##### 13. TC-05 · GET /api/v1/ins/INS-MA-2026-77120345 · HTTP 200

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/api/v1/ins/INS-MA-2026-77120345"
request = "GET"
header = "Accept: application/json"
header = "Authorization: Bearer [jeton AGENT_AMO]"
write-out = "\nTemps total : %{time_total} s\n"
```

```http
HTTP/1.1 200 OK
transfer-encoding: chunked
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 35
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 40
X-RateLimit-Replenish-Rate: 20
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: application/json
Date: Wed, 09 Dec 2026 23:26:10 GMT
X-Correlation-ID: 64eabaa8-d0ad-4703-89e4-d1958c8e2e9e
Referrer-Policy: same-origin

{"ins":"INS-MA-2026-77120345","cnie":"CD789012","nom":"BENALI","prenom":"Salma","nom_complet":"BENALI Salma","date_naissance":"1992-09-23","sexe":"F","statut":"QUALIFIEE","merged_into_ins":null,"organisme_amo":"CNOPS","droits_ouverts":true,"statut_ald":true,"ipps":[{"establishment_code":"CHU-FES-01","ipp":"IPP-512"},{"establishment_code":"CHU-FES-01","ipp":"IPP-G1-TC05-20261209"}],"match_status":"RESOLUTION_INS","match_score":null}
Temps total : 0.038978 s
```

##### 14. TC-06 · POST /api/v1/ins/match · HTTP 200

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/api/v1/ins/match"
request = "POST"
header = "Accept: application/json"
header = "Authorization: Bearer [jeton AGENT_AMO]"
header = "Content-Type: application/json"
data-binary = "{\"ins\":\"INS-MA-2026-77120345\"}"
write-out = "\nTemps total : %{time_total} s\n"
```

```http
HTTP/1.1 200 OK
transfer-encoding: chunked
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 34
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 40
X-RateLimit-Replenish-Rate: 20
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: application/json
Date: Wed, 09 Dec 2026 23:26:10 GMT
X-Correlation-ID: b7412a05-2b5d-4817-9b2e-c8b3be12d236
Referrer-Policy: same-origin

{"ins":"INS-MA-2026-77120345","cnie":"CD789012","nom":"BENALI","prenom":"Salma","nom_complet":"BENALI Salma","date_naissance":"1992-09-23","sexe":"F","statut":"QUALIFIEE","merged_into_ins":null,"organisme_amo":"CNOPS","droits_ouverts":true,"statut_ald":true,"ipps":[{"establishment_code":"CHU-FES-01","ipp":"IPP-512"},{"establishment_code":"CHU-FES-01","ipp":"IPP-G1-TC05-20261209"}],"match_status":"MATCH_DETERMINISTE_INS","match_score":1.0}
Temps total : 0.039937 s
```

##### 15. TC-06 · GET /api/v1/ins/INS-MA-2026-77120345/consent · HTTP 200

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/api/v1/ins/INS-MA-2026-77120345/consent"
request = "GET"
header = "Accept: application/json"
header = "Authorization: Bearer [jeton AGENT_AMO]"
write-out = "\nTemps total : %{time_total} s\n"
```

```http
HTTP/1.1 200 OK
transfer-encoding: chunked
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 33
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 40
X-RateLimit-Replenish-Rate: 20
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: application/json
Date: Wed, 09 Dec 2026 23:26:10 GMT
X-Correlation-ID: 5014edaa-4d6c-4da5-8c17-0c64b5cfd3f8
Referrer-Policy: same-origin

{"ins":"INS-MA-2026-77120345","care_allowed":true,"ai_training_allowed":false,"source":"G1_FALLBACK","updated_by":"SEED_SYSTEM","updated_at":"2026-12-09T23:08:25.722379Z"}
Temps total : 0.055229 s
```

### Inventaire Kafka avant les phases 3 et 4

Inventaire lu en préparation. Le broker interne `kafka:9092` est celui dont l’écoute externe est publiée sur `127.0.0.1:9092`. Aucun sujet n’a été créé. Aucun message n’a été produit ni lu.

| Sujet | Présent sur le broker local | Contrat et configuration constatés |
| --- | --- | --- |
| `fse.validee` | Oui | Publication par l’outbox de facturation. Le groupe `ms-ia-fraude-demo` est affecté à `fse.validee:0`. |
| `paiement.ordonne` | Oui | Publication prévue par le moteur de décision de fraude. Le groupe `ms-facturation-amo` est affecté à `paiement.ordonne:0`. |
| `fraude.alerte` | Oui | Sujet de signalement configuré dans le moteur de décision de fraude. |
| `paiement.ordonne.DLT` | Oui | Sujet de rebut de facturation. Respecter la casse et le suffixe `.DLT`. |
| `g2.dispensation.completed`, `g2.dispensation.completed.dlq` | Non | Prévus dans `scripts/create-kafka-topics.sh`. G4 utilise ce nom par défaut via `KAFKA_TOPIC_C`. Le client G2 de dispensation inspecté appelle la facturation par REST. Aucun consommateur local G1 de ce sujet n’a été observé. |
| `g5.discharge.finalized`, `g5.discharge.finalized.dlq` | Non | Prévus dans `scripts/create-kafka-topics.sh`. Le consommateur G4 utilise `g5.dossier.updated` par défaut via `KAFKA_TOPIC_B`. Le service G5 de sortie inspecté prépare un aperçu d’événement. Aucun consommateur local G1 de ce sujet n’a été observé. |
| `g4.dossier.research-consented`, `g4.dossier.research-consented.dlq` | Non | Également prévus dans le script du contrat partagé. |

```powershell
$g1Docker = "$env:LOCALAPPDATA\Programs\DockerDesktop\resources\bin\docker.exe"
& $g1Docker exec smart-health-nation-microservices-kafka-1 /opt/kafka/bin/kafka-topics.sh --bootstrap-server kafka:9092 --list
```

```text
__consumer_offsets
fraude.alerte
fse.validee
paiement.ordonne
paiement.ordonne.DLT
```

```powershell
& $g1Docker port smart-health-nation-microservices-kafka-1 29092/tcp
```

```text
127.0.0.1:9092
```

```powershell
& $g1Docker exec smart-health-nation-microservices-kafka-1 /opt/kafka/bin/kafka-consumer-groups.sh --bootstrap-server kafka:9092 --describe --all-groups --members --verbose
```

```text

GROUP              CONSUMER-ID                                                        HOST            CLIENT-ID                     #PARTITIONS     CURRENT-EPOCH   CURRENT-ASSIGNMENT   TARGET-EPOCH    TARGET-ASSIGNMENT   
ms-facturation-amo consumer-ms-facturation-amo-1-3150b21c-d60e-4989-b4f0-d0fe4e51568c /172.18.0.1     consumer-ms-facturation-amo-1 1               -               paiement.ordonne:0   -               -                   

GROUP             CONSUMER-ID                                  HOST            CLIENT-ID       #PARTITIONS     CURRENT-EPOCH   CURRENT-ASSIGNMENT   TARGET-EPOCH    TARGET-ASSIGNMENT   
ms-ia-fraude-demo rdkafka-b19f3835-cbca-441e-bf47-999733b13749 /172.18.0.6     rdkafka         1               -               fse.validee:0        -               -
```

`USE_MOCK_EXTERNAL=true` est la configuration du worker local. L’affectation des groupes établit les abonnements actuels. L’émission d’ordres de paiement et leur traitement en mode réel restent à vérifier en phase 4. Les valeurs de configuration G4/G5 et les sujets partenaires manquants restent des écarts pour les tests qui dépendent de ces contrats.

## Phase 3 — Facturation et liquidation AMO

| Cas | Commande / point d’accès | Entrée | Résultat attendu | Résultat réel | Statut | Cause racine si échec |
| --- | --- | --- | --- | --- | --- | --- |
| TC-07 — Dépôt nominal d’une FSE | `POST /api/v1/fse/consultation` via `:8080` | `FSE-G1-TC07-20261209`, INS CNSS aux droits ouverts, `CS-150`, montant 250 MAD, INPE synthétique au format admis | HTTP `201`, base TNR 150 MAD, taux 70 %, remboursement 105 MAD, reste à charge 145 MAD. | `201 Created`, FSE `VALIDEE`, liquidation `EN_COURS_ANALYSE_IA`. Calcul conforme et publication de la FSE confirmée. | `PASS` | — |
| TC-08 — Rejet métier d’une FSE | `POST /api/v1/fse/consultation` via `:8080`, contrôle Kafka et outbox | `FSE-G1-TC08-20261209`, fixture CNOPS aux droits fermés | HTTP `422 DROITS_FERMES`. Aucun événement validé pour cette FSE. | `422 Unprocessable Entity` avec `DROITS_FERMES`. Offset stable à `3` et aucune ligne correspondante dans l’outbox. | `PASS` | — |
| TC-09 — Publication et schéma de la FSE validée | Kafka `fse.validee`, partition `0`, offset `2` | FSE nominale de TC-07 | Plan initial : événement corrélé avec `fse_id`, `ins`, `montant_facture`, `tnr`, `inpe` et `consent_audit`. | Message complet corrélé, avec `fse_id`, `ins`, `inpe`, `montant_total` et `base_tnr`. Le worker de fraude consomme ce schéma jusqu’au paiement de TC-10. | `WARN — Conforme` | Les noms attendus provenaient du plan initial. Le producteur et le consommateur G1 partagent le schéma observé. Le consentement est contrôlé séparément. |

### Commandes approuvées pour la phase 3

La facturation actuelle écoute sur 8002 avec le profil dev et les simulations activées. Pour tester le calcul TNR et l’outbox, redémarrer uniquement ce service avec APP_STUBS_ENABLED=false et FACTURATION_KAFKA_ENABLED=true. Conserver les autres services actifs. Utiliser un JWT AGENT_AMO renouvelé via le flux de TC-01 et conservé dans $g1AgentJwt.

#### Préparation — à exécuter après autorisation de la phase 3

Vérifier dans le journal que le PID qui écoute sur 8002 est bien celui de la facturation. Le redémarrage doit rendre à nouveau son endpoint de santé joignable en HTTP 200 et son instance visible dans Eureka.

```powershell
$env:JAVA_HOME = 'C:\Users\hp\AppData\Local\Temp\g1-temurin21-a659037ecba545e0ae53e4fae3c7630b\jdk-21.0.13.1+2'
$env:PATH = "$env:JAVA_HOME\bin;$env:PATH"
$g1MavenLogs = Join-Path (Split-Path -Parent $env:JAVA_HOME) 'maven-logs'
$g1Startup = Select-String -LiteralPath (Join-Path $g1MavenLogs 'ms-facturation-amo.out.log') -Pattern 'Starting MsFacturationAmoApplication .* PID ([0-9]+)' | Select-Object -Last 1
$g1Listening = @(Get-NetTCPConnection -State Listen -LocalPort 8002 | Select-Object -ExpandProperty OwningProcess -Unique)
if (-not $g1Startup -or $g1Listening.Count -ne 1 -or [int]$g1Startup.Matches[0].Groups[1].Value -ne $g1Listening[0]) { throw 'Processus de facturation à confirmer avant redémarrage' }
Stop-Process -Id $g1Listening[0]
Set-Location 'D:\GI3\Smart-Health-Nation-Microservices\ms-facturation-amo'
$env:DB_URL = 'jdbc:postgresql://localhost:15432/facturation_amo'
$env:KAFKA_BOOTSTRAP_SERVERS = 'localhost:9092'
$env:FACTURATION_KAFKA_ENABLED = 'true'
$env:APP_STUBS_ENABLED = 'false'
$env:EUREKA_URL = 'http://localhost:8761/eureka/'
$env:EUREKA_INSTANCE_IP_ADDRESS = '127.0.0.1'
Start-Process -FilePath $env:ComSpec -ArgumentList '/d','/c','mvnw.cmd','-Dspring-boot.run.profiles=dev','spring-boot:run' -WorkingDirectory (Get-Location).Path -WindowStyle Hidden -RedirectStandardOutput (Join-Path $g1MavenLogs 'ms-facturation-amo-real.out.log') -RedirectStandardError (Join-Path $g1MavenLogs 'ms-facturation-amo-real.err.log')
curl.exe -sS -i --max-time 10 http://localhost:8002/actuator/health
curl.exe -sS -i --max-time 10 -H 'Accept: application/json' http://localhost:8761/eureka/apps/MS-FACTURATION-AMO
```

Charger uniquement la ligne fictive aux droits fermés issue de seed/mysql/01-identite-ins-demo.sql. La ligne doit ressortir avec 0. Ne pas soumettre TC-08 si la fixture existante indique des droits ouverts.

```powershell
$g1Docker = "$env:LOCALAPPDATA\Programs\DockerDesktop\resources\bin\docker.exe"
$g1Kafka = 'smart-health-nation-microservices-kafka-1'
$g1AgentHeader = "Authorization: Bearer $g1AgentJwt"
$g1FseUrl = 'http://localhost:8080/api/v1/fse/consultation'
@'
INSERT IGNORE INTO patient (ins,cnie,nom,prenom,date_naissance,sexe,statut,merged_into_ins,organisme_amo,droits_ouverts,statut_ald)
VALUES ('INS-MA-2026-55901122','GH456789','MANSOURI','Nadia','1981-03-19','F','QUALIFIEE',NULL,'CNOPS',b'0',b'0');
SELECT ins,organisme_amo,droits_ouverts+0 FROM patient WHERE ins='INS-MA-2026-55901122';
'@ | & $g1Docker exec -i ms-identite-ins-mysql sh -c 'MYSQL_PWD=$MYSQL_ROOT_PASSWORD exec mysql -uroot -N identity_db'
```

#### TC-07 — saisir une consultation remboursable

Attendu HTTP 201, base TNR 150 MAD pour CS-150, taux ambulatoire de 70 %, part AMO de 105 MAD et reste à charge de 145 MAD pour un montant facturé de 250 MAD. Vérifier l’identifiant, le statut et la publication par l’outbox. Le service valide le format du champ inpe_praticien. La fixture INPE est synthétique et la consultation n’effectue pas de contrôle de présence dans un registre praticiens.

```powershell
$g1Offset0 = & $g1Docker exec $g1Kafka /opt/kafka/bin/kafka-get-offsets.sh --bootstrap-server kafka:9092 --topic fse.validee --time -1
$g1Offset0
$g1FseOk = '{"consultation_id":"CONS-G1-TC07-20261209","fse_id":"FSE-G1-TC07-20261209","ins":"INS-MA-2026-88492014","encounter_id":"ENC-G1-TC07-20261209","date_consultation":"2026-12-09","code_ngap":"CS-150","montant_facture":250.00,"establishment_code":"CHU-RAB-01","organisme_amo":"CNSS","inpe_praticien":"045129800"}'
$g1FseOk | curl.exe -sS -i --max-time 15 -H $g1AgentHeader -H 'Content-Type: application/json' -H 'Idempotency-Key: G1-TC07-20261209' --data-binary '@-' $g1FseUrl
```

#### TC-08 — rejeter une consultation aux droits AMO fermés

Après publication de l’événement nominal, relever l’offset avant le dépôt négatif. Attendu HTTP 422 DROITS_FERMES et aucun événement fse.validee corrélé à l’identifiant de TC-08. Relever l’offset après le délai de relais et contrôler l’outbox par identifiant, même si d’autres messages font évoluer l’offset.

```powershell
$g1OffsetBeforeReject = & $g1Docker exec $g1Kafka /opt/kafka/bin/kafka-get-offsets.sh --bootstrap-server kafka:9092 --topic fse.validee --time -1
$g1OffsetBeforeReject
$g1FseReject = '{"consultation_id":"CONS-G1-TC08-20261209","fse_id":"FSE-G1-TC08-20261209","ins":"INS-MA-2026-55901122","date_consultation":"2026-12-09","code_ngap":"CS-150","montant_facture":250.00,"organisme_amo":"CNOPS","inpe_praticien":"045129800"}'
$g1FseReject | curl.exe -sS -i --max-time 15 -H $g1AgentHeader -H 'Content-Type: application/json' -H 'Idempotency-Key: G1-TC08-20261209' --data-binary '@-' $g1FseUrl
```

#### TC-09 — vérifier l’événement et son schéma

La FSE nominale a bien été publiée et lue. `montant_total` et `base_tnr` sont les noms du contrat `fse.validee` appliqué par facturation et fraude. `montant_facture` et `tnr` provenaient de la fiche de test initiale. `consent_audit` ne fait pas partie de cette enveloppe. Le worker vérifie le consentement auprès de G5 avant le contrôle et le calcul du modèle dans les scénarios testés. TC-10 confirme que la FSE au schéma observé est consommée, approuvée et suivie d’un paiement.

Consulter l’outbox par identifiant. FSE-G1-TC07-20261209 doit avoir une ligne fse.validee et un published_at renseigné. Aucune ligne n’est attendue pour FSE-G1-TC08-20261209. Lire la plage d’offsets de test sur la partition 0 sans rejoindre le groupe de fraude. Conserver les événements bruts avant de les corréler aux identifiants testés.

```powershell
@'
SELECT aggregate_id,event_type,published_at,payload
FROM outbox_event
WHERE aggregate_id IN ('FSE-G1-TC07-20261209','FSE-G1-TC08-20261209')
ORDER BY created_at;
'@ | & $g1Docker exec -i ms-facturation-amo-postgres psql -X -U facturation -d facturation_amo -v ON_ERROR_STOP=1
$g1OffsetAfter = & $g1Docker exec $g1Kafka /opt/kafka/bin/kafka-get-offsets.sh --bootstrap-server kafka:9092 --topic fse.validee --time -1
$g1OffsetAfter
$g1StartOffset = [long]((($g1Offset0 | Where-Object { $_ -match '^fse[.]validee:0:[0-9]+$' }) -split ':')[-1])
$g1EndOffset = [long]((($g1OffsetAfter | Where-Object { $_ -match '^fse[.]validee:0:[0-9]+$' }) -split ':')[-1])
if ($g1EndOffset -gt $g1StartOffset) {
    & $g1Docker exec $g1Kafka /opt/kafka/bin/kafka-console-consumer.sh --bootstrap-server kafka:9092 --topic fse.validee --partition 0 --offset $g1StartOffset --max-messages ($g1EndOffset - $g1StartOffset) --timeout-ms 15000 --property print.key=true
}
```

Le code Java produit fse_id, ins, inpe, montant_total et base_tnr. Le plan initial de TC-09 attend montant_facture, tnr et consent_audit. Consigner la présence réelle de chaque champ et signaler explicitement l’écart si le message publié confirme cette différence.


### Exécution de la phase 3

Seule la facturation a été redémarrée avec `APP_STUBS_ENABLED=false` et `FACTURATION_KAFKA_ENABLED=true`. Le premier lot de sondes a expiré avant la disponibilité du port. Le contrôle suivant a répondu `200` et confirmé la facturation `UP` dans Eureka. Le JWT `AGENT_AMO` a été renouvelé via OIDC sans lancer les interfaces. Les secrets rejouables sont masqués dans l’échange d’authentification.

#### Première sonde de redémarrage

```powershell
curl.exe --silent --show-error --include --retry 15 --retry-connrefused --retry-delay 2 --max-time 6 http://localhost:8002/actuator/health
```

```text
curl: (7) Failed to connect to localhost:8002 after 1 ms: Could not connect to server
curl: (7) Failed to connect to localhost:8002 after 1 ms: Could not connect to server
curl: (7) Failed to connect to localhost:8002 after 2 ms: Could not connect to server
curl: (7) Failed to connect to localhost:8002 after 1 ms: Could not connect to server
curl: (7) Failed to connect to localhost:8002 after 0 ms: Could not connect to server
curl: (7) Failed to connect to localhost:8002 after 1 ms: Could not connect to server
curl: (7) Failed to connect to localhost:8002 after 100 ms: Could not connect to server
curl: (7) Failed to connect to localhost:8002 after 3 ms: Could not connect to server
curl: (7) Failed to connect to localhost:8002 after 3 ms: Could not connect to server
curl: (7) Failed to connect to localhost:8002 after 1 ms: Could not connect to server
curl: (7) Failed to connect to localhost:8002 after 2 ms: Could not connect to server
curl: (7) Failed to connect to localhost:8002 after 1 ms: Could not connect to server
curl: (7) Failed to connect to localhost:8002 after 1 ms: Could not connect to server
curl: (7) Failed to connect to localhost:8002 after 2 ms: Could not connect to server
curl: (7) Failed to connect to localhost:8002 after 2 ms: Could not connect to server
curl: (7) Failed to connect to localhost:8002 after 1 ms: Could not connect to server
```

#### Santé et registre après redémarrage

```powershell
curl.exe -sS -i --max-time 10 http://localhost:8002/actuator/health
```

```http
HTTP/1.1 200 
X-Correlation-ID: 1ca8a379-81b7-46e7-b905-355685fd0228
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: application/vnd.spring-boot.actuator.v3+json
Transfer-Encoding: chunked
Date: Wed, 09 Dec 2026 23:41:22 GMT

{"status":"UP"}
```

```powershell
curl.exe -sS -i --max-time 10 -H 'Accept: application/json' http://localhost:8761/eureka/apps/MS-FACTURATION-AMO
```

```http
HTTP/1.1 200 
Content-Type: application/json
Content-Length: 1013
Date: Wed, 09 Dec 2026 23:41:22 GMT

{"application":{"name":"MS-FACTURATION-AMO","instance":[{"instanceId":"ALAE.mshome.net:ms-facturation-amo:8002","hostName":"127.0.0.1","app":"MS-FACTURATION-AMO","ipAddr":"127.0.0.1","status":"UP","overriddenStatus":"UNKNOWN","port":{"$":8002,"@enabled":"true"},"securePort":{"$":443,"@enabled":"false"},"countryId":1,"dataCenterInfo":{"@class":"com.netflix.appinfo.InstanceInfo$DefaultDataCenterInfo","name":"MyOwn"},"leaseInfo":{"renewalIntervalInSecs":30,"durationInSecs":90,"registrationTimestamp":1796859599823,"lastRenewalTimestamp":1796859749783,"evictionTimestamp":0,"serviceUpTimestamp":1796857736400},"metadata":{"management.port":"8002"},"homePageUrl":"http://127.0.0.1:8002/","statusPageUrl":"http://127.0.0.1:8002/actuator/info","healthCheckUrl":"http://127.0.0.1:8002/actuator/health","vipAddress":"ms-facturation-amo","secureVipAddress":"ms-facturation-amo","isCoordinatingDiscoveryServer":"false","lastUpdatedTimestamp":"1796859599824","lastDirtyTimestamp":"1796859599710","actionType":"ADDED"}]}}
```

#### Fixture aux droits fermés

```text
INS-MA-2026-55901122	CNOPS	0
```

#### Traces HTTP OIDC et soumissions de FSE

Les options détaillées ont été fournies sur l’entrée standard de `curl.exe --config -`. Les champs de formulaire contenant une valeur masquée sont présentés sous forme décodée.

##### 1. Phase 3 préparation · GET /oauth2/authorize · HTTP 302

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/oauth2/authorize?response_type=code&client_id=g1-portal&scope=openid&redirect_uri=http%3A%2F%2Flocalhost%3A5174%2Fauth%2Fcallback&state=[masqué]&code_challenge=[masqué]&code_challenge_method=S256"
request = "GET"
header = "Accept: text/html"
```

```http
HTTP/1.1 302 Found
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 19
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Set-Cookie: SESSION=[masqué]; Path=/; HttpOnly; SameSite=Lax
Location: http://localhost:8080/login
Content-Length: 0
Date: Wed, 09 Dec 2026 23:41:23 GMT
X-Correlation-ID: a0ad00a1-8017-4991-9038-33ac2f68736c
Referrer-Policy: same-origin
```

##### 2. Phase 3 préparation · GET /login · HTTP 200

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/login"
request = "GET"
header = "Accept: text/html"
header = "Cookie: [session du parcours]"
```

```http
HTTP/1.1 200 OK
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 18
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: text/html;charset=UTF-8
Content-Length: 1726
Date: Wed, 09 Dec 2026 23:41:23 GMT
X-Correlation-ID: 8609814d-bbf5-4fa3-a5c9-85585de4d6eb
Referrer-Policy: same-origin

<!doctype html>
<html lang="fr">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <title>Connexion · Smart Health</title>
  <style>
    body { font-family: system-ui, sans-serif; max-width: 26rem; margin: 3rem auto; padding: 0 1rem; }
    label { display: block; margin-top: .75rem; }
    input { width: 100%; padding: .5rem; box-sizing: border-box; }
    button { margin-top: 1rem; padding: .5rem 1rem; }
    button.link { background: none; border: none; color: #0645ad; padding: 0; cursor: pointer; }
    details { margin-top: 2rem; }
    .error { color: #b00020; } .info { color: #1b5e20; }
  </style>
</head>
<body>
<h1>Connexion</h1>
<form method="post" action="login/otp/send">
  <label for="cin">Numéro de CIN</label>
  <input id="cin" name="cin" type="text" required autofocus autocomplete="username"
         placeholder="AB123456" maxlength="16" />
  <input name="_csrf" type="hidden" value="[masqué]" />
  <button type="submit">Recevoir un code par e-mail</button>
</form>
<details>
  <summary>Administrateur</summary>
  <form method="post" action="login">
    <label for="username">E-mail</label>
    <input id="username" name="username" type="email" required autocomplete="email" />
    <label for="password">Mot de passe</label>
    <input id="password" name="password" type="password" required autocomplete="current-password" />
    <input name="_csrf" type="hidden" value="[masqué]" />
    <button type="submit">Se connecter</button>
  </form>
</details>

</body>
</html>
```

##### 3. Phase 3 préparation · POST /login/otp/send · HTTP 302

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/login/otp/send"
request = "POST"
header = "Accept: text/html"
header = "Cookie: [session du parcours]"
header = "Content-Type: application/x-www-form-urlencoded"
data-binary = "cin=QA260001&_csrf=[masqué]"
```

```http
HTTP/1.1 302 Found
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 17
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Location: http://localhost:8080/login/otp
Content-Language: en-US
Content-Length: 0
Date: Wed, 09 Dec 2026 23:41:23 GMT
X-Correlation-ID: 1453bc2d-ad13-4850-b509-0aff5310afa8
Referrer-Policy: same-origin
```

##### 4. Phase 3 préparation · GET /login/otp · HTTP 200

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/login/otp"
request = "GET"
header = "Accept: text/html"
header = "Cookie: [session du parcours]"
```

```http
HTTP/1.1 200 OK
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 16
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: text/html;charset=UTF-8
Content-Length: 1630
Date: Wed, 09 Dec 2026 23:41:23 GMT
X-Correlation-ID: 95e224ed-ae59-496c-81be-5d297b056fc8
Referrer-Policy: same-origin

<!doctype html>
<html lang="fr">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <title>Code de connexion · Smart Health</title>
  <style>
    body { font-family: system-ui, sans-serif; max-width: 26rem; margin: 3rem auto; padding: 0 1rem; }
    label { display: block; margin-top: .75rem; }
    input { width: 100%; padding: .5rem; box-sizing: border-box; }
    button { margin-top: 1rem; padding: .5rem 1rem; }
    button.link { background: none; border: none; color: #0645ad; padding: 0; cursor: pointer; }
    details { margin-top: 2rem; }
    .error { color: #b00020; } .info { color: #1b5e20; }
  </style>
</head>
<body>
<p class="info">Si un compte correspond au CIN QA260001, un code a été envoyé à son adresse e-mail.</p><h1>Code de connexion</h1>
<form method="post" action="otp">
  <label for="code">Code reçu par e-mail</label>
  <input id="code" name="code" type="text" inputmode="numeric" pattern="[0-9]*" required autofocus
         autocomplete="one-time-code" maxlength="10" />
  <input name="_csrf" type="hidden" value="[masqué]" />
  <button type="submit">Se connecter</button>
</form>
<form method="post" action="otp/send">
  <input name="cin" type="hidden" value="QA260001" />
  <input name="_csrf" type="hidden" value="[masqué]" />
  <button type="submit" class="link">Renvoyer un code</button>
</form>
<p><a href="../login">Changer de CIN</a></p>

</body>
</html>
```

##### 5. Phase 3 préparation · POST /login/otp · HTTP 302

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/login/otp"
request = "POST"
header = "Accept: text/html"
header = "Cookie: [session du parcours]"
header = "Content-Type: application/x-www-form-urlencoded"
data-binary = "code=[journal dev]&cin=QA260001&_csrf=[masqué]"
```

```http
HTTP/1.1 302 Found
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 19
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Set-Cookie: SESSION=[masqué]; Path=/; HttpOnly; SameSite=Lax
Location: http://localhost:8080/oauth2/authorize?response_type=code&client_id=g1-portal&scope=openid&redirect_uri=http%3A%2F%2Flocalhost%3A5174%2Fauth%2Fcallback&state=[masqué]&code_challenge=[masqué]&code_challenge_method=S256&continue
Content-Length: 0
Date: Wed, 09 Dec 2026 23:41:24 GMT
X-Correlation-ID: 61fbb759-f537-4efe-974f-de7235fc5100
Referrer-Policy: same-origin
```

##### 6. Phase 3 préparation · GET /oauth2/authorize · HTTP 302

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/oauth2/authorize?response_type=code&client_id=g1-portal&scope=openid&redirect_uri=http%3A%2F%2Flocalhost%3A5174%2Fauth%2Fcallback&state=[masqué]&code_challenge=[masqué]&code_challenge_method=S256&continue"
request = "GET"
header = "Accept: text/html"
header = "Cookie: [session du parcours]"
```

```http
HTTP/1.1 302 Found
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 18
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Location: http://localhost:5174/auth/callback?code=[masqué]&state=[masqué]
Content-Length: 0
Date: Wed, 09 Dec 2026 23:41:24 GMT
X-Correlation-ID: a49c16f6-d603-4f65-948f-7a5ced5038c6
Referrer-Policy: same-origin
```

##### 7. Phase 3 préparation · POST /oauth2/token · HTTP 200

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/oauth2/token"
request = "POST"
header = "Accept: application/json"
header = "Content-Type: application/x-www-form-urlencoded"
data-binary = "grant_type=authorization_code&client_id=g1-portal&code=[masqué]&redirect_uri=http://localhost:5174/auth/callback&code_verifier=[masqué]"
```

```http
HTTP/1.1 200 OK
transfer-encoding: chunked
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 9
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 10
X-RateLimit-Replenish-Rate: 1
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: application/json;charset=UTF-8
Date: Wed, 09 Dec 2026 23:41:24 GMT
X-Correlation-ID: b81adc45-5ef7-4dea-9a2a-40073d739cf0
Referrer-Policy: same-origin

{"access_token":"[masqué]","refresh_token":"[masqué]","scope":"openid","id_token":"[masqué]","token_type":"Bearer","expires_in":900}
```

##### 8. TC-07 · POST /api/v1/fse/consultation · HTTP 201

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/api/v1/fse/consultation"
request = "POST"
header = "Accept: application/json"
header = "Authorization: Bearer [jeton AGENT_AMO]"
header = "Content-Type: application/json"
header = "Idempotency-Key: G1-TC07-20261209"
data-binary = "{\"consultation_id\":\"CONS-G1-TC07-20261209\",\"fse_id\":\"FSE-G1-TC07-20261209\",\"ins\":\"INS-MA-2026-88492014\",\"encounter_id\":\"ENC-G1-TC07-20261209\",\"date_consultation\":\"2026-12-09\",\"code_ngap\":\"CS-150\",\"montant_facture\":250.00,\"establishment_code\":\"CHU-RAB-01\",\"organisme_amo\":\"CNSS\",\"inpe_praticien\":\"045129800\"}"
```

```http
HTTP/1.1 201 Created
transfer-encoding: chunked
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: application/json
Date: Wed, 09 Dec 2026 23:41:29 GMT
X-Correlation-ID: a5647a1a-f28a-42f5-9f2c-3bf0490a562b
Referrer-Policy: same-origin

{"fse_id":"FSE-G1-TC07-20261209","consultation_id":"CONS-G1-TC07-20261209","ins":"INS-MA-2026-88492014","encounter_id":"ENC-G1-TC07-20261209","inpe_praticien":"045129800","date_consultation":"2026-12-09","code_ngap":"CS-150","montant_facture":250.00,"statut_fse":"VALIDEE","statut_liquidation":"EN_COURS_ANALYSE_IA","liquidation_id":"70382a03-7d10-433c-9ba6-805fc337b1bf","base_tnr":150.0,"taux_amo_applique":0.7,"part_amo_remboursee":105.00,"reste_a_charge":145.00,"replayed":false}
```

##### 9. TC-08 · POST /api/v1/fse/consultation · HTTP 422

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/api/v1/fse/consultation"
request = "POST"
header = "Accept: application/json"
header = "Authorization: Bearer [jeton AGENT_AMO]"
header = "Content-Type: application/json"
header = "Idempotency-Key: G1-TC08-20261209"
data-binary = "{\"consultation_id\":\"CONS-G1-TC08-20261209\",\"fse_id\":\"FSE-G1-TC08-20261209\",\"ins\":\"INS-MA-2026-55901122\",\"date_consultation\":\"2026-12-09\",\"code_ngap\":\"CS-150\",\"montant_facture\":250.00,\"organisme_amo\":\"CNOPS\",\"inpe_praticien\":\"045129800\"}"
```

```http
HTTP/1.1 422 Unprocessable Entity
transfer-encoding: chunked
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: application/json
Date: Wed, 09 Dec 2026 23:41:34 GMT
X-Correlation-ID: a9256180-20f2-458a-af51-28bf09a67065
Referrer-Policy: same-origin

{"code":"DROITS_FERMES","message":"Droits AMO fermés."}
```

#### Offsets Kafka et enregistrement dans l’outbox

Commande utilisée avant TC-07, après la publication nominale et avant TC-08, puis après TC-08.

```powershell
& $g1Docker exec $g1Kafka /opt/kafka/bin/kafka-get-offsets.sh --bootstrap-server kafka:9092 --topic fse.validee --time -1
```

| Point de mesure | Sortie brute |
| --- | --- |
| Avant TC-07 | `fse.validee:0:2` |
| Après TC-07 et avant TC-08 | `fse.validee:0:3` |
| Après TC-08 | `fse.validee:0:3` |

Résultat brut de la requête sur `outbox_event` après les deux soumissions. La requête a également confirmé la publication nominale avant la soumission négative.

```text
FSE-G1-TC07-20261209|fse.validee|2026-12-09 23:41:29.820236+00|{"ins": "INS-MA-2026-88492014", "inpe": "045129800", "type": "fse.validee", "fse_id": "FSE-G1-TC07-20261209", "version": 1, "base_tnr": 150.0, "event_id": "e4fd2a39-a194-443c-b5c4-665fb333a62e", "type_fse": "CONSULTATION", "code_ngap": "CS-150", "actes_ngap": ["CS-150"], "date_soins": "2026-12-09", "occurred_at": "2026-12-09T23:41:29.389664400Z", "montant_total": 250.00, "correlation_id": "a5647a1a-f28a-42f5-9f2c-3bf0490a562b", "dispensation_id": "CONS-G1-TC07-20261209", "part_amo_remboursee": 105.00}
```

#### Message Kafka intégral consommé

```powershell
& $g1Docker exec $g1Kafka /opt/kafka/bin/kafka-console-consumer.sh --bootstrap-server kafka:9092 --topic fse.validee --partition 0 --offset 2 --max-messages 1 --timeout-ms 15000 --property print.key=true
```

```text
Option --property is deprecated and will be removed in a future version. Use --formatter-property instead.
FSE-G1-TC07-20261209	{"ins": "INS-MA-2026-88492014", "inpe": "045129800", "type": "fse.validee", "fse_id": "FSE-G1-TC07-20261209", "version": 1, "base_tnr": 150.0, "event_id": "e4fd2a39-a194-443c-b5c4-665fb333a62e", "type_fse": "CONSULTATION", "code_ngap": "CS-150", "actes_ngap": ["CS-150"], "date_soins": "2026-12-09", "occurred_at": "2026-12-09T23:41:29.389664400Z", "montant_total": 250.00, "correlation_id": "a5647a1a-f28a-42f5-9f2c-3bf0490a562b", "dispensation_id": "CONS-G1-TC07-20261209", "part_amo_remboursee": 105.00}
Processed a total of 1 messages
```

L’offset `2` contient la clé `FSE-G1-TC07-20261209` et le message `e4fd2a39-a194-443c-b5c4-665fb333a62e`. L’en-tête de corrélation de la réponse HTTP correspond à `correlation_id` dans le message. Le broker et l’outbox confirment une publication nominale et aucune publication pour la FSE rejetée.

## Phase 4 — Détection de fraude et boucle Kafka

| Cas | Commande / point d’accès | Entrée | Résultat attendu | Résultat réel | Statut | Cause racine si échec |
| --- | --- | --- | --- | --- | --- | --- |
| TC-10 — FSE légitime et paiement automatique | Soumission FSE, Kafka et `ms-facturation-amo` | `FSE-G1-TC10-20261209`, 150 MAD, consentements accordés | `AUTO_APPROVED`, score inférieur à `0.40`, événement de paiement consommé par la facturation. | `201`, score `0,13`, `AUTO_APPROVED`, `paiement.ordonne` `PAID` 105 MAD, état final `PAID`. | `PASS` | — |
| TC-11 — FSE suspecte | Soumission FSE, `GET /api/v1/fraud/cases`, Kafka | `FSE-G1-TC11-20261209`, 450 MAD pour TNR 150 MAD | Score ≥ `0.40`, facteurs SHAP, dossier en attente, aucun paiement avant décision. | `201`, score `0,72`, cinq facteurs SHAP, dossier `PENDING_REVIEW` visible en HTTP `200`, `fraude.alerte`, sans paiement avant TC-13. | `PASS` | — |
| TC-12 — Consentement refusé | Soumission FSE et dossier de contrôle | `FSE-G1-TC12-20261209`, audit et entraînement IA refusés par la fixture G5 | Plan initial : revue humaine, `score = null` et aucun paiement avant décision. | `201`, `PENDING_REVIEW`, contrôle clinique et inférence ML ignorés, aucun facteur SHAP et aucun paiement automatique. La règle persiste `0,40` comme seuil de routage. | `WARN — Conforme` | Le plan assimilait le score du modèle à la valeur persistée. `completer_score` applique un seuil déterministe pour la revue lorsque le contrôle est impossible. |
| TC-13 — Approbation et rejet par un agent | `POST /api/v1/fraud/cases/{id}/decision`, Kafka et état FSE | Dossiers TC-11 et TC-12, JWT `AGENT_AMO`, justifications | Approbation suivie d’un paiement. Rejet motivé, paiement bloqué. | Deux `200`. Kafka `PAID` de 105 MAD et `REJECTED` sans montant. Facturation `PAID` et `REJECTED`. | `PASS` | — |

### Commandes approuvées pour la phase 4

#### Préparation des scénarios

Le worker local démarre avec USE_MOCK_EXTERNAL=true. Ce mode désactive la branche AUTO_APPROVED. Pour tester TC-10, il faut des endpoints de test G4, G5 et INPE joignables depuis le réseau Docker et une nouvelle FSE. Renseigner les URL du jeu de test avant de recréer les deux conteneurs de fraude. Le contrat G5 attendu expose fraudAuditAllowed et aiTrainingAllowed. Confirmer que ces deux champs sont vrais pour INS-MA-2026-88492014 et faux pour le scénario de refus INS-MA-2026-77120345. Confirmer des rencontres G4 qui correspondent aux données ci-dessous et une réponse INPE valide couvrant les dates de soins. Tant que ces fixtures ne sont pas disponibles, TC-10 et les contrôles de consentement réel restent conditionnels. Ne pas réutiliser la FSE de TC-07, déjà consommée.

```powershell
$g1Docker = "$env:LOCALAPPDATA\Programs\DockerDesktop\resources\bin\docker.exe"
$g1Kafka = 'smart-health-nation-microservices-kafka-1'
$g1 = 'http://localhost:8080'
$g1Auth = "Authorization: Bearer $g1AgentJwt"
$g1FseUrl = "$g1/api/v1/fse/consultation"

# Fournir les URL joignables depuis les conteneurs et le chemin du registre INPE de test.
foreach ($g1Name in 'FRAUDE_G4_BASE_URL','FRAUDE_G5_BASE_URL','FRAUDE_INPE_BASE_URL','FRAUDE_INPE_PATH') {
    if (-not [Environment]::GetEnvironmentVariable($g1Name)) { throw "$g1Name doit pointer vers la fixture de test" }
}
$env:USE_MOCK_EXTERNAL = 'false'
$env:FRAUDE_G4_NGAP_VERIFIE = 'true'
$g1FraudOverlay = @'
services:
  ms-ia-fraude:
    environment:
      EUREKA_URL: http://service-registry:8761/eureka/
      EUREKA_INSTANCE_HOSTNAME: localhost
      EUREKA_INSTANCE_IP_ADDRESS: "127.0.0.1"
      IDENTITY_JWK_SET_URI: http://host.docker.internal:8001/oauth2/jwks
      FRAUDE_AMO_BASE_URL: http://host.docker.internal:8002
  ms-ia-fraude-kafka:
    environment:
      FRAUDE_AMO_BASE_URL: http://host.docker.internal:8002
'@
Set-Location 'D:\GI3\Smart-Health-Nation-Microservices'
$g1FraudOverlay | & $g1Docker compose -p smart-health-nation-microservices -f docker-compose.yml -f - up -d --no-build --no-deps --force-recreate --wait ms-ia-fraude ms-ia-fraude-kafka
curl.exe -sS -i --max-time 10 http://localhost:8003/health
```

#### TC-10, TC-11 et TC-12 — dépôts et contrôles

Obtenir un nouveau JWT AGENT_AMO via le flux OIDC testé. Relever d’abord les offsets. Les trois consultations doivent entrer dans le circuit avec HTTP 201. Vérifier TC-10 avant le dépôt suivant si les décisions asynchrones tardent.

```powershell
function Get-G1Phase4Offsets {
    $g1HighWater = @{}
    foreach ($g1Topic in 'fse.validee','fraude.alerte','paiement.ordonne','paiement.ordonne.DLT') {
        $g1Line = & $g1Docker exec $g1Kafka /opt/kafka/bin/kafka-get-offsets.sh --bootstrap-server kafka:9092 --topic $g1Topic --time -1
        if ($LASTEXITCODE -ne 0 -or $g1Line -notmatch '^[^:]+:0:([0-9]+)$') { throw "Offset de partition 0 introuvable pour $g1Topic" }
        $g1HighWater[$g1Topic] = [long]$Matches[1]
        Write-Host $g1Line
    }
    $g1HighWater
}
$g1Before = Get-G1Phase4Offsets

$g1Fixtures = @(
    @{case='TC10'; ins='INS-MA-2026-88492014'; date='2026-12-07'; amount=150; office='CHU-RAB-01'; amo='CNSS'},
    @{case='TC11'; ins='INS-MA-2026-88492014'; date='2026-12-08'; amount=450; office='CHU-RAB-01'; amo='CNSS'},
    @{case='TC12'; ins='INS-MA-2026-77120345'; date='2026-12-08'; amount=150; office='CHU-FES-01'; amo='CNOPS'}
)
foreach ($g1Fixture in $g1Fixtures) {
    $g1Id = "G1-$($g1Fixture.case)-20261209"
    $g1Payload = [ordered]@{
        consultation_id = "CONS-$g1Id"
        fse_id = "FSE-$g1Id"
        encounter_id = "ENC-$g1Id"
        ins = $g1Fixture.ins
        date_consultation = $g1Fixture.date
        code_ngap = 'CS-150'
        montant_facture = $g1Fixture.amount
        establishment_code = $g1Fixture.office
        organisme_amo = $g1Fixture.amo
        inpe_praticien = '045129800'
    } | ConvertTo-Json -Compress
    $g1Payload | curl.exe -sS -i --max-time 15 -H $g1Auth -H 'Content-Type: application/json' -H "Idempotency-Key: $g1Id" --data-binary '@-' $g1FseUrl
}
foreach ($g1Status in 'AUTO_APPROVED','PENDING_REVIEW') {
    curl.exe -sS -i --max-time 10 -H $g1Auth "$g1/api/v1/fraud/cases?statut=$g1Status&limit=100"
}
```

- TC-10 attend AUTO_APPROVED, un score inférieur à 0,40, un message paiement.ordonne PAID et l’état PAID chez la facturation.
- TC-11 soumet 450 MAD sur un TNR de 150 MAD, soit un rapport de 3. Attendu PENDING_REVIEW, score d’au moins 0,40, facteurs explicatifs observables, puis fraude.alerte sans ordre de paiement pour cette FSE avant la revue. Vérifier la source des facteurs effectivement renvoyés.
- TC-12 attend PENDING_REVIEW sans score de modèle et sans ordre de paiement avant la revue. Vérifier le consentement observé, le motif clinique et le seuil de routage à 0,40 pour un contrôle non effectué.

```powershell
function Read-G1Phase4Events($from, $to) {
    foreach ($g1Topic in 'fse.validee','fraude.alerte','paiement.ordonne','paiement.ordonne.DLT') {
        $g1Count = $to[$g1Topic] - $from[$g1Topic]
        if ($g1Count -gt 0) {
            & $g1Docker exec $g1Kafka /opt/kafka/bin/kafka-console-consumer.sh --bootstrap-server kafka:9092 --topic $g1Topic --partition 0 --offset $from[$g1Topic] --max-messages $g1Count --timeout-ms 15000 --formatter-property print.key=true
        }
    }
}
$g1BeforeDecision = Get-G1Phase4Offsets
Read-G1Phase4Events $g1Before $g1BeforeDecision
```

#### TC-13 — décisions humaines et retour vers la facturation

Utiliser uniquement les identifiants de dossier des FSE synthétiques de TC-11 et TC-12. Attendre deux décisions HTTP 200. La décision APPROVED doit conduire à PAID. La décision REJECTED doit conduire à REJECTED avec motif et sans montant de paiement. Le code publie les deux décisions sur paiement.ordonne avec des statuts différents.

```powershell
$g1Pending = Invoke-RestMethod -Uri "$g1/api/v1/fraud/cases?statut=PENDING_REVIEW&limit=100" -Headers @{Authorization="Bearer $g1AgentJwt"}
$g1Approve = @($g1Pending | Where-Object fse_id -eq 'FSE-G1-TC11-20261209')
$g1Reject = @($g1Pending | Where-Object fse_id -eq 'FSE-G1-TC12-20261209')
if ($g1Approve.Count -ne 1 -or $g1Reject.Count -ne 1) { throw 'Dossiers de test TC-11 ou TC-12 introuvables ou non uniques' }
'{"decision":"APPROVED","justification":"Validation manuelle de la FSE synthetique TC-11."}' | curl.exe -sS -i --max-time 10 -H $g1Auth -H 'Content-Type: application/json' --data-binary '@-' "$g1/api/v1/fraud/cases/$($g1Approve[0].id)/decision"
'{"decision":"REJECTED","justification":"Motif de rejet de la FSE synthetique TC-12."}' | curl.exe -sS -i --max-time 10 -H $g1Auth -H 'Content-Type: application/json' --data-binary '@-' "$g1/api/v1/fraud/cases/$($g1Reject[0].id)/decision"
```

Après confirmation asynchrone, lire la plage Kafka des décisions et vérifier les trois états en PostgreSQL.

```powershell
$g1AfterDecision = Get-G1Phase4Offsets
Read-G1Phase4Events $g1BeforeDecision $g1AfterDecision
@'
SELECT fse_id,statut_fse,statut_liquidation
FROM fse_consultation
WHERE fse_id IN ('FSE-G1-TC10-20261209','FSE-G1-TC11-20261209','FSE-G1-TC12-20261209')
ORDER BY fse_id;
'@ | & $g1Docker exec -i ms-facturation-amo-postgres psql -X -A -t -U facturation -d facturation_amo -v ON_ERROR_STOP=1
```


### Exécution de la phase 4

`g1-phase4-fixtures` a servi des réponses synthétiques sur le réseau Docker interne. L’API et le worker ont utilisé leurs adaptateurs HTTP avec `USE_MOCK_EXTERNAL=false`. G4 a fourni deux rencontres correspondantes, G5 a autorisé l’audit et le modèle pour TC-10 et TC-11, puis a refusé les deux pour TC-12. Le registre INPE de test a confirmé la période de validité du praticien fictif. Les interfaces sont restées arrêtées.

Le premier passage du harnais a reçu le tableau des bons dossiers, mais le traitement PowerShell n’a pas énuméré ses éléments et a interrompu l’envoi des décisions. Après correction du harnais, la lecture a confirmé la présence unique des deux dossiers attendus. Seules les décisions TC-13 ont été reprises. Aucun dépôt de FSE n’a été rejoué.

#### Contributions SHAP de TC-11

| Variable | Valeur | Impact | Interprétation du moteur |
| --- | --- | --- | --- |
| `provider_pair_density` | 1 | 0,4025 | Forte concentration relationnelle détectée par analyse graphe (collusion potentielle) |
| `amount_ratio_to_tnr` | 3 | 0,2258 | Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR) |
| `doctor_daily_volume` | 15 | 0,0142 | Volume journalier d'actes suspect pour ce praticien (INPE) |
| `nb_actes` | 1 | 0,0058 | Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique |
| `acts_last_30d` | 2 | 0,0017 | Fréquence anormale de consultations/actes sur 30 jours pour cet INS |

#### TC-12 — Refus de consentement et score de routage

Le refus d’audit a empêché l’appel au DPI et le refus d’entraînement IA a empêché l’inférence du modèle. TC-12 n’a produit aucune contribution `SHAP`. Ses deux facteurs ont pour source `REGLE`. L’attendu initial `score = null` décrivait l’absence d’un résultat de modèle. La valeur numérique `0,40` provient de la règle `CONTROLE_NON_EFFECTUE` et maintient le dossier au seuil de revue humaine. Le statut `PENDING_REVIEW` et l’absence de paiement automatique ont été confirmés avant la décision humaine.

#### États finaux bruts dans ms-facturation-amo

```sql
SELECT row_to_json(f) FROM (SELECT fse_id,statut_fse,statut_liquidation,part_amo_remboursee FROM fse_consultation WHERE fse_id IN ('FSE-G1-TC10-20261209','FSE-G1-TC11-20261209','FSE-G1-TC12-20261209') ORDER BY fse_id) f;
```

```json
{"fse_id":"FSE-G1-TC10-20261209","statut_fse":"PAID","statut_liquidation":"EN_COURS_ANALYSE_IA","part_amo_remboursee":105.00}
{"fse_id":"FSE-G1-TC11-20261209","statut_fse":"PAID","statut_liquidation":"EN_COURS_ANALYSE_IA","part_amo_remboursee":105.00}
{"fse_id":"FSE-G1-TC12-20261209","statut_fse":"REJECTED","statut_liquidation":"EN_COURS_ANALYSE_IA","part_amo_remboursee":150.00}
```

`statut_fse` porte les résultats `PAID`, `PAID` et `REJECTED`. `statut_liquidation` est resté `EN_COURS_ANALYSE_IA` sur les trois lignes. La part AMO calculée de TC-12 reste visible dans la ligne de liquidation. Le message de rejet ne comporte aucun montant à payer.

#### Offsets et messages Kafka de phase 4

Bornes de fin lues par `kafka-get-offsets.sh --bootstrap-server kafka:9092 --topic <sujet> --time -1`. Lecture en partition 0 à partir de chaque borne initiale avec `kafka-console-consumer.sh`, `--max-messages` égal à la différence et `--formatter-property print.key=true`.

| Sujet | Avant les FSE | Avant les décisions | Après les décisions |
| --- | --- | --- | --- |
| `fse.validee` | `fse.validee:0:3` | `fse.validee:0:6` | `fse.validee:0:6` |
| `fraude.alerte` | `fraude.alerte:0:5` | `fraude.alerte:0:7` | `fraude.alerte:0:7` |
| `paiement.ordonne` | `paiement.ordonne:0:2` | `paiement.ordonne:0:3` | `paiement.ordonne:0:5` |
| `paiement.ordonne.DLT` | `paiement.ordonne.DLT:0:0` | `paiement.ordonne.DLT:0:0` | `paiement.ordonne.DLT:0:0` |

##### Avant les décisions · `fse.validee`

```text
FSE-G1-TC10-20261209	{"ins": "INS-MA-2026-88492014", "inpe": "045129800", "type": "fse.validee", "fse_id": "FSE-G1-TC10-20261209", "version": 1, "base_tnr": 150.0, "event_id": "b850283e-57d7-44ca-8f3b-b9d8bc58f4a0", "type_fse": "CONSULTATION", "code_ngap": "CS-150", "actes_ngap": ["CS-150"], "date_soins": "2026-12-07", "occurred_at": "2026-12-09T23:50:15.318439500Z", "montant_total": 150.00, "correlation_id": "1325a63c-6509-4b67-a959-0daea37555eb", "dispensation_id": "CONS-G1-TC10-20261209", "part_amo_remboursee": 105.00}
FSE-G1-TC11-20261209	{"ins": "INS-MA-2026-88492014", "inpe": "045129800", "type": "fse.validee", "fse_id": "FSE-G1-TC11-20261209", "version": 1, "base_tnr": 150.0, "event_id": "10cb41ff-f60e-41cc-a1c6-e96bc01bc014", "type_fse": "CONSULTATION", "code_ngap": "CS-150", "actes_ngap": ["CS-150"], "date_soins": "2026-12-08", "occurred_at": "2026-12-09T23:50:15.436693600Z", "montant_total": 450.00, "correlation_id": "d15d186c-c8ce-4169-88c7-20388d4b7bdd", "dispensation_id": "CONS-G1-TC11-20261209", "part_amo_remboursee": 105.00}
FSE-G1-TC12-20261209	{"ins": "INS-MA-2026-77120345", "inpe": "045129800", "type": "fse.validee", "fse_id": "FSE-G1-TC12-20261209", "version": 1, "base_tnr": 150.0, "event_id": "af0a3eef-d395-49ba-954b-c9859e91c0f8", "type_fse": "CONSULTATION", "code_ngap": "CS-150", "actes_ngap": ["CS-150"], "date_soins": "2026-12-08", "occurred_at": "2026-12-09T23:50:15.546188700Z", "montant_total": 150.00, "correlation_id": "d2c8ab7b-a1aa-480f-b113-44b9910268cc", "dispensation_id": "CONS-G1-TC12-20261209", "part_amo_remboursee": 150.00}
Processed a total of 3 messages
```

##### Avant les décisions · `fraude.alerte`

```text
FSE-G1-TC11-20261209	{"event_id": "65aa8bd5-31e1-4b35-9452-97d3aae2e3e0", "type": "fraude.alerte", "version": 1, "occurred_at": "2026-12-09T23:50:16.426305+00:00", "fse_id": "FSE-G1-TC11-20261209", "case_id": "36db96ce-4a58-4185-841d-5517ce79f85b", "status": "PENDING_REVIEW", "fraud_score": 0.72, "statut_controle": "OK", "demonstration": false}
FSE-G1-TC12-20261209	{"event_id": "d267ebe8-223b-4728-bfaa-59607a35544c", "type": "fraude.alerte", "version": 1, "occurred_at": "2026-12-09T23:50:16.536144+00:00", "fse_id": "FSE-G1-TC12-20261209", "case_id": "45ed89e4-988d-41fe-b106-ab1cf23d540c", "status": "PENDING_REVIEW", "fraud_score": 0.4, "statut_controle": "CONTROLE_NON_EFFECTUE", "demonstration": false}
Processed a total of 2 messages
```

##### Avant les décisions · `paiement.ordonne`

```text
FSE-G1-TC10-20261209	{"event_id": "9b5053d2-9ed2-49b2-aa53-6301cccac58e", "type": "paiement.ordonne", "version": 1, "occurred_at": "2026-12-09T23:50:16.246193+00:00", "fse_id": "FSE-G1-TC10-20261209", "payment_reference": "FRAUDE-536f6ff3-59c4-473f-a2cd-f3915afb70e4", "status": "PAID", "montant": 105.0, "motif": null}
Processed a total of 1 messages
```

##### Après les décisions · `paiement.ordonne`

```text
FSE-G1-TC11-20261209	{"event_id": "dadc16ce-4fda-412b-b3e3-444f59937591", "type": "paiement.ordonne", "version": 1, "occurred_at": "2026-12-09T23:51:53.070386+00:00", "fse_id": "FSE-G1-TC11-20261209", "payment_reference": "FRAUDE-36db96ce-4a58-4185-841d-5517ce79f85b", "status": "PAID", "montant": 105.0, "motif": "Validation manuelle de la FSE synthetique TC-11."}
FSE-G1-TC12-20261209	{"event_id": "82f7be56-a081-4b22-96f9-658be9cb953e", "type": "paiement.ordonne", "version": 1, "occurred_at": "2026-12-09T23:51:53.140310+00:00", "fse_id": "FSE-G1-TC12-20261209", "payment_reference": "FRAUDE-45ed89e4-988d-41fe-b106-ab1cf23d540c", "status": "REJECTED", "montant": null, "motif": "Motif de rejet de la FSE synthetique TC-12."}
Processed a total of 2 messages
```

Aucun nouveau message n’a été observé sur `paiement.ordonne.DLT`. Avant TC-13, seul le paiement automatique de TC-10 est apparu sur `paiement.ordonne`. Après TC-13, les décisions PAID et REJECTED sont apparues pour les deux dossiers contrôlés.

#### Dossiers et outbox fraude en PostgreSQL

```sql
SELECT row_to_json(d) FROM (SELECT id,fse_id,statut,evaluation::jsonb,montant,justification FROM dossier_fraude WHERE fse_id IN ('FSE-G1-TC10-20261209','FSE-G1-TC11-20261209','FSE-G1-TC12-20261209') ORDER BY fse_id) d; SELECT row_to_json(o) FROM (SELECT fse_id,topic,publie_le,evenement::jsonb FROM fraude_outbox WHERE fse_id IN ('FSE-G1-TC10-20261209','FSE-G1-TC11-20261209','FSE-G1-TC12-20261209') ORDER BY cree_le) o;
```

Avant décisions humaines :

```json
{"id":"536f6ff3-59c4-473f-a2cd-f3915afb70e4","fse_id":"FSE-G1-TC10-20261209","statut":"AUTO_APPROVED","evaluation":{"ins": "INS-MA-2026-88492014", "motif": "Consultation correspondante trouvée dans le DPI", "scoring": {"risk_level": "LOW", "risk_score": 0.13, "fraud_score": 0.13, "top_reasons": [{"impact": 0.03, "source": "SHAP", "valeur": 1.0, "feature": "nb_actes", "libelle": "Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique"}, {"impact": 0.0167, "source": "SHAP", "valeur": 15.0, "feature": "doctor_daily_volume", "libelle": "Volume journalier d'actes suspect pour ce praticien (INPE)"}, {"impact": 0.0133, "source": "SHAP", "valeur": 1.0, "feature": "amount_ratio_to_tnr", "libelle": "Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)"}, {"impact": -0.0025, "source": "SHAP", "valeur": 1.0, "feature": "acts_last_30d", "libelle": "Fréquence anormale de consultations/actes sur 30 jours pour cet INS"}, {"impact": 0.0025, "source": "SHAP", "valeur": 0.12, "feature": "provider_pair_density", "libelle": "Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)"}]}, "base_tnr": 150.0, "controles": {"date": true, "actes": true, "montant": null, "patient": true, "base_tnr": null, "frequence": true, "praticien": true, "validite_inpe": true, "consentement_dpi": true, "aiTrainingAllowed": true, "double_facturation": true}, "dpi_statut": "VERIFIE", "encounter_id": "ENC-G1-TC10-20261209", "demonstration": false, "inpe_praticien": "045129800", "statut_controle": "OK", "montant_total_facture": 150.0},"montant":"105","justification":null}
{"id":"36db96ce-4a58-4185-841d-5517ce79f85b","fse_id":"FSE-G1-TC11-20261209","statut":"PENDING_REVIEW","evaluation":{"ins": "INS-MA-2026-88492014", "motif": "Consultation correspondante trouvée dans le DPI", "scoring": {"risk_level": "HIGH", "risk_score": 0.72, "fraud_score": 0.72, "top_reasons": [{"impact": 0.4025, "source": "SHAP", "valeur": 1.0, "feature": "provider_pair_density", "libelle": "Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)"}, {"impact": 0.2258, "source": "SHAP", "valeur": 3.0, "feature": "amount_ratio_to_tnr", "libelle": "Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)"}, {"impact": 0.0142, "source": "SHAP", "valeur": 15.0, "feature": "doctor_daily_volume", "libelle": "Volume journalier d'actes suspect pour ce praticien (INPE)"}, {"impact": 0.0058, "source": "SHAP", "valeur": 1.0, "feature": "nb_actes", "libelle": "Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique"}, {"impact": 0.0017, "source": "SHAP", "valeur": 2.0, "feature": "acts_last_30d", "libelle": "Fréquence anormale de consultations/actes sur 30 jours pour cet INS"}]}, "base_tnr": 150.0, "controles": {"date": true, "actes": true, "montant": null, "patient": true, "base_tnr": null, "frequence": true, "praticien": true, "validite_inpe": true, "consentement_dpi": true, "aiTrainingAllowed": true, "double_facturation": true}, "dpi_statut": "VERIFIE", "encounter_id": "ENC-G1-TC11-20261209", "demonstration": false, "inpe_praticien": "045129800", "statut_controle": "OK", "montant_total_facture": 450.0},"montant":"105","justification":null}
{"id":"45ed89e4-988d-41fe-b106-ab1cf23d540c","fse_id":"FSE-G1-TC12-20261209","statut":"PENDING_REVIEW","evaluation":{"ins": "INS-MA-2026-77120345", "motif": "Accès refusé par le patient. Contrôle clinique non effectué.", "scoring": {"risk_level": "MEDIUM", "risk_score": 0.4, "fraud_score": 0.4, "top_reasons": [{"impact": 0.4, "source": "REGLE", "valeur": "CONTROLE_NON_EFFECTUE", "feature": "controle", "libelle": "Accès refusé par le patient. Contrôle clinique non effectué."}, {"impact": null, "source": "REGLE", "valeur": false, "feature": "consentement_ia", "libelle": "Consentement IA non confirmé"}]}, "base_tnr": 150.0, "controles": {"date": null, "actes": null, "montant": null, "patient": null, "base_tnr": null, "frequence": null, "praticien": null, "validite_inpe": true, "consentement_dpi": false, "aiTrainingAllowed": false, "double_facturation": null}, "dpi_statut": "ACCES_REFUSE", "encounter_id": null, "demonstration": false, "inpe_praticien": "045129800", "statut_controle": "CONTROLE_NON_EFFECTUE", "montant_total_facture": 150.0},"montant":"150","justification":null}
{"fse_id":"FSE-G1-TC10-20261209","topic":"paiement.ordonne","publie_le":"2026-12-09T23:50:16.321822+00:00","evenement":{"type": "paiement.ordonne", "motif": null, "fse_id": "FSE-G1-TC10-20261209", "status": "PAID", "montant": 105.0, "version": 1, "event_id": "9b5053d2-9ed2-49b2-aa53-6301cccac58e", "occurred_at": "2026-12-09T23:50:16.246193+00:00", "payment_reference": "FRAUDE-536f6ff3-59c4-473f-a2cd-f3915afb70e4"}}
{"fse_id":"FSE-G1-TC11-20261209","topic":"fraude.alerte","publie_le":"2026-12-09T23:50:16.471568+00:00","evenement":{"type": "fraude.alerte", "fse_id": "FSE-G1-TC11-20261209", "status": "PENDING_REVIEW", "case_id": "36db96ce-4a58-4185-841d-5517ce79f85b", "version": 1, "event_id": "65aa8bd5-31e1-4b35-9452-97d3aae2e3e0", "fraud_score": 0.72, "occurred_at": "2026-12-09T23:50:16.426305+00:00", "demonstration": false, "statut_controle": "OK"}}
{"fse_id":"FSE-G1-TC12-20261209","topic":"fraude.alerte","publie_le":"2026-12-09T23:50:16.576973+00:00","evenement":{"type": "fraude.alerte", "fse_id": "FSE-G1-TC12-20261209", "status": "PENDING_REVIEW", "case_id": "45ed89e4-988d-41fe-b106-ab1cf23d540c", "version": 1, "event_id": "d267ebe8-223b-4728-bfaa-59607a35544c", "fraud_score": 0.4, "occurred_at": "2026-12-09T23:50:16.536144+00:00", "demonstration": false, "statut_controle": "CONTROLE_NON_EFFECTUE"}}
```

Après décisions humaines :

```json
{"id":"536f6ff3-59c4-473f-a2cd-f3915afb70e4","fse_id":"FSE-G1-TC10-20261209","statut":"AUTO_APPROVED","evaluation":{"ins": "INS-MA-2026-88492014", "motif": "Consultation correspondante trouvée dans le DPI", "scoring": {"risk_level": "LOW", "risk_score": 0.13, "fraud_score": 0.13, "top_reasons": [{"impact": 0.03, "source": "SHAP", "valeur": 1.0, "feature": "nb_actes", "libelle": "Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique"}, {"impact": 0.0167, "source": "SHAP", "valeur": 15.0, "feature": "doctor_daily_volume", "libelle": "Volume journalier d'actes suspect pour ce praticien (INPE)"}, {"impact": 0.0133, "source": "SHAP", "valeur": 1.0, "feature": "amount_ratio_to_tnr", "libelle": "Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)"}, {"impact": -0.0025, "source": "SHAP", "valeur": 1.0, "feature": "acts_last_30d", "libelle": "Fréquence anormale de consultations/actes sur 30 jours pour cet INS"}, {"impact": 0.0025, "source": "SHAP", "valeur": 0.12, "feature": "provider_pair_density", "libelle": "Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)"}]}, "base_tnr": 150.0, "controles": {"date": true, "actes": true, "montant": null, "patient": true, "base_tnr": null, "frequence": true, "praticien": true, "validite_inpe": true, "consentement_dpi": true, "aiTrainingAllowed": true, "double_facturation": true}, "dpi_statut": "VERIFIE", "encounter_id": "ENC-G1-TC10-20261209", "demonstration": false, "inpe_praticien": "045129800", "statut_controle": "OK", "montant_total_facture": 150.0},"montant":"105","justification":null}
{"id":"36db96ce-4a58-4185-841d-5517ce79f85b","fse_id":"FSE-G1-TC11-20261209","statut":"APPROVED","evaluation":{"ins": "INS-MA-2026-88492014", "motif": "Consultation correspondante trouvée dans le DPI", "scoring": {"risk_level": "HIGH", "risk_score": 0.72, "fraud_score": 0.72, "top_reasons": [{"impact": 0.4025, "source": "SHAP", "valeur": 1.0, "feature": "provider_pair_density", "libelle": "Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)"}, {"impact": 0.2258, "source": "SHAP", "valeur": 3.0, "feature": "amount_ratio_to_tnr", "libelle": "Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)"}, {"impact": 0.0142, "source": "SHAP", "valeur": 15.0, "feature": "doctor_daily_volume", "libelle": "Volume journalier d'actes suspect pour ce praticien (INPE)"}, {"impact": 0.0058, "source": "SHAP", "valeur": 1.0, "feature": "nb_actes", "libelle": "Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique"}, {"impact": 0.0017, "source": "SHAP", "valeur": 2.0, "feature": "acts_last_30d", "libelle": "Fréquence anormale de consultations/actes sur 30 jours pour cet INS"}]}, "base_tnr": 150.0, "controles": {"date": true, "actes": true, "montant": null, "patient": true, "base_tnr": null, "frequence": true, "praticien": true, "validite_inpe": true, "consentement_dpi": true, "aiTrainingAllowed": true, "double_facturation": true}, "dpi_statut": "VERIFIE", "encounter_id": "ENC-G1-TC11-20261209", "demonstration": false, "inpe_praticien": "045129800", "statut_controle": "OK", "montant_total_facture": 450.0},"montant":"105","justification":"Validation manuelle de la FSE synthetique TC-11."}
{"id":"45ed89e4-988d-41fe-b106-ab1cf23d540c","fse_id":"FSE-G1-TC12-20261209","statut":"REJECTED","evaluation":{"ins": "INS-MA-2026-77120345", "motif": "Accès refusé par le patient. Contrôle clinique non effectué.", "scoring": {"risk_level": "MEDIUM", "risk_score": 0.4, "fraud_score": 0.4, "top_reasons": [{"impact": 0.4, "source": "REGLE", "valeur": "CONTROLE_NON_EFFECTUE", "feature": "controle", "libelle": "Accès refusé par le patient. Contrôle clinique non effectué."}, {"impact": null, "source": "REGLE", "valeur": false, "feature": "consentement_ia", "libelle": "Consentement IA non confirmé"}]}, "base_tnr": 150.0, "controles": {"date": null, "actes": null, "montant": null, "patient": null, "base_tnr": null, "frequence": null, "praticien": null, "validite_inpe": true, "consentement_dpi": false, "aiTrainingAllowed": false, "double_facturation": null}, "dpi_statut": "ACCES_REFUSE", "encounter_id": null, "demonstration": false, "inpe_praticien": "045129800", "statut_controle": "CONTROLE_NON_EFFECTUE", "montant_total_facture": 150.0},"montant":"150","justification":"Motif de rejet de la FSE synthetique TC-12."}
{"fse_id":"FSE-G1-TC10-20261209","topic":"paiement.ordonne","publie_le":"2026-12-09T23:50:16.321822+00:00","evenement":{"type": "paiement.ordonne", "motif": null, "fse_id": "FSE-G1-TC10-20261209", "status": "PAID", "montant": 105.0, "version": 1, "event_id": "9b5053d2-9ed2-49b2-aa53-6301cccac58e", "occurred_at": "2026-12-09T23:50:16.246193+00:00", "payment_reference": "FRAUDE-536f6ff3-59c4-473f-a2cd-f3915afb70e4"}}
{"fse_id":"FSE-G1-TC11-20261209","topic":"fraude.alerte","publie_le":"2026-12-09T23:50:16.471568+00:00","evenement":{"type": "fraude.alerte", "fse_id": "FSE-G1-TC11-20261209", "status": "PENDING_REVIEW", "case_id": "36db96ce-4a58-4185-841d-5517ce79f85b", "version": 1, "event_id": "65aa8bd5-31e1-4b35-9452-97d3aae2e3e0", "fraud_score": 0.72, "occurred_at": "2026-12-09T23:50:16.426305+00:00", "demonstration": false, "statut_controle": "OK"}}
{"fse_id":"FSE-G1-TC12-20261209","topic":"fraude.alerte","publie_le":"2026-12-09T23:50:16.576973+00:00","evenement":{"type": "fraude.alerte", "fse_id": "FSE-G1-TC12-20261209", "status": "PENDING_REVIEW", "case_id": "45ed89e4-988d-41fe-b106-ab1cf23d540c", "version": 1, "event_id": "d267ebe8-223b-4728-bfaa-59607a35544c", "fraud_score": 0.4, "occurred_at": "2026-12-09T23:50:16.536144+00:00", "demonstration": false, "statut_controle": "CONTROLE_NON_EFFECTUE"}}
{"fse_id":"FSE-G1-TC11-20261209","topic":"paiement.ordonne","publie_le":"2026-12-09T23:51:53.729630+00:00","evenement":{"type": "paiement.ordonne", "motif": "Validation manuelle de la FSE synthetique TC-11.", "fse_id": "FSE-G1-TC11-20261209", "status": "PAID", "montant": 105.0, "version": 1, "event_id": "dadc16ce-4fda-412b-b3e3-444f59937591", "occurred_at": "2026-12-09T23:51:53.070386+00:00", "payment_reference": "FRAUDE-36db96ce-4a58-4185-841d-5517ce79f85b"}}
{"fse_id":"FSE-G1-TC12-20261209","topic":"paiement.ordonne","publie_le":"2026-12-09T23:51:54.753756+00:00","evenement":{"type": "paiement.ordonne", "motif": "Motif de rejet de la FSE synthetique TC-12.", "fse_id": "FSE-G1-TC12-20261209", "status": "REJECTED", "montant": null, "version": 1, "event_id": "82f7be56-a081-4b22-96f9-658be9cb953e", "occurred_at": "2026-12-09T23:51:53.140310+00:00", "payment_reference": "FRAUDE-45ed89e4-988d-41fe-b106-ab1cf23d540c"}}
```

#### Réponses HTTP brutes de la phase 4

Codes, en-têtes et corps issus du client HTTP. Les jetons, cookies, codes à usage unique, paramètres PKCE sensibles et champs CSRF sont masqués.

`curl.exe -sS -i --max-time 10 http://localhost:8003/health`

```http
HTTP/1.1 200 OK
date: Wed, 09 Dec 2026 23:48:13 GMT
server: uvicorn
content-length: 15
content-type: application/json

{"status":"UP"}
```

##### Dépôts et contrôle avant la revue

**1. Phase 4 préparation · GET /oauth2/authorize · HTTP 302**

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/oauth2/authorize?response_type=code&client_id=g1-portal&scope=openid&redirect_uri=http%3A%2F%2Flocalhost%3A5174%2Fauth%2Fcallback&state=[masqué]&code_challenge=[masqué]&code_challenge_method=S256"
request = "GET"
header = "Accept: text/html"
```

```http
HTTP/1.1 302 Found
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 19
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Set-Cookie: SESSION=[masqué]; Path=/; HttpOnly; SameSite=Lax
Location: http://localhost:8080/login
Content-Length: 0
Date: Wed, 09 Dec 2026 23:49:58 GMT
X-Correlation-ID: b20776b0-7994-4351-a553-4bf5428f3989
Referrer-Policy: same-origin
```

**2. Phase 4 préparation · GET /login · HTTP 200**

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/login"
request = "GET"
header = "Accept: text/html"
header = "Cookie: [session du parcours]"
```

```http
HTTP/1.1 200 OK
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 18
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: text/html;charset=UTF-8
Content-Length: 1726
Date: Wed, 09 Dec 2026 23:49:58 GMT
X-Correlation-ID: 3fe946a6-f29d-48b8-8f5a-fd4aeabacad5
Referrer-Policy: same-origin

<!doctype html>
<html lang="fr">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <title>Connexion · Smart Health</title>
  <style>
    body { font-family: system-ui, sans-serif; max-width: 26rem; margin: 3rem auto; padding: 0 1rem; }
    label { display: block; margin-top: .75rem; }
    input { width: 100%; padding: .5rem; box-sizing: border-box; }
    button { margin-top: 1rem; padding: .5rem 1rem; }
    button.link { background: none; border: none; color: #0645ad; padding: 0; cursor: pointer; }
    details { margin-top: 2rem; }
    .error { color: #b00020; } .info { color: #1b5e20; }
  </style>
</head>
<body>
<h1>Connexion</h1>
<form method="post" action="login/otp/send">
  <label for="cin">Numéro de CIN</label>
  <input id="cin" name="cin" type="text" required autofocus autocomplete="username"
         placeholder="AB123456" maxlength="16" />
  <input name="_csrf" type="hidden" value="[masqué]" />
  <button type="submit">Recevoir un code par e-mail</button>
</form>
<details>
  <summary>Administrateur</summary>
  <form method="post" action="login">
    <label for="username">E-mail</label>
    <input id="username" name="username" type="email" required autocomplete="email" />
    <label for="password">Mot de passe</label>
    <input id="password" name="password" type="password" required autocomplete="current-password" />
    <input name="_csrf" type="hidden" value="[masqué]" />
    <button type="submit">Se connecter</button>
  </form>
</details>

</body>
</html>
```

**3. Phase 4 préparation · POST /login/otp/send · HTTP 302**

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/login/otp/send"
request = "POST"
header = "Accept: text/html"
header = "Cookie: [session du parcours]"
header = "Content-Type: application/x-www-form-urlencoded"
data-binary = "cin=QA260001&_csrf=[masqué]"
```

```http
HTTP/1.1 302 Found
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 17
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Location: http://localhost:8080/login/otp
Content-Language: en-US
Content-Length: 0
Date: Wed, 09 Dec 2026 23:49:59 GMT
X-Correlation-ID: 77bcecf1-1b84-43dd-98ed-482a0d6bfb2d
Referrer-Policy: same-origin
```

**4. Phase 4 préparation · GET /login/otp · HTTP 200**

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/login/otp"
request = "GET"
header = "Accept: text/html"
header = "Cookie: [session du parcours]"
```

```http
HTTP/1.1 200 OK
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 19
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: text/html;charset=UTF-8
Content-Length: 1630
Date: Wed, 09 Dec 2026 23:49:59 GMT
X-Correlation-ID: 1c272c09-311a-4167-b1f3-fa1a51ef88cc
Referrer-Policy: same-origin

<!doctype html>
<html lang="fr">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <title>Code de connexion · Smart Health</title>
  <style>
    body { font-family: system-ui, sans-serif; max-width: 26rem; margin: 3rem auto; padding: 0 1rem; }
    label { display: block; margin-top: .75rem; }
    input { width: 100%; padding: .5rem; box-sizing: border-box; }
    button { margin-top: 1rem; padding: .5rem 1rem; }
    button.link { background: none; border: none; color: #0645ad; padding: 0; cursor: pointer; }
    details { margin-top: 2rem; }
    .error { color: #b00020; } .info { color: #1b5e20; }
  </style>
</head>
<body>
<p class="info">Si un compte correspond au CIN QA260001, un code a été envoyé à son adresse e-mail.</p><h1>Code de connexion</h1>
<form method="post" action="otp">
  <label for="code">Code reçu par e-mail</label>
  <input id="code" name="code" type="text" inputmode="numeric" pattern="[0-9]*" required autofocus
         autocomplete="one-time-code" maxlength="10" />
  <input name="_csrf" type="hidden" value="[masqué]" />
  <button type="submit">Se connecter</button>
</form>
<form method="post" action="otp/send">
  <input name="cin" type="hidden" value="QA260001" />
  <input name="_csrf" type="hidden" value="[masqué]" />
  <button type="submit" class="link">Renvoyer un code</button>
</form>
<p><a href="../login">Changer de CIN</a></p>

</body>
</html>
```

**5. Phase 4 préparation · POST /login/otp · HTTP 302**

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/login/otp"
request = "POST"
header = "Accept: text/html"
header = "Cookie: [session du parcours]"
header = "Content-Type: application/x-www-form-urlencoded"
data-binary = "code=[journal dev]&cin=QA260001&_csrf=[masqué]"
```

```http
HTTP/1.1 302 Found
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 18
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Set-Cookie: SESSION=[masqué]; Path=/; HttpOnly; SameSite=Lax
Location: http://localhost:8080/oauth2/authorize?response_type=code&client_id=g1-portal&scope=openid&redirect_uri=http%3A%2F%2Flocalhost%3A5174%2Fauth%2Fcallback&state=[masqué]&code_challenge=[masqué]&code_challenge_method=S256&continue
Content-Length: 0
Date: Wed, 09 Dec 2026 23:49:59 GMT
X-Correlation-ID: c7fc7ac2-d6c1-4f0a-be34-0acd7cd3d01a
Referrer-Policy: same-origin
```

**6. Phase 4 préparation · GET /oauth2/authorize · HTTP 302**

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/oauth2/authorize?response_type=code&client_id=g1-portal&scope=openid&redirect_uri=http%3A%2F%2Flocalhost%3A5174%2Fauth%2Fcallback&state=[masqué]&code_challenge=[masqué]&code_challenge_method=S256&continue"
request = "GET"
header = "Accept: text/html"
header = "Cookie: [session du parcours]"
```

```http
HTTP/1.1 302 Found
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 17
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Location: http://localhost:5174/auth/callback?code=[masqué]&state=[masqué]
Content-Length: 0
Date: Wed, 09 Dec 2026 23:49:59 GMT
X-Correlation-ID: e6a95b24-ea0e-4574-bc4f-967bbdb2b0e8
Referrer-Policy: same-origin
```

**7. Phase 4 préparation · POST /oauth2/token · HTTP 200**

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/oauth2/token"
request = "POST"
header = "Accept: application/json"
header = "Content-Type: application/x-www-form-urlencoded"
data-binary = "grant_type=authorization_code&client_id=g1-portal&code=[masqué]&redirect_uri=http://localhost:5174/auth/callback&code_verifier=[masqué]"
```

```http
HTTP/1.1 200 OK
transfer-encoding: chunked
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 9
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 10
X-RateLimit-Replenish-Rate: 1
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: application/json;charset=UTF-8
Date: Wed, 09 Dec 2026 23:49:59 GMT
X-Correlation-ID: bbf40891-9364-4702-8c1e-4a3503464482
Referrer-Policy: same-origin

{"access_token":"[masqué]","refresh_token":"[masqué]","scope":"openid","id_token":"[masqué]","token_type":"Bearer","expires_in":900}
```

**8. TC-10 · POST /api/v1/fse/consultation · HTTP 201**

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/api/v1/fse/consultation"
request = "POST"
header = "Accept: application/json"
header = "Authorization: Bearer [jeton AGENT_AMO]"
header = "Content-Type: application/json"
header = "Idempotency-Key: G1-TC10-20261209"
data-binary = "{\"consultation_id\":\"CONS-G1-TC10-20261209\",\"fse_id\":\"FSE-G1-TC10-20261209\",\"encounter_id\":\"ENC-G1-TC10-20261209\",\"ins\":\"INS-MA-2026-88492014\",\"date_consultation\":\"2026-12-07\",\"code_ngap\":\"CS-150\",\"montant_facture\":150,\"establishment_code\":\"CHU-RAB-01\",\"organisme_amo\":\"CNSS\",\"inpe_praticien\":\"045129800\"}"
```

```http
HTTP/1.1 201 Created
transfer-encoding: chunked
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: application/json
Date: Wed, 09 Dec 2026 23:50:15 GMT
X-Correlation-ID: 1325a63c-6509-4b67-a959-0daea37555eb
Referrer-Policy: same-origin

{"fse_id":"FSE-G1-TC10-20261209","consultation_id":"CONS-G1-TC10-20261209","ins":"INS-MA-2026-88492014","encounter_id":"ENC-G1-TC10-20261209","inpe_praticien":"045129800","date_consultation":"2026-12-07","code_ngap":"CS-150","montant_facture":150.00,"statut_fse":"VALIDEE","statut_liquidation":"EN_COURS_ANALYSE_IA","liquidation_id":"d847913e-302f-4ed0-b16a-c9de6b6eabce","base_tnr":150.0,"taux_amo_applique":0.7,"part_amo_remboursee":105.00,"reste_a_charge":45.00,"replayed":false}
```

**9. TC-11 · POST /api/v1/fse/consultation · HTTP 201**

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/api/v1/fse/consultation"
request = "POST"
header = "Accept: application/json"
header = "Authorization: Bearer [jeton AGENT_AMO]"
header = "Content-Type: application/json"
header = "Idempotency-Key: G1-TC11-20261209"
data-binary = "{\"consultation_id\":\"CONS-G1-TC11-20261209\",\"fse_id\":\"FSE-G1-TC11-20261209\",\"encounter_id\":\"ENC-G1-TC11-20261209\",\"ins\":\"INS-MA-2026-88492014\",\"date_consultation\":\"2026-12-08\",\"code_ngap\":\"CS-150\",\"montant_facture\":450,\"establishment_code\":\"CHU-RAB-01\",\"organisme_amo\":\"CNSS\",\"inpe_praticien\":\"045129800\"}"
```

```http
HTTP/1.1 201 Created
transfer-encoding: chunked
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: application/json
Date: Wed, 09 Dec 2026 23:50:15 GMT
X-Correlation-ID: d15d186c-c8ce-4169-88c7-20388d4b7bdd
Referrer-Policy: same-origin

{"fse_id":"FSE-G1-TC11-20261209","consultation_id":"CONS-G1-TC11-20261209","ins":"INS-MA-2026-88492014","encounter_id":"ENC-G1-TC11-20261209","inpe_praticien":"045129800","date_consultation":"2026-12-08","code_ngap":"CS-150","montant_facture":450.00,"statut_fse":"VALIDEE","statut_liquidation":"EN_COURS_ANALYSE_IA","liquidation_id":"a70f02f0-21e5-4994-b7cc-abc3214ed1e4","base_tnr":150.0,"taux_amo_applique":0.7,"part_amo_remboursee":105.00,"reste_a_charge":345.00,"replayed":false}
```

**10. TC-12 · POST /api/v1/fse/consultation · HTTP 201**

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/api/v1/fse/consultation"
request = "POST"
header = "Accept: application/json"
header = "Authorization: Bearer [jeton AGENT_AMO]"
header = "Content-Type: application/json"
header = "Idempotency-Key: G1-TC12-20261209"
data-binary = "{\"consultation_id\":\"CONS-G1-TC12-20261209\",\"fse_id\":\"FSE-G1-TC12-20261209\",\"encounter_id\":\"ENC-G1-TC12-20261209\",\"ins\":\"INS-MA-2026-77120345\",\"date_consultation\":\"2026-12-08\",\"code_ngap\":\"CS-150\",\"montant_facture\":150,\"establishment_code\":\"CHU-FES-01\",\"organisme_amo\":\"CNOPS\",\"inpe_praticien\":\"045129800\"}"
```

```http
HTTP/1.1 201 Created
transfer-encoding: chunked
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: application/json
Date: Wed, 09 Dec 2026 23:50:15 GMT
X-Correlation-ID: d2c8ab7b-a1aa-480f-b113-44b9910268cc
Referrer-Policy: same-origin

{"fse_id":"FSE-G1-TC12-20261209","consultation_id":"CONS-G1-TC12-20261209","ins":"INS-MA-2026-77120345","encounter_id":"ENC-G1-TC12-20261209","inpe_praticien":"045129800","date_consultation":"2026-12-08","code_ngap":"CS-150","montant_facture":150.00,"statut_fse":"VALIDEE","statut_liquidation":"EN_COURS_ANALYSE_IA","liquidation_id":"815fb157-b94a-4e7a-91ec-bdfe825eb8ef","base_tnr":150.0,"taux_amo_applique":1.0,"part_amo_remboursee":150.00,"reste_a_charge":0.00,"replayed":false}
```

**11. Avant les decisions · GET /api/v1/fraud/cases · HTTP 200**

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/api/v1/fraud/cases?statut=AUTO_APPROVED&limit=100"
request = "GET"
header = "Accept: application/json"
header = "Authorization: Bearer [jeton AGENT_AMO]"
```

```http
HTTP/1.1 200 OK
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
date: Wed, 09 Dec 2026 23:50:16 GMT
server: uvicorn
content-length: 9949
content-type: application/json
X-Correlation-ID: 716eae6d-f807-40ef-af8c-a4a23fa5c2ec
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Content-Type-Options: nosniff
X-Frame-Options: DENY
X-XSS-Protection: 0
Referrer-Policy: same-origin

[{"id":"573bbf27-d0ac-4146-bbac-0958e67b8817","fse_id":"DEMO-b20542c4-583f-44b2-862e-20f6cc83dae1","statut":"AUTO_APPROVED","evaluation":{"statut_controle":"OK","motif":"Consultation correspondante trouvée dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":true,"date":true,"actes":true,"validite_inpe":true,"montant":true,"base_tnr":true,"double_facturation":true,"frequence":true},"scoring":{"risk_score":0.19,"fraud_score":0.19,"risk_level":"LOW","top_reasons":[{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":1.6666666666666667,"impact":0.0922,"source":"SHAP"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.0205,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0188,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":1.0,"impact":-0.007,"source":"SHAP"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":0.12,"impact":-0.0045,"source":"SHAP"}]},"dpi_statut":"VERIFIE","encounter_id":"ENC-2026-00412","demonstration":true,"ins":"INS-MA-2026-88492014","inpe_praticien":"INPE-0451298","montant_total_facture":250.0,"base_tnr":150.0},"montant":"105.0","cree_le":"2026-12-05T21:21:08.809839+00:00","decide_le":null,"decide_par":null,"justification":null},{"id":"f244220a-3733-4495-90cf-55076a9acd04","fse_id":"DEMO-3984c8e8-4512-4d47-b6ab-5d348152d6b3","statut":"AUTO_APPROVED","evaluation":{"statut_controle":"OK","motif":"Consultation correspondante trouvée dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":true,"date":true,"actes":true,"validite_inpe":true,"montant":true,"base_tnr":true,"double_facturation":true,"frequence":true},"scoring":{"risk_score":0.19,"fraud_score":0.19,"risk_level":"LOW","top_reasons":[{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":1.6666666666666667,"impact":0.0922,"source":"SHAP"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.0205,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0188,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":1.0,"impact":-0.007,"source":"SHAP"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":0.12,"impact":-0.0045,"source":"SHAP"}]},"dpi_statut":"VERIFIE","encounter_id":"ENC-2026-00412","demonstration":true,"ins":"INS-MA-2026-88492014","inpe_praticien":"INPE-0451298","montant_total_facture":250.0,"base_tnr":150.0},"montant":"105.0","cree_le":"2026-12-05T21:35:18.443598+00:00","decide_le":null,"decide_par":null,"justification":null},{"id":"a97be9ee-3288-477a-8b49-88190565c577","fse_id":"DEMO-f3e48ffa-c684-4eaf-a217-10927e32491b","statut":"AUTO_APPROVED","evaluation":{"statut_controle":"OK","motif":"Consultation correspondante trouvée dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":true,"date":true,"actes":true,"validite_inpe":true,"montant":true,"base_tnr":true,"double_facturation":true,"frequence":true},"scoring":{"risk_score":0.19,"fraud_score":0.19,"risk_level":"LOW","top_reasons":[{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":1.6666666666666667,"impact":0.0922,"source":"SHAP"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.0205,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0188,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":1.0,"impact":-0.007,"source":"SHAP"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":0.12,"impact":-0.0045,"source":"SHAP"}]},"dpi_statut":"VERIFIE","encounter_id":"ENC-2026-00412","demonstration":true,"ins":"INS-MA-2026-88492014","inpe_praticien":"INPE-0451298","montant_total_facture":250.0,"base_tnr":150.0},"montant":"105.0","cree_le":"2026-12-05T21:35:30.573203+00:00","decide_le":null,"decide_par":null,"justification":null},{"id":"da4b5541-cce6-4e04-afa9-0916c34b029c","fse_id":"DEMO-02bb01da-2f85-47e4-ad32-c55a78a8ea26","statut":"AUTO_APPROVED","evaluation":{"statut_controle":"OK","motif":"Consultation correspondante trouvée dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":true,"date":true,"actes":true,"validite_inpe":true,"montant":true,"base_tnr":true,"double_facturation":true,"frequence":true},"scoring":{"risk_score":0.19,"fraud_score":0.19,"risk_level":"LOW","top_reasons":[{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":1.6666666666666667,"impact":0.0922,"source":"SHAP"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.0205,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0188,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":1.0,"impact":-0.007,"source":"SHAP"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":0.12,"impact":-0.0045,"source":"SHAP"}]},"dpi_statut":"VERIFIE","encounter_id":"ENC-2026-00412","demonstration":true,"ins":"INS-MA-2026-88492014","inpe_praticien":"INPE-0451298","montant_total_facture":250.0,"base_tnr":150.0},"montant":"105.0","cree_le":"2026-12-05T21:35:47.521783+00:00","decide_le":null,"decide_par":null,"justification":null},{"id":"df7ef2e7-5b81-43fc-9794-bd01064fdb53","fse_id":"DEMO-3426bd97-a516-4748-b2a6-1ff2443a6d84","statut":"AUTO_APPROVED","evaluation":{"statut_controle":"OK","motif":"Consultation correspondante trouvée dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":true,"date":true,"actes":true,"validite_inpe":true,"montant":true,"base_tnr":true,"double_facturation":true,"frequence":true},"scoring":{"risk_score":0.19,"fraud_score":0.19,"risk_level":"LOW","top_reasons":[{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":1.6666666666666667,"impact":0.0922,"source":"SHAP"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.0205,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0188,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":1.0,"impact":-0.007,"source":"SHAP"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":0.12,"impact":-0.0045,"source":"SHAP"}]},"dpi_statut":"VERIFIE","encounter_id":"ENC-2026-00412","demonstration":true,"ins":"INS-MA-2026-88492014","inpe_praticien":"INPE-0451298","montant_total_facture":250.0,"base_tnr":150.0},"montant":"105.0","cree_le":"2026-12-05T21:35:55.094775+00:00","decide_le":null,"decide_par":null,"justification":null},{"id":"536f6ff3-59c4-473f-a2cd-f3915afb70e4","fse_id":"FSE-G1-TC10-20261209","statut":"AUTO_APPROVED","evaluation":{"statut_controle":"OK","motif":"Consultation correspondante trouvée dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":true,"date":true,"actes":true,"validite_inpe":true,"montant":null,"base_tnr":null,"double_facturation":true,"frequence":true},"scoring":{"risk_score":0.13,"fraud_score":0.13,"risk_level":"LOW","top_reasons":[{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.03,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0167,"source":"SHAP"},{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":1.0,"impact":0.0133,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":1.0,"impact":-0.0025,"source":"SHAP"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":0.12,"impact":0.0025,"source":"SHAP"}]},"dpi_statut":"VERIFIE","encounter_id":"ENC-G1-TC10-20261209","demonstration":false,"ins":"INS-MA-2026-88492014","inpe_praticien":"045129800","montant_total_facture":150.0,"base_tnr":150.0},"montant":"105","cree_le":"2026-12-09T23:50:16.246193+00:00","decide_le":null,"decide_par":null,"justification":null}]
```

**12. Avant les decisions · GET /api/v1/fraud/cases · HTTP 200**

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/api/v1/fraud/cases?statut=PENDING_REVIEW&limit=100"
request = "GET"
header = "Accept: application/json"
header = "Authorization: Bearer [jeton AGENT_AMO]"
```

```http
HTTP/1.1 200 OK
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
date: Wed, 09 Dec 2026 23:50:16 GMT
server: uvicorn
content-length: 4531
content-type: application/json
X-Correlation-ID: bb4eed7e-6592-48e8-8d82-a9fa3bede945
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Content-Type-Options: nosniff
X-Frame-Options: DENY
X-XSS-Protection: 0
Referrer-Policy: same-origin

[{"id":"69e3f3d9-b006-4a3a-bac1-a5fbe27e9847","fse_id":"FSE-G1-TC07-20261209","statut":"PENDING_REVIEW","evaluation":{"statut_controle":"ALERTE","motif":"Consultation facturée sans trace correspondante dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":false,"date":false,"actes":true,"validite_inpe":null,"montant":true,"base_tnr":true,"double_facturation":null,"frequence":null},"scoring":{"risk_score":0.7,"fraud_score":0.7,"risk_level":"HIGH","top_reasons":[{"feature":"controle","libelle":"Consultation facturée sans trace correspondante dans le DPI","valeur":"ALERTE","impact":0.51,"source":"REGLE"},{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":1.6666666666666667,"impact":0.0922,"source":"SHAP"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.0205,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0188,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":1.0,"impact":-0.007,"source":"SHAP"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":0.12,"impact":-0.0045,"source":"SHAP"}]},"dpi_statut":"ABSENT","encounter_id":null,"demonstration":false,"ins":"INS-MA-2026-88492014","inpe_praticien":"045129800","montant_total_facture":250.0,"base_tnr":150.0},"montant":"105","cree_le":"2026-12-09T23:41:30.190423+00:00","decide_le":null,"decide_par":null,"justification":null},{"id":"36db96ce-4a58-4185-841d-5517ce79f85b","fse_id":"FSE-G1-TC11-20261209","statut":"PENDING_REVIEW","evaluation":{"statut_controle":"OK","motif":"Consultation correspondante trouvée dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":true,"date":true,"actes":true,"validite_inpe":true,"montant":null,"base_tnr":null,"double_facturation":true,"frequence":true},"scoring":{"risk_score":0.72,"fraud_score":0.72,"risk_level":"HIGH","top_reasons":[{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":1.0,"impact":0.4025,"source":"SHAP"},{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":3.0,"impact":0.2258,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0142,"source":"SHAP"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.0058,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":2.0,"impact":0.0017,"source":"SHAP"}]},"dpi_statut":"VERIFIE","encounter_id":"ENC-G1-TC11-20261209","demonstration":false,"ins":"INS-MA-2026-88492014","inpe_praticien":"045129800","montant_total_facture":450.0,"base_tnr":150.0},"montant":"105","cree_le":"2026-12-09T23:50:16.426305+00:00","decide_le":null,"decide_par":null,"justification":null},{"id":"45ed89e4-988d-41fe-b106-ab1cf23d540c","fse_id":"FSE-G1-TC12-20261209","statut":"PENDING_REVIEW","evaluation":{"statut_controle":"CONTROLE_NON_EFFECTUE","motif":"Accès refusé par le patient. Contrôle clinique non effectué.","controles":{"consentement_dpi":false,"aiTrainingAllowed":false,"patient":null,"praticien":null,"date":null,"actes":null,"validite_inpe":true,"montant":null,"base_tnr":null,"double_facturation":null,"frequence":null},"scoring":{"risk_score":0.4,"fraud_score":0.4,"risk_level":"MEDIUM","top_reasons":[{"feature":"controle","libelle":"Accès refusé par le patient. Contrôle clinique non effectué.","valeur":"CONTROLE_NON_EFFECTUE","impact":0.4,"source":"REGLE"},{"feature":"consentement_ia","libelle":"Consentement IA non confirmé","valeur":false,"impact":null,"source":"REGLE"}]},"dpi_statut":"ACCES_REFUSE","encounter_id":null,"demonstration":false,"ins":"INS-MA-2026-77120345","inpe_praticien":"045129800","montant_total_facture":150.0,"base_tnr":150.0},"montant":"150","cree_le":"2026-12-09T23:50:16.536144+00:00","decide_le":null,"decide_par":null,"justification":null}]
```

##### Reprise ciblée des décisions

**1. Phase 4 préparation · GET /oauth2/authorize · HTTP 302**

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/oauth2/authorize?response_type=code&client_id=g1-portal&scope=openid&redirect_uri=http%3A%2F%2Flocalhost%3A5174%2Fauth%2Fcallback&state=[masqué]&code_challenge=[masqué]&code_challenge_method=S256"
request = "GET"
header = "Accept: text/html"
```

```http
HTTP/1.1 302 Found
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 19
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Set-Cookie: SESSION=[masqué]; Path=/; HttpOnly; SameSite=Lax
Location: http://localhost:8080/login
Content-Length: 0
Date: Wed, 09 Dec 2026 23:51:34 GMT
X-Correlation-ID: fc314031-631a-4769-827d-70f0e9a7d01b
Referrer-Policy: same-origin
```

**2. Phase 4 préparation · GET /login · HTTP 200**

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/login"
request = "GET"
header = "Accept: text/html"
header = "Cookie: [session du parcours]"
```

```http
HTTP/1.1 200 OK
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 18
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: text/html;charset=UTF-8
Content-Length: 1726
Date: Wed, 09 Dec 2026 23:51:34 GMT
X-Correlation-ID: 01cb5350-8b68-46c1-a10b-b5fbda57d62c
Referrer-Policy: same-origin

<!doctype html>
<html lang="fr">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <title>Connexion · Smart Health</title>
  <style>
    body { font-family: system-ui, sans-serif; max-width: 26rem; margin: 3rem auto; padding: 0 1rem; }
    label { display: block; margin-top: .75rem; }
    input { width: 100%; padding: .5rem; box-sizing: border-box; }
    button { margin-top: 1rem; padding: .5rem 1rem; }
    button.link { background: none; border: none; color: #0645ad; padding: 0; cursor: pointer; }
    details { margin-top: 2rem; }
    .error { color: #b00020; } .info { color: #1b5e20; }
  </style>
</head>
<body>
<h1>Connexion</h1>
<form method="post" action="login/otp/send">
  <label for="cin">Numéro de CIN</label>
  <input id="cin" name="cin" type="text" required autofocus autocomplete="username"
         placeholder="AB123456" maxlength="16" />
  <input name="_csrf" type="hidden" value="[masqué]" />
  <button type="submit">Recevoir un code par e-mail</button>
</form>
<details>
  <summary>Administrateur</summary>
  <form method="post" action="login">
    <label for="username">E-mail</label>
    <input id="username" name="username" type="email" required autocomplete="email" />
    <label for="password">Mot de passe</label>
    <input id="password" name="password" type="password" required autocomplete="current-password" />
    <input name="_csrf" type="hidden" value="[masqué]" />
    <button type="submit">Se connecter</button>
  </form>
</details>

</body>
</html>
```

**3. Phase 4 préparation · POST /login/otp/send · HTTP 302**

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/login/otp/send"
request = "POST"
header = "Accept: text/html"
header = "Cookie: [session du parcours]"
header = "Content-Type: application/x-www-form-urlencoded"
data-binary = "cin=QA260001&_csrf=[masqué]"
```

```http
HTTP/1.1 302 Found
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 17
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Location: http://localhost:8080/login/otp
Content-Language: en-US
Content-Length: 0
Date: Wed, 09 Dec 2026 23:51:34 GMT
X-Correlation-ID: e100d3eb-10d3-4c48-b263-8ff0da892b71
Referrer-Policy: same-origin
```

**4. Phase 4 préparation · GET /login/otp · HTTP 200**

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/login/otp"
request = "GET"
header = "Accept: text/html"
header = "Cookie: [session du parcours]"
```

```http
HTTP/1.1 200 OK
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 16
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: text/html;charset=UTF-8
Content-Length: 1630
Date: Wed, 09 Dec 2026 23:51:34 GMT
X-Correlation-ID: a07ff9e9-8530-4c08-85cc-1f786b82b648
Referrer-Policy: same-origin

<!doctype html>
<html lang="fr">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <title>Code de connexion · Smart Health</title>
  <style>
    body { font-family: system-ui, sans-serif; max-width: 26rem; margin: 3rem auto; padding: 0 1rem; }
    label { display: block; margin-top: .75rem; }
    input { width: 100%; padding: .5rem; box-sizing: border-box; }
    button { margin-top: 1rem; padding: .5rem 1rem; }
    button.link { background: none; border: none; color: #0645ad; padding: 0; cursor: pointer; }
    details { margin-top: 2rem; }
    .error { color: #b00020; } .info { color: #1b5e20; }
  </style>
</head>
<body>
<p class="info">Si un compte correspond au CIN QA260001, un code a été envoyé à son adresse e-mail.</p><h1>Code de connexion</h1>
<form method="post" action="otp">
  <label for="code">Code reçu par e-mail</label>
  <input id="code" name="code" type="text" inputmode="numeric" pattern="[0-9]*" required autofocus
         autocomplete="one-time-code" maxlength="10" />
  <input name="_csrf" type="hidden" value="[masqué]" />
  <button type="submit">Se connecter</button>
</form>
<form method="post" action="otp/send">
  <input name="cin" type="hidden" value="QA260001" />
  <input name="_csrf" type="hidden" value="[masqué]" />
  <button type="submit" class="link">Renvoyer un code</button>
</form>
<p><a href="../login">Changer de CIN</a></p>

</body>
</html>
```

**5. Phase 4 préparation · POST /login/otp · HTTP 302**

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/login/otp"
request = "POST"
header = "Accept: text/html"
header = "Cookie: [session du parcours]"
header = "Content-Type: application/x-www-form-urlencoded"
data-binary = "code=[journal dev]&cin=QA260001&_csrf=[masqué]"
```

```http
HTTP/1.1 302 Found
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 15
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Set-Cookie: SESSION=[masqué]; Path=/; HttpOnly; SameSite=Lax
Location: http://localhost:8080/oauth2/authorize?response_type=code&client_id=g1-portal&scope=openid&redirect_uri=http%3A%2F%2Flocalhost%3A5174%2Fauth%2Fcallback&state=[masqué]&code_challenge=[masqué]&code_challenge_method=S256&continue
Content-Length: 0
Date: Wed, 09 Dec 2026 23:51:34 GMT
X-Correlation-ID: cb3698b1-ba68-480f-bc7a-2177bcdaad6a
Referrer-Policy: same-origin
```

**6. Phase 4 préparation · GET /oauth2/authorize · HTTP 302**

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/oauth2/authorize?response_type=code&client_id=g1-portal&scope=openid&redirect_uri=http%3A%2F%2Flocalhost%3A5174%2Fauth%2Fcallback&state=[masqué]&code_challenge=[masqué]&code_challenge_method=S256&continue"
request = "GET"
header = "Accept: text/html"
header = "Cookie: [session du parcours]"
```

```http
HTTP/1.1 302 Found
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 19
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Location: http://localhost:5174/auth/callback?code=[masqué]&state=[masqué]
Content-Length: 0
Date: Wed, 09 Dec 2026 23:51:35 GMT
X-Correlation-ID: 8e2a630c-85e5-4e04-8f33-41d4708535ff
Referrer-Policy: same-origin
```

**7. Phase 4 préparation · POST /oauth2/token · HTTP 200**

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/oauth2/token"
request = "POST"
header = "Accept: application/json"
header = "Content-Type: application/x-www-form-urlencoded"
data-binary = "grant_type=authorization_code&client_id=g1-portal&code=[masqué]&redirect_uri=http://localhost:5174/auth/callback&code_verifier=[masqué]"
```

```http
HTTP/1.1 200 OK
transfer-encoding: chunked
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 9
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 10
X-RateLimit-Replenish-Rate: 1
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: application/json;charset=UTF-8
Date: Wed, 09 Dec 2026 23:51:35 GMT
X-Correlation-ID: c432019f-c515-4ea0-9278-2faa9a8b8b1f
Referrer-Policy: same-origin

{"access_token":"[masqué]","refresh_token":"[masqué]","scope":"openid","id_token":"[masqué]","token_type":"Bearer","expires_in":900}
```

**8. TC-13 · GET /api/v1/fraud/cases · HTTP 200**

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/api/v1/fraud/cases?statut=PENDING_REVIEW&limit=100"
request = "GET"
header = "Accept: application/json"
header = "Authorization: Bearer [jeton AGENT_AMO]"
```

```http
HTTP/1.1 200 OK
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
date: Wed, 09 Dec 2026 23:51:35 GMT
server: uvicorn
content-length: 4531
content-type: application/json
X-Correlation-ID: f0c25701-7dce-4e55-9134-9f98676425aa
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Content-Type-Options: nosniff
X-Frame-Options: DENY
X-XSS-Protection: 0
Referrer-Policy: same-origin

[{"id":"69e3f3d9-b006-4a3a-bac1-a5fbe27e9847","fse_id":"FSE-G1-TC07-20261209","statut":"PENDING_REVIEW","evaluation":{"statut_controle":"ALERTE","motif":"Consultation facturée sans trace correspondante dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":false,"date":false,"actes":true,"validite_inpe":null,"montant":true,"base_tnr":true,"double_facturation":null,"frequence":null},"scoring":{"risk_score":0.7,"fraud_score":0.7,"risk_level":"HIGH","top_reasons":[{"feature":"controle","libelle":"Consultation facturée sans trace correspondante dans le DPI","valeur":"ALERTE","impact":0.51,"source":"REGLE"},{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":1.6666666666666667,"impact":0.0922,"source":"SHAP"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.0205,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0188,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":1.0,"impact":-0.007,"source":"SHAP"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":0.12,"impact":-0.0045,"source":"SHAP"}]},"dpi_statut":"ABSENT","encounter_id":null,"demonstration":false,"ins":"INS-MA-2026-88492014","inpe_praticien":"045129800","montant_total_facture":250.0,"base_tnr":150.0},"montant":"105","cree_le":"2026-12-09T23:41:30.190423+00:00","decide_le":null,"decide_par":null,"justification":null},{"id":"36db96ce-4a58-4185-841d-5517ce79f85b","fse_id":"FSE-G1-TC11-20261209","statut":"PENDING_REVIEW","evaluation":{"statut_controle":"OK","motif":"Consultation correspondante trouvée dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":true,"date":true,"actes":true,"validite_inpe":true,"montant":null,"base_tnr":null,"double_facturation":true,"frequence":true},"scoring":{"risk_score":0.72,"fraud_score":0.72,"risk_level":"HIGH","top_reasons":[{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":1.0,"impact":0.4025,"source":"SHAP"},{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":3.0,"impact":0.2258,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0142,"source":"SHAP"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.0058,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":2.0,"impact":0.0017,"source":"SHAP"}]},"dpi_statut":"VERIFIE","encounter_id":"ENC-G1-TC11-20261209","demonstration":false,"ins":"INS-MA-2026-88492014","inpe_praticien":"045129800","montant_total_facture":450.0,"base_tnr":150.0},"montant":"105","cree_le":"2026-12-09T23:50:16.426305+00:00","decide_le":null,"decide_par":null,"justification":null},{"id":"45ed89e4-988d-41fe-b106-ab1cf23d540c","fse_id":"FSE-G1-TC12-20261209","statut":"PENDING_REVIEW","evaluation":{"statut_controle":"CONTROLE_NON_EFFECTUE","motif":"Accès refusé par le patient. Contrôle clinique non effectué.","controles":{"consentement_dpi":false,"aiTrainingAllowed":false,"patient":null,"praticien":null,"date":null,"actes":null,"validite_inpe":true,"montant":null,"base_tnr":null,"double_facturation":null,"frequence":null},"scoring":{"risk_score":0.4,"fraud_score":0.4,"risk_level":"MEDIUM","top_reasons":[{"feature":"controle","libelle":"Accès refusé par le patient. Contrôle clinique non effectué.","valeur":"CONTROLE_NON_EFFECTUE","impact":0.4,"source":"REGLE"},{"feature":"consentement_ia","libelle":"Consentement IA non confirmé","valeur":false,"impact":null,"source":"REGLE"}]},"dpi_statut":"ACCES_REFUSE","encounter_id":null,"demonstration":false,"ins":"INS-MA-2026-77120345","inpe_praticien":"045129800","montant_total_facture":150.0,"base_tnr":150.0},"montant":"150","cree_le":"2026-12-09T23:50:16.536144+00:00","decide_le":null,"decide_par":null,"justification":null}]
```

**9. TC-13 · POST /api/v1/fraud/cases/36db96ce-4a58-4185-841d-5517ce79f85b/decision · HTTP 200**

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/api/v1/fraud/cases/36db96ce-4a58-4185-841d-5517ce79f85b/decision"
request = "POST"
header = "Accept: application/json"
header = "Authorization: Bearer [jeton AGENT_AMO]"
header = "Content-Type: application/json"
data-binary = "{\"decision\":\"APPROVED\",\"justification\":\"Validation manuelle de la FSE synthetique TC-11.\"}"
```

```http
HTTP/1.1 200 OK
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
date: Wed, 09 Dec 2026 23:51:52 GMT
server: uvicorn
content-length: 1698
content-type: application/json
X-Correlation-ID: b4741043-b65d-4c7f-a123-03c76eb31c81
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Content-Type-Options: nosniff
X-Frame-Options: DENY
X-XSS-Protection: 0
Referrer-Policy: same-origin

{"id":"36db96ce-4a58-4185-841d-5517ce79f85b","fse_id":"FSE-G1-TC11-20261209","statut":"APPROVED","evaluation":{"statut_controle":"OK","motif":"Consultation correspondante trouvée dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":true,"date":true,"actes":true,"validite_inpe":true,"montant":null,"base_tnr":null,"double_facturation":true,"frequence":true},"scoring":{"risk_score":0.72,"fraud_score":0.72,"risk_level":"HIGH","top_reasons":[{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":1.0,"impact":0.4025,"source":"SHAP"},{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":3.0,"impact":0.2258,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0142,"source":"SHAP"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.0058,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":2.0,"impact":0.0017,"source":"SHAP"}]},"dpi_statut":"VERIFIE","encounter_id":"ENC-G1-TC11-20261209","demonstration":false,"ins":"INS-MA-2026-88492014","inpe_praticien":"045129800","montant_total_facture":450.0,"base_tnr":150.0},"montant":"105","cree_le":"2026-12-09T23:50:16.426305+00:00","decide_le":"2026-12-09T23:51:53.070386+00:00","decide_par":"2","justification":"Validation manuelle de la FSE synthetique TC-11."}
```

**10. TC-13 · POST /api/v1/fraud/cases/45ed89e4-988d-41fe-b106-ab1cf23d540c/decision · HTTP 200**

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/api/v1/fraud/cases/45ed89e4-988d-41fe-b106-ab1cf23d540c/decision"
request = "POST"
header = "Accept: application/json"
header = "Authorization: Bearer [jeton AGENT_AMO]"
header = "Content-Type: application/json"
data-binary = "{\"decision\":\"REJECTED\",\"justification\":\"Motif de rejet de la FSE synthetique TC-12.\"}"
```

```http
HTTP/1.1 200 OK
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
date: Wed, 09 Dec 2026 23:51:52 GMT
server: uvicorn
content-length: 1174
content-type: application/json
X-Correlation-ID: f66a0a5b-4a9e-43f2-9bf4-420570e0d5f2
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Content-Type-Options: nosniff
X-Frame-Options: DENY
X-XSS-Protection: 0
Referrer-Policy: same-origin

{"id":"45ed89e4-988d-41fe-b106-ab1cf23d540c","fse_id":"FSE-G1-TC12-20261209","statut":"REJECTED","evaluation":{"statut_controle":"CONTROLE_NON_EFFECTUE","motif":"Accès refusé par le patient. Contrôle clinique non effectué.","controles":{"consentement_dpi":false,"aiTrainingAllowed":false,"patient":null,"praticien":null,"date":null,"actes":null,"validite_inpe":true,"montant":null,"base_tnr":null,"double_facturation":null,"frequence":null},"scoring":{"risk_score":0.4,"fraud_score":0.4,"risk_level":"MEDIUM","top_reasons":[{"feature":"controle","libelle":"Accès refusé par le patient. Contrôle clinique non effectué.","valeur":"CONTROLE_NON_EFFECTUE","impact":0.4,"source":"REGLE"},{"feature":"consentement_ia","libelle":"Consentement IA non confirmé","valeur":false,"impact":null,"source":"REGLE"}]},"dpi_statut":"ACCES_REFUSE","encounter_id":null,"demonstration":false,"ins":"INS-MA-2026-77120345","inpe_praticien":"045129800","montant_total_facture":150.0,"base_tnr":150.0},"montant":"150","cree_le":"2026-12-09T23:50:16.536144+00:00","decide_le":"2026-12-09T23:51:53.140310+00:00","decide_par":"2","justification":"Motif de rejet de la FSE synthetique TC-12."}
```

#### Réponses des fixtures G4, G5 et INPE

`docker logs g1-phase4-fixtures` restitue les lignes d’accès et les en-têtes et données émis par les fixtures. Le refus TC-12 n’a généré aucun appel G4 portant sur son INS.

```text
{"method": "GET", "path": "/fhir/v1/exchange/consent/INS-MA-2026-88492014", "status": 200, "headers": ["HTTP/1.0 200 OK", "Server: BaseHTTP/0.6 Python/3.12.16", "Date: Wed, 09 Dec 2026 23:50:16 GMT", "Content-Type: application/json", "Content-Length: 51"], "body": {"fraudAuditAllowed": true, "aiTrainingAllowed": true}}
{"method": "GET", "path": "/fhir/Encounter?patient=INS-MA-2026-88492014", "status": 200, "headers": ["HTTP/1.0 200 OK", "Server: BaseHTTP/0.6 Python/3.12.16", "Date: Wed, 09 Dec 2026 23:50:16 GMT", "Content-Type: application/json", "Content-Length: 640"], "body": {"resourceType": "Bundle", "type": "searchset", "total": 2, "entry": [{"resource": {"resourceType": "Encounter", "id": "ENC-G1-TC10-20261209", "status": "finished", "subject": {"reference": "Patient/INS-MA-2026-88492014"}, "period": {"start": "2026-12-07T09:00:00Z"}, "participant": [{"individual": {"identifier": {"value": "045129800"}}}], "actes_ngap_realises": ["CS-150"]}}, {"resource": {"resourceType": "Encounter", "id": "ENC-G1-TC11-20261209", "status": "finished", "subject": {"reference": "Patient/INS-MA-2026-88492014"}, "period": {"start": "2026-12-08T09:00:00Z"}, "participant": [{"individual": {"identifier": {"value": "045129800"}}}], "actes_ngap_realises": ["CS-150"]}}]}}
{"method": "GET", "path": "/validites/045129800", "status": 200, "headers": ["HTTP/1.0 200 OK", "Server: BaseHTTP/0.6 Python/3.12.16", "Date: Wed, 09 Dec 2026 23:50:16 GMT", "Content-Type: application/json", "Content-Length: 54"], "body": {"valid_from": "2026-01-01", "valid_until": "2026-12-31"}}
{"method": "GET", "path": "/fhir/v1/exchange/consent/INS-MA-2026-88492014", "status": 200, "headers": ["HTTP/1.0 200 OK", "Server: BaseHTTP/0.6 Python/3.12.16", "Date: Wed, 09 Dec 2026 23:50:16 GMT", "Content-Type: application/json", "Content-Length: 51"], "body": {"fraudAuditAllowed": true, "aiTrainingAllowed": true}}
{"method": "GET", "path": "/fhir/Encounter?patient=INS-MA-2026-88492014", "status": 200, "headers": ["HTTP/1.0 200 OK", "Server: BaseHTTP/0.6 Python/3.12.16", "Date: Wed, 09 Dec 2026 23:50:16 GMT", "Content-Type: application/json", "Content-Length: 640"], "body": {"resourceType": "Bundle", "type": "searchset", "total": 2, "entry": [{"resource": {"resourceType": "Encounter", "id": "ENC-G1-TC10-20261209", "status": "finished", "subject": {"reference": "Patient/INS-MA-2026-88492014"}, "period": {"start": "2026-12-07T09:00:00Z"}, "participant": [{"individual": {"identifier": {"value": "045129800"}}}], "actes_ngap_realises": ["CS-150"]}}, {"resource": {"resourceType": "Encounter", "id": "ENC-G1-TC11-20261209", "status": "finished", "subject": {"reference": "Patient/INS-MA-2026-88492014"}, "period": {"start": "2026-12-08T09:00:00Z"}, "participant": [{"individual": {"identifier": {"value": "045129800"}}}], "actes_ngap_realises": ["CS-150"]}}]}}
{"method": "GET", "path": "/validites/045129800", "status": 200, "headers": ["HTTP/1.0 200 OK", "Server: BaseHTTP/0.6 Python/3.12.16", "Date: Wed, 09 Dec 2026 23:50:16 GMT", "Content-Type: application/json", "Content-Length: 54"], "body": {"valid_from": "2026-01-01", "valid_until": "2026-12-31"}}
{"method": "GET", "path": "/fhir/v1/exchange/consent/INS-MA-2026-77120345", "status": 200, "headers": ["HTTP/1.0 200 OK", "Server: BaseHTTP/0.6 Python/3.12.16", "Date: Wed, 09 Dec 2026 23:50:16 GMT", "Content-Type: application/json", "Content-Length: 53"], "body": {"fraudAuditAllowed": false, "aiTrainingAllowed": false}}
{"method": "GET", "path": "/validites/045129800", "status": 200, "headers": ["HTTP/1.0 200 OK", "Server: BaseHTTP/0.6 Python/3.12.16", "Date: Wed, 09 Dec 2026 23:50:16 GMT", "Content-Type: application/json", "Content-Length: 54"], "body": {"valid_from": "2026-01-01", "valid_until": "2026-12-31"}}
172.18.0.5 - - [09/Dec/2026 23:50:16] "GET /fhir/v1/exchange/consent/INS-MA-2026-88492014 HTTP/1.1" 200 -
172.18.0.5 - - [09/Dec/2026 23:50:16] "GET /fhir/Encounter?patient=INS-MA-2026-88492014 HTTP/1.1" 200 -
172.18.0.5 - - [09/Dec/2026 23:50:16] "GET /validites/045129800 HTTP/1.1" 200 -
172.18.0.5 - - [09/Dec/2026 23:50:16] "GET /fhir/v1/exchange/consent/INS-MA-2026-88492014 HTTP/1.1" 200 -
172.18.0.5 - - [09/Dec/2026 23:50:16] "GET /fhir/Encounter?patient=INS-MA-2026-88492014 HTTP/1.1" 200 -
172.18.0.5 - - [09/Dec/2026 23:50:16] "GET /validites/045129800 HTTP/1.1" 200 -
172.18.0.5 - - [09/Dec/2026 23:50:16] "GET /fhir/v1/exchange/consent/INS-MA-2026-77120345 HTTP/1.1" 200 -
172.18.0.5 - - [09/Dec/2026 23:50:16] "GET /validites/045129800 HTTP/1.1" 200 -
```

## Phase 5 — Intégration partenaires G2 et G4

| Cas | Commande / point d’accès | Entrée | Résultat attendu | Résultat réel | Statut | Cause racine si échec |
| --- | --- | --- | --- | --- | --- | --- |
| TC-14 — Portail citoyen public G2 | `GET /api/v1/citizen/pharmacies` et `GET /api/v1/citizen/alerts` via `:8080` | Aucun JWT | HTTP `200` sur les deux routes et en-têtes de quota Redis. | Après enregistrement Eureka, deux `200`, réponses `[]`, quotas restants `19` et `18`, coût `1`, capacité `20`, réapprovisionnement `10`. | `PASS` | — |
| TC-15 — Protection du canal SMS G2 | `POST /api/v1/citizen/channels/sms` via `:8080` | Aucun JWT, corps `{}` | HTTP `401`. | `401 Unauthorized` et `WWW-Authenticate: Bearer`. | `PASS` | — |
| TC-16 — Dispensation G2 vers G1 | `/api/v1/sentinel/dispensation/**`, FHIR via DPI synthétique, outbox et Kafka | `PHARMACIEN` de test, `ORD-2026-00318`, droits CNOPS ouverts | Contrôle INS et AMO, ordonnance, dispensation, FSE et audit de fraude corrélés. | `200` pour l’identification, l’ordonnance, la confirmation et le suivi. DPI `ENREGISTREE`, facturation `A_REPRENDRE`. Zéro FSE, ligne d’outbox ou dossier de fraude corrélés. Offset `6` inchangé. | `FAIL (Backlog d’intégration)` | Rupture après le DPI. En mode réel, G1 attend un adaptateur d’ordonnance absent de l’implémentation inspectée. |

### Commandes approuvées pour la phase 5

#### Préparation locale des partenaires

Démarrer uniquement les backends G2 et leur PostgreSQL. Pour la dispensation locale, le profil dpi-demo fournit l’ordonnance ORD-2026-00318 et l’officine PHARMACIE_RABAT_014. Ce profil sert à tester la chaîne avec un DPI synthétique. Pour tester G4 lui-même, utiliser un endpoint et une ordonnance de test fournis par G4, puis définir PHARMACY_DPI_URL sur le backend correspondant.

Avant de lancer Sentinel, utiliser le flux OIDC de TC-01 pour obtenir un JWT SUPER_ADMIN dans $g1AdminJwt. Créer un compte synthétique, puis utiliser son CIN et l’OTP de développement pour obtenir un JWT PHARMACIEN. Définir $g1PharmJwt et $g1PharmUid à partir de ce JWT. Attendre HTTP 201 pour la création du compte.

```powershell
$g1 = 'http://localhost:8080'
$g1Docker = "$env:LOCALAPPDATA\Programs\DockerDesktop\resources\bin\docker.exe"
$g1Kafka = 'smart-health-nation-microservices-kafka-1'
'{"nom":"TestG1","prenom":"Pharmacien","cin":"QA260016","email":"g1-tc16-pharmacie@example.test"}' | curl.exe -sS -i --max-time 10 -H "Authorization: Bearer $g1AdminJwt" -H 'Content-Type: application/json' --data-binary '@-' "$g1/api/v1/ins/comptes/pharmaciens"
```

L’instance Eureka de chaque backend doit être joignable depuis la passerelle Windows. Démarrer les services sélectionnés sans leurs interfaces. S’assurer que $g1PharmUid provient du compte de test et correspond au claim uid, puis appliquer la surcharge en mémoire.

```powershell
Set-Location 'D:\GI3\Smart-Health-Nation-Microservices'
if (-not $g1PharmUid) { throw 'UID du compte PHARMACIEN synthétique requis' }
$env:PHARMACY_DEMO_PHARMACIST_UID = $g1PharmUid
$env:PHARMACY_DEMO_OFFICE = 'PHARMACIE_RABAT_014'
$env:PHARMACY_TERRITORY_PROVIDER = 'demo'
$env:PHARMACY_DPI_URL = 'http://localhost:8004'
$env:PHARMACY_EUREKA_URL = 'http://service-registry:8761/eureka/'
$env:PHARMACY_EUREKA_INSTANCE_HOSTNAME = '127.0.0.1'
$g1PartnerOverlay = @'
services:
  pharmacy-api:
    environment:
      SPRING_PROFILES_ACTIVE: dpi-demo
  ms-citizen-multilingual:
    environment:
      EUREKA_INSTANCE_HOSTNAME: "127.0.0.1"
'@
& $g1Docker compose -p smart-health-nation-microservices -f docker-compose.yml up -d --wait pharmacy-db
$g1PartnerOverlay | & $g1Docker compose -p smart-health-nation-microservices -f docker-compose.yml -f - up -d --build --no-deps --wait pharmacy-api ms-citizen-multilingual
curl.exe -sS -i --max-time 10 -H 'Accept: application/json' http://localhost:8761/eureka/apps/MS-PHARMACY-SENTINEL
curl.exe -sS -i --max-time 10 -H 'Accept: application/json' http://localhost:8761/eureka/apps/MS-CITIZEN-MULTILINGUAL
```

#### TC-14 et TC-15 — routes publiques et garde SMS

Attendu HTTP 200 et en-têtes X-RateLimit-* pour les deux GET. Vérifier un quota non négatif, puisque -1 correspond au mode de secours sans Redis. Le POST SMS sans JWT doit répondre 401 avec le défi Bearer.

```powershell
curl.exe -sS -i --max-time 10 "$g1/api/v1/citizen/pharmacies"
curl.exe -sS -i --max-time 10 "$g1/api/v1/citizen/alerts"
'{}' | curl.exe -sS -i --max-time 10 -H 'Content-Type: application/json' --data-binary '@-' "$g1/api/v1/citizen/channels/sms"
```

#### TC-16 — identification, ordonnance et confirmation

Utiliser le JWT PHARMACIEN de test. Relever contextId et lineRef dans les réponses. Réutiliser le même dispensationId en cas de rejeu. Attendre l’identité aux droits CNOPS ouverts et la prescription active. Conserver les réponses de confirmation et de lecture de l’statuts DPI et AMO. L’adaptateur de vérification d’ordonnance de la facturation est uniquement simulé dans le code inspecté. En conservant le réglage de liquidation réelle de la phase 3, un refus PHARMACIE_INDISPONIBLE est attendu si aucun adaptateur n’est fourni. Dans ce cas, consigner la rupture observée et classer la chaîne complète en échec.

```powershell
$g1Sentinel = "$g1/api/v1/sentinel/dispensation"
$g1PharmAuth = "Authorization: Bearer $g1PharmJwt"
$g1Office = 'X-Pharmacy-Code: PHARMACIE_RABAT_014'
'{"cnie":"CD789012"}' | curl.exe -sS -i --max-time 10 -H $g1PharmAuth -H $g1Office -H 'Content-Type: application/json' --data-binary '@-' "$g1Sentinel/identification"
curl.exe -sS -i --max-time 10 -H $g1PharmAuth -H $g1Office "$g1Sentinel/$g1ContextId/prescription?reference=ORD-2026-00318"

$g1DispensationId = [guid]::NewGuid()
$g1Confirm = [ordered]@{
    dispensationId = $g1DispensationId
    contextId = $g1ContextId
    prescriptionRef = 'ORD-2026-00318'
    lines = @(@{lineRef=$g1LineRef;quantity=1})
} | ConvertTo-Json -Depth 4 -Compress
$g1OffsetsBefore = & $g1Docker exec $g1Kafka /opt/kafka/bin/kafka-get-offsets.sh --bootstrap-server kafka:9092 --topic fse.validee --time -1
$g1OffsetsBefore
$g1Confirm | curl.exe -sS -i --max-time 15 -H $g1PharmAuth -H $g1Office -H 'Content-Type: application/json' --data-binary '@-' "$g1Sentinel/confirm"
curl.exe -sS -i --max-time 10 -H $g1PharmAuth -H $g1Office "$g1Sentinel/$g1DispensationId"
$g1OffsetsAfter = & $g1Docker exec $g1Kafka /opt/kafka/bin/kafka-get-offsets.sh --bootstrap-server kafka:9092 --topic fse.validee --time -1
$g1OffsetsAfter
```

Si la FSE est créée, lire la nouvelle plage de fse.validee comme en TC-09 et corréler le message à la dispensation. Rechercher ensuite son fse_id dans le dossier de fraude ou dans le journal du worker. L’absence locale des sujets partenaires recensés avant la phase 3 demeure un écart du contrat partagé. Ce parcours Sentinel vérifie l’intégration REST utilisée dans le code actuel.


### Exécution de la phase 5

Les backends citoyens et Sentinel ont démarré seuls. La dispensation a utilisé le profil `dpi-demo` du backend Sentinel. Le parcours FHIR ci-dessous concerne un DPI synthétique. Le backend clinique G4 du cluster était hors du périmètre de ce test local.

Les premiers GET publics ont répondu `503` avec des quotas Redis valides. Après confirmation de l’instance citoyenne `UP` dans Eureka, le rejeu a répondu `200` avec les mêmes quatre en-têtes de quota. Le garde SMS est resté à `401`.

Le compte `QA260016` a été créé via l’API locale, sa session est `PHARMACIEN`, UID `6`, INPE de test `INPE000000006`. L’identification a d’abord renvoyé `403` pour l’officine. La valeur d’UID était présente dans l’environnement, mais le profil n’a pas fourni le rattachement attendu. Le rattachement explicite par `SPRING_APPLICATION_JSON` a rendu l’officine accessible sans modification applicative.

#### Réponses publiques et garde SMS

##### TC-14 initial, pharmacies

```powershell
curl.exe -sS -i --max-time 10 http://localhost:8080/api/v1/citizen/pharmacies
```

```http
HTTP/1.1 503 Service Unavailable
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 19
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
Content-Type: application/json
Content-Length: 294
X-Correlation-ID: e7f25d75-ddeb-4e65-8493-79f9bbcfcd4b
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Content-Type-Options: nosniff
X-Frame-Options: DENY
X-XSS-Protection: 0
Referrer-Policy: same-origin

{"status":503,"error":"Service Unavailable","code":"SERVICE_UNAVAILABLE","message":"Service temporairement indisponible. Réessayez plus tard.","path":"/api/v1/citizen/pharmacies","timestamp":"2026-12-09T23:58:34.233615100Z","correlation_id":"e7f25d75-ddeb-4e65-8493-79f9bbcfcd4b","details":[]}
```

##### TC-14 initial, alertes

```powershell
curl.exe -sS -i --max-time 10 http://localhost:8080/api/v1/citizen/alerts
```

```http
HTTP/1.1 503 Service Unavailable
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 19
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
Content-Type: application/json
Content-Length: 287
X-Correlation-ID: d18f7dc5-cec2-4f5c-a107-1c6b6b4c65ce
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Content-Type-Options: nosniff
X-Frame-Options: DENY
X-XSS-Protection: 0
Referrer-Policy: same-origin

{"status":503,"error":"Service Unavailable","code":"SERVICE_UNAVAILABLE","message":"Service temporairement indisponible. Réessayez plus tard.","path":"/api/v1/citizen/alerts","timestamp":"2026-12-09T23:58:34.887437Z","correlation_id":"d18f7dc5-cec2-4f5c-a107-1c6b6b4c65ce","details":[]}
```

##### Vérification directe du backend citoyen

```powershell
curl.exe -sS -i --max-time 10 http://localhost:8005/api/v1/citizen/pharmacies
```

```http
HTTP/1.1 200 OK
date: Wed, 09 Dec 2026 23:58:55 GMT
server: uvicorn
content-length: 2
content-type: application/json
vary: Origin
x-request-id: cef6bc8e-2c09-434e-9139-8fe43cefc2f2

[]
```

##### Inscription Eureka du backend citoyen

```powershell
curl.exe -sS -i --max-time 10 -H 'Accept: application/json' http://localhost:8761/eureka/apps/MS-CITIZEN-MULTILINGUAL
```

```http
HTTP/1.1 200 
Content-Type: application/json
Content-Length: 1031
Date: Wed, 09 Dec 2026 23:58:58 GMT

{"application":{"name":"MS-CITIZEN-MULTILINGUAL","instance":[{"instanceId":"ms-citizen-multilingual:127.0.0.1:8005","hostName":"127.0.0.1","app":"MS-CITIZEN-MULTILINGUAL","ipAddr":"127.0.0.1","status":"UP","overriddenStatus":"UNKNOWN","port":{"$":8005,"@enabled":"true"},"securePort":{"$":443,"@enabled":"false"},"countryId":1,"dataCenterInfo":{"@class":"com.netflix.appinfo.InstanceInfo$DefaultDataCenterInfo","name":"MyOwn"},"leaseInfo":{"renewalIntervalInSecs":30,"durationInSecs":90,"registrationTimestamp":1796860686582,"lastRenewalTimestamp":1796860806659,"evictionTimestamp":0,"serviceUpTimestamp":1796860686582},"metadata":{"@class":"java.util.Collections$EmptyMap"},"homePageUrl":"http://127.0.0.1:8005/","statusPageUrl":"http://127.0.0.1:8005/info","healthCheckUrl":"http://127.0.0.1:8005/health","vipAddress":"ms-citizen-multilingual","secureVipAddress":"ms-citizen-multilingual","isCoordinatingDiscoveryServer":"false","lastUpdatedTimestamp":"1796860686582","lastDirtyTimestamp":"1796860686571","actionType":"ADDED"}]}}
```

##### TC-14 rejoué, pharmacies

```powershell
curl.exe -sS -i --max-time 10 http://localhost:8080/api/v1/citizen/pharmacies
```

```http
HTTP/1.1 200 OK
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 19
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
date: Wed, 09 Dec 2026 23:58:58 GMT
server: uvicorn
content-length: 2
content-type: application/json
vary: Origin
x-request-id: e1d174f1-78c3-4044-b58a-05adb05f9374
X-Correlation-ID: 6f3792e6-20f0-4d34-9f34-17c17bc90854
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Content-Type-Options: nosniff
X-Frame-Options: DENY
X-XSS-Protection: 0
Referrer-Policy: same-origin

[]
```

##### TC-14 rejoué, alertes

```powershell
curl.exe -sS -i --max-time 10 http://localhost:8080/api/v1/citizen/alerts
```

```http
HTTP/1.1 200 OK
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 18
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
date: Wed, 09 Dec 2026 23:58:58 GMT
server: uvicorn
content-length: 2
content-type: application/json
vary: Origin
x-request-id: c06190a4-9138-4c7a-86d8-20c385b5428d
X-Correlation-ID: 46ae880c-0ff5-456a-b8f0-30fe8144e4b0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Content-Type-Options: nosniff
X-Frame-Options: DENY
X-XSS-Protection: 0
Referrer-Policy: same-origin

[]
```

##### TC-15 garde SMS

```powershell
'{}' | curl.exe -sS -i --max-time 10 -H 'Content-Type: application/json' --data-binary '@-' http://localhost:8080/api/v1/citizen/channels/sms
```

```http
HTTP/1.1 401 Unauthorized
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
WWW-Authenticate: Bearer
Content-Type: application/json
Content-Length: 271
X-Correlation-ID: 0297a7b6-6c9a-47e4-a055-8b0e4a697e27
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Content-Type-Options: nosniff
X-Frame-Options: DENY
X-XSS-Protection: 0
Referrer-Policy: same-origin

{"status":401,"error":"Unauthorized","code":"UNAUTHENTICATED","message":"Authentification requise (jeton Bearer valide).","path":"/api/v1/citizen/channels/sms","timestamp":"2026-12-09T23:57:44.497033Z","correlation_id":"0297a7b6-6c9a-47e4-a055-8b0e4a697e27","details":[]}
```

#### TC-16 — corrélation de la dispensation

L’INS a été retrouvé avec des droits CNOPS ouverts. L’ordonnance active a fourni une ligne `CIP-3400930123456`. La dispensation `f2616000-2026-4dec-8000-000000000016` a été confirmée et enregistrée dans le DPI synthétique. La ligne de facturation est `A_REPRENDRE`. La facturation réelle nécessite un adaptateur `PrescriptionVerificationPort`. Dans le code inspecté, la seule implémentation est celle du profil simulé. Aucun corps HTTP d’erreur de l’appel interne n’a été capturé lors de ce parcours Sentinel.

Offsets bruts de `fse.validee` avant et après la confirmation :

```text
fse.validee:0:6
fse.validee:0:6
```

Requête de corrélation FSE et outbox, zéro ligne :

```sql
SELECT row_to_json(f) FROM (SELECT fse_id,dispensation_id,statut_fse,statut_liquidation FROM fse_pharmacy WHERE dispensation_id LIKE 'f2616000-2026-4dec-8000-000000000016%') f; SELECT row_to_json(o) FROM (SELECT aggregate_id,event_type,published_at,payload FROM outbox_event WHERE payload->>'dispensation_id' LIKE 'f2616000-2026-4dec-8000-000000000016%') o;
```

Requête de corrélation dans la base de fraude, zéro ligne :

```sql
SELECT fse_id,statut FROM dossier_fraude WHERE fse_id='FSE-f2616000-2026-4dec-8000-000000000016-1';
SELECT fse_id,topic FROM fraude_outbox WHERE fse_id='FSE-f2616000-2026-4dec-8000-000000000016-1';
```

Le premier relevé PostgreSQL Sentinel utilisait un ancien nom de colonne. L’erreur brute est conservée, suivie du relevé corrigé.

```text
ERROR:  column "dpi_publication" does not exist
LINE 1: ..._to_json(d) FROM (SELECT id,actor_uid,office_code,dpi_public...
                                                             ^
```

```json
{"id":"f2616000-2026-4dec-8000-000000000016","actor_uid":"6","office_code":"PHARMACIE_RABAT_014","confirmed_at":"2026-12-10T00:04:02.69098+00:00","request_hash":"6fb36414421bba310d55c133b14007280390481804d345a5641e256285eeed5c","expected_lines":1,"dpi_status":"ENREGISTREE"}
{"transaction_id":"f2616000-2026-4dec-8000-000000000016","line_number":1,"status":"A_REPRENDRE"}
{"dispensation_id":"f2616000-2026-4dec-8000-000000000016","quantity":1,"consumed_at":"2026-12-10T00:04:02.976677+00:00"}
```

#### Traces OIDC et Sentinel

Chaque envoi ci-dessous a utilisé `curl.exe --config -`. Les secrets rejouables sont masqués. Les champs de formulaire sensibles sont présentés sous forme décodée.

##### Création et authentification du pharmacien

**1. GET /oauth2/authorize · HTTP 302**

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/oauth2/authorize?response_type=code&client_id=g1-portal&scope=openid&redirect_uri=http%3A%2F%2Flocalhost%3A5174%2Fauth%2Fcallback&state=[masqué]&code_challenge=[masqué]&code_challenge_method=S256"
request = "GET"
header = "Accept: text/html"
```

```http
HTTP/1.1 302 Found
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 19
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Set-Cookie: SESSION=[masqué]; Path=/; HttpOnly; SameSite=Lax
Location: http://localhost:8080/login
Content-Length: 0
Date: Wed, 09 Dec 2026 23:57:26 GMT
X-Correlation-ID: 9200dc1a-c5cb-4773-9933-52708902b1b3
Referrer-Policy: same-origin
```

**2. GET /login · HTTP 200**

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/login"
request = "GET"
header = "Accept: text/html"
header = "Cookie: [session du parcours]"
```

```http
HTTP/1.1 200 OK
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 18
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: text/html;charset=UTF-8
Content-Length: 1726
Date: Wed, 09 Dec 2026 23:57:26 GMT
X-Correlation-ID: 695d7a56-472a-449e-a282-6adb12074992
Referrer-Policy: same-origin

<!doctype html>
<html lang="fr">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <title>Connexion · Smart Health</title>
  <style>
    body { font-family: system-ui, sans-serif; max-width: 26rem; margin: 3rem auto; padding: 0 1rem; }
    label { display: block; margin-top: .75rem; }
    input { width: 100%; padding: .5rem; box-sizing: border-box; }
    button { margin-top: 1rem; padding: .5rem 1rem; }
    button.link { background: none; border: none; color: #0645ad; padding: 0; cursor: pointer; }
    details { margin-top: 2rem; }
    .error { color: #b00020; } .info { color: #1b5e20; }
  </style>
</head>
<body>
<h1>Connexion</h1>
<form method="post" action="login/otp/send">
  <label for="cin">Numéro de CIN</label>
  <input id="cin" name="cin" type="text" required autofocus autocomplete="username"
         placeholder="AB123456" maxlength="16" />
  <input name="_csrf" type="hidden" value="[masqué]" />
  <button type="submit">Recevoir un code par e-mail</button>
</form>
<details>
  <summary>Administrateur</summary>
  <form method="post" action="login">
    <label for="username">E-mail</label>
    <input id="username" name="username" type="email" required autocomplete="email" />
    <label for="password">Mot de passe</label>
    <input id="password" name="password" type="password" required autocomplete="current-password" />
    <input name="_csrf" type="hidden" value="[masqué]" />
    <button type="submit">Se connecter</button>
  </form>
</details>

</body>
</html>
```

**3. POST /login · HTTP 302**

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/login"
request = "POST"
header = "Accept: text/html"
header = "Cookie: [session du parcours]"
header = "Content-Type: application/x-www-form-urlencoded"
data-binary = "username=superadmin@smart-health.local&password=[configuration dev]&_csrf=[masqué]"
```

```http
HTTP/1.1 302 Found
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 17
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Set-Cookie: SESSION=[masqué]; Path=/; HttpOnly; SameSite=Lax
Location: http://localhost:8080/oauth2/authorize?response_type=code&client_id=g1-portal&scope=openid&redirect_uri=http%3A%2F%2Flocalhost%3A5174%2Fauth%2Fcallback&state=[masqué]&code_challenge=[masqué]&code_challenge_method=S256&continue
Content-Length: 0
Date: Wed, 09 Dec 2026 23:57:26 GMT
X-Correlation-ID: 04d63336-303c-4d4f-95eb-bc9c0ee9095d
Referrer-Policy: same-origin
```

**4. GET /oauth2/authorize · HTTP 302**

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/oauth2/authorize?response_type=code&client_id=g1-portal&scope=openid&redirect_uri=http%3A%2F%2Flocalhost%3A5174%2Fauth%2Fcallback&state=[masqué]&code_challenge=[masqué]&code_challenge_method=S256&continue"
request = "GET"
header = "Accept: text/html"
header = "Cookie: [session du parcours]"
```

```http
HTTP/1.1 302 Found
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 16
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Location: http://localhost:5174/auth/callback?code=[masqué]&state=[masqué]
Content-Length: 0
Date: Wed, 09 Dec 2026 23:57:27 GMT
X-Correlation-ID: 6c737e89-131a-4359-8bf5-d10ebe8530ba
Referrer-Policy: same-origin
```

**5. POST /oauth2/token · HTTP 200**

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/oauth2/token"
request = "POST"
header = "Accept: application/json"
header = "Content-Type: application/x-www-form-urlencoded"
data-binary = "grant_type=authorization_code&client_id=g1-portal&code=[masqué]&redirect_uri=http://localhost:5174/auth/callback&code_verifier=[masqué]"
```

```http
HTTP/1.1 200 OK
transfer-encoding: chunked
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 9
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 10
X-RateLimit-Replenish-Rate: 1
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: application/json;charset=UTF-8
Date: Wed, 09 Dec 2026 23:57:27 GMT
X-Correlation-ID: 1433e2fa-0b0b-408c-ab93-5a0e505f0871
Referrer-Policy: same-origin

{"access_token":"[masqué]","refresh_token":"[masqué]","scope":"openid","id_token":"[masqué]","token_type":"Bearer","expires_in":900}
```

**6. POST /api/v1/ins/comptes/pharmaciens · HTTP 201**

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/api/v1/ins/comptes/pharmaciens"
request = "POST"
header = "Accept: application/json"
header = "Authorization: Bearer [jeton du compte de test]"
header = "Content-Type: application/json"
data-binary = "{\"nom\":\"TestG1\",\"prenom\":\"Pharmacien\",\"cin\":\"QA260016\",\"email\":\"g1-tc16-pharmacie@example.test\"}"
```

```http
HTTP/1.1 201 Created
transfer-encoding: chunked
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 39
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 40
X-RateLimit-Replenish-Rate: 20
Location: http://localhost:8080/api/v1/ins/comptes/pharmaciens/6
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: application/json
Date: Wed, 09 Dec 2026 23:57:27 GMT
X-Correlation-ID: cea1dc50-8548-4ab4-ad1c-3990ffff6ed4
Referrer-Policy: same-origin

{"compte":{"id":6,"nom":"TestG1","prenom":"Pharmacien","cin":"QA260016","email":"g1-tc16-pharmacie@example.test","telephone":null,"roles":["PHARMACIEN"],"statut_compte":"ACTIF","created_at":"2026-12-09T23:57:27.790801900Z","updated_at":"2026-12-09T23:57:27.790801900Z","created_by":"superadmin@smart-health.local","updated_by":"superadmin@smart-health.local"},"inpe":"INPE000000006"}
```

**7. GET /oauth2/authorize · HTTP 302**

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/oauth2/authorize?response_type=code&client_id=g1-portal&scope=openid&redirect_uri=http%3A%2F%2Flocalhost%3A5174%2Fauth%2Fcallback&state=[masqué]&code_challenge=[masqué]&code_challenge_method=S256"
request = "GET"
header = "Accept: text/html"
```

```http
HTTP/1.1 302 Found
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 19
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Set-Cookie: SESSION=[masqué]; Path=/; HttpOnly; SameSite=Lax
Location: http://localhost:8080/login
Content-Length: 0
Date: Wed, 09 Dec 2026 23:57:27 GMT
X-Correlation-ID: 09accffd-7bc7-47bc-a46e-d0e0cfc5283e
Referrer-Policy: same-origin
```

**8. GET /login · HTTP 200**

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/login"
request = "GET"
header = "Accept: text/html"
header = "Cookie: [session du parcours]"
```

```http
HTTP/1.1 200 OK
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 19
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: text/html;charset=UTF-8
Content-Length: 1726
Date: Wed, 09 Dec 2026 23:57:28 GMT
X-Correlation-ID: 3d534ce9-7f09-4765-b6dc-f96d56641363
Referrer-Policy: same-origin

<!doctype html>
<html lang="fr">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <title>Connexion · Smart Health</title>
  <style>
    body { font-family: system-ui, sans-serif; max-width: 26rem; margin: 3rem auto; padding: 0 1rem; }
    label { display: block; margin-top: .75rem; }
    input { width: 100%; padding: .5rem; box-sizing: border-box; }
    button { margin-top: 1rem; padding: .5rem 1rem; }
    button.link { background: none; border: none; color: #0645ad; padding: 0; cursor: pointer; }
    details { margin-top: 2rem; }
    .error { color: #b00020; } .info { color: #1b5e20; }
  </style>
</head>
<body>
<h1>Connexion</h1>
<form method="post" action="login/otp/send">
  <label for="cin">Numéro de CIN</label>
  <input id="cin" name="cin" type="text" required autofocus autocomplete="username"
         placeholder="AB123456" maxlength="16" />
  <input name="_csrf" type="hidden" value="[masqué]" />
  <button type="submit">Recevoir un code par e-mail</button>
</form>
<details>
  <summary>Administrateur</summary>
  <form method="post" action="login">
    <label for="username">E-mail</label>
    <input id="username" name="username" type="email" required autocomplete="email" />
    <label for="password">Mot de passe</label>
    <input id="password" name="password" type="password" required autocomplete="current-password" />
    <input name="_csrf" type="hidden" value="[masqué]" />
    <button type="submit">Se connecter</button>
  </form>
</details>

</body>
</html>
```

**9. POST /login/otp/send · HTTP 302**

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/login/otp/send"
request = "POST"
header = "Accept: text/html"
header = "Cookie: [session du parcours]"
header = "Content-Type: application/x-www-form-urlencoded"
data-binary = "cin=QA260016&_csrf=[masqué]"
```

```http
HTTP/1.1 302 Found
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 18
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Location: http://localhost:8080/login/otp
Content-Language: en-US
Content-Length: 0
Date: Wed, 09 Dec 2026 23:57:28 GMT
X-Correlation-ID: eae8d9c9-f43f-463b-835e-39482dcebcb5
Referrer-Policy: same-origin
```

**10. GET /login/otp · HTTP 200**

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/login/otp"
request = "GET"
header = "Accept: text/html"
header = "Cookie: [session du parcours]"
```

```http
HTTP/1.1 200 OK
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 17
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: text/html;charset=UTF-8
Content-Length: 1630
Date: Wed, 09 Dec 2026 23:57:28 GMT
X-Correlation-ID: 9806cc99-f0f7-4cc7-8caf-77132e5534ab
Referrer-Policy: same-origin

<!doctype html>
<html lang="fr">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <title>Code de connexion · Smart Health</title>
  <style>
    body { font-family: system-ui, sans-serif; max-width: 26rem; margin: 3rem auto; padding: 0 1rem; }
    label { display: block; margin-top: .75rem; }
    input { width: 100%; padding: .5rem; box-sizing: border-box; }
    button { margin-top: 1rem; padding: .5rem 1rem; }
    button.link { background: none; border: none; color: #0645ad; padding: 0; cursor: pointer; }
    details { margin-top: 2rem; }
    .error { color: #b00020; } .info { color: #1b5e20; }
  </style>
</head>
<body>
<p class="info">Si un compte correspond au CIN QA260016, un code a été envoyé à son adresse e-mail.</p><h1>Code de connexion</h1>
<form method="post" action="otp">
  <label for="code">Code reçu par e-mail</label>
  <input id="code" name="code" type="text" inputmode="numeric" pattern="[0-9]*" required autofocus
         autocomplete="one-time-code" maxlength="10" />
  <input name="_csrf" type="hidden" value="[masqué]" />
  <button type="submit">Se connecter</button>
</form>
<form method="post" action="otp/send">
  <input name="cin" type="hidden" value="QA260016" />
  <input name="_csrf" type="hidden" value="[masqué]" />
  <button type="submit" class="link">Renvoyer un code</button>
</form>
<p><a href="../login">Changer de CIN</a></p>

</body>
</html>
```

**11. POST /login/otp · HTTP 302**

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/login/otp"
request = "POST"
header = "Accept: text/html"
header = "Cookie: [session du parcours]"
header = "Content-Type: application/x-www-form-urlencoded"
data-binary = "code=[journal dev]&cin=QA260016&_csrf=[masqué]"
```

```http
HTTP/1.1 302 Found
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 16
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Set-Cookie: SESSION=[masqué]; Path=/; HttpOnly; SameSite=Lax
Location: http://localhost:8080/oauth2/authorize?response_type=code&client_id=g1-portal&scope=openid&redirect_uri=http%3A%2F%2Flocalhost%3A5174%2Fauth%2Fcallback&state=[masqué]&code_challenge=[masqué]&code_challenge_method=S256&continue
Content-Length: 0
Date: Wed, 09 Dec 2026 23:57:28 GMT
X-Correlation-ID: 0a0e6ebf-3075-4b95-9242-e247c4887678
Referrer-Policy: same-origin
```

**12. GET /oauth2/authorize · HTTP 302**

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/oauth2/authorize?response_type=code&client_id=g1-portal&scope=openid&redirect_uri=http%3A%2F%2Flocalhost%3A5174%2Fauth%2Fcallback&state=[masqué]&code_challenge=[masqué]&code_challenge_method=S256&continue"
request = "GET"
header = "Accept: text/html"
header = "Cookie: [session du parcours]"
```

```http
HTTP/1.1 302 Found
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 15
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Location: http://localhost:5174/auth/callback?code=[masqué]&state=[masqué]
Content-Length: 0
Date: Wed, 09 Dec 2026 23:57:29 GMT
X-Correlation-ID: 69aa5baf-1513-461a-ad45-1606938e1a7d
Referrer-Policy: same-origin
```

**13. POST /oauth2/token · HTTP 200**

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/oauth2/token"
request = "POST"
header = "Accept: application/json"
header = "Content-Type: application/x-www-form-urlencoded"
data-binary = "grant_type=authorization_code&client_id=g1-portal&code=[masqué]&redirect_uri=http://localhost:5174/auth/callback&code_verifier=[masqué]"
```

```http
HTTP/1.1 200 OK
transfer-encoding: chunked
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 9
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 10
X-RateLimit-Replenish-Rate: 1
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: application/json;charset=UTF-8
Date: Wed, 09 Dec 2026 23:57:29 GMT
X-Correlation-ID: 82ece2f4-08c3-4f6a-b616-3cfb3c2e0ec1
Referrer-Policy: same-origin

{"access_token":"[masqué]","refresh_token":"[masqué]","scope":"openid","id_token":"[masqué]","token_type":"Bearer","expires_in":900}
```

##### Première tentative d’identification

**1. GET /oauth2/authorize · HTTP 302**

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/oauth2/authorize?response_type=code&client_id=g1-portal&scope=openid&redirect_uri=http%3A%2F%2Flocalhost%3A5174%2Fauth%2Fcallback&state=[masqué]&code_challenge=[masqué]&code_challenge_method=S256"
request = "GET"
header = "Accept: text/html"
```

```http
HTTP/1.1 302 Found
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 19
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Set-Cookie: SESSION=[masqué]; Path=/; HttpOnly; SameSite=Lax
Location: http://localhost:8080/login
Content-Length: 0
Date: Thu, 10 Dec 2026 00:02:12 GMT
X-Correlation-ID: 05b145cd-dde7-4794-9b49-9f90e3247087
Referrer-Policy: same-origin
```

**2. GET /login · HTTP 200**

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/login"
request = "GET"
header = "Accept: text/html"
header = "Cookie: [session du parcours]"
```

```http
HTTP/1.1 200 OK
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 18
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: text/html;charset=UTF-8
Content-Length: 1726
Date: Thu, 10 Dec 2026 00:02:12 GMT
X-Correlation-ID: 0ac7afda-c588-482b-aed2-1e165f1592b0
Referrer-Policy: same-origin

<!doctype html>
<html lang="fr">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <title>Connexion · Smart Health</title>
  <style>
    body { font-family: system-ui, sans-serif; max-width: 26rem; margin: 3rem auto; padding: 0 1rem; }
    label { display: block; margin-top: .75rem; }
    input { width: 100%; padding: .5rem; box-sizing: border-box; }
    button { margin-top: 1rem; padding: .5rem 1rem; }
    button.link { background: none; border: none; color: #0645ad; padding: 0; cursor: pointer; }
    details { margin-top: 2rem; }
    .error { color: #b00020; } .info { color: #1b5e20; }
  </style>
</head>
<body>
<h1>Connexion</h1>
<form method="post" action="login/otp/send">
  <label for="cin">Numéro de CIN</label>
  <input id="cin" name="cin" type="text" required autofocus autocomplete="username"
         placeholder="AB123456" maxlength="16" />
  <input name="_csrf" type="hidden" value="[masqué]" />
  <button type="submit">Recevoir un code par e-mail</button>
</form>
<details>
  <summary>Administrateur</summary>
  <form method="post" action="login">
    <label for="username">E-mail</label>
    <input id="username" name="username" type="email" required autocomplete="email" />
    <label for="password">Mot de passe</label>
    <input id="password" name="password" type="password" required autocomplete="current-password" />
    <input name="_csrf" type="hidden" value="[masqué]" />
    <button type="submit">Se connecter</button>
  </form>
</details>

</body>
</html>
```

**3. POST /login/otp/send · HTTP 302**

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/login/otp/send"
request = "POST"
header = "Accept: text/html"
header = "Cookie: [session du parcours]"
header = "Content-Type: application/x-www-form-urlencoded"
data-binary = "cin=QA260016&_csrf=[masqué]"
```

```http
HTTP/1.1 302 Found
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 17
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Location: http://localhost:8080/login/otp
Content-Language: en-US
Content-Length: 0
Date: Thu, 10 Dec 2026 00:02:13 GMT
X-Correlation-ID: d5e8eb50-d952-470a-a8c4-12efd8366cb0
Referrer-Policy: same-origin
```

**4. GET /login/otp · HTTP 200**

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/login/otp"
request = "GET"
header = "Accept: text/html"
header = "Cookie: [session du parcours]"
```

```http
HTTP/1.1 200 OK
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 19
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: text/html;charset=UTF-8
Content-Length: 1630
Date: Thu, 10 Dec 2026 00:02:13 GMT
X-Correlation-ID: dc120887-b86f-4c6a-8603-3b90da57f799
Referrer-Policy: same-origin

<!doctype html>
<html lang="fr">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <title>Code de connexion · Smart Health</title>
  <style>
    body { font-family: system-ui, sans-serif; max-width: 26rem; margin: 3rem auto; padding: 0 1rem; }
    label { display: block; margin-top: .75rem; }
    input { width: 100%; padding: .5rem; box-sizing: border-box; }
    button { margin-top: 1rem; padding: .5rem 1rem; }
    button.link { background: none; border: none; color: #0645ad; padding: 0; cursor: pointer; }
    details { margin-top: 2rem; }
    .error { color: #b00020; } .info { color: #1b5e20; }
  </style>
</head>
<body>
<p class="info">Si un compte correspond au CIN QA260016, un code a été envoyé à son adresse e-mail.</p><h1>Code de connexion</h1>
<form method="post" action="otp">
  <label for="code">Code reçu par e-mail</label>
  <input id="code" name="code" type="text" inputmode="numeric" pattern="[0-9]*" required autofocus
         autocomplete="one-time-code" maxlength="10" />
  <input name="_csrf" type="hidden" value="[masqué]" />
  <button type="submit">Se connecter</button>
</form>
<form method="post" action="otp/send">
  <input name="cin" type="hidden" value="QA260016" />
  <input name="_csrf" type="hidden" value="[masqué]" />
  <button type="submit" class="link">Renvoyer un code</button>
</form>
<p><a href="../login">Changer de CIN</a></p>

</body>
</html>
```

**5. POST /login/otp · HTTP 302**

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/login/otp"
request = "POST"
header = "Accept: text/html"
header = "Cookie: [session du parcours]"
header = "Content-Type: application/x-www-form-urlencoded"
data-binary = "code=[journal dev]&cin=QA260016&_csrf=[masqué]"
```

```http
HTTP/1.1 302 Found
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 18
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Set-Cookie: SESSION=[masqué]; Path=/; HttpOnly; SameSite=Lax
Location: http://localhost:8080/oauth2/authorize?response_type=code&client_id=g1-portal&scope=openid&redirect_uri=http%3A%2F%2Flocalhost%3A5174%2Fauth%2Fcallback&state=[masqué]&code_challenge=[masqué]&code_challenge_method=S256&continue
Content-Length: 0
Date: Thu, 10 Dec 2026 00:02:13 GMT
X-Correlation-ID: 6d84591e-672c-43df-9792-88116f9f0c20
Referrer-Policy: same-origin
```

**6. GET /oauth2/authorize · HTTP 302**

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/oauth2/authorize?response_type=code&client_id=g1-portal&scope=openid&redirect_uri=http%3A%2F%2Flocalhost%3A5174%2Fauth%2Fcallback&state=[masqué]&code_challenge=[masqué]&code_challenge_method=S256&continue"
request = "GET"
header = "Accept: text/html"
header = "Cookie: [session du parcours]"
```

```http
HTTP/1.1 302 Found
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 17
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Location: http://localhost:5174/auth/callback?code=[masqué]&state=[masqué]
Content-Length: 0
Date: Thu, 10 Dec 2026 00:02:13 GMT
X-Correlation-ID: 6abcb6cc-cc67-475e-8742-126b1a05ccb3
Referrer-Policy: same-origin
```

**7. POST /oauth2/token · HTTP 200**

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/oauth2/token"
request = "POST"
header = "Accept: application/json"
header = "Content-Type: application/x-www-form-urlencoded"
data-binary = "grant_type=authorization_code&client_id=g1-portal&code=[masqué]&redirect_uri=http://localhost:5174/auth/callback&code_verifier=[masqué]"
```

```http
HTTP/1.1 200 OK
transfer-encoding: chunked
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 9
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 10
X-RateLimit-Replenish-Rate: 1
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: application/json;charset=UTF-8
Date: Thu, 10 Dec 2026 00:02:13 GMT
X-Correlation-ID: e9caf655-7e31-4a35-bf09-10c65ef2dd00
Referrer-Policy: same-origin

{"access_token":"[masqué]","refresh_token":"[masqué]","scope":"openid","id_token":"[masqué]","token_type":"Bearer","expires_in":899}
```

**8. POST /api/v1/sentinel/dispensation/identification · HTTP 503**

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/api/v1/sentinel/dispensation/identification"
request = "POST"
header = "Accept: application/json"
header = "Authorization: Bearer [jeton du compte de test]"
header = "Content-Type: application/json"
header = "X-Pharmacy-Code: PHARMACIE_RABAT_014"
data-binary = "{\"cnie\":\"CD789012\"}"
```

```http
HTTP/1.1 503 Service Unavailable
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
Content-Type: application/json
Content-Length: 309
X-Correlation-ID: e0fdb416-3370-4a17-89fc-118c73986884
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Content-Type-Options: nosniff
X-Frame-Options: DENY
X-XSS-Protection: 0
Referrer-Policy: same-origin

{"status":503,"error":"Service Unavailable","code":"SERVICE_UNAVAILABLE","message":"Service temporairement indisponible. Réessayez plus tard.","path":"/api/v1/sentinel/dispensation/identification","timestamp":"2026-12-10T00:02:14.161713Z","correlation_id":"e0fdb416-3370-4a17-89fc-118c73986884","details":[]}
```

**9. POST /api/v1/sentinel/dispensation/identification · HTTP 503**

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/api/v1/sentinel/dispensation/identification"
request = "POST"
header = "Accept: application/json"
header = "Authorization: Bearer [jeton du compte de test]"
header = "Content-Type: application/json"
header = "X-Pharmacy-Code: PHARMACIE_RABAT_014"
data-binary = "{\"cnie\":\"CD789012\"}"
```

```http
HTTP/1.1 503 Service Unavailable
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
Content-Type: application/json
Content-Length: 309
X-Correlation-ID: a77e0486-d750-463a-8ddb-b1fccbd2c7d9
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Content-Type-Options: nosniff
X-Frame-Options: DENY
X-XSS-Protection: 0
Referrer-Policy: same-origin

{"status":503,"error":"Service Unavailable","code":"SERVICE_UNAVAILABLE","message":"Service temporairement indisponible. Réessayez plus tard.","path":"/api/v1/sentinel/dispensation/identification","timestamp":"2026-12-10T00:02:19.234261Z","correlation_id":"a77e0486-d750-463a-8ddb-b1fccbd2c7d9","details":[]}
```

**10. POST /api/v1/sentinel/dispensation/identification · HTTP 503**

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/api/v1/sentinel/dispensation/identification"
request = "POST"
header = "Accept: application/json"
header = "Authorization: Bearer [jeton du compte de test]"
header = "Content-Type: application/json"
header = "X-Pharmacy-Code: PHARMACIE_RABAT_014"
data-binary = "{\"cnie\":\"CD789012\"}"
```

```http
HTTP/1.1 503 Service Unavailable
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
Content-Type: application/json
Content-Length: 312
X-Correlation-ID: 81d7285b-0ade-4bb4-a7f4-f0029a29bcff
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Content-Type-Options: nosniff
X-Frame-Options: DENY
X-XSS-Protection: 0
Referrer-Policy: same-origin

{"status":503,"error":"Service Unavailable","code":"SERVICE_UNAVAILABLE","message":"Service temporairement indisponible. Réessayez plus tard.","path":"/api/v1/sentinel/dispensation/identification","timestamp":"2026-12-10T00:02:24.319587300Z","correlation_id":"81d7285b-0ade-4bb4-a7f4-f0029a29bcff","details":[]}
```

**11. POST /api/v1/sentinel/dispensation/identification · HTTP 403**

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/api/v1/sentinel/dispensation/identification"
request = "POST"
header = "Accept: application/json"
header = "Authorization: Bearer [jeton du compte de test]"
header = "Content-Type: application/json"
header = "X-Pharmacy-Code: PHARMACIE_RABAT_014"
data-binary = "{\"cnie\":\"CD789012\"}"
```

```http
HTTP/1.1 403 Forbidden
transfer-encoding: chunked
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: application/problem+json
Date: Thu, 10 Dec 2026 00:02:30 GMT
X-Correlation-ID: ae410ff6-cacf-464a-8fbe-a7fe24140757
Referrer-Policy: same-origin

{"type":"about:blank","title":"Forbidden","status":403,"detail":"Accès à cette officine refusé.","instance":"/api/v1/sentinel/dispensation/identification"}
```

##### Reprise avec rattachement explicite et dispensation

**1. GET /oauth2/authorize · HTTP 302**

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/oauth2/authorize?response_type=code&client_id=g1-portal&scope=openid&redirect_uri=http%3A%2F%2Flocalhost%3A5174%2Fauth%2Fcallback&state=[masqué]&code_challenge=[masqué]&code_challenge_method=S256"
request = "GET"
header = "Accept: text/html"
```

```http
HTTP/1.1 302 Found
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 19
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Set-Cookie: SESSION=[masqué]; Path=/; HttpOnly; SameSite=Lax
Location: http://localhost:8080/login
Content-Length: 0
Date: Thu, 10 Dec 2026 00:03:55 GMT
X-Correlation-ID: 0dae704f-2587-49e1-900a-bbf993c57c4b
Referrer-Policy: same-origin
```

**2. GET /login · HTTP 200**

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/login"
request = "GET"
header = "Accept: text/html"
header = "Cookie: [session du parcours]"
```

```http
HTTP/1.1 200 OK
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 19
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: text/html;charset=UTF-8
Content-Length: 1726
Date: Thu, 10 Dec 2026 00:03:56 GMT
X-Correlation-ID: 830f5273-5def-438b-8c00-eaad142d1e69
Referrer-Policy: same-origin

<!doctype html>
<html lang="fr">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <title>Connexion · Smart Health</title>
  <style>
    body { font-family: system-ui, sans-serif; max-width: 26rem; margin: 3rem auto; padding: 0 1rem; }
    label { display: block; margin-top: .75rem; }
    input { width: 100%; padding: .5rem; box-sizing: border-box; }
    button { margin-top: 1rem; padding: .5rem 1rem; }
    button.link { background: none; border: none; color: #0645ad; padding: 0; cursor: pointer; }
    details { margin-top: 2rem; }
    .error { color: #b00020; } .info { color: #1b5e20; }
  </style>
</head>
<body>
<h1>Connexion</h1>
<form method="post" action="login/otp/send">
  <label for="cin">Numéro de CIN</label>
  <input id="cin" name="cin" type="text" required autofocus autocomplete="username"
         placeholder="AB123456" maxlength="16" />
  <input name="_csrf" type="hidden" value="[masqué]" />
  <button type="submit">Recevoir un code par e-mail</button>
</form>
<details>
  <summary>Administrateur</summary>
  <form method="post" action="login">
    <label for="username">E-mail</label>
    <input id="username" name="username" type="email" required autocomplete="email" />
    <label for="password">Mot de passe</label>
    <input id="password" name="password" type="password" required autocomplete="current-password" />
    <input name="_csrf" type="hidden" value="[masqué]" />
    <button type="submit">Se connecter</button>
  </form>
</details>

</body>
</html>
```

**3. POST /login/otp/send · HTTP 302**

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/login/otp/send"
request = "POST"
header = "Accept: text/html"
header = "Cookie: [session du parcours]"
header = "Content-Type: application/x-www-form-urlencoded"
data-binary = "cin=QA260016&_csrf=[masqué]"
```

```http
HTTP/1.1 302 Found
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 18
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Location: http://localhost:8080/login/otp
Content-Language: en-US
Content-Length: 0
Date: Thu, 10 Dec 2026 00:03:56 GMT
X-Correlation-ID: 6a9972d9-aca6-407b-b0d3-0c493cbbc6e8
Referrer-Policy: same-origin
```

**4. GET /login/otp · HTTP 200**

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/login/otp"
request = "GET"
header = "Accept: text/html"
header = "Cookie: [session du parcours]"
```

```http
HTTP/1.1 200 OK
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 17
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: text/html;charset=UTF-8
Content-Length: 1630
Date: Thu, 10 Dec 2026 00:03:56 GMT
X-Correlation-ID: 2a410471-b338-484b-a35e-319fffdad791
Referrer-Policy: same-origin

<!doctype html>
<html lang="fr">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <title>Code de connexion · Smart Health</title>
  <style>
    body { font-family: system-ui, sans-serif; max-width: 26rem; margin: 3rem auto; padding: 0 1rem; }
    label { display: block; margin-top: .75rem; }
    input { width: 100%; padding: .5rem; box-sizing: border-box; }
    button { margin-top: 1rem; padding: .5rem 1rem; }
    button.link { background: none; border: none; color: #0645ad; padding: 0; cursor: pointer; }
    details { margin-top: 2rem; }
    .error { color: #b00020; } .info { color: #1b5e20; }
  </style>
</head>
<body>
<p class="info">Si un compte correspond au CIN QA260016, un code a été envoyé à son adresse e-mail.</p><h1>Code de connexion</h1>
<form method="post" action="otp">
  <label for="code">Code reçu par e-mail</label>
  <input id="code" name="code" type="text" inputmode="numeric" pattern="[0-9]*" required autofocus
         autocomplete="one-time-code" maxlength="10" />
  <input name="_csrf" type="hidden" value="[masqué]" />
  <button type="submit">Se connecter</button>
</form>
<form method="post" action="otp/send">
  <input name="cin" type="hidden" value="QA260016" />
  <input name="_csrf" type="hidden" value="[masqué]" />
  <button type="submit" class="link">Renvoyer un code</button>
</form>
<p><a href="../login">Changer de CIN</a></p>

</body>
</html>
```

**5. POST /login/otp · HTTP 302**

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/login/otp"
request = "POST"
header = "Accept: text/html"
header = "Cookie: [session du parcours]"
header = "Content-Type: application/x-www-form-urlencoded"
data-binary = "code=[journal dev]&cin=QA260016&_csrf=[masqué]"
```

```http
HTTP/1.1 302 Found
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 16
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Set-Cookie: SESSION=[masqué]; Path=/; HttpOnly; SameSite=Lax
Location: http://localhost:8080/oauth2/authorize?response_type=code&client_id=g1-portal&scope=openid&redirect_uri=http%3A%2F%2Flocalhost%3A5174%2Fauth%2Fcallback&state=[masqué]&code_challenge=[masqué]&code_challenge_method=S256&continue
Content-Length: 0
Date: Thu, 10 Dec 2026 00:03:56 GMT
X-Correlation-ID: 2d5df44f-8664-49ef-b000-7e9ad6282fa7
Referrer-Policy: same-origin
```

**6. GET /oauth2/authorize · HTTP 302**

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/oauth2/authorize?response_type=code&client_id=g1-portal&scope=openid&redirect_uri=http%3A%2F%2Flocalhost%3A5174%2Fauth%2Fcallback&state=[masqué]&code_challenge=[masqué]&code_challenge_method=S256&continue"
request = "GET"
header = "Accept: text/html"
header = "Cookie: [session du parcours]"
```

```http
HTTP/1.1 302 Found
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 19
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Location: http://localhost:5174/auth/callback?code=[masqué]&state=[masqué]
Content-Length: 0
Date: Thu, 10 Dec 2026 00:03:57 GMT
X-Correlation-ID: 9819d6d8-8627-4691-99a1-7fb824e781f8
Referrer-Policy: same-origin
```

**7. POST /oauth2/token · HTTP 200**

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/oauth2/token"
request = "POST"
header = "Accept: application/json"
header = "Content-Type: application/x-www-form-urlencoded"
data-binary = "grant_type=authorization_code&client_id=g1-portal&code=[masqué]&redirect_uri=http://localhost:5174/auth/callback&code_verifier=[masqué]"
```

```http
HTTP/1.1 200 OK
transfer-encoding: chunked
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-RateLimit-Remaining: 9
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 10
X-RateLimit-Replenish-Rate: 1
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: application/json;charset=UTF-8
Date: Thu, 10 Dec 2026 00:03:57 GMT
X-Correlation-ID: cfe92ca0-125f-42fc-a745-23891b46ef4c
Referrer-Policy: same-origin

{"access_token":"[masqué]","refresh_token":"[masqué]","scope":"openid","id_token":"[masqué]","token_type":"Bearer","expires_in":900}
```

**8. GET /api/v1/sentinel/me/pharmacies · HTTP 200**

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/api/v1/sentinel/me/pharmacies"
request = "GET"
header = "Accept: application/json"
header = "Authorization: Bearer [jeton du compte de test]"
```

```http
HTTP/1.1 200 OK
transfer-encoding: chunked
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: application/json
Date: Thu, 10 Dec 2026 00:03:58 GMT
X-Correlation-ID: 6f57ea61-929a-4327-98e8-1a3cfb89d8b1
Referrer-Policy: same-origin

[{"code":"PHARMACIE_RABAT_014","name":"PHARMACIE_RABAT_014"}]
```

**9. POST /api/v1/sentinel/dispensation/identification · HTTP 200**

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/api/v1/sentinel/dispensation/identification"
request = "POST"
header = "Accept: application/json"
header = "Authorization: Bearer [jeton du compte de test]"
header = "Content-Type: application/json"
header = "X-Pharmacy-Code: PHARMACIE_RABAT_014"
data-binary = "{\"cnie\":\"CD789012\"}"
```

```http
HTTP/1.1 200 OK
transfer-encoding: chunked
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: application/json
Date: Thu, 10 Dec 2026 00:03:58 GMT
X-Correlation-ID: 19eb7867-9cca-4615-97d7-cca0b64a414e
Referrer-Policy: same-origin

{"contextId":"97e4fc12-89db-43d0-93e8-008449d9a0ef","organismeAmo":"CNOPS","droitsOuverts":true}
```

**10. GET /api/v1/sentinel/dispensation/97e4fc12-89db-43d0-93e8-008449d9a0ef/prescription · HTTP 200**

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/api/v1/sentinel/dispensation/97e4fc12-89db-43d0-93e8-008449d9a0ef/prescription?reference=ORD-2026-00318"
request = "GET"
header = "Accept: application/json"
header = "Authorization: Bearer [jeton du compte de test]"
header = "X-Pharmacy-Code: PHARMACIE_RABAT_014"
```

```http
HTTP/1.1 200 OK
transfer-encoding: chunked
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: application/json
Date: Thu, 10 Dec 2026 00:03:58 GMT
X-Correlation-ID: abd860f5-26ad-4a40-853d-99205f0159cb
Referrer-Policy: same-origin

{"prescriptionRef":"ORD-2026-00318","lines":[{"lineRef":"ORD-2026-00318","medicationCode":"CIP-3400930123456","name":"Produit de demonstration","dosage":"Posologie de demonstration","prescribedQuantity":2,"unit":"boite"}]}
```

**11. POST /api/v1/sentinel/dispensation/confirm · HTTP 200**

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/api/v1/sentinel/dispensation/confirm"
request = "POST"
header = "Accept: application/json"
header = "Authorization: Bearer [jeton du compte de test]"
header = "Content-Type: application/json"
header = "X-Pharmacy-Code: PHARMACIE_RABAT_014"
data-binary = "{\"dispensationId\":\"f2616000-2026-4dec-8000-000000000016\",\"contextId\":\"97e4fc12-89db-43d0-93e8-008449d9a0ef\",\"prescriptionRef\":\"ORD-2026-00318\",\"lines\":[{\"lineRef\":\"ORD-2026-00318\",\"quantity\":1}]}"
```

```http
HTTP/1.1 200 OK
transfer-encoding: chunked
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: application/json
Date: Thu, 10 Dec 2026 00:04:03 GMT
X-Correlation-ID: 2f149f75-61ba-48c4-a8da-879eabdc4fb7
Referrer-Policy: same-origin

{"dispensationId":"f2616000-2026-4dec-8000-000000000016","dpi":"ENREGISTREE","facturation":"A_REPRENDRE"}
```

**12. GET /api/v1/sentinel/dispensation/f2616000-2026-4dec-8000-000000000016 · HTTP 200**

```text
silent
show-error
include
max-time = 10
url = "http://localhost:8080/api/v1/sentinel/dispensation/f2616000-2026-4dec-8000-000000000016"
request = "GET"
header = "Accept: application/json"
header = "Authorization: Bearer [jeton du compte de test]"
header = "X-Pharmacy-Code: PHARMACIE_RABAT_014"
```

```http
HTTP/1.1 200 OK
transfer-encoding: chunked
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: application/json
Date: Thu, 10 Dec 2026 00:04:03 GMT
X-Correlation-ID: af2894b4-7cb1-4a7b-8a76-e0c691c1a5a8
Referrer-Policy: same-origin

{"dispensationId":"f2616000-2026-4dec-8000-000000000016","dpi":"ENREGISTREE","facturation":"A_REPRENDRE"}
```

## Phase 6 — Parcours navigateur

| Cas | Commande / point d’accès | Entrée | Résultat attendu | Résultat réel | Statut | Cause racine si échec |
| --- | --- | --- | --- | --- | --- | --- |
| TC-17 — Sélecteur d’espaces | Chrome headless, `space-selector-ui` `:5174`, passerelle `:8080`, popup `:5173` | Quatre comptes OIDC de phase 1 | Chaque rôle affiche son espace et ouvre la destination avec un JWT valide. | Quatre connexions OIDC valides. Seule la carte `AGENT_AMO` est affichée et transfère la session par SSO. | `FAIL (Backlog d’intégration)` | `ANALYSTE_FRAUDE`, `ADMIN_PHARMACIE` et `SUPER_ADMIN` sont absents de la table `ROLE_TO_SPACE` du sélecteur. |
| TC-18 — Console Inspecteur AMO | Chrome headless, `g1-portal-ui` `:5173`, file et décisions via la passerelle | JWT `AGENT_AMO`, deux nouvelles FSE synthétiques et deux justifications | Indicateurs, file et SHAP visibles, décisions enregistrées, statuts et audits actualisés. | Cinq indicateurs, trois dossiers avant revue, contributions SHAP et deux décisions `200`. Les justifications sont visibles dans les deux audits, la file passe de `3` à `1` et la facturation confirme `PAID` et `REJECTED`. | `PASS` | — |

### Exécution de la phase 6

Chrome headless 158.0.8127.108 via Playwright. Vite a servi le portail sur `localhost:5173` et le sélecteur sur `localhost:5174`. Les interfaces pointaient vers la passerelle `localhost:8080`, avec `VITE_USE_MOCK_TOKEN=false`. Les commandes de démarrage ont utilisé `npm.cmd run dev -- --host localhost --port 5173 --strictPort` et la même commande sur le port `5174`.

| Rôle | JWT obtenu dans le navigateur | Carte visible | Passage SSO constaté |
| --- | --- | --- | --- |
| `AGENT_AMO` | Oui | Inspecteur AMO | Oui, ouverture de `http://localhost:5173/inspecteur-amo` et même jeton reçu dans la fenêtre du portail. |
| `ANALYSTE_FRAUDE` | Oui | Aucune | Aucun espace associé au compte. |
| `ADMIN_PHARMACIE` | Oui | Aucune | Aucun espace associé au compte. |
| `SUPER_ADMIN` | Oui | Aucune | Aucun espace associé au compte. |

L’absence de carte pour trois rôles correspond à `ROLE_TO_SPACE` dans `space-selector-ui/src/auth/roleSpaces.ts`. Les trois sessions OIDC étaient valides.

Le premier dépôt de fixture TC-18 a été arrêté par la prérequête CORS depuis `localhost:5174`, qui n’autorise pas `Idempotency-Key`. Les deux dépôts nominaux ont ensuite été effectués par le client HTTP de Playwright auprès de la passerelle. Les clics de revue ont utilisé le portail et ont chacun renvoyé `200`. Le harnais a lu la justification avant la fin du rafraîchissement des listes. Une nouvelle lecture du portail a vérifié les deux audits, sans rejouer les décisions.

| Indicateur affiché | Avant les décisions | Après les décisions |
| --- | --- | --- |
| En attente de revue | 3 | 1 |
| Alertes à haut risque | 3 | 1 |
| Approuvés aujourd’hui | 0 | 1 |
| Rejetés aujourd’hui | 0 | 1 |
| Montant en revue | 315,00 MAD | 105,00 MAD |

Les dossiers synthétiques ont affiché un risque de 74 % et cinq contributions SHAP. Le portail a sélectionné `APPROVED` après approbation et `REJECTED` après rejet. Chaque audit affichait la justification, l’agent et l’heure.

#### Démarrage des interfaces — sorties brutes

```http
curl: (7) Failed to connect to localhost:5173 after 2 ms: Could not connect to server
curl: (7) Failed to connect to localhost:5173 after 1 ms: Could not connect to server
HTTP/1.1 200 OK
Vary: Origin
Content-Type: text/html
Cache-Control: no-cache
Etag: W/"3aa-LycoJFa2NRygJXSz6IgJNmTDhtk"
Date: Thu, 10 Dec 2026 00:05:34 GMT
Connection: keep-alive
Keep-Alive: timeout=5
Content-Length: 938

<!doctype html>
<html lang="fr">
  <head>
    <script type="module">import { injectIntoGlobalHook } from "/@react-refresh";
injectIntoGlobalHook(window);
window.$RefreshReg$ = () => {};
window.$RefreshSig$ = () => (type) => type;</script>

    <script type="module" src="/@vite/client"></script>

    <meta charset="UTF-8" />
    <meta name="viewport" content="width=device-width, initial-scale=1.0" />
    <title>Maroc Smart Health Nation 2030 — Portail G1</title>
    <link rel="preconnect" href="https://fonts.googleapis.com" />
    <link rel="preconnect" href="https://fonts.gstatic.com" crossorigin />
    <link
      href="https://fonts.googleapis.com/css2?family=Inter:wght@300;400;500;600;700;800&family=Plus+Jakarta+Sans:wght@400;500;600;700;800&display=swap"
      rel="stylesheet"
    />
  </head>
  <body>
    <div id="root"></div>
    <script type="module" src="/src/main.tsx"></script>
  </body>
</html>
curl: (7) Failed to connect to localhost:5174 after 2 ms: Could not connect to server
curl: (7) Failed to connect to localhost:5174 after 10 ms: Could not connect to server
HTTP/1.1 200 OK
Vary: Origin
Content-Type: text/html
Cache-Control: no-cache
Etag: W/"295-p0s7WF1uq8VlS7t6GqFG1eOxLyQ"
Date: Thu, 10 Dec 2026 00:05:36 GMT
Connection: keep-alive
Keep-Alive: timeout=5
Content-Length: 661

<!doctype html>
<html lang="fr">
  <head>
    <script type="module">import { injectIntoGlobalHook } from "/@react-refresh";
injectIntoGlobalHook(window);
window.$RefreshReg$ = () => {};
window.$RefreshSig$ = () => (type) => type;</script>

    <script type="module" src="/@vite/client"></script>

    <meta charset="UTF-8" />
    <meta name="viewport" content="width=device-width, initial-scale=1.0" />
    <meta name="theme-color" content="#F5F8FC" />
    <title>Smart Health Nation – Maroc 2030 | Choix de l’espace</title>
  </head>
  <body>
    <div id="root"></div>
    <script type="module" src="/src/main.tsx"></script>
  </body>
</html>
```

#### Confirmation des décisions en facturation et Kafka

```powershell
$g1Docker = "$env:LOCALAPPDATA\Programs\DockerDesktop\resources\bin\docker.exe"
$g1Kafka = 'smart-health-nation-microservices-kafka-1'
@'
SELECT fse_id,statut_fse,statut_liquidation
FROM fse_consultation
WHERE fse_id IN ('FSE-G1-TC18-APPROVE-20261209','FSE-G1-TC18-REJECT-20261209')
ORDER BY fse_id;
'@ | & $g1Docker exec -i ms-facturation-amo-postgres psql -X -A -t -U facturation -d facturation_amo -v ON_ERROR_STOP=1
& $g1Docker exec $g1Kafka /opt/kafka/bin/kafka-get-offsets.sh --bootstrap-server kafka:9092 --topic paiement.ordonne --time -1
& $g1Docker exec $g1Kafka /opt/kafka/bin/kafka-console-consumer.sh --bootstrap-server kafka:9092 --topic paiement.ordonne --partition 0 --offset 5 --max-messages 2 --timeout-ms 10000 --formatter-property print.key=true
```

```text
FSE-G1-TC18-APPROVE-20261209|PAID|EN_COURS_ANALYSE_IA
FSE-G1-TC18-REJECT-20261209|REJECTED|EN_COURS_ANALYSE_IA
paiement.ordonne:0:7
FSE-G1-TC18-APPROVE-20261209	{"event_id": "423db067-7095-416d-b953-52d10207cfe5", "type": "paiement.ordonne", "version": 1, "occurred_at": "2026-12-10T00:07:42.895791+00:00", "fse_id": "FSE-G1-TC18-APPROVE-20261209", "payment_reference": "FRAUDE-00231b13-9e7a-48c1-88a4-a85f0e2e293c", "status": "PAID", "montant": 105.0, "motif": "Validation UI TC-18 \u2014 FSE synthetique."}
FSE-G1-TC18-REJECT-20261209	{"event_id": "83412ffd-ee6f-43e5-bb33-ee9a4e9fccac", "type": "paiement.ordonne", "version": 1, "occurred_at": "2026-12-10T00:07:43.567583+00:00", "fse_id": "FSE-G1-TC18-REJECT-20261209", "payment_reference": "FRAUDE-677381cc-f0ee-432d-b795-350bbb00fefa", "status": "REJECTED", "montant": null, "motif": "Rejet UI TC-18 \u2014 FSE synthetique."}
Processed a total of 2 messages
```

L’offset final `paiement.ordonne:0:7` correspond aux deux nouveaux messages lus à partir de l’offset `5`. La facturation a enregistré `statut_fse=PAID` et `statut_fse=REJECTED`. Le champ `statut_liquidation` des deux FSE reste `EN_COURS_ANALYSE_IA`.

#### Traces du navigateur

Les blocs suivants reproduisent les observations d’interface, les entrées de console et les réponses observées par Playwright sur les documents, l’authentification et les API locales. Les valeurs rejouables sont masquées. Les réponses de redirection dont le corps est inaccessible au navigateur sont indiquées comme telles.

##### Sessions des quatre rôles et première tentative TC-18

Observations de l’interface :

```json
[
  {
    "case": "TC-17",
    "role": "AGENT_AMO",
    "claims": {
      "sub": "g1-tc01-amo@example.test",
      "roles": [
        "AGENT_AMO"
      ],
      "exp": 1796862065
    },
    "cards": [
      "",
      "2",
      "Gg1-tc01-amo@example.testg1-tc01-amo@example.test",
      "Assurance maladie3Inspecteur AMOConsultez les FSE signalées et enregistrez vos décisions de contrôle.Accéder à l’espace→Raccourci clavier : touche 3"
    ],
    "summary": "Plateforme hospitalière nationale · Maroc 2030\n2\nG\ng1-tc01-amo@example.test\ng1-tc01-amo@example.test\nBonjour, où travaillez-vous aujourd’hui ?\n\nSélectionnez l’espace auquel vous souhaitez accéder.\n\nAssurance maladie\n3\n\nInspecteur AMO\n\nConsultez les FSE signalées et enregistrez vos décisions de contrôle.\n\nAccéder à l’espace\n→\nRaccourci clavier : touche 3\nActivité récente\nReprendre où vous en étiez\n\nRetrouvez vos derniers dossiers en un clic."
  },
  {
    "case": "TC-17",
    "action": "navigation Inspecteur AMO via popup",
    "url": "http://localhost:5173/inspecteur-amo",
    "jetonTransmis": true
  },
  {
    "case": "TC-17",
    "role": "ANALYSTE_FRAUDE",
    "claims": {
      "sub": "g1-tc01-fraude@example.test",
      "roles": [
        "ANALYSTE_FRAUDE"
      ],
      "exp": 1796862068
    },
    "cards": [
      "",
      "2",
      "Gg1-tc01-fraude@example.testg1-tc01-fraude@example.test"
    ],
    "summary": "Plateforme hospitalière nationale · Maroc 2030\n2\nG\ng1-tc01-fraude@example.test\ng1-tc01-fraude@example.test\nBonjour, où travaillez-vous aujourd’hui ?\n\nSélectionnez l’espace auquel vous souhaitez accéder.\n\nAccès non autorisé\n\nAucun espace n’est associé à votre compte."
  },
  {
    "case": "TC-17",
    "role": "ADMIN_PHARMACIE",
    "claims": {
      "sub": "g1-tc01-pharmacie@example.test",
      "roles": [
        "ADMIN_PHARMACIE"
      ],
      "exp": 1796862070
    },
    "cards": [
      "",
      "2",
      "Gg1-tc01-pharmacie@example.testg1-tc01-pharmacie@example.test"
    ],
    "summary": "Plateforme hospitalière nationale · Maroc 2030\n2\nG\ng1-tc01-pharmacie@example.test\ng1-tc01-pharmacie@example.test\nBonjour, où travaillez-vous aujourd’hui ?\n\nSélectionnez l’espace auquel vous souhaitez accéder.\n\nAccès non autorisé\n\nAucun espace n’est associé à votre compte."
  },
  {
    "case": "TC-17",
    "role": "SUPER_ADMIN",
    "claims": {
      "sub": "superadmin@smart-health.local",
      "roles": [
        "SUPER_ADMIN"
      ],
      "exp": 1796862071
    },
    "cards": [
      "",
      "2",
      "Ssuperadmin@smart-health.localsuperadmin@smart-health.local"
    ],
    "summary": "Plateforme hospitalière nationale · Maroc 2030\n2\nS\nsuperadmin@smart-health.local\nsuperadmin@smart-health.local\nBonjour, où travaillez-vous aujourd’hui ?\n\nSélectionnez l’espace auquel vous souhaitez accéder.\n\nAccès non autorisé\n\nAucun espace n’est associé à votre compte."
  }
]
```

Console et échecs réseau :

```json
[
  {
    "role": "AGENT_AMO",
    "type": "debug",
    "text": "[vite] connecting...",
    "url": "http://localhost:5174/@vite/client"
  },
  {
    "role": "AGENT_AMO",
    "type": "debug",
    "text": "[vite] connected.",
    "url": "http://localhost:5174/@vite/client"
  },
  {
    "role": "AGENT_AMO",
    "type": "info",
    "text": "%cDownload the React DevTools for a better development experience: https://react.dev/link/react-devtools font-weight:bold",
    "url": "http://localhost:5174/node_modules/.vite/deps/react-dom_client.js?v=e96f1b38"
  },
  {
    "role": "AGENT_AMO",
    "type": "error",
    "text": "Failed to load resource: the server responded with a status of 404 (Not Found)",
    "url": "http://localhost:5174/favicon.ico"
  },
  {
    "role": "AGENT_AMO",
    "type": "error",
    "text": "Failed to load resource: the server responded with a status of 401 (Unauthorized)",
    "url": "http://localhost:8080/favicon.ico"
  },
  {
    "role": "AGENT_AMO",
    "type": "error",
    "text": "Failed to load resource: the server responded with a status of 401 (Unauthorized)",
    "url": "http://localhost:8080/favicon.ico"
  },
  {
    "role": "AGENT_AMO",
    "type": "debug",
    "text": "[vite] connecting...",
    "url": "http://localhost:5174/@vite/client"
  },
  {
    "role": "AGENT_AMO",
    "type": "debug",
    "text": "[vite] connected.",
    "url": "http://localhost:5174/@vite/client"
  },
  {
    "role": "AGENT_AMO",
    "type": "info",
    "text": "%cDownload the React DevTools for a better development experience: https://react.dev/link/react-devtools font-weight:bold",
    "url": "http://localhost:5174/node_modules/.vite/deps/react-dom_client.js?v=e96f1b38"
  },
  {
    "role": "AGENT_AMO",
    "type": "debug",
    "text": "[vite] connecting...",
    "url": "http://localhost:5173/@vite/client"
  },
  {
    "role": "AGENT_AMO",
    "type": "debug",
    "text": "[vite] connected.",
    "url": "http://localhost:5173/@vite/client"
  },
  {
    "role": "AGENT_AMO",
    "type": "info",
    "text": "%cDownload the React DevTools for a better development experience: https://react.dev/link/react-devtools font-weight:bold",
    "url": "http://localhost:5173/node_modules/.vite/deps/react-dom_client.js?v=0a8f9556"
  },
  {
    "role": "AGENT_AMO",
    "type": "error",
    "text": "Failed to load resource: the server responded with a status of 404 (Not Found)",
    "url": "http://localhost:5173/favicon.ico"
  },
  {
    "role": "AGENT_AMO",
    "type": "error",
    "text": "Access to fetch at 'http://localhost:8080/api/v1/fse/consultation' from origin 'http://localhost:5174' has been blocked by CORS policy: Request header field idempotency-key is not allowed by Access-Control-Allow-Headers in preflight response.",
    "url": "http://localhost:5174/"
  },
  {
    "role": "AGENT_AMO",
    "type": "requestfailed",
    "url": "http://localhost:8080/api/v1/fse/consultation",
    "text": "net::ERR_FAILED"
  },
  {
    "role": "AGENT_AMO",
    "type": "error",
    "text": "Failed to load resource: net::ERR_FAILED",
    "url": "http://localhost:8080/api/v1/fse/consultation"
  },
  {
    "role": "ANALYSTE_FRAUDE",
    "type": "debug",
    "text": "[vite] connecting...",
    "url": "http://localhost:5174/@vite/client"
  },
  {
    "role": "ANALYSTE_FRAUDE",
    "type": "debug",
    "text": "[vite] connected.",
    "url": "http://localhost:5174/@vite/client"
  },
  {
    "role": "ANALYSTE_FRAUDE",
    "type": "info",
    "text": "%cDownload the React DevTools for a better development experience: https://react.dev/link/react-devtools font-weight:bold",
    "url": "http://localhost:5174/node_modules/.vite/deps/react-dom_client.js?v=e96f1b38"
  },
  {
    "role": "ANALYSTE_FRAUDE",
    "type": "error",
    "text": "Failed to load resource: the server responded with a status of 401 (Unauthorized)",
    "url": "http://localhost:8080/favicon.ico"
  },
  {
    "role": "ANALYSTE_FRAUDE",
    "type": "error",
    "text": "Failed to load resource: the server responded with a status of 401 (Unauthorized)",
    "url": "http://localhost:8080/favicon.ico"
  },
  {
    "role": "ANALYSTE_FRAUDE",
    "type": "debug",
    "text": "[vite] connecting...",
    "url": "http://localhost:5174/@vite/client"
  },
  {
    "role": "ANALYSTE_FRAUDE",
    "type": "debug",
    "text": "[vite] connected.",
    "url": "http://localhost:5174/@vite/client"
  },
  {
    "role": "ANALYSTE_FRAUDE",
    "type": "info",
    "text": "%cDownload the React DevTools for a better development experience: https://react.dev/link/react-devtools font-weight:bold",
    "url": "http://localhost:5174/node_modules/.vite/deps/react-dom_client.js?v=e96f1b38"
  },
  {
    "role": "ADMIN_PHARMACIE",
    "type": "debug",
    "text": "[vite] connecting...",
    "url": "http://localhost:5174/@vite/client"
  },
  {
    "role": "ADMIN_PHARMACIE",
    "type": "debug",
    "text": "[vite] connected.",
    "url": "http://localhost:5174/@vite/client"
  },
  {
    "role": "ADMIN_PHARMACIE",
    "type": "info",
    "text": "%cDownload the React DevTools for a better development experience: https://react.dev/link/react-devtools font-weight:bold",
    "url": "http://localhost:5174/node_modules/.vite/deps/react-dom_client.js?v=e96f1b38"
  },
  {
    "role": "ADMIN_PHARMACIE",
    "type": "error",
    "text": "Failed to load resource: the server responded with a status of 401 (Unauthorized)",
    "url": "http://localhost:8080/favicon.ico"
  },
  {
    "role": "ADMIN_PHARMACIE",
    "type": "error",
    "text": "Failed to load resource: the server responded with a status of 401 (Unauthorized)",
    "url": "http://localhost:8080/favicon.ico"
  },
  {
    "role": "ADMIN_PHARMACIE",
    "type": "debug",
    "text": "[vite] connecting...",
    "url": "http://localhost:5174/@vite/client"
  },
  {
    "role": "ADMIN_PHARMACIE",
    "type": "debug",
    "text": "[vite] connected.",
    "url": "http://localhost:5174/@vite/client"
  },
  {
    "role": "ADMIN_PHARMACIE",
    "type": "info",
    "text": "%cDownload the React DevTools for a better development experience: https://react.dev/link/react-devtools font-weight:bold",
    "url": "http://localhost:5174/node_modules/.vite/deps/react-dom_client.js?v=e96f1b38"
  },
  {
    "role": "SUPER_ADMIN",
    "type": "debug",
    "text": "[vite] connecting...",
    "url": "http://localhost:5174/@vite/client"
  },
  {
    "role": "SUPER_ADMIN",
    "type": "debug",
    "text": "[vite] connected.",
    "url": "http://localhost:5174/@vite/client"
  },
  {
    "role": "SUPER_ADMIN",
    "type": "info",
    "text": "%cDownload the React DevTools for a better development experience: https://react.dev/link/react-devtools font-weight:bold",
    "url": "http://localhost:5174/node_modules/.vite/deps/react-dom_client.js?v=e96f1b38"
  },
  {
    "role": "SUPER_ADMIN",
    "type": "error",
    "text": "Failed to load resource: the server responded with a status of 401 (Unauthorized)",
    "url": "http://localhost:8080/favicon.ico"
  },
  {
    "role": "SUPER_ADMIN",
    "type": "debug",
    "text": "[vite] connecting...",
    "url": "http://localhost:5174/@vite/client"
  },
  {
    "role": "SUPER_ADMIN",
    "type": "debug",
    "text": "[vite] connected.",
    "url": "http://localhost:5174/@vite/client"
  },
  {
    "role": "SUPER_ADMIN",
    "type": "info",
    "text": "%cDownload the React DevTools for a better development experience: https://react.dev/link/react-devtools font-weight:bold",
    "url": "http://localhost:5174/node_modules/.vite/deps/react-dom_client.js?v=e96f1b38"
  }
]
```

Requêtes et réponses observées :

**1. AGENT_AMO · GET · HTTP 200**

```text
GET http://localhost:5174/
```

```http
HTTP 200 OK
Cache-Control: no-cache
Connection: keep-alive
Content-Length: 661
Content-Type: text/html
Date: Thu, 10 Dec 2026 00:06:01 GMT
Etag: W/"295-p0s7WF1uq8VlS7t6GqFG1eOxLyQ"
Keep-Alive: timeout=5
Vary: Origin
Vary: Sec-Fetch-Dest

<!doctype html>
<html lang="fr">
  <head>
    <script type="module">import { injectIntoGlobalHook } from "/@react-refresh";
injectIntoGlobalHook(window);
window.$RefreshReg$ = () => {};
window.$RefreshSig$ = () => (type) => type;</script>

    <script type="module" src="/@vite/client"></script>

    <meta charset="UTF-8" />
    <meta name="viewport" content="width=device-width, initial-scale=1.0" />
    <meta name="theme-color" content="#F5F8FC" />
    <title>Smart Health Nation – Maroc 2030 | Choix de l’espace</title>
  </head>
  <body>
    <div id="root"></div>
    <script type="module" src="/src/main.tsx"></script>
  </body>
</html>
```

**2. AGENT_AMO · GET · HTTP 302**

```text
GET http://localhost:8080/oauth2/authorize?response_type=code&client_id=g1-portal&redirect_uri=http%3A%2F%2Flocalhost%3A5174%2Fauth%2Fcallback&scope=openid+profile&state=[masque]&code_challenge=[masque]&code_challenge_method=S256
```

```http
HTTP 302 Found
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Content-Length: 0
Date: Thu, 10 Dec 2026 00:06:02 GMT
Expires: 0
Location: http://localhost:8080/login
Pragma: no-cache
Referrer-Policy: same-origin
Set-Cookie: SESSION=[masque]; Path=/; HttpOnly; SameSite=Lax
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-Content-Type-Options: nosniff
X-Correlation-ID: b09ada16-1515-4103-9080-0af6fafa52b1
X-Frame-Options: DENY
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Remaining: 19
X-RateLimit-Replenish-Rate: 10
X-RateLimit-Requested-Tokens: 1
X-XSS-Protection: 0

[Corps de redirection ou réponse inaccessible à Playwright]
```

**3. AGENT_AMO · GET · HTTP 200**

```text
GET http://localhost:8080/login
```

```http
HTTP 200 OK
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Content-Length: 1726
Content-Type: text/html;charset=UTF-8
Date: Thu, 10 Dec 2026 00:06:02 GMT
Expires: 0
Pragma: no-cache
Referrer-Policy: same-origin
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-Content-Type-Options: nosniff
X-Correlation-ID: 9df29969-a04e-42a6-b5b2-500b475d487e
X-Frame-Options: DENY
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Remaining: 18
X-RateLimit-Replenish-Rate: 10
X-RateLimit-Requested-Tokens: 1
X-XSS-Protection: 0

<!doctype html>
<html lang="fr">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <title>Connexion · Smart Health</title>
  <style>
    body { font-family: system-ui, sans-serif; max-width: 26rem; margin: 3rem auto; padding: 0 1rem; }
    label { display: block; margin-top: .75rem; }
    input { width: 100%; padding: .5rem; box-sizing: border-box; }
    button { margin-top: 1rem; padding: .5rem 1rem; }
    button.link { background: none; border: none; color: #0645ad; padding: 0; cursor: pointer; }
    details { margin-top: 2rem; }
    .error { color: #b00020; } .info { color: #1b5e20; }
  </style>
</head>
<body>
<h1>Connexion</h1>
<form method="post" action="login/otp/send">
  <label for="cin">Numéro de CIN</label>
  <input id="cin" name="cin" type="text" required autofocus autocomplete="username"
         placeholder="AB123456" maxlength="16" />
  <input name="_csrf" type="hidden" value="[masque]" />
  <button type="submit">Recevoir un code par e-mail</button>
</form>
<details>
  <summary>Administrateur</summary>
  <form method="post" action="login">
    <label for="username">E-mail</label>
    <input id="username" name="username" type="email" required autocomplete="email" />
    <label for="password">Mot de passe</label>
    <input id="password" name="password" type="password" required autocomplete="current-password" />
    <input name="_csrf" type="hidden" value="[masque]" />
    <button type="submit">Se connecter</button>
  </form>
</details>

</body>
</html>
```

**4. AGENT_AMO · POST · HTTP 302**

```text
POST http://localhost:8080/login/otp/send
[["cin","QA260001"],["_csrf","[masque]"]]
```

```http
HTTP 302 Found
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Content-Language: en-US
Content-Length: 0
Date: Thu, 10 Dec 2026 00:06:04 GMT
Expires: 0
Location: http://localhost:8080/login/otp
Pragma: no-cache
Referrer-Policy: same-origin
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-Content-Type-Options: nosniff
X-Correlation-ID: a5bed96c-cfd0-45d1-9c6c-ad723b5b851e
X-Frame-Options: DENY
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Remaining: 19
X-RateLimit-Replenish-Rate: 10
X-RateLimit-Requested-Tokens: 1
X-XSS-Protection: 0

[Corps de redirection ou réponse inaccessible à Playwright]
```

**5. AGENT_AMO · GET · HTTP 200**

```text
GET http://localhost:8080/login/otp
```

```http
HTTP 200 OK
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Content-Length: 1630
Content-Type: text/html;charset=UTF-8
Date: Thu, 10 Dec 2026 00:06:04 GMT
Expires: 0
Pragma: no-cache
Referrer-Policy: same-origin
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-Content-Type-Options: nosniff
X-Correlation-ID: 1a6e711a-3d2d-48e7-b961-b291fb5210f3
X-Frame-Options: DENY
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Remaining: 19
X-RateLimit-Replenish-Rate: 10
X-RateLimit-Requested-Tokens: 1
X-XSS-Protection: 0

<!doctype html>
<html lang="fr">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <title>Code de connexion · Smart Health</title>
  <style>
    body { font-family: system-ui, sans-serif; max-width: 26rem; margin: 3rem auto; padding: 0 1rem; }
    label { display: block; margin-top: .75rem; }
    input { width: 100%; padding: .5rem; box-sizing: border-box; }
    button { margin-top: 1rem; padding: .5rem 1rem; }
    button.link { background: none; border: none; color: #0645ad; padding: 0; cursor: pointer; }
    details { margin-top: 2rem; }
    .error { color: #b00020; } .info { color: #1b5e20; }
  </style>
</head>
<body>
<p class="info">Si un compte correspond au CIN QA260001, un code a été envoyé à son adresse e-mail.</p><h1>Code de connexion</h1>
<form method="post" action="otp">
  <label for="code">Code reçu par e-mail</label>
  <input id="code" name="code" type="text" inputmode="numeric" pattern="[0-9]*" required autofocus
         autocomplete="one-time-code" maxlength="10" />
  <input name="_csrf" type="hidden" value="[masque]" />
  <button type="submit">Se connecter</button>
</form>
<form method="post" action="otp/send">
  <input name="cin" type="hidden" value="QA260001" />
  <input name="_csrf" type="hidden" value="[masque]" />
  <button type="submit" class="link">Renvoyer un code</button>
</form>
<p><a href="../login">Changer de CIN</a></p>

</body>
</html>
```

**6. AGENT_AMO · POST · HTTP 302**

```text
POST http://localhost:8080/login/otp
[["code","[masque]"],["_csrf","[masque]"]]
```

```http
HTTP 302 Found
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Content-Length: 0
Date: Thu, 10 Dec 2026 00:06:04 GMT
Expires: 0
Location: http://localhost:8080/oauth2/authorize?response_type=code&client_id=g1-portal&redirect_uri=http%3A%2F%2Flocalhost%3A5174%2Fauth%2Fcallback&scope=openid+profile&state=[masque]&code_challenge=[masque]&code_challenge_method=S256&continue
Pragma: no-cache
Referrer-Policy: same-origin
Set-Cookie: SESSION=[masque]; Path=/; HttpOnly; SameSite=Lax
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-Content-Type-Options: nosniff
X-Correlation-ID: 0c025edf-46ce-4dd4-bee5-50954cda1cea
X-Frame-Options: DENY
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Remaining: 18
X-RateLimit-Replenish-Rate: 10
X-RateLimit-Requested-Tokens: 1
X-XSS-Protection: 0

[Corps de redirection ou réponse inaccessible à Playwright]
```

**7. AGENT_AMO · GET · HTTP 302**

```text
GET http://localhost:8080/oauth2/authorize?response_type=code&client_id=g1-portal&redirect_uri=http%3A%2F%2Flocalhost%3A5174%2Fauth%2Fcallback&scope=openid+profile&state=[masque]&code_challenge=[masque]&code_challenge_method=S256&continue
```

```http
HTTP 302 Found
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Content-Length: 0
Date: Thu, 10 Dec 2026 00:06:04 GMT
Expires: 0
Location: http://localhost:5174/auth/callback?code=[masque]&state=[masque]
Pragma: no-cache
Referrer-Policy: same-origin
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-Content-Type-Options: nosniff
X-Correlation-ID: 532c0a21-5a12-4b5c-a748-90d3afc17d0f
X-Frame-Options: DENY
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Remaining: 17
X-RateLimit-Replenish-Rate: 10
X-RateLimit-Requested-Tokens: 1
X-XSS-Protection: 0

[Corps de redirection ou réponse inaccessible à Playwright]
```

**8. AGENT_AMO · GET · HTTP 200**

```text
GET http://localhost:5174/auth/callback?code=[masque]&state=[masque]
```

```http
HTTP 200 OK
Cache-Control: no-cache
Connection: keep-alive
Content-Length: 661
Content-Type: text/html
Date: Thu, 10 Dec 2026 00:06:04 GMT
Etag: W/"295-p0s7WF1uq8VlS7t6GqFG1eOxLyQ"
Keep-Alive: timeout=5
Vary: Origin
Vary: Sec-Fetch-Dest

<!doctype html>
<html lang="fr">
  <head>
    <script type="module">import { injectIntoGlobalHook } from "/@react-refresh";
injectIntoGlobalHook(window);
window.$RefreshReg$ = () => {};
window.$RefreshSig$ = () => (type) => type;</script>

    <script type="module" src="/@vite/client"></script>

    <meta charset="UTF-8" />
    <meta name="viewport" content="width=device-width, initial-scale=1.0" />
    <meta name="theme-color" content="#F5F8FC" />
    <title>Smart Health Nation – Maroc 2030 | Choix de l’espace</title>
  </head>
  <body>
    <div id="root"></div>
    <script type="module" src="/src/main.tsx"></script>
  </body>
</html>
```

**9. AGENT_AMO · POST · HTTP 200**

```text
POST http://localhost:8080/oauth2/token
[["grant_type","authorization_code"],["client_id","g1-portal"],["code","[masque]"],["redirect_uri","http://localhost:5174/auth/callback"],["code_verifier","[masque]"]]
```

```http
HTTP 200 OK
Access-Control-Allow-Origin: http://localhost:5174
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Content-Type: application/json;charset=UTF-8
Date: Thu, 10 Dec 2026 00:06:05 GMT
Expires: 0
Pragma: no-cache
Referrer-Policy: same-origin
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-Content-Type-Options: nosniff
X-Correlation-ID: 7759643d-b266-4934-8a2a-c7e8894ad8e7
X-Frame-Options: DENY
X-RateLimit-Burst-Capacity: 10
X-RateLimit-Remaining: 9
X-RateLimit-Replenish-Rate: 1
X-RateLimit-Requested-Tokens: 1
X-XSS-Protection: 0
transfer-encoding: chunked

{"access_token":"[masque]","refresh_token":"[masque]","scope":"openid profile","id_token":"[masque]","token_type":"Bearer","expires_in":900}
```

**10. AGENT_AMO · GET · HTTP 200**

```text
GET http://localhost:5173/inspecteur-amo
```

```http
HTTP 200 OK
Cache-Control: no-cache
Connection: keep-alive
Content-Length: 938
Content-Type: text/html
Date: Thu, 10 Dec 2026 00:06:05 GMT
Etag: W/"3aa-LycoJFa2NRygJXSz6IgJNmTDhtk"
Keep-Alive: timeout=5
Vary: Origin

<!doctype html>
<html lang="fr">
  <head>
    <script type="module">import { injectIntoGlobalHook } from "/@react-refresh";
injectIntoGlobalHook(window);
window.$RefreshReg$ = () => {};
window.$RefreshSig$ = () => (type) => type;</script>

    <script type="module" src="/@vite/client"></script>

    <meta charset="UTF-8" />
    <meta name="viewport" content="width=device-width, initial-scale=1.0" />
    <title>Maroc Smart Health Nation 2030 — Portail G1</title>
    <link rel="preconnect" href="https://fonts.googleapis.com" />
    <link rel="preconnect" href="https://fonts.gstatic.com" crossorigin />
    <link
      href="https://fonts.googleapis.com/css2?family=Inter:wght@300;400;500;600;700;800&family=Plus+Jakarta+Sans:wght@400;500;600;700;800&display=swap"
      rel="stylesheet"
    />
  </head>
  <body>
    <div id="root"></div>
    <script type="module" src="/src/main.tsx"></script>
  </body>
</html>
```

**11. ANALYSTE_FRAUDE · GET · HTTP 200**

```text
GET http://localhost:5174/
```

```http
HTTP 200 OK
Cache-Control: no-cache
Connection: keep-alive
Content-Length: 661
Content-Type: text/html
Date: Thu, 10 Dec 2026 00:06:06 GMT
Etag: W/"295-p0s7WF1uq8VlS7t6GqFG1eOxLyQ"
Keep-Alive: timeout=5
Vary: Origin
Vary: Sec-Fetch-Dest

<!doctype html>
<html lang="fr">
  <head>
    <script type="module">import { injectIntoGlobalHook } from "/@react-refresh";
injectIntoGlobalHook(window);
window.$RefreshReg$ = () => {};
window.$RefreshSig$ = () => (type) => type;</script>

    <script type="module" src="/@vite/client"></script>

    <meta charset="UTF-8" />
    <meta name="viewport" content="width=device-width, initial-scale=1.0" />
    <meta name="theme-color" content="#F5F8FC" />
    <title>Smart Health Nation – Maroc 2030 | Choix de l’espace</title>
  </head>
  <body>
    <div id="root"></div>
    <script type="module" src="/src/main.tsx"></script>
  </body>
</html>
```

**12. ANALYSTE_FRAUDE · GET · HTTP 302**

```text
GET http://localhost:8080/oauth2/authorize?response_type=code&client_id=g1-portal&redirect_uri=http%3A%2F%2Flocalhost%3A5174%2Fauth%2Fcallback&scope=openid+profile&state=[masque]&code_challenge=[masque]&code_challenge_method=S256
```

```http
HTTP 302 Found
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Content-Length: 0
Date: Thu, 10 Dec 2026 00:06:07 GMT
Expires: 0
Location: http://localhost:8080/login
Pragma: no-cache
Referrer-Policy: same-origin
Set-Cookie: SESSION=[masque]; Path=/; HttpOnly; SameSite=Lax
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-Content-Type-Options: nosniff
X-Correlation-ID: c2031616-00a6-49ed-bcce-495c771a3ee1
X-Frame-Options: DENY
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Remaining: 19
X-RateLimit-Replenish-Rate: 10
X-RateLimit-Requested-Tokens: 1
X-XSS-Protection: 0

[Corps de redirection ou réponse inaccessible à Playwright]
```

**13. ANALYSTE_FRAUDE · GET · HTTP 200**

```text
GET http://localhost:8080/login
```

```http
HTTP 200 OK
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Content-Length: 1726
Content-Type: text/html;charset=UTF-8
Date: Thu, 10 Dec 2026 00:06:07 GMT
Expires: 0
Pragma: no-cache
Referrer-Policy: same-origin
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-Content-Type-Options: nosniff
X-Correlation-ID: 60cdafaf-5704-4ac3-a4b6-097f1550f09c
X-Frame-Options: DENY
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Remaining: 18
X-RateLimit-Replenish-Rate: 10
X-RateLimit-Requested-Tokens: 1
X-XSS-Protection: 0

<!doctype html>
<html lang="fr">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <title>Connexion · Smart Health</title>
  <style>
    body { font-family: system-ui, sans-serif; max-width: 26rem; margin: 3rem auto; padding: 0 1rem; }
    label { display: block; margin-top: .75rem; }
    input { width: 100%; padding: .5rem; box-sizing: border-box; }
    button { margin-top: 1rem; padding: .5rem 1rem; }
    button.link { background: none; border: none; color: #0645ad; padding: 0; cursor: pointer; }
    details { margin-top: 2rem; }
    .error { color: #b00020; } .info { color: #1b5e20; }
  </style>
</head>
<body>
<h1>Connexion</h1>
<form method="post" action="login/otp/send">
  <label for="cin">Numéro de CIN</label>
  <input id="cin" name="cin" type="text" required autofocus autocomplete="username"
         placeholder="AB123456" maxlength="16" />
  <input name="_csrf" type="hidden" value="[masque]" />
  <button type="submit">Recevoir un code par e-mail</button>
</form>
<details>
  <summary>Administrateur</summary>
  <form method="post" action="login">
    <label for="username">E-mail</label>
    <input id="username" name="username" type="email" required autocomplete="email" />
    <label for="password">Mot de passe</label>
    <input id="password" name="password" type="password" required autocomplete="current-password" />
    <input name="_csrf" type="hidden" value="[masque]" />
    <button type="submit">Se connecter</button>
  </form>
</details>

</body>
</html>
```

**14. ANALYSTE_FRAUDE · POST · HTTP 302**

```text
POST http://localhost:8080/login/otp/send
[["cin","QA260002"],["_csrf","[masque]"]]
```

```http
HTTP 302 Found
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Content-Language: en-US
Content-Length: 0
Date: Thu, 10 Dec 2026 00:06:07 GMT
Expires: 0
Location: http://localhost:8080/login/otp
Pragma: no-cache
Referrer-Policy: same-origin
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-Content-Type-Options: nosniff
X-Correlation-ID: f02f1d7e-8c1b-4d87-bc3e-e3adf8d58a3c
X-Frame-Options: DENY
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Remaining: 17
X-RateLimit-Replenish-Rate: 10
X-RateLimit-Requested-Tokens: 1
X-XSS-Protection: 0

[Corps de redirection ou réponse inaccessible à Playwright]
```

**15. ANALYSTE_FRAUDE · GET · HTTP 200**

```text
GET http://localhost:8080/login/otp
```

```http
HTTP 200 OK
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Content-Length: 1630
Content-Type: text/html;charset=UTF-8
Date: Thu, 10 Dec 2026 00:06:07 GMT
Expires: 0
Pragma: no-cache
Referrer-Policy: same-origin
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-Content-Type-Options: nosniff
X-Correlation-ID: b668b5a1-6ea2-4110-adfc-cc14ce5a68cf
X-Frame-Options: DENY
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Remaining: 16
X-RateLimit-Replenish-Rate: 10
X-RateLimit-Requested-Tokens: 1
X-XSS-Protection: 0

<!doctype html>
<html lang="fr">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <title>Code de connexion · Smart Health</title>
  <style>
    body { font-family: system-ui, sans-serif; max-width: 26rem; margin: 3rem auto; padding: 0 1rem; }
    label { display: block; margin-top: .75rem; }
    input { width: 100%; padding: .5rem; box-sizing: border-box; }
    button { margin-top: 1rem; padding: .5rem 1rem; }
    button.link { background: none; border: none; color: #0645ad; padding: 0; cursor: pointer; }
    details { margin-top: 2rem; }
    .error { color: #b00020; } .info { color: #1b5e20; }
  </style>
</head>
<body>
<p class="info">Si un compte correspond au CIN QA260002, un code a été envoyé à son adresse e-mail.</p><h1>Code de connexion</h1>
<form method="post" action="otp">
  <label for="code">Code reçu par e-mail</label>
  <input id="code" name="code" type="text" inputmode="numeric" pattern="[0-9]*" required autofocus
         autocomplete="one-time-code" maxlength="10" />
  <input name="_csrf" type="hidden" value="[masque]" />
  <button type="submit">Se connecter</button>
</form>
<form method="post" action="otp/send">
  <input name="cin" type="hidden" value="QA260002" />
  <input name="_csrf" type="hidden" value="[masque]" />
  <button type="submit" class="link">Renvoyer un code</button>
</form>
<p><a href="../login">Changer de CIN</a></p>

</body>
</html>
```

**16. ANALYSTE_FRAUDE · POST · HTTP 302**

```text
POST http://localhost:8080/login/otp
[["code","[masque]"],["_csrf","[masque]"]]
```

```http
HTTP 302 Found
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Content-Length: 0
Date: Thu, 10 Dec 2026 00:06:08 GMT
Expires: 0
Location: http://localhost:8080/oauth2/authorize?response_type=code&client_id=g1-portal&redirect_uri=http%3A%2F%2Flocalhost%3A5174%2Fauth%2Fcallback&scope=openid+profile&state=[masque]&code_challenge=[masque]&code_challenge_method=S256&continue
Pragma: no-cache
Referrer-Policy: same-origin
Set-Cookie: SESSION=[masque]; Path=/; HttpOnly; SameSite=Lax
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-Content-Type-Options: nosniff
X-Correlation-ID: 4b269e15-b278-464f-9137-eb0faf61caa1
X-Frame-Options: DENY
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Remaining: 15
X-RateLimit-Replenish-Rate: 10
X-RateLimit-Requested-Tokens: 1
X-XSS-Protection: 0

[Corps de redirection ou réponse inaccessible à Playwright]
```

**17. ANALYSTE_FRAUDE · GET · HTTP 302**

```text
GET http://localhost:8080/oauth2/authorize?response_type=code&client_id=g1-portal&redirect_uri=http%3A%2F%2Flocalhost%3A5174%2Fauth%2Fcallback&scope=openid+profile&state=[masque]&code_challenge=[masque]&code_challenge_method=S256&continue
```

```http
HTTP 302 Found
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Content-Length: 0
Date: Thu, 10 Dec 2026 00:06:08 GMT
Expires: 0
Location: http://localhost:5174/auth/callback?code=[masque]&state=[masque]
Pragma: no-cache
Referrer-Policy: same-origin
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-Content-Type-Options: nosniff
X-Correlation-ID: 7023454b-78aa-4347-b918-50e5ae01396f
X-Frame-Options: DENY
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Remaining: 19
X-RateLimit-Replenish-Rate: 10
X-RateLimit-Requested-Tokens: 1
X-XSS-Protection: 0

[Corps de redirection ou réponse inaccessible à Playwright]
```

**18. ANALYSTE_FRAUDE · GET · HTTP 200**

```text
GET http://localhost:5174/auth/callback?code=[masque]&state=[masque]
```

```http
HTTP 200 OK
Cache-Control: no-cache
Connection: keep-alive
Content-Length: 661
Content-Type: text/html
Date: Thu, 10 Dec 2026 00:06:08 GMT
Etag: W/"295-p0s7WF1uq8VlS7t6GqFG1eOxLyQ"
Keep-Alive: timeout=5
Vary: Origin
Vary: Sec-Fetch-Dest

<!doctype html>
<html lang="fr">
  <head>
    <script type="module">import { injectIntoGlobalHook } from "/@react-refresh";
injectIntoGlobalHook(window);
window.$RefreshReg$ = () => {};
window.$RefreshSig$ = () => (type) => type;</script>

    <script type="module" src="/@vite/client"></script>

    <meta charset="UTF-8" />
    <meta name="viewport" content="width=device-width, initial-scale=1.0" />
    <meta name="theme-color" content="#F5F8FC" />
    <title>Smart Health Nation – Maroc 2030 | Choix de l’espace</title>
  </head>
  <body>
    <div id="root"></div>
    <script type="module" src="/src/main.tsx"></script>
  </body>
</html>
```

**19. ANALYSTE_FRAUDE · POST · HTTP 200**

```text
POST http://localhost:8080/oauth2/token
[["grant_type","authorization_code"],["client_id","g1-portal"],["code","[masque]"],["redirect_uri","http://localhost:5174/auth/callback"],["code_verifier","[masque]"]]
```

```http
HTTP 200 OK
Access-Control-Allow-Origin: http://localhost:5174
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Content-Type: application/json;charset=UTF-8
Date: Thu, 10 Dec 2026 00:06:08 GMT
Expires: 0
Pragma: no-cache
Referrer-Policy: same-origin
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-Content-Type-Options: nosniff
X-Correlation-ID: 8411ca6a-0c23-4855-9ed3-32ccfbea62de
X-Frame-Options: DENY
X-RateLimit-Burst-Capacity: 10
X-RateLimit-Remaining: 9
X-RateLimit-Replenish-Rate: 1
X-RateLimit-Requested-Tokens: 1
X-XSS-Protection: 0
transfer-encoding: chunked

{"access_token":"[masque]","refresh_token":"[masque]","scope":"openid profile","id_token":"[masque]","token_type":"Bearer","expires_in":899}
```

**20. ADMIN_PHARMACIE · GET · HTTP 200**

```text
GET http://localhost:5174/
```

```http
HTTP 200 OK
Cache-Control: no-cache
Connection: keep-alive
Content-Length: 661
Content-Type: text/html
Date: Thu, 10 Dec 2026 00:06:08 GMT
Etag: W/"295-p0s7WF1uq8VlS7t6GqFG1eOxLyQ"
Keep-Alive: timeout=5
Vary: Origin
Vary: Sec-Fetch-Dest

<!doctype html>
<html lang="fr">
  <head>
    <script type="module">import { injectIntoGlobalHook } from "/@react-refresh";
injectIntoGlobalHook(window);
window.$RefreshReg$ = () => {};
window.$RefreshSig$ = () => (type) => type;</script>

    <script type="module" src="/@vite/client"></script>

    <meta charset="UTF-8" />
    <meta name="viewport" content="width=device-width, initial-scale=1.0" />
    <meta name="theme-color" content="#F5F8FC" />
    <title>Smart Health Nation – Maroc 2030 | Choix de l’espace</title>
  </head>
  <body>
    <div id="root"></div>
    <script type="module" src="/src/main.tsx"></script>
  </body>
</html>
```

**21. ADMIN_PHARMACIE · GET · HTTP 302**

```text
GET http://localhost:8080/oauth2/authorize?response_type=code&client_id=g1-portal&redirect_uri=http%3A%2F%2Flocalhost%3A5174%2Fauth%2Fcallback&scope=openid+profile&state=[masque]&code_challenge=[masque]&code_challenge_method=S256
```

```http
HTTP 302 Found
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Content-Length: 0
Date: Thu, 10 Dec 2026 00:06:09 GMT
Expires: 0
Location: http://localhost:8080/login
Pragma: no-cache
Referrer-Policy: same-origin
Set-Cookie: SESSION=[masque]; Path=/; HttpOnly; SameSite=Lax
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-Content-Type-Options: nosniff
X-Correlation-ID: 2e3c6af8-af6c-4f86-b75d-a3fd37d5fc8d
X-Frame-Options: DENY
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Remaining: 19
X-RateLimit-Replenish-Rate: 10
X-RateLimit-Requested-Tokens: 1
X-XSS-Protection: 0

[Corps de redirection ou réponse inaccessible à Playwright]
```

**22. ADMIN_PHARMACIE · GET · HTTP 200**

```text
GET http://localhost:8080/login
```

```http
HTTP 200 OK
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Content-Length: 1726
Content-Type: text/html;charset=UTF-8
Date: Thu, 10 Dec 2026 00:06:09 GMT
Expires: 0
Pragma: no-cache
Referrer-Policy: same-origin
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-Content-Type-Options: nosniff
X-Correlation-ID: 2c5b86b1-d2b0-4e97-93f5-48bb97876392
X-Frame-Options: DENY
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Remaining: 18
X-RateLimit-Replenish-Rate: 10
X-RateLimit-Requested-Tokens: 1
X-XSS-Protection: 0

<!doctype html>
<html lang="fr">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <title>Connexion · Smart Health</title>
  <style>
    body { font-family: system-ui, sans-serif; max-width: 26rem; margin: 3rem auto; padding: 0 1rem; }
    label { display: block; margin-top: .75rem; }
    input { width: 100%; padding: .5rem; box-sizing: border-box; }
    button { margin-top: 1rem; padding: .5rem 1rem; }
    button.link { background: none; border: none; color: #0645ad; padding: 0; cursor: pointer; }
    details { margin-top: 2rem; }
    .error { color: #b00020; } .info { color: #1b5e20; }
  </style>
</head>
<body>
<h1>Connexion</h1>
<form method="post" action="login/otp/send">
  <label for="cin">Numéro de CIN</label>
  <input id="cin" name="cin" type="text" required autofocus autocomplete="username"
         placeholder="AB123456" maxlength="16" />
  <input name="_csrf" type="hidden" value="[masque]" />
  <button type="submit">Recevoir un code par e-mail</button>
</form>
<details>
  <summary>Administrateur</summary>
  <form method="post" action="login">
    <label for="username">E-mail</label>
    <input id="username" name="username" type="email" required autocomplete="email" />
    <label for="password">Mot de passe</label>
    <input id="password" name="password" type="password" required autocomplete="current-password" />
    <input name="_csrf" type="hidden" value="[masque]" />
    <button type="submit">Se connecter</button>
  </form>
</details>

</body>
</html>
```

**23. ADMIN_PHARMACIE · POST · HTTP 302**

```text
POST http://localhost:8080/login/otp/send
[["cin","QA260003"],["_csrf","[masque]"]]
```

```http
HTTP 302 Found
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Content-Language: en-US
Content-Length: 0
Date: Thu, 10 Dec 2026 00:06:09 GMT
Expires: 0
Location: http://localhost:8080/login/otp
Pragma: no-cache
Referrer-Policy: same-origin
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-Content-Type-Options: nosniff
X-Correlation-ID: bd3e801a-adc4-4a61-ab73-d6f8608cf85f
X-Frame-Options: DENY
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Remaining: 17
X-RateLimit-Replenish-Rate: 10
X-RateLimit-Requested-Tokens: 1
X-XSS-Protection: 0

[Corps de redirection ou réponse inaccessible à Playwright]
```

**24. ADMIN_PHARMACIE · GET · HTTP 200**

```text
GET http://localhost:8080/login/otp
```

```http
HTTP 200 OK
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Content-Length: 1630
Content-Type: text/html;charset=UTF-8
Date: Thu, 10 Dec 2026 00:06:09 GMT
Expires: 0
Pragma: no-cache
Referrer-Policy: same-origin
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-Content-Type-Options: nosniff
X-Correlation-ID: 08171286-4fbb-44db-828a-39a175a3f9d8
X-Frame-Options: DENY
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Remaining: 16
X-RateLimit-Replenish-Rate: 10
X-RateLimit-Requested-Tokens: 1
X-XSS-Protection: 0

<!doctype html>
<html lang="fr">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <title>Code de connexion · Smart Health</title>
  <style>
    body { font-family: system-ui, sans-serif; max-width: 26rem; margin: 3rem auto; padding: 0 1rem; }
    label { display: block; margin-top: .75rem; }
    input { width: 100%; padding: .5rem; box-sizing: border-box; }
    button { margin-top: 1rem; padding: .5rem 1rem; }
    button.link { background: none; border: none; color: #0645ad; padding: 0; cursor: pointer; }
    details { margin-top: 2rem; }
    .error { color: #b00020; } .info { color: #1b5e20; }
  </style>
</head>
<body>
<p class="info">Si un compte correspond au CIN QA260003, un code a été envoyé à son adresse e-mail.</p><h1>Code de connexion</h1>
<form method="post" action="otp">
  <label for="code">Code reçu par e-mail</label>
  <input id="code" name="code" type="text" inputmode="numeric" pattern="[0-9]*" required autofocus
         autocomplete="one-time-code" maxlength="10" />
  <input name="_csrf" type="hidden" value="[masque]" />
  <button type="submit">Se connecter</button>
</form>
<form method="post" action="otp/send">
  <input name="cin" type="hidden" value="QA260003" />
  <input name="_csrf" type="hidden" value="[masque]" />
  <button type="submit" class="link">Renvoyer un code</button>
</form>
<p><a href="../login">Changer de CIN</a></p>

</body>
</html>
```

**25. ADMIN_PHARMACIE · POST · HTTP 302**

```text
POST http://localhost:8080/login/otp
[["code","[masque]"],["_csrf","[masque]"]]
```

```http
HTTP 302 Found
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Content-Length: 0
Date: Thu, 10 Dec 2026 00:06:10 GMT
Expires: 0
Location: http://localhost:8080/oauth2/authorize?response_type=code&client_id=g1-portal&redirect_uri=http%3A%2F%2Flocalhost%3A5174%2Fauth%2Fcallback&scope=openid+profile&state=[masque]&code_challenge=[masque]&code_challenge_method=S256&continue
Pragma: no-cache
Referrer-Policy: same-origin
Set-Cookie: SESSION=[masque]; Path=/; HttpOnly; SameSite=Lax
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-Content-Type-Options: nosniff
X-Correlation-ID: b636a1eb-b31b-42ea-9071-ddcd3ea392fe
X-Frame-Options: DENY
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Remaining: 15
X-RateLimit-Replenish-Rate: 10
X-RateLimit-Requested-Tokens: 1
X-XSS-Protection: 0

[Corps de redirection ou réponse inaccessible à Playwright]
```

**26. ADMIN_PHARMACIE · GET · HTTP 302**

```text
GET http://localhost:8080/oauth2/authorize?response_type=code&client_id=g1-portal&redirect_uri=http%3A%2F%2Flocalhost%3A5174%2Fauth%2Fcallback&scope=openid+profile&state=[masque]&code_challenge=[masque]&code_challenge_method=S256&continue
```

```http
HTTP 302 Found
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Content-Length: 0
Date: Thu, 10 Dec 2026 00:06:10 GMT
Expires: 0
Location: http://localhost:5174/auth/callback?code=[masque]&state=[masque]
Pragma: no-cache
Referrer-Policy: same-origin
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-Content-Type-Options: nosniff
X-Correlation-ID: e8d50d68-1728-4a5b-9c20-7bb215e88d4a
X-Frame-Options: DENY
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Remaining: 19
X-RateLimit-Replenish-Rate: 10
X-RateLimit-Requested-Tokens: 1
X-XSS-Protection: 0

[Corps de redirection ou réponse inaccessible à Playwright]
```

**27. ADMIN_PHARMACIE · GET · HTTP 200**

```text
GET http://localhost:5174/auth/callback?code=[masque]&state=[masque]
```

```http
HTTP 200 OK
Cache-Control: no-cache
Connection: keep-alive
Content-Length: 661
Content-Type: text/html
Date: Thu, 10 Dec 2026 00:06:10 GMT
Etag: W/"295-p0s7WF1uq8VlS7t6GqFG1eOxLyQ"
Keep-Alive: timeout=5
Vary: Origin
Vary: Sec-Fetch-Dest

<!doctype html>
<html lang="fr">
  <head>
    <script type="module">import { injectIntoGlobalHook } from "/@react-refresh";
injectIntoGlobalHook(window);
window.$RefreshReg$ = () => {};
window.$RefreshSig$ = () => (type) => type;</script>

    <script type="module" src="/@vite/client"></script>

    <meta charset="UTF-8" />
    <meta name="viewport" content="width=device-width, initial-scale=1.0" />
    <meta name="theme-color" content="#F5F8FC" />
    <title>Smart Health Nation – Maroc 2030 | Choix de l’espace</title>
  </head>
  <body>
    <div id="root"></div>
    <script type="module" src="/src/main.tsx"></script>
  </body>
</html>
```

**28. ADMIN_PHARMACIE · POST · HTTP 200**

```text
POST http://localhost:8080/oauth2/token
[["grant_type","authorization_code"],["client_id","g1-portal"],["code","[masque]"],["redirect_uri","http://localhost:5174/auth/callback"],["code_verifier","[masque]"]]
```

```http
HTTP 200 OK
Access-Control-Allow-Origin: http://localhost:5174
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Content-Type: application/json;charset=UTF-8
Date: Thu, 10 Dec 2026 00:06:10 GMT
Expires: 0
Pragma: no-cache
Referrer-Policy: same-origin
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-Content-Type-Options: nosniff
X-Correlation-ID: c76397b0-b673-41aa-a768-378356cad9d7
X-Frame-Options: DENY
X-RateLimit-Burst-Capacity: 10
X-RateLimit-Remaining: 9
X-RateLimit-Replenish-Rate: 1
X-RateLimit-Requested-Tokens: 1
X-XSS-Protection: 0
transfer-encoding: chunked

{"access_token":"[masque]","refresh_token":"[masque]","scope":"openid profile","id_token":"[masque]","token_type":"Bearer","expires_in":900}
```

**29. SUPER_ADMIN · GET · HTTP 200**

```text
GET http://localhost:5174/
```

```http
HTTP 200 OK
Cache-Control: no-cache
Connection: keep-alive
Content-Length: 661
Content-Type: text/html
Date: Thu, 10 Dec 2026 00:06:10 GMT
Etag: W/"295-p0s7WF1uq8VlS7t6GqFG1eOxLyQ"
Keep-Alive: timeout=5
Vary: Origin
Vary: Sec-Fetch-Dest

<!doctype html>
<html lang="fr">
  <head>
    <script type="module">import { injectIntoGlobalHook } from "/@react-refresh";
injectIntoGlobalHook(window);
window.$RefreshReg$ = () => {};
window.$RefreshSig$ = () => (type) => type;</script>

    <script type="module" src="/@vite/client"></script>

    <meta charset="UTF-8" />
    <meta name="viewport" content="width=device-width, initial-scale=1.0" />
    <meta name="theme-color" content="#F5F8FC" />
    <title>Smart Health Nation – Maroc 2030 | Choix de l’espace</title>
  </head>
  <body>
    <div id="root"></div>
    <script type="module" src="/src/main.tsx"></script>
  </body>
</html>
```

**30. SUPER_ADMIN · GET · HTTP 302**

```text
GET http://localhost:8080/oauth2/authorize?response_type=code&client_id=g1-portal&redirect_uri=http%3A%2F%2Flocalhost%3A5174%2Fauth%2Fcallback&scope=openid+profile&state=[masque]&code_challenge=[masque]&code_challenge_method=S256
```

```http
HTTP 302 Found
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Content-Length: 0
Date: Thu, 10 Dec 2026 00:06:11 GMT
Expires: 0
Location: http://localhost:8080/login
Pragma: no-cache
Referrer-Policy: same-origin
Set-Cookie: SESSION=[masque]; Path=/; HttpOnly; SameSite=Lax
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-Content-Type-Options: nosniff
X-Correlation-ID: f1c517bf-0552-473b-bf13-1eebc0716108
X-Frame-Options: DENY
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Remaining: 19
X-RateLimit-Replenish-Rate: 10
X-RateLimit-Requested-Tokens: 1
X-XSS-Protection: 0

[Corps de redirection ou réponse inaccessible à Playwright]
```

**31. SUPER_ADMIN · GET · HTTP 200**

```text
GET http://localhost:8080/login
```

```http
HTTP 200 OK
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Content-Length: 1726
Content-Type: text/html;charset=UTF-8
Date: Thu, 10 Dec 2026 00:06:11 GMT
Expires: 0
Pragma: no-cache
Referrer-Policy: same-origin
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-Content-Type-Options: nosniff
X-Correlation-ID: 8dff777a-036e-4524-af99-a9ed91f4a425
X-Frame-Options: DENY
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Remaining: 18
X-RateLimit-Replenish-Rate: 10
X-RateLimit-Requested-Tokens: 1
X-XSS-Protection: 0

<!doctype html>
<html lang="fr">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <title>Connexion · Smart Health</title>
  <style>
    body { font-family: system-ui, sans-serif; max-width: 26rem; margin: 3rem auto; padding: 0 1rem; }
    label { display: block; margin-top: .75rem; }
    input { width: 100%; padding: .5rem; box-sizing: border-box; }
    button { margin-top: 1rem; padding: .5rem 1rem; }
    button.link { background: none; border: none; color: #0645ad; padding: 0; cursor: pointer; }
    details { margin-top: 2rem; }
    .error { color: #b00020; } .info { color: #1b5e20; }
  </style>
</head>
<body>
<h1>Connexion</h1>
<form method="post" action="login/otp/send">
  <label for="cin">Numéro de CIN</label>
  <input id="cin" name="cin" type="text" required autofocus autocomplete="username"
         placeholder="AB123456" maxlength="16" />
  <input name="_csrf" type="hidden" value="[masque]" />
  <button type="submit">Recevoir un code par e-mail</button>
</form>
<details>
  <summary>Administrateur</summary>
  <form method="post" action="login">
    <label for="username">E-mail</label>
    <input id="username" name="username" type="email" required autocomplete="email" />
    <label for="password">Mot de passe</label>
    <input id="password" name="password" type="password" required autocomplete="current-password" />
    <input name="_csrf" type="hidden" value="[masque]" />
    <button type="submit">Se connecter</button>
  </form>
</details>

</body>
</html>
```

**32. SUPER_ADMIN · POST · HTTP 302**

```text
POST http://localhost:8080/login
[["username","superadmin@smart-health.local"],["password","[masque]"],["_csrf","[masque]"]]
```

```http
HTTP 302 Found
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Content-Length: 0
Date: Thu, 10 Dec 2026 00:06:11 GMT
Expires: 0
Location: http://localhost:8080/oauth2/authorize?response_type=code&client_id=g1-portal&redirect_uri=http%3A%2F%2Flocalhost%3A5174%2Fauth%2Fcallback&scope=openid+profile&state=[masque]&code_challenge=[masque]&code_challenge_method=S256&continue
Pragma: no-cache
Referrer-Policy: same-origin
Set-Cookie: SESSION=[masque]; Path=/; HttpOnly; SameSite=Lax
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-Content-Type-Options: nosniff
X-Correlation-ID: 21792574-f744-476d-968f-47bae9cfc1e9
X-Frame-Options: DENY
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Remaining: 17
X-RateLimit-Replenish-Rate: 10
X-RateLimit-Requested-Tokens: 1
X-XSS-Protection: 0

[Corps de redirection ou réponse inaccessible à Playwright]
```

**33. SUPER_ADMIN · GET · HTTP 302**

```text
GET http://localhost:8080/oauth2/authorize?response_type=code&client_id=g1-portal&redirect_uri=http%3A%2F%2Flocalhost%3A5174%2Fauth%2Fcallback&scope=openid+profile&state=[masque]&code_challenge=[masque]&code_challenge_method=S256&continue
```

```http
HTTP 302 Found
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Content-Length: 0
Date: Thu, 10 Dec 2026 00:06:11 GMT
Expires: 0
Location: http://localhost:5174/auth/callback?code=[masque]&state=[masque]
Pragma: no-cache
Referrer-Policy: same-origin
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-Content-Type-Options: nosniff
X-Correlation-ID: 22bc5bc3-e196-4a8a-8114-811b4c1809ff
X-Frame-Options: DENY
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Remaining: 16
X-RateLimit-Replenish-Rate: 10
X-RateLimit-Requested-Tokens: 1
X-XSS-Protection: 0

[Corps de redirection ou réponse inaccessible à Playwright]
```

**34. SUPER_ADMIN · GET · HTTP 200**

```text
GET http://localhost:5174/auth/callback?code=[masque]&state=[masque]
```

```http
HTTP 200 OK
Cache-Control: no-cache
Connection: keep-alive
Content-Length: 661
Content-Type: text/html
Date: Thu, 10 Dec 2026 00:06:11 GMT
Etag: W/"295-p0s7WF1uq8VlS7t6GqFG1eOxLyQ"
Keep-Alive: timeout=5
Vary: Origin
Vary: Sec-Fetch-Dest

<!doctype html>
<html lang="fr">
  <head>
    <script type="module">import { injectIntoGlobalHook } from "/@react-refresh";
injectIntoGlobalHook(window);
window.$RefreshReg$ = () => {};
window.$RefreshSig$ = () => (type) => type;</script>

    <script type="module" src="/@vite/client"></script>

    <meta charset="UTF-8" />
    <meta name="viewport" content="width=device-width, initial-scale=1.0" />
    <meta name="theme-color" content="#F5F8FC" />
    <title>Smart Health Nation – Maroc 2030 | Choix de l’espace</title>
  </head>
  <body>
    <div id="root"></div>
    <script type="module" src="/src/main.tsx"></script>
  </body>
</html>
```

**35. SUPER_ADMIN · POST · HTTP 200**

```text
POST http://localhost:8080/oauth2/token
[["grant_type","authorization_code"],["client_id","g1-portal"],["code","[masque]"],["redirect_uri","http://localhost:5174/auth/callback"],["code_verifier","[masque]"]]
```

```http
HTTP 200 OK
Access-Control-Allow-Origin: http://localhost:5174
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Content-Type: application/json;charset=UTF-8
Date: Thu, 10 Dec 2026 00:06:11 GMT
Expires: 0
Pragma: no-cache
Referrer-Policy: same-origin
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-Content-Type-Options: nosniff
X-Correlation-ID: 365c941b-f7bf-4944-8101-a45ae86fd1a0
X-Frame-Options: DENY
X-RateLimit-Burst-Capacity: 10
X-RateLimit-Remaining: 9
X-RateLimit-Replenish-Rate: 1
X-RateLimit-Requested-Tokens: 1
X-XSS-Protection: 0
transfer-encoding: chunked

{"access_token":"[masque]","refresh_token":"[masque]","scope":"openid profile","id_token":"[masque]","token_type":"Bearer","expires_in":900}
```

##### Reprise TC-18 et deux décisions via le portail

Observations de l’interface :

```json
[
  {
    "case": "TC-17",
    "role": "AGENT_AMO",
    "claims": {
      "sub": "g1-tc01-amo@example.test",
      "roles": [
        "AGENT_AMO"
      ],
      "exp": 1796862158
    },
    "cards": [
      "",
      "2",
      "Gg1-tc01-amo@example.testg1-tc01-amo@example.test",
      "Assurance maladie3Inspecteur AMOConsultez les FSE signalées et enregistrez vos décisions de contrôle.Accéder à l’espace→Raccourci clavier : touche 3"
    ],
    "summary": "Plateforme hospitalière nationale · Maroc 2030\n2\nG\ng1-tc01-amo@example.test\ng1-tc01-amo@example.test\nBonjour, où travaillez-vous aujourd’hui ?\n\nSélectionnez l’espace auquel vous souhaitez accéder.\n\nAssurance maladie\n3\n\nInspecteur AMO\n\nConsultez les FSE signalées et enregistrez vos décisions de contrôle.\n\nAccéder à l’espace\n→\nRaccourci clavier : touche 3\nActivité récente\nReprendre où vous en étiez\n\nRetrouvez vos derniers dossiers en un clic."
  },
  {
    "case": "TC-17",
    "action": "navigation Inspecteur AMO via popup",
    "url": "http://localhost:5173/inspecteur-amo",
    "jetonTransmis": true
  },
  {
    "case": "TC-18",
    "action": "FSE synthetiques",
    "result": [
      {
        "id": "FSE-G1-TC18-APPROVE-20261209",
        "status": 201
      },
      {
        "id": "FSE-G1-TC18-REJECT-20261209",
        "status": 201
      }
    ]
  },
  {
    "case": "TC-18",
    "action": "indicateurs et file",
    "kpis": [
      "En attente de revue3",
      "Alertes à haut risque3",
      "Approuvés aujourd’hui0",
      "Rejetés aujourd’hui0",
      "Montant en revue315,00 MAD"
    ],
    "queue": [
      "FSE-G1-TC18-REJECT-2026120974 %INS INS-MA-2026-88492014 · INPE 045129800Facturé 460,00 MAD · Part AMO 105,00 MADVérifiéEn revue",
      "FSE-G1-TC18-APPROVE-2026120974 %INS INS-MA-2026-88492014 · INPE 045129800Facturé 455,00 MAD · Part AMO 105,00 MADVérifiéEn revue",
      "FSE-G1-TC07-2026120970 %INS INS-MA-2026-88492014 · INPE 045129800Facturé 250,00 MAD · Part AMO 105,00 MADAbsent — acte fantômeEn revue"
    ]
  },
  {
    "case": "TC-18",
    "action": "APPROVED",
    "id": "FSE-G1-TC18-APPROVE-20261209",
    "reasons": [
      "Acte déjà facturé pour cette consultation.REGLE · observé ALERTE · 0.0 pts",
      "Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)SHAP · observé 1.00 · +40.7 pts",
      "Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)SHAP · observé 3.03 · +21.9 pts",
      "Fréquence anormale de consultations/actes sur 30 jours pour cet INSSHAP · observé 3.00 · +2.8 pts",
      "Volume journalier d'actes suspect pour ce praticien (INPE)SHAP · observé 15.00 · +1.1 pts",
      "Cumul inhabituel d'actes NGAP sur une même Feuille de Soins ÉlectroniqueSHAP · observé 1.00 · +0.5 pts"
    ],
    "http": 200,
    "filter": "APPROVED",
    "audit": false
  },
  {
    "case": "TC-18",
    "action": "REJECTED",
    "id": "FSE-G1-TC18-REJECT-20261209",
    "reasons": [
      "Acte déjà facturé pour cette consultation.REGLE · observé ALERTE · 0.0 pts",
      "Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)SHAP · observé 1.00 · +40.7 pts",
      "Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)SHAP · observé 3.07 · +21.9 pts",
      "Fréquence anormale de consultations/actes sur 30 jours pour cet INSSHAP · observé 3.00 · +2.8 pts",
      "Volume journalier d'actes suspect pour ce praticien (INPE)SHAP · observé 15.00 · +1.1 pts",
      "Cumul inhabituel d'actes NGAP sur une même Feuille de Soins ÉlectroniqueSHAP · observé 1.00 · +0.5 pts"
    ],
    "http": 200,
    "filter": "REJECTED",
    "audit": false
  }
]
```

Console et échecs réseau :

```json
[
  {
    "role": "AGENT_AMO",
    "type": "debug",
    "text": "[vite] connecting...",
    "url": "http://localhost:5174/@vite/client"
  },
  {
    "role": "AGENT_AMO",
    "type": "debug",
    "text": "[vite] connected.",
    "url": "http://localhost:5174/@vite/client"
  },
  {
    "role": "AGENT_AMO",
    "type": "info",
    "text": "%cDownload the React DevTools for a better development experience: https://react.dev/link/react-devtools font-weight:bold",
    "url": "http://localhost:5174/node_modules/.vite/deps/react-dom_client.js?v=e96f1b38"
  },
  {
    "role": "AGENT_AMO",
    "type": "error",
    "text": "Failed to load resource: the server responded with a status of 404 (Not Found)",
    "url": "http://localhost:5174/favicon.ico"
  },
  {
    "role": "AGENT_AMO",
    "type": "error",
    "text": "Failed to load resource: the server responded with a status of 401 (Unauthorized)",
    "url": "http://localhost:8080/favicon.ico"
  },
  {
    "role": "AGENT_AMO",
    "type": "info",
    "text": "Autofocus processing was blocked because a document already has a focused element.",
    "url": "http://localhost:8080/login"
  },
  {
    "role": "AGENT_AMO",
    "type": "error",
    "text": "Failed to load resource: the server responded with a status of 401 (Unauthorized)",
    "url": "http://localhost:8080/favicon.ico"
  },
  {
    "role": "AGENT_AMO",
    "type": "debug",
    "text": "[vite] connecting...",
    "url": "http://localhost:5174/@vite/client"
  },
  {
    "role": "AGENT_AMO",
    "type": "debug",
    "text": "[vite] connected.",
    "url": "http://localhost:5174/@vite/client"
  },
  {
    "role": "AGENT_AMO",
    "type": "info",
    "text": "%cDownload the React DevTools for a better development experience: https://react.dev/link/react-devtools font-weight:bold",
    "url": "http://localhost:5174/node_modules/.vite/deps/react-dom_client.js?v=e96f1b38"
  },
  {
    "role": "AGENT_AMO",
    "type": "debug",
    "text": "[vite] connecting...",
    "url": "http://localhost:5173/@vite/client"
  },
  {
    "role": "AGENT_AMO",
    "type": "info",
    "text": "%cDownload the React DevTools for a better development experience: https://react.dev/link/react-devtools font-weight:bold",
    "url": "http://localhost:5173/node_modules/.vite/deps/react-dom_client.js?v=0a8f9556"
  },
  {
    "role": "AGENT_AMO",
    "type": "debug",
    "text": "[vite] connected.",
    "url": "http://localhost:5173/@vite/client"
  },
  {
    "role": "AGENT_AMO",
    "type": "error",
    "text": "Failed to load resource: the server responded with a status of 404 (Not Found)",
    "url": "http://localhost:5173/favicon.ico"
  }
]
```

Requêtes et réponses observées :

**1. AGENT_AMO · GET · HTTP 200**

```text
GET http://localhost:5174/
```

```http
HTTP 200 OK
Cache-Control: no-cache
Connection: keep-alive
Content-Length: 661
Content-Type: text/html
Date: Thu, 10 Dec 2026 00:07:35 GMT
Etag: W/"295-p0s7WF1uq8VlS7t6GqFG1eOxLyQ"
Keep-Alive: timeout=5
Vary: Origin
Vary: Sec-Fetch-Dest

<!doctype html>
<html lang="fr">
  <head>
    <script type="module">import { injectIntoGlobalHook } from "/@react-refresh";
injectIntoGlobalHook(window);
window.$RefreshReg$ = () => {};
window.$RefreshSig$ = () => (type) => type;</script>

    <script type="module" src="/@vite/client"></script>

    <meta charset="UTF-8" />
    <meta name="viewport" content="width=device-width, initial-scale=1.0" />
    <meta name="theme-color" content="#F5F8FC" />
    <title>Smart Health Nation – Maroc 2030 | Choix de l’espace</title>
  </head>
  <body>
    <div id="root"></div>
    <script type="module" src="/src/main.tsx"></script>
  </body>
</html>
```

**2. AGENT_AMO · GET · HTTP 302**

```text
GET http://localhost:8080/oauth2/authorize?response_type=code&client_id=g1-portal&redirect_uri=http%3A%2F%2Flocalhost%3A5174%2Fauth%2Fcallback&scope=openid+profile&state=[masque]&code_challenge=[masque]&code_challenge_method=S256
```

```http
HTTP 302 Found
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Content-Length: 0
Date: Thu, 10 Dec 2026 00:07:36 GMT
Expires: 0
Location: http://localhost:8080/login
Pragma: no-cache
Referrer-Policy: same-origin
Set-Cookie: SESSION=[masque]; Path=/; HttpOnly; SameSite=Lax
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-Content-Type-Options: nosniff
X-Correlation-ID: 97984cb7-b001-48db-8a62-3d82b77ae24b
X-Frame-Options: DENY
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Remaining: 19
X-RateLimit-Replenish-Rate: 10
X-RateLimit-Requested-Tokens: 1
X-XSS-Protection: 0

[Corps de redirection ou réponse inaccessible à Playwright]
```

**3. AGENT_AMO · GET · HTTP 200**

```text
GET http://localhost:8080/login
```

```http
HTTP 200 OK
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Content-Length: 1726
Content-Type: text/html;charset=UTF-8
Date: Thu, 10 Dec 2026 00:07:36 GMT
Expires: 0
Pragma: no-cache
Referrer-Policy: same-origin
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-Content-Type-Options: nosniff
X-Correlation-ID: 38bebda7-44c4-45fb-8a1f-9113dd6e7062
X-Frame-Options: DENY
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Remaining: 18
X-RateLimit-Replenish-Rate: 10
X-RateLimit-Requested-Tokens: 1
X-XSS-Protection: 0

<!doctype html>
<html lang="fr">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <title>Connexion · Smart Health</title>
  <style>
    body { font-family: system-ui, sans-serif; max-width: 26rem; margin: 3rem auto; padding: 0 1rem; }
    label { display: block; margin-top: .75rem; }
    input { width: 100%; padding: .5rem; box-sizing: border-box; }
    button { margin-top: 1rem; padding: .5rem 1rem; }
    button.link { background: none; border: none; color: #0645ad; padding: 0; cursor: pointer; }
    details { margin-top: 2rem; }
    .error { color: #b00020; } .info { color: #1b5e20; }
  </style>
</head>
<body>
<h1>Connexion</h1>
<form method="post" action="login/otp/send">
  <label for="cin">Numéro de CIN</label>
  <input id="cin" name="cin" type="text" required autofocus autocomplete="username"
         placeholder="AB123456" maxlength="16" />
  <input name="_csrf" type="hidden" value="[masque]" />
  <button type="submit">Recevoir un code par e-mail</button>
</form>
<details>
  <summary>Administrateur</summary>
  <form method="post" action="login">
    <label for="username">E-mail</label>
    <input id="username" name="username" type="email" required autocomplete="email" />
    <label for="password">Mot de passe</label>
    <input id="password" name="password" type="password" required autocomplete="current-password" />
    <input name="_csrf" type="hidden" value="[masque]" />
    <button type="submit">Se connecter</button>
  </form>
</details>

</body>
</html>
```

**4. AGENT_AMO · POST · HTTP 302**

```text
POST http://localhost:8080/login/otp/send
[["cin","QA260001"],["_csrf","[masque]"]]
```

```http
HTTP 302 Found
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Content-Language: en-US
Content-Length: 0
Date: Thu, 10 Dec 2026 00:07:37 GMT
Expires: 0
Location: http://localhost:8080/login/otp
Pragma: no-cache
Referrer-Policy: same-origin
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-Content-Type-Options: nosniff
X-Correlation-ID: d786124f-f5d8-4220-a5d4-f451abfa6c82
X-Frame-Options: DENY
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Remaining: 19
X-RateLimit-Replenish-Rate: 10
X-RateLimit-Requested-Tokens: 1
X-XSS-Protection: 0

[Corps de redirection ou réponse inaccessible à Playwright]
```

**5. AGENT_AMO · GET · HTTP 200**

```text
GET http://localhost:8080/login/otp
```

```http
HTTP 200 OK
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Content-Length: 1630
Content-Type: text/html;charset=UTF-8
Date: Thu, 10 Dec 2026 00:07:37 GMT
Expires: 0
Pragma: no-cache
Referrer-Policy: same-origin
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-Content-Type-Options: nosniff
X-Correlation-ID: e5e38bc1-0ad2-4943-ac2c-b770cf1c10a7
X-Frame-Options: DENY
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Remaining: 18
X-RateLimit-Replenish-Rate: 10
X-RateLimit-Requested-Tokens: 1
X-XSS-Protection: 0

<!doctype html>
<html lang="fr">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <title>Code de connexion · Smart Health</title>
  <style>
    body { font-family: system-ui, sans-serif; max-width: 26rem; margin: 3rem auto; padding: 0 1rem; }
    label { display: block; margin-top: .75rem; }
    input { width: 100%; padding: .5rem; box-sizing: border-box; }
    button { margin-top: 1rem; padding: .5rem 1rem; }
    button.link { background: none; border: none; color: #0645ad; padding: 0; cursor: pointer; }
    details { margin-top: 2rem; }
    .error { color: #b00020; } .info { color: #1b5e20; }
  </style>
</head>
<body>
<p class="info">Si un compte correspond au CIN QA260001, un code a été envoyé à son adresse e-mail.</p><h1>Code de connexion</h1>
<form method="post" action="otp">
  <label for="code">Code reçu par e-mail</label>
  <input id="code" name="code" type="text" inputmode="numeric" pattern="[0-9]*" required autofocus
         autocomplete="one-time-code" maxlength="10" />
  <input name="_csrf" type="hidden" value="[masque]" />
  <button type="submit">Se connecter</button>
</form>
<form method="post" action="otp/send">
  <input name="cin" type="hidden" value="QA260001" />
  <input name="_csrf" type="hidden" value="[masque]" />
  <button type="submit" class="link">Renvoyer un code</button>
</form>
<p><a href="../login">Changer de CIN</a></p>

</body>
</html>
```

**6. AGENT_AMO · POST · HTTP 302**

```text
POST http://localhost:8080/login/otp
[["code","[masque]"],["_csrf","[masque]"]]
```

```http
HTTP 302 Found
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Content-Length: 0
Date: Thu, 10 Dec 2026 00:07:37 GMT
Expires: 0
Location: http://localhost:8080/oauth2/authorize?response_type=code&client_id=g1-portal&redirect_uri=http%3A%2F%2Flocalhost%3A5174%2Fauth%2Fcallback&scope=openid+profile&state=[masque]&code_challenge=[masque]&code_challenge_method=S256&continue
Pragma: no-cache
Referrer-Policy: same-origin
Set-Cookie: SESSION=[masque]; Path=/; HttpOnly; SameSite=Lax
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-Content-Type-Options: nosniff
X-Correlation-ID: 72938751-504f-4383-9d86-d0c36573e8b6
X-Frame-Options: DENY
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Remaining: 17
X-RateLimit-Replenish-Rate: 10
X-RateLimit-Requested-Tokens: 1
X-XSS-Protection: 0

[Corps de redirection ou réponse inaccessible à Playwright]
```

**7. AGENT_AMO · GET · HTTP 302**

```text
GET http://localhost:8080/oauth2/authorize?response_type=code&client_id=g1-portal&redirect_uri=http%3A%2F%2Flocalhost%3A5174%2Fauth%2Fcallback&scope=openid+profile&state=[masque]&code_challenge=[masque]&code_challenge_method=S256&continue
```

```http
HTTP 302 Found
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Content-Length: 0
Date: Thu, 10 Dec 2026 00:07:37 GMT
Expires: 0
Location: http://localhost:5174/auth/callback?code=[masque]&state=[masque]
Pragma: no-cache
Referrer-Policy: same-origin
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-Content-Type-Options: nosniff
X-Correlation-ID: 22da90cf-f42d-4eeb-a667-3c3a8db6799e
X-Frame-Options: DENY
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Remaining: 16
X-RateLimit-Replenish-Rate: 10
X-RateLimit-Requested-Tokens: 1
X-XSS-Protection: 0

[Corps de redirection ou réponse inaccessible à Playwright]
```

**8. AGENT_AMO · GET · HTTP 200**

```text
GET http://localhost:5174/auth/callback?code=[masque]&state=[masque]
```

```http
HTTP 200 OK
Cache-Control: no-cache
Connection: keep-alive
Content-Length: 661
Content-Type: text/html
Date: Thu, 10 Dec 2026 00:07:37 GMT
Etag: W/"295-p0s7WF1uq8VlS7t6GqFG1eOxLyQ"
Keep-Alive: timeout=5
Vary: Origin
Vary: Sec-Fetch-Dest

<!doctype html>
<html lang="fr">
  <head>
    <script type="module">import { injectIntoGlobalHook } from "/@react-refresh";
injectIntoGlobalHook(window);
window.$RefreshReg$ = () => {};
window.$RefreshSig$ = () => (type) => type;</script>

    <script type="module" src="/@vite/client"></script>

    <meta charset="UTF-8" />
    <meta name="viewport" content="width=device-width, initial-scale=1.0" />
    <meta name="theme-color" content="#F5F8FC" />
    <title>Smart Health Nation – Maroc 2030 | Choix de l’espace</title>
  </head>
  <body>
    <div id="root"></div>
    <script type="module" src="/src/main.tsx"></script>
  </body>
</html>
```

**9. AGENT_AMO · POST · HTTP 200**

```text
POST http://localhost:8080/oauth2/token
[["grant_type","authorization_code"],["client_id","g1-portal"],["code","[masque]"],["redirect_uri","http://localhost:5174/auth/callback"],["code_verifier","[masque]"]]
```

```http
HTTP 200 OK
Access-Control-Allow-Origin: http://localhost:5174
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Content-Type: application/json;charset=UTF-8
Date: Thu, 10 Dec 2026 00:07:38 GMT
Expires: 0
Pragma: no-cache
Referrer-Policy: same-origin
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-Content-Type-Options: nosniff
X-Correlation-ID: d127aee8-08d8-4adb-bf4e-4b7aa8bdc0f9
X-Frame-Options: DENY
X-RateLimit-Burst-Capacity: 10
X-RateLimit-Remaining: 9
X-RateLimit-Replenish-Rate: 1
X-RateLimit-Requested-Tokens: 1
X-XSS-Protection: 0
transfer-encoding: chunked

{"access_token":"[masque]","refresh_token":"[masque]","scope":"openid profile","id_token":"[masque]","token_type":"Bearer","expires_in":900}
```

**10. AGENT_AMO · GET · HTTP 200**

```text
GET http://localhost:5173/inspecteur-amo
```

```http
HTTP 200 OK
Cache-Control: no-cache
Connection: keep-alive
Content-Length: 938
Content-Type: text/html
Date: Thu, 10 Dec 2026 00:07:38 GMT
Etag: W/"3aa-LycoJFa2NRygJXSz6IgJNmTDhtk"
Keep-Alive: timeout=5
Vary: Origin

<!doctype html>
<html lang="fr">
  <head>
    <script type="module">import { injectIntoGlobalHook } from "/@react-refresh";
injectIntoGlobalHook(window);
window.$RefreshReg$ = () => {};
window.$RefreshSig$ = () => (type) => type;</script>

    <script type="module" src="/@vite/client"></script>

    <meta charset="UTF-8" />
    <meta name="viewport" content="width=device-width, initial-scale=1.0" />
    <title>Maroc Smart Health Nation 2030 — Portail G1</title>
    <link rel="preconnect" href="https://fonts.googleapis.com" />
    <link rel="preconnect" href="https://fonts.gstatic.com" crossorigin />
    <link
      href="https://fonts.googleapis.com/css2?family=Inter:wght@300;400;500;600;700;800&family=Plus+Jakarta+Sans:wght@400;500;600;700;800&display=swap"
      rel="stylesheet"
    />
  </head>
  <body>
    <div id="root"></div>
    <script type="module" src="/src/main.tsx"></script>
  </body>
</html>
```

**11. AGENT_AMO · GET · HTTP 200**

```text
GET http://localhost:5173/api/v1/fraud/cases?statut=AUTO_APPROVED&limit=100&offset=0
```

```http
HTTP 200 OK
cache-control: no-cache, no-store, max-age=0, must-revalidate
connection: close
content-length: 9949
content-type: application/json
date: Thu, 10 Dec 2026 00:07:38 GMT
expires: 0
pragma: no-cache
referrer-policy: same-origin
server: uvicorn
vary: Origin, Access-Control-Request-Method, Access-Control-Request-Headers
x-content-type-options: nosniff
x-correlation-id: 46a28754-f729-4576-bff6-9096890a431e
x-frame-options: DENY
x-xss-protection: 0

[{"id":"573bbf27-d0ac-4146-bbac-0958e67b8817","fse_id":"DEMO-b20542c4-583f-44b2-862e-20f6cc83dae1","statut":"AUTO_APPROVED","evaluation":{"statut_controle":"OK","motif":"Consultation correspondante trouvée dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":true,"date":true,"actes":true,"validite_inpe":true,"montant":true,"base_tnr":true,"double_facturation":true,"frequence":true},"scoring":{"risk_score":0.19,"fraud_score":0.19,"risk_level":"LOW","top_reasons":[{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":1.6666666666666667,"impact":0.0922,"source":"SHAP"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.0205,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0188,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":1.0,"impact":-0.007,"source":"SHAP"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":0.12,"impact":-0.0045,"source":"SHAP"}]},"dpi_statut":"VERIFIE","encounter_id":"ENC-2026-00412","demonstration":true,"ins":"INS-MA-2026-88492014","inpe_praticien":"INPE-0451298","montant_total_facture":250.0,"base_tnr":150.0},"montant":"105.0","cree_le":"2026-12-05T21:21:08.809839+00:00","decide_le":null,"decide_par":null,"justification":null},{"id":"f244220a-3733-4495-90cf-55076a9acd04","fse_id":"DEMO-3984c8e8-4512-4d47-b6ab-5d348152d6b3","statut":"AUTO_APPROVED","evaluation":{"statut_controle":"OK","motif":"Consultation correspondante trouvée dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":true,"date":true,"actes":true,"validite_inpe":true,"montant":true,"base_tnr":true,"double_facturation":true,"frequence":true},"scoring":{"risk_score":0.19,"fraud_score":0.19,"risk_level":"LOW","top_reasons":[{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":1.6666666666666667,"impact":0.0922,"source":"SHAP"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.0205,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0188,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":1.0,"impact":-0.007,"source":"SHAP"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":0.12,"impact":-0.0045,"source":"SHAP"}]},"dpi_statut":"VERIFIE","encounter_id":"ENC-2026-00412","demonstration":true,"ins":"INS-MA-2026-88492014","inpe_praticien":"INPE-0451298","montant_total_facture":250.0,"base_tnr":150.0},"montant":"105.0","cree_le":"2026-12-05T21:35:18.443598+00:00","decide_le":null,"decide_par":null,"justification":null},{"id":"a97be9ee-3288-477a-8b49-88190565c577","fse_id":"DEMO-f3e48ffa-c684-4eaf-a217-10927e32491b","statut":"AUTO_APPROVED","evaluation":{"statut_controle":"OK","motif":"Consultation correspondante trouvée dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":true,"date":true,"actes":true,"validite_inpe":true,"montant":true,"base_tnr":true,"double_facturation":true,"frequence":true},"scoring":{"risk_score":0.19,"fraud_score":0.19,"risk_level":"LOW","top_reasons":[{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":1.6666666666666667,"impact":0.0922,"source":"SHAP"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.0205,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0188,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":1.0,"impact":-0.007,"source":"SHAP"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":0.12,"impact":-0.0045,"source":"SHAP"}]},"dpi_statut":"VERIFIE","encounter_id":"ENC-2026-00412","demonstration":true,"ins":"INS-MA-2026-88492014","inpe_praticien":"INPE-0451298","montant_total_facture":250.0,"base_tnr":150.0},"montant":"105.0","cree_le":"2026-12-05T21:35:30.573203+00:00","decide_le":null,"decide_par":null,"justification":null},{"id":"da4b5541-cce6-4e04-afa9-0916c34b029c","fse_id":"DEMO-02bb01da-2f85-47e4-ad32-c55a78a8ea26","statut":"AUTO_APPROVED","evaluation":{"statut_controle":"OK","motif":"Consultation correspondante trouvée dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":true,"date":true,"actes":true,"validite_inpe":true,"montant":true,"base_tnr":true,"double_facturation":true,"frequence":true},"scoring":{"risk_score":0.19,"fraud_score":0.19,"risk_level":"LOW","top_reasons":[{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":1.6666666666666667,"impact":0.0922,"source":"SHAP"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.0205,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0188,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":1.0,"impact":-0.007,"source":"SHAP"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":0.12,"impact":-0.0045,"source":"SHAP"}]},"dpi_statut":"VERIFIE","encounter_id":"ENC-2026-00412","demonstration":true,"ins":"INS-MA-2026-88492014","inpe_praticien":"INPE-0451298","montant_total_facture":250.0,"base_tnr":150.0},"montant":"105.0","cree_le":"2026-12-05T21:35:47.521783+00:00","decide_le":null,"decide_par":null,"justification":null},{"id":"df7ef2e7-5b81-43fc-9794-bd01064fdb53","fse_id":"DEMO-3426bd97-a516-4748-b2a6-1ff2443a6d84","statut":"AUTO_APPROVED","evaluation":{"statut_controle":"OK","motif":"Consultation correspondante trouvée dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":true,"date":true,"actes":true,"validite_inpe":true,"montant":true,"base_tnr":true,"double_facturation":true,"frequence":true},"scoring":{"risk_score":0.19,"fraud_score":0.19,"risk_level":"LOW","top_reasons":[{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":1.6666666666666667,"impact":0.0922,"source":"SHAP"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.0205,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0188,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":1.0,"impact":-0.007,"source":"SHAP"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":0.12,"impact":-0.0045,"source":"SHAP"}]},"dpi_statut":"VERIFIE","encounter_id":"ENC-2026-00412","demonstration":true,"ins":"INS-MA-2026-88492014","inpe_praticien":"INPE-0451298","montant_total_facture":250.0,"base_tnr":150.0},"montant":"105.0","cree_le":"2026-12-05T21:35:55.094775+00:00","decide_le":null,"decide_par":null,"justification":null},{"id":"536f6ff3-59c4-473f-a2cd-f3915afb70e4","fse_id":"FSE-G1-TC10-20261209","statut":"AUTO_APPROVED","evaluation":{"statut_controle":"OK","motif":"Consultation correspondante trouvée dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":true,"date":true,"actes":true,"validite_inpe":true,"montant":null,"base_tnr":null,"double_facturation":true,"frequence":true},"scoring":{"risk_score":0.13,"fraud_score":0.13,"risk_level":"LOW","top_reasons":[{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.03,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0167,"source":"SHAP"},{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":1.0,"impact":0.0133,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":1.0,"impact":-0.0025,"source":"SHAP"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":0.12,"impact":0.0025,"source":"SHAP"}]},"dpi_statut":"VERIFIE","encounter_id":"ENC-G1-TC10-20261209","demonstration":false,"ins":"INS-MA-2026-88492014","inpe_praticien":"045129800","montant_total_facture":150.0,"base_tnr":150.0},"montant":"105","cree_le":"2026-12-09T23:50:16.246193+00:00","decide_le":null,"decide_par":null,"justification":null}]
```

**12. AGENT_AMO · GET · HTTP 200**

```text
GET http://localhost:5173/api/v1/fraud/cases?statut=REJECTED&limit=100&offset=0
```

```http
HTTP 200 OK
cache-control: no-cache, no-store, max-age=0, must-revalidate
connection: close
content-length: 3016
content-type: application/json
date: Thu, 10 Dec 2026 00:07:38 GMT
expires: 0
pragma: no-cache
referrer-policy: same-origin
server: uvicorn
vary: Origin, Access-Control-Request-Method, Access-Control-Request-Headers
x-content-type-options: nosniff
x-correlation-id: 3bae649f-dc40-40c9-9445-c6d7a76aad57
x-frame-options: DENY
x-xss-protection: 0

[{"id":"2760b823-0d27-4e93-82ac-c1e363a8d535","fse_id":"DEMO-a4e0bd12-6c30-4fd0-a572-cea6e018b890","statut":"REJECTED","evaluation":{"statut_controle":"ALERTE","motif":"Consultation facturée sans trace correspondante dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":null,"praticien":null,"date":null,"actes":null,"validite_inpe":true,"montant":true,"base_tnr":true,"double_facturation":null,"frequence":null},"scoring":{"risk_score":0.7,"fraud_score":0.7,"risk_level":"HIGH","top_reasons":[{"feature":"controle","libelle":"Consultation facturée sans trace correspondante dans le DPI","valeur":"ALERTE","impact":0.51,"source":"REGLE"},{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":1.6666666666666667,"impact":0.0922,"source":"SHAP"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.0205,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0188,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":1.0,"impact":-0.007,"source":"SHAP"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":0.12,"impact":-0.0045,"source":"SHAP"}]},"dpi_statut":"ABSENT","encounter_id":null,"demonstration":true,"ins":"INS-MA-2026-88492014","inpe_praticien":"INPE-0451298","montant_total_facture":250.0,"base_tnr":150.0},"montant":"105.0","cree_le":"2026-12-05T21:35:47.697702+00:00","decide_le":"2026-12-05T21:36:07.701164+00:00","decide_par":"3","justification":"rejeter"},{"id":"45ed89e4-988d-41fe-b106-ab1cf23d540c","fse_id":"FSE-G1-TC12-20261209","statut":"REJECTED","evaluation":{"statut_controle":"CONTROLE_NON_EFFECTUE","motif":"Accès refusé par le patient. Contrôle clinique non effectué.","controles":{"consentement_dpi":false,"aiTrainingAllowed":false,"patient":null,"praticien":null,"date":null,"actes":null,"validite_inpe":true,"montant":null,"base_tnr":null,"double_facturation":null,"frequence":null},"scoring":{"risk_score":0.4,"fraud_score":0.4,"risk_level":"MEDIUM","top_reasons":[{"feature":"controle","libelle":"Accès refusé par le patient. Contrôle clinique non effectué.","valeur":"CONTROLE_NON_EFFECTUE","impact":0.4,"source":"REGLE"},{"feature":"consentement_ia","libelle":"Consentement IA non confirmé","valeur":false,"impact":null,"source":"REGLE"}]},"dpi_statut":"ACCES_REFUSE","encounter_id":null,"demonstration":false,"ins":"INS-MA-2026-77120345","inpe_praticien":"045129800","montant_total_facture":150.0,"base_tnr":150.0},"montant":"150","cree_le":"2026-12-09T23:50:16.536144+00:00","decide_le":"2026-12-09T23:51:53.140310+00:00","decide_par":"2","justification":"Motif de rejet de la FSE synthetique TC-12."}]
```

**13. AGENT_AMO · GET · HTTP 200**

```text
GET http://localhost:5173/api/v1/fraud/cases?statut=APPROVED&limit=100&offset=0
```

```http
HTTP 200 OK
cache-control: no-cache, no-store, max-age=0, must-revalidate
connection: close
content-length: 7241
content-type: application/json
date: Thu, 10 Dec 2026 00:07:38 GMT
expires: 0
pragma: no-cache
referrer-policy: same-origin
server: uvicorn
vary: Origin, Access-Control-Request-Method, Access-Control-Request-Headers
x-content-type-options: nosniff
x-correlation-id: ac05e1e2-3e00-4f55-ab7c-19cf47e0efeb
x-frame-options: DENY
x-xss-protection: 0

[{"id":"100063ee-2503-4bd8-adbb-72b82209db3f","fse_id":"DEMO-594527e7-3242-4862-a4b6-2d122b575061","statut":"APPROVED","evaluation":{"statut_controle":"ALERTE","motif":"Consultation facturée sans trace correspondante dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":null,"praticien":null,"date":null,"actes":null,"validite_inpe":true,"montant":true,"base_tnr":true,"double_facturation":null,"frequence":null},"scoring":{"risk_score":0.7,"fraud_score":0.7,"risk_level":"HIGH","top_reasons":[{"feature":"controle","libelle":"Consultation facturée sans trace correspondante dans le DPI","valeur":"ALERTE","impact":0.51,"source":"REGLE"},{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":1.6666666666666667,"impact":0.0922,"source":"SHAP"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.0205,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0188,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":1.0,"impact":-0.007,"source":"SHAP"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":0.12,"impact":-0.0045,"source":"SHAP"}]},"dpi_statut":"ABSENT","encounter_id":null,"demonstration":true,"ins":"INS-MA-2026-88492014","inpe_praticien":"INPE-0451298","montant_total_facture":250.0,"base_tnr":150.0},"montant":"105.0","cree_le":"2026-12-05T21:21:09.043689+00:00","decide_le":"2026-12-05T21:35:50.967419+00:00","decide_par":"3","justification":"je teste"},{"id":"a021b89a-b6fe-497f-be09-19f9015e40b5","fse_id":"FSE-VERIFICATION-309bc82337f7","statut":"APPROVED","evaluation":{"statut_controle":"ALERTE","motif":"Consultation facturée sans trace correspondante dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":false,"date":false,"actes":true,"validite_inpe":null,"montant":false,"base_tnr":true,"double_facturation":null,"frequence":null},"scoring":{"risk_score":0.7,"fraud_score":0.7,"risk_level":"HIGH","top_reasons":[{"feature":"controle","libelle":"Consultation facturée sans trace correspondante dans le DPI","valeur":"ALERTE","impact":0.57,"source":"REGLE"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.03,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0167,"source":"SHAP"},{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":1.0,"impact":0.0133,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":1.0,"impact":-0.0025,"source":"SHAP"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":0.12,"impact":0.0025,"source":"SHAP"}]},"dpi_statut":"ABSENT","encounter_id":null,"demonstration":false,"ins":"INS-MA-2026-88492014","inpe_praticien":"045123789","montant_total_facture":150.0,"base_tnr":150.0},"montant":"105","cree_le":"2026-12-05T21:21:10.752021+00:00","decide_le":"2026-12-05T21:21:10.908573+00:00","decide_par":"2","justification":"Validation de la fiche fictive de verification."},{"id":"9be05f2c-8024-4159-91e3-1924867e5122","fse_id":"FSE-VERIFICATION-2c56b46e2395","statut":"APPROVED","evaluation":{"statut_controle":"ALERTE","motif":"Consultation facturée sans trace correspondante dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":false,"date":false,"actes":true,"validite_inpe":null,"montant":false,"base_tnr":true,"double_facturation":null,"frequence":null},"scoring":{"risk_score":0.7,"fraud_score":0.7,"risk_level":"HIGH","top_reasons":[{"feature":"controle","libelle":"Consultation facturée sans trace correspondante dans le DPI","valeur":"ALERTE","impact":0.57,"source":"REGLE"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.03,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0167,"source":"SHAP"},{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":1.0,"impact":0.0133,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":1.0,"impact":-0.0025,"source":"SHAP"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":0.12,"impact":0.0025,"source":"SHAP"}]},"dpi_statut":"ABSENT","encounter_id":null,"demonstration":false,"ins":"INS-MA-2026-88492014","inpe_praticien":"045123789","montant_total_facture":150.0,"base_tnr":150.0},"montant":"105","cree_le":"2026-12-05T21:35:49.126926+00:00","decide_le":"2026-12-05T21:35:49.830502+00:00","decide_par":"4","justification":"Validation de la fiche fictive de verification."},{"id":"36db96ce-4a58-4185-841d-5517ce79f85b","fse_id":"FSE-G1-TC11-20261209","statut":"APPROVED","evaluation":{"statut_controle":"OK","motif":"Consultation correspondante trouvée dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":true,"date":true,"actes":true,"validite_inpe":true,"montant":null,"base_tnr":null,"double_facturation":true,"frequence":true},"scoring":{"risk_score":0.72,"fraud_score":0.72,"risk_level":"HIGH","top_reasons":[{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":1.0,"impact":0.4025,"source":"SHAP"},{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":3.0,"impact":0.2258,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0142,"source":"SHAP"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.0058,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":2.0,"impact":0.0017,"source":"SHAP"}]},"dpi_statut":"VERIFIE","encounter_id":"ENC-G1-TC11-20261209","demonstration":false,"ins":"INS-MA-2026-88492014","inpe_praticien":"045129800","montant_total_facture":450.0,"base_tnr":150.0},"montant":"105","cree_le":"2026-12-09T23:50:16.426305+00:00","decide_le":"2026-12-09T23:51:53.070386+00:00","decide_par":"2","justification":"Validation manuelle de la FSE synthetique TC-11."}]
```

**14. AGENT_AMO · GET · HTTP 200**

```text
GET http://localhost:5173/api/v1/fraud/cases?statut=PENDING_REVIEW&limit=100&offset=0
```

```http
HTTP 200 OK
cache-control: no-cache, no-store, max-age=0, must-revalidate
connection: close
content-length: 1790
content-type: application/json
date: Thu, 10 Dec 2026 00:07:38 GMT
expires: 0
pragma: no-cache
referrer-policy: same-origin
server: uvicorn
vary: Origin, Access-Control-Request-Method, Access-Control-Request-Headers
x-content-type-options: nosniff
x-correlation-id: 739804af-9402-47c6-944d-d2acc3164039
x-frame-options: DENY
x-xss-protection: 0

[{"id":"69e3f3d9-b006-4a3a-bac1-a5fbe27e9847","fse_id":"FSE-G1-TC07-20261209","statut":"PENDING_REVIEW","evaluation":{"statut_controle":"ALERTE","motif":"Consultation facturée sans trace correspondante dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":false,"date":false,"actes":true,"validite_inpe":null,"montant":true,"base_tnr":true,"double_facturation":null,"frequence":null},"scoring":{"risk_score":0.7,"fraud_score":0.7,"risk_level":"HIGH","top_reasons":[{"feature":"controle","libelle":"Consultation facturée sans trace correspondante dans le DPI","valeur":"ALERTE","impact":0.51,"source":"REGLE"},{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":1.6666666666666667,"impact":0.0922,"source":"SHAP"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.0205,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0188,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":1.0,"impact":-0.007,"source":"SHAP"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":0.12,"impact":-0.0045,"source":"SHAP"}]},"dpi_statut":"ABSENT","encounter_id":null,"demonstration":false,"ins":"INS-MA-2026-88492014","inpe_praticien":"045129800","montant_total_facture":250.0,"base_tnr":150.0},"montant":"105","cree_le":"2026-12-09T23:41:30.190423+00:00","decide_le":null,"decide_par":null,"justification":null}]
```

**15. AGENT_AMO · POST · HTTP 201**

```text
POST http://localhost:8080/api/v1/fse/consultation
Idempotency-Key: FSE-G1-TC18-APPROVE-20261209
{"consultation_id":"CONS-FSE-G1-TC18-APPROVE-20261209","fse_id":"FSE-G1-TC18-APPROVE-20261209","encounter_id":"ENC-G1-TC11-20261209","ins":"INS-MA-2026-88492014","date_consultation":"2026-12-08","code_ngap":"CS-150","montant_facture":455,"establishment_code":"CHU-RAB-01","organisme_amo":"CNSS","inpe_praticien":"045129800"}
```

```http
HTTP 201 Created
transfer-encoding: chunked
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: application/json
Date: Thu, 10 Dec 2026 00:07:39 GMT
X-Correlation-ID: c5a0ba37-f99d-4794-8be1-3c02a0ec409e
Referrer-Policy: same-origin

{"fse_id":"FSE-G1-TC18-APPROVE-20261209","consultation_id":"CONS-FSE-G1-TC18-APPROVE-20261209","ins":"INS-MA-2026-88492014","encounter_id":"ENC-G1-TC11-20261209","inpe_praticien":"045129800","date_consultation":"2026-12-08","code_ngap":"CS-150","montant_facture":455.00,"statut_fse":"VALIDEE","statut_liquidation":"EN_COURS_ANALYSE_IA","liquidation_id":"518715c8-8542-4582-858a-429ec74475d6","base_tnr":150.0,"taux_amo_applique":0.7,"part_amo_remboursee":105.00,"reste_a_charge":350.00,"replayed":false}
```

**16. AGENT_AMO · POST · HTTP 201**

```text
POST http://localhost:8080/api/v1/fse/consultation
Idempotency-Key: FSE-G1-TC18-REJECT-20261209
{"consultation_id":"CONS-FSE-G1-TC18-REJECT-20261209","fse_id":"FSE-G1-TC18-REJECT-20261209","encounter_id":"ENC-G1-TC11-20261209","ins":"INS-MA-2026-88492014","date_consultation":"2026-12-08","code_ngap":"CS-150","montant_facture":460,"establishment_code":"CHU-RAB-01","organisme_amo":"CNSS","inpe_praticien":"045129800"}
```

```http
HTTP 201 Created
transfer-encoding: chunked
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: application/json
Date: Thu, 10 Dec 2026 00:07:39 GMT
X-Correlation-ID: 667a23ba-ea7e-4228-8b69-2a9f97a51d6c
Referrer-Policy: same-origin

{"fse_id":"FSE-G1-TC18-REJECT-20261209","consultation_id":"CONS-FSE-G1-TC18-REJECT-20261209","ins":"INS-MA-2026-88492014","encounter_id":"ENC-G1-TC11-20261209","inpe_praticien":"045129800","date_consultation":"2026-12-08","code_ngap":"CS-150","montant_facture":460.00,"statut_fse":"VALIDEE","statut_liquidation":"EN_COURS_ANALYSE_IA","liquidation_id":"1efb4bfe-a338-4451-b734-d8ab5d184d68","base_tnr":150.0,"taux_amo_applique":0.7,"part_amo_remboursee":105.00,"reste_a_charge":355.00,"replayed":false}
```

**17. AGENT_AMO · GET · HTTP 200**

```text
GET http://localhost:5173/api/v1/fraud/cases?statut=PENDING_REVIEW&limit=100&offset=0
```

```http
HTTP 200 OK
cache-control: no-cache, no-store, max-age=0, must-revalidate
connection: close
content-length: 1790
content-type: application/json
date: Thu, 10 Dec 2026 00:07:39 GMT
expires: 0
pragma: no-cache
referrer-policy: same-origin
server: uvicorn
vary: Origin, Access-Control-Request-Method, Access-Control-Request-Headers
x-content-type-options: nosniff
x-correlation-id: 976b085c-769e-443c-a916-1d77900536c0
x-frame-options: DENY
x-xss-protection: 0

[{"id":"69e3f3d9-b006-4a3a-bac1-a5fbe27e9847","fse_id":"FSE-G1-TC07-20261209","statut":"PENDING_REVIEW","evaluation":{"statut_controle":"ALERTE","motif":"Consultation facturée sans trace correspondante dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":false,"date":false,"actes":true,"validite_inpe":null,"montant":true,"base_tnr":true,"double_facturation":null,"frequence":null},"scoring":{"risk_score":0.7,"fraud_score":0.7,"risk_level":"HIGH","top_reasons":[{"feature":"controle","libelle":"Consultation facturée sans trace correspondante dans le DPI","valeur":"ALERTE","impact":0.51,"source":"REGLE"},{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":1.6666666666666667,"impact":0.0922,"source":"SHAP"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.0205,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0188,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":1.0,"impact":-0.007,"source":"SHAP"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":0.12,"impact":-0.0045,"source":"SHAP"}]},"dpi_statut":"ABSENT","encounter_id":null,"demonstration":false,"ins":"INS-MA-2026-88492014","inpe_praticien":"045129800","montant_total_facture":250.0,"base_tnr":150.0},"montant":"105","cree_le":"2026-12-09T23:41:30.190423+00:00","decide_le":null,"decide_par":null,"justification":null}]
```

**18. AGENT_AMO · GET · HTTP 200**

```text
GET http://localhost:5173/api/v1/fraud/cases?statut=APPROVED&limit=100&offset=0
```

```http
HTTP 200 OK
cache-control: no-cache, no-store, max-age=0, must-revalidate
connection: close
content-length: 7241
content-type: application/json
date: Thu, 10 Dec 2026 00:07:39 GMT
expires: 0
pragma: no-cache
referrer-policy: same-origin
server: uvicorn
vary: Origin, Access-Control-Request-Method, Access-Control-Request-Headers
x-content-type-options: nosniff
x-correlation-id: bea93f8b-1125-486b-bfd4-54b51a0b6361
x-frame-options: DENY
x-xss-protection: 0

[{"id":"100063ee-2503-4bd8-adbb-72b82209db3f","fse_id":"DEMO-594527e7-3242-4862-a4b6-2d122b575061","statut":"APPROVED","evaluation":{"statut_controle":"ALERTE","motif":"Consultation facturée sans trace correspondante dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":null,"praticien":null,"date":null,"actes":null,"validite_inpe":true,"montant":true,"base_tnr":true,"double_facturation":null,"frequence":null},"scoring":{"risk_score":0.7,"fraud_score":0.7,"risk_level":"HIGH","top_reasons":[{"feature":"controle","libelle":"Consultation facturée sans trace correspondante dans le DPI","valeur":"ALERTE","impact":0.51,"source":"REGLE"},{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":1.6666666666666667,"impact":0.0922,"source":"SHAP"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.0205,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0188,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":1.0,"impact":-0.007,"source":"SHAP"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":0.12,"impact":-0.0045,"source":"SHAP"}]},"dpi_statut":"ABSENT","encounter_id":null,"demonstration":true,"ins":"INS-MA-2026-88492014","inpe_praticien":"INPE-0451298","montant_total_facture":250.0,"base_tnr":150.0},"montant":"105.0","cree_le":"2026-12-05T21:21:09.043689+00:00","decide_le":"2026-12-05T21:35:50.967419+00:00","decide_par":"3","justification":"je teste"},{"id":"a021b89a-b6fe-497f-be09-19f9015e40b5","fse_id":"FSE-VERIFICATION-309bc82337f7","statut":"APPROVED","evaluation":{"statut_controle":"ALERTE","motif":"Consultation facturée sans trace correspondante dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":false,"date":false,"actes":true,"validite_inpe":null,"montant":false,"base_tnr":true,"double_facturation":null,"frequence":null},"scoring":{"risk_score":0.7,"fraud_score":0.7,"risk_level":"HIGH","top_reasons":[{"feature":"controle","libelle":"Consultation facturée sans trace correspondante dans le DPI","valeur":"ALERTE","impact":0.57,"source":"REGLE"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.03,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0167,"source":"SHAP"},{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":1.0,"impact":0.0133,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":1.0,"impact":-0.0025,"source":"SHAP"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":0.12,"impact":0.0025,"source":"SHAP"}]},"dpi_statut":"ABSENT","encounter_id":null,"demonstration":false,"ins":"INS-MA-2026-88492014","inpe_praticien":"045123789","montant_total_facture":150.0,"base_tnr":150.0},"montant":"105","cree_le":"2026-12-05T21:21:10.752021+00:00","decide_le":"2026-12-05T21:21:10.908573+00:00","decide_par":"2","justification":"Validation de la fiche fictive de verification."},{"id":"9be05f2c-8024-4159-91e3-1924867e5122","fse_id":"FSE-VERIFICATION-2c56b46e2395","statut":"APPROVED","evaluation":{"statut_controle":"ALERTE","motif":"Consultation facturée sans trace correspondante dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":false,"date":false,"actes":true,"validite_inpe":null,"montant":false,"base_tnr":true,"double_facturation":null,"frequence":null},"scoring":{"risk_score":0.7,"fraud_score":0.7,"risk_level":"HIGH","top_reasons":[{"feature":"controle","libelle":"Consultation facturée sans trace correspondante dans le DPI","valeur":"ALERTE","impact":0.57,"source":"REGLE"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.03,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0167,"source":"SHAP"},{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":1.0,"impact":0.0133,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":1.0,"impact":-0.0025,"source":"SHAP"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":0.12,"impact":0.0025,"source":"SHAP"}]},"dpi_statut":"ABSENT","encounter_id":null,"demonstration":false,"ins":"INS-MA-2026-88492014","inpe_praticien":"045123789","montant_total_facture":150.0,"base_tnr":150.0},"montant":"105","cree_le":"2026-12-05T21:35:49.126926+00:00","decide_le":"2026-12-05T21:35:49.830502+00:00","decide_par":"4","justification":"Validation de la fiche fictive de verification."},{"id":"36db96ce-4a58-4185-841d-5517ce79f85b","fse_id":"FSE-G1-TC11-20261209","statut":"APPROVED","evaluation":{"statut_controle":"OK","motif":"Consultation correspondante trouvée dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":true,"date":true,"actes":true,"validite_inpe":true,"montant":null,"base_tnr":null,"double_facturation":true,"frequence":true},"scoring":{"risk_score":0.72,"fraud_score":0.72,"risk_level":"HIGH","top_reasons":[{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":1.0,"impact":0.4025,"source":"SHAP"},{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":3.0,"impact":0.2258,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0142,"source":"SHAP"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.0058,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":2.0,"impact":0.0017,"source":"SHAP"}]},"dpi_statut":"VERIFIE","encounter_id":"ENC-G1-TC11-20261209","demonstration":false,"ins":"INS-MA-2026-88492014","inpe_praticien":"045129800","montant_total_facture":450.0,"base_tnr":150.0},"montant":"105","cree_le":"2026-12-09T23:50:16.426305+00:00","decide_le":"2026-12-09T23:51:53.070386+00:00","decide_par":"2","justification":"Validation manuelle de la FSE synthetique TC-11."}]
```

**19. AGENT_AMO · GET · HTTP 200**

```text
GET http://localhost:5173/api/v1/fraud/cases?statut=REJECTED&limit=100&offset=0
```

```http
HTTP 200 OK
cache-control: no-cache, no-store, max-age=0, must-revalidate
connection: close
content-length: 3016
content-type: application/json
date: Thu, 10 Dec 2026 00:07:39 GMT
expires: 0
pragma: no-cache
referrer-policy: same-origin
server: uvicorn
vary: Origin, Access-Control-Request-Method, Access-Control-Request-Headers
x-content-type-options: nosniff
x-correlation-id: f85c6539-8e55-4d1c-a23f-209b89f05ed5
x-frame-options: DENY
x-xss-protection: 0

[{"id":"2760b823-0d27-4e93-82ac-c1e363a8d535","fse_id":"DEMO-a4e0bd12-6c30-4fd0-a572-cea6e018b890","statut":"REJECTED","evaluation":{"statut_controle":"ALERTE","motif":"Consultation facturée sans trace correspondante dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":null,"praticien":null,"date":null,"actes":null,"validite_inpe":true,"montant":true,"base_tnr":true,"double_facturation":null,"frequence":null},"scoring":{"risk_score":0.7,"fraud_score":0.7,"risk_level":"HIGH","top_reasons":[{"feature":"controle","libelle":"Consultation facturée sans trace correspondante dans le DPI","valeur":"ALERTE","impact":0.51,"source":"REGLE"},{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":1.6666666666666667,"impact":0.0922,"source":"SHAP"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.0205,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0188,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":1.0,"impact":-0.007,"source":"SHAP"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":0.12,"impact":-0.0045,"source":"SHAP"}]},"dpi_statut":"ABSENT","encounter_id":null,"demonstration":true,"ins":"INS-MA-2026-88492014","inpe_praticien":"INPE-0451298","montant_total_facture":250.0,"base_tnr":150.0},"montant":"105.0","cree_le":"2026-12-05T21:35:47.697702+00:00","decide_le":"2026-12-05T21:36:07.701164+00:00","decide_par":"3","justification":"rejeter"},{"id":"45ed89e4-988d-41fe-b106-ab1cf23d540c","fse_id":"FSE-G1-TC12-20261209","statut":"REJECTED","evaluation":{"statut_controle":"CONTROLE_NON_EFFECTUE","motif":"Accès refusé par le patient. Contrôle clinique non effectué.","controles":{"consentement_dpi":false,"aiTrainingAllowed":false,"patient":null,"praticien":null,"date":null,"actes":null,"validite_inpe":true,"montant":null,"base_tnr":null,"double_facturation":null,"frequence":null},"scoring":{"risk_score":0.4,"fraud_score":0.4,"risk_level":"MEDIUM","top_reasons":[{"feature":"controle","libelle":"Accès refusé par le patient. Contrôle clinique non effectué.","valeur":"CONTROLE_NON_EFFECTUE","impact":0.4,"source":"REGLE"},{"feature":"consentement_ia","libelle":"Consentement IA non confirmé","valeur":false,"impact":null,"source":"REGLE"}]},"dpi_statut":"ACCES_REFUSE","encounter_id":null,"demonstration":false,"ins":"INS-MA-2026-77120345","inpe_praticien":"045129800","montant_total_facture":150.0,"base_tnr":150.0},"montant":"150","cree_le":"2026-12-09T23:50:16.536144+00:00","decide_le":"2026-12-09T23:51:53.140310+00:00","decide_par":"2","justification":"Motif de rejet de la FSE synthetique TC-12."}]
```

**20. AGENT_AMO · GET · HTTP 200**

```text
GET http://localhost:5173/api/v1/fraud/cases?statut=AUTO_APPROVED&limit=100&offset=0
```

```http
HTTP 200 OK
cache-control: no-cache, no-store, max-age=0, must-revalidate
connection: close
content-length: 9949
content-type: application/json
date: Thu, 10 Dec 2026 00:07:39 GMT
expires: 0
pragma: no-cache
referrer-policy: same-origin
server: uvicorn
vary: Origin, Access-Control-Request-Method, Access-Control-Request-Headers
x-content-type-options: nosniff
x-correlation-id: 74ba8d17-62af-4ed5-b8d4-e7292da86019
x-frame-options: DENY
x-xss-protection: 0

[{"id":"573bbf27-d0ac-4146-bbac-0958e67b8817","fse_id":"DEMO-b20542c4-583f-44b2-862e-20f6cc83dae1","statut":"AUTO_APPROVED","evaluation":{"statut_controle":"OK","motif":"Consultation correspondante trouvée dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":true,"date":true,"actes":true,"validite_inpe":true,"montant":true,"base_tnr":true,"double_facturation":true,"frequence":true},"scoring":{"risk_score":0.19,"fraud_score":0.19,"risk_level":"LOW","top_reasons":[{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":1.6666666666666667,"impact":0.0922,"source":"SHAP"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.0205,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0188,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":1.0,"impact":-0.007,"source":"SHAP"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":0.12,"impact":-0.0045,"source":"SHAP"}]},"dpi_statut":"VERIFIE","encounter_id":"ENC-2026-00412","demonstration":true,"ins":"INS-MA-2026-88492014","inpe_praticien":"INPE-0451298","montant_total_facture":250.0,"base_tnr":150.0},"montant":"105.0","cree_le":"2026-12-05T21:21:08.809839+00:00","decide_le":null,"decide_par":null,"justification":null},{"id":"f244220a-3733-4495-90cf-55076a9acd04","fse_id":"DEMO-3984c8e8-4512-4d47-b6ab-5d348152d6b3","statut":"AUTO_APPROVED","evaluation":{"statut_controle":"OK","motif":"Consultation correspondante trouvée dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":true,"date":true,"actes":true,"validite_inpe":true,"montant":true,"base_tnr":true,"double_facturation":true,"frequence":true},"scoring":{"risk_score":0.19,"fraud_score":0.19,"risk_level":"LOW","top_reasons":[{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":1.6666666666666667,"impact":0.0922,"source":"SHAP"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.0205,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0188,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":1.0,"impact":-0.007,"source":"SHAP"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":0.12,"impact":-0.0045,"source":"SHAP"}]},"dpi_statut":"VERIFIE","encounter_id":"ENC-2026-00412","demonstration":true,"ins":"INS-MA-2026-88492014","inpe_praticien":"INPE-0451298","montant_total_facture":250.0,"base_tnr":150.0},"montant":"105.0","cree_le":"2026-12-05T21:35:18.443598+00:00","decide_le":null,"decide_par":null,"justification":null},{"id":"a97be9ee-3288-477a-8b49-88190565c577","fse_id":"DEMO-f3e48ffa-c684-4eaf-a217-10927e32491b","statut":"AUTO_APPROVED","evaluation":{"statut_controle":"OK","motif":"Consultation correspondante trouvée dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":true,"date":true,"actes":true,"validite_inpe":true,"montant":true,"base_tnr":true,"double_facturation":true,"frequence":true},"scoring":{"risk_score":0.19,"fraud_score":0.19,"risk_level":"LOW","top_reasons":[{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":1.6666666666666667,"impact":0.0922,"source":"SHAP"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.0205,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0188,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":1.0,"impact":-0.007,"source":"SHAP"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":0.12,"impact":-0.0045,"source":"SHAP"}]},"dpi_statut":"VERIFIE","encounter_id":"ENC-2026-00412","demonstration":true,"ins":"INS-MA-2026-88492014","inpe_praticien":"INPE-0451298","montant_total_facture":250.0,"base_tnr":150.0},"montant":"105.0","cree_le":"2026-12-05T21:35:30.573203+00:00","decide_le":null,"decide_par":null,"justification":null},{"id":"da4b5541-cce6-4e04-afa9-0916c34b029c","fse_id":"DEMO-02bb01da-2f85-47e4-ad32-c55a78a8ea26","statut":"AUTO_APPROVED","evaluation":{"statut_controle":"OK","motif":"Consultation correspondante trouvée dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":true,"date":true,"actes":true,"validite_inpe":true,"montant":true,"base_tnr":true,"double_facturation":true,"frequence":true},"scoring":{"risk_score":0.19,"fraud_score":0.19,"risk_level":"LOW","top_reasons":[{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":1.6666666666666667,"impact":0.0922,"source":"SHAP"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.0205,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0188,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":1.0,"impact":-0.007,"source":"SHAP"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":0.12,"impact":-0.0045,"source":"SHAP"}]},"dpi_statut":"VERIFIE","encounter_id":"ENC-2026-00412","demonstration":true,"ins":"INS-MA-2026-88492014","inpe_praticien":"INPE-0451298","montant_total_facture":250.0,"base_tnr":150.0},"montant":"105.0","cree_le":"2026-12-05T21:35:47.521783+00:00","decide_le":null,"decide_par":null,"justification":null},{"id":"df7ef2e7-5b81-43fc-9794-bd01064fdb53","fse_id":"DEMO-3426bd97-a516-4748-b2a6-1ff2443a6d84","statut":"AUTO_APPROVED","evaluation":{"statut_controle":"OK","motif":"Consultation correspondante trouvée dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":true,"date":true,"actes":true,"validite_inpe":true,"montant":true,"base_tnr":true,"double_facturation":true,"frequence":true},"scoring":{"risk_score":0.19,"fraud_score":0.19,"risk_level":"LOW","top_reasons":[{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":1.6666666666666667,"impact":0.0922,"source":"SHAP"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.0205,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0188,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":1.0,"impact":-0.007,"source":"SHAP"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":0.12,"impact":-0.0045,"source":"SHAP"}]},"dpi_statut":"VERIFIE","encounter_id":"ENC-2026-00412","demonstration":true,"ins":"INS-MA-2026-88492014","inpe_praticien":"INPE-0451298","montant_total_facture":250.0,"base_tnr":150.0},"montant":"105.0","cree_le":"2026-12-05T21:35:55.094775+00:00","decide_le":null,"decide_par":null,"justification":null},{"id":"536f6ff3-59c4-473f-a2cd-f3915afb70e4","fse_id":"FSE-G1-TC10-20261209","statut":"AUTO_APPROVED","evaluation":{"statut_controle":"OK","motif":"Consultation correspondante trouvée dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":true,"date":true,"actes":true,"validite_inpe":true,"montant":null,"base_tnr":null,"double_facturation":true,"frequence":true},"scoring":{"risk_score":0.13,"fraud_score":0.13,"risk_level":"LOW","top_reasons":[{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.03,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0167,"source":"SHAP"},{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":1.0,"impact":0.0133,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":1.0,"impact":-0.0025,"source":"SHAP"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":0.12,"impact":0.0025,"source":"SHAP"}]},"dpi_statut":"VERIFIE","encounter_id":"ENC-G1-TC10-20261209","demonstration":false,"ins":"INS-MA-2026-88492014","inpe_praticien":"045129800","montant_total_facture":150.0,"base_tnr":150.0},"montant":"105","cree_le":"2026-12-09T23:50:16.246193+00:00","decide_le":null,"decide_par":null,"justification":null}]
```

**21. AGENT_AMO · GET · HTTP 200**

```text
GET http://localhost:5173/api/v1/fraud/cases?statut=PENDING_REVIEW&limit=100&offset=0
```

```http
HTTP 200 OK
cache-control: no-cache, no-store, max-age=0, must-revalidate
connection: close
content-length: 5353
content-type: application/json
date: Thu, 10 Dec 2026 00:07:40 GMT
expires: 0
pragma: no-cache
referrer-policy: same-origin
server: uvicorn
vary: Origin, Access-Control-Request-Method, Access-Control-Request-Headers
x-content-type-options: nosniff
x-correlation-id: 8791b4d9-2477-44d3-840f-e3fc56849dc7
x-frame-options: DENY
x-xss-protection: 0

[{"id":"69e3f3d9-b006-4a3a-bac1-a5fbe27e9847","fse_id":"FSE-G1-TC07-20261209","statut":"PENDING_REVIEW","evaluation":{"statut_controle":"ALERTE","motif":"Consultation facturée sans trace correspondante dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":false,"date":false,"actes":true,"validite_inpe":null,"montant":true,"base_tnr":true,"double_facturation":null,"frequence":null},"scoring":{"risk_score":0.7,"fraud_score":0.7,"risk_level":"HIGH","top_reasons":[{"feature":"controle","libelle":"Consultation facturée sans trace correspondante dans le DPI","valeur":"ALERTE","impact":0.51,"source":"REGLE"},{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":1.6666666666666667,"impact":0.0922,"source":"SHAP"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.0205,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0188,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":1.0,"impact":-0.007,"source":"SHAP"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":0.12,"impact":-0.0045,"source":"SHAP"}]},"dpi_statut":"ABSENT","encounter_id":null,"demonstration":false,"ins":"INS-MA-2026-88492014","inpe_praticien":"045129800","montant_total_facture":250.0,"base_tnr":150.0},"montant":"105","cree_le":"2026-12-09T23:41:30.190423+00:00","decide_le":null,"decide_par":null,"justification":null},{"id":"00231b13-9e7a-48c1-88a4-a85f0e2e293c","fse_id":"FSE-G1-TC18-APPROVE-20261209","statut":"PENDING_REVIEW","evaluation":{"statut_controle":"ALERTE","motif":"Acte déjà facturé pour cette consultation.","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":true,"date":true,"actes":true,"validite_inpe":true,"montant":null,"base_tnr":null,"double_facturation":false,"frequence":null},"scoring":{"risk_score":0.74,"fraud_score":0.74,"risk_level":"HIGH","top_reasons":[{"feature":"controle","libelle":"Acte déjà facturé pour cette consultation.","valeur":"ALERTE","impact":0.0,"source":"REGLE"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":1.0,"impact":0.4072,"source":"SHAP"},{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":3.033333333333333,"impact":0.2188,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":3.0,"impact":0.028,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0105,"source":"SHAP"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.0055,"source":"SHAP"}]},"dpi_statut":"VERIFIE","encounter_id":"ENC-G1-TC11-20261209","demonstration":false,"ins":"INS-MA-2026-88492014","inpe_praticien":"045129800","montant_total_facture":455.0,"base_tnr":150.0},"montant":"105","cree_le":"2026-12-10T00:07:40.577697+00:00","decide_le":null,"decide_par":null,"justification":null},{"id":"677381cc-f0ee-432d-b795-350bbb00fefa","fse_id":"FSE-G1-TC18-REJECT-20261209","statut":"PENDING_REVIEW","evaluation":{"statut_controle":"ALERTE","motif":"Acte déjà facturé pour cette consultation.","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":true,"date":true,"actes":true,"validite_inpe":true,"montant":null,"base_tnr":null,"double_facturation":false,"frequence":null},"scoring":{"risk_score":0.74,"fraud_score":0.74,"risk_level":"HIGH","top_reasons":[{"feature":"controle","libelle":"Acte déjà facturé pour cette consultation.","valeur":"ALERTE","impact":0.0,"source":"REGLE"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":1.0,"impact":0.4072,"source":"SHAP"},{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":3.066666666666667,"impact":0.2188,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":3.0,"impact":0.028,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0105,"source":"SHAP"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.0055,"source":"SHAP"}]},"dpi_statut":"VERIFIE","encounter_id":"ENC-G1-TC11-20261209","demonstration":false,"ins":"INS-MA-2026-88492014","inpe_praticien":"045129800","montant_total_facture":460.0,"base_tnr":150.0},"montant":"105","cree_le":"2026-12-10T00:07:40.787569+00:00","decide_le":null,"decide_par":null,"justification":null}]
```

**22. AGENT_AMO · GET · HTTP 200**

```text
GET http://localhost:5173/api/v1/fraud/cases?statut=AUTO_APPROVED&limit=100&offset=0
```

```http
HTTP 200 OK
cache-control: no-cache, no-store, max-age=0, must-revalidate
connection: close
content-length: 9949
content-type: application/json
date: Thu, 10 Dec 2026 00:07:40 GMT
expires: 0
pragma: no-cache
referrer-policy: same-origin
server: uvicorn
vary: Origin, Access-Control-Request-Method, Access-Control-Request-Headers
x-content-type-options: nosniff
x-correlation-id: 6a066f8f-9382-4455-8b0b-69dfd2e83f45
x-frame-options: DENY
x-xss-protection: 0

[{"id":"573bbf27-d0ac-4146-bbac-0958e67b8817","fse_id":"DEMO-b20542c4-583f-44b2-862e-20f6cc83dae1","statut":"AUTO_APPROVED","evaluation":{"statut_controle":"OK","motif":"Consultation correspondante trouvée dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":true,"date":true,"actes":true,"validite_inpe":true,"montant":true,"base_tnr":true,"double_facturation":true,"frequence":true},"scoring":{"risk_score":0.19,"fraud_score":0.19,"risk_level":"LOW","top_reasons":[{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":1.6666666666666667,"impact":0.0922,"source":"SHAP"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.0205,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0188,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":1.0,"impact":-0.007,"source":"SHAP"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":0.12,"impact":-0.0045,"source":"SHAP"}]},"dpi_statut":"VERIFIE","encounter_id":"ENC-2026-00412","demonstration":true,"ins":"INS-MA-2026-88492014","inpe_praticien":"INPE-0451298","montant_total_facture":250.0,"base_tnr":150.0},"montant":"105.0","cree_le":"2026-12-05T21:21:08.809839+00:00","decide_le":null,"decide_par":null,"justification":null},{"id":"f244220a-3733-4495-90cf-55076a9acd04","fse_id":"DEMO-3984c8e8-4512-4d47-b6ab-5d348152d6b3","statut":"AUTO_APPROVED","evaluation":{"statut_controle":"OK","motif":"Consultation correspondante trouvée dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":true,"date":true,"actes":true,"validite_inpe":true,"montant":true,"base_tnr":true,"double_facturation":true,"frequence":true},"scoring":{"risk_score":0.19,"fraud_score":0.19,"risk_level":"LOW","top_reasons":[{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":1.6666666666666667,"impact":0.0922,"source":"SHAP"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.0205,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0188,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":1.0,"impact":-0.007,"source":"SHAP"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":0.12,"impact":-0.0045,"source":"SHAP"}]},"dpi_statut":"VERIFIE","encounter_id":"ENC-2026-00412","demonstration":true,"ins":"INS-MA-2026-88492014","inpe_praticien":"INPE-0451298","montant_total_facture":250.0,"base_tnr":150.0},"montant":"105.0","cree_le":"2026-12-05T21:35:18.443598+00:00","decide_le":null,"decide_par":null,"justification":null},{"id":"a97be9ee-3288-477a-8b49-88190565c577","fse_id":"DEMO-f3e48ffa-c684-4eaf-a217-10927e32491b","statut":"AUTO_APPROVED","evaluation":{"statut_controle":"OK","motif":"Consultation correspondante trouvée dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":true,"date":true,"actes":true,"validite_inpe":true,"montant":true,"base_tnr":true,"double_facturation":true,"frequence":true},"scoring":{"risk_score":0.19,"fraud_score":0.19,"risk_level":"LOW","top_reasons":[{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":1.6666666666666667,"impact":0.0922,"source":"SHAP"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.0205,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0188,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":1.0,"impact":-0.007,"source":"SHAP"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":0.12,"impact":-0.0045,"source":"SHAP"}]},"dpi_statut":"VERIFIE","encounter_id":"ENC-2026-00412","demonstration":true,"ins":"INS-MA-2026-88492014","inpe_praticien":"INPE-0451298","montant_total_facture":250.0,"base_tnr":150.0},"montant":"105.0","cree_le":"2026-12-05T21:35:30.573203+00:00","decide_le":null,"decide_par":null,"justification":null},{"id":"da4b5541-cce6-4e04-afa9-0916c34b029c","fse_id":"DEMO-02bb01da-2f85-47e4-ad32-c55a78a8ea26","statut":"AUTO_APPROVED","evaluation":{"statut_controle":"OK","motif":"Consultation correspondante trouvée dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":true,"date":true,"actes":true,"validite_inpe":true,"montant":true,"base_tnr":true,"double_facturation":true,"frequence":true},"scoring":{"risk_score":0.19,"fraud_score":0.19,"risk_level":"LOW","top_reasons":[{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":1.6666666666666667,"impact":0.0922,"source":"SHAP"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.0205,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0188,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":1.0,"impact":-0.007,"source":"SHAP"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":0.12,"impact":-0.0045,"source":"SHAP"}]},"dpi_statut":"VERIFIE","encounter_id":"ENC-2026-00412","demonstration":true,"ins":"INS-MA-2026-88492014","inpe_praticien":"INPE-0451298","montant_total_facture":250.0,"base_tnr":150.0},"montant":"105.0","cree_le":"2026-12-05T21:35:47.521783+00:00","decide_le":null,"decide_par":null,"justification":null},{"id":"df7ef2e7-5b81-43fc-9794-bd01064fdb53","fse_id":"DEMO-3426bd97-a516-4748-b2a6-1ff2443a6d84","statut":"AUTO_APPROVED","evaluation":{"statut_controle":"OK","motif":"Consultation correspondante trouvée dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":true,"date":true,"actes":true,"validite_inpe":true,"montant":true,"base_tnr":true,"double_facturation":true,"frequence":true},"scoring":{"risk_score":0.19,"fraud_score":0.19,"risk_level":"LOW","top_reasons":[{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":1.6666666666666667,"impact":0.0922,"source":"SHAP"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.0205,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0188,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":1.0,"impact":-0.007,"source":"SHAP"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":0.12,"impact":-0.0045,"source":"SHAP"}]},"dpi_statut":"VERIFIE","encounter_id":"ENC-2026-00412","demonstration":true,"ins":"INS-MA-2026-88492014","inpe_praticien":"INPE-0451298","montant_total_facture":250.0,"base_tnr":150.0},"montant":"105.0","cree_le":"2026-12-05T21:35:55.094775+00:00","decide_le":null,"decide_par":null,"justification":null},{"id":"536f6ff3-59c4-473f-a2cd-f3915afb70e4","fse_id":"FSE-G1-TC10-20261209","statut":"AUTO_APPROVED","evaluation":{"statut_controle":"OK","motif":"Consultation correspondante trouvée dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":true,"date":true,"actes":true,"validite_inpe":true,"montant":null,"base_tnr":null,"double_facturation":true,"frequence":true},"scoring":{"risk_score":0.13,"fraud_score":0.13,"risk_level":"LOW","top_reasons":[{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.03,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0167,"source":"SHAP"},{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":1.0,"impact":0.0133,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":1.0,"impact":-0.0025,"source":"SHAP"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":0.12,"impact":0.0025,"source":"SHAP"}]},"dpi_statut":"VERIFIE","encounter_id":"ENC-G1-TC10-20261209","demonstration":false,"ins":"INS-MA-2026-88492014","inpe_praticien":"045129800","montant_total_facture":150.0,"base_tnr":150.0},"montant":"105","cree_le":"2026-12-09T23:50:16.246193+00:00","decide_le":null,"decide_par":null,"justification":null}]
```

**23. AGENT_AMO · GET · HTTP 200**

```text
GET http://localhost:5173/api/v1/fraud/cases?statut=REJECTED&limit=100&offset=0
```

```http
HTTP 200 OK
cache-control: no-cache, no-store, max-age=0, must-revalidate
connection: close
content-length: 3016
content-type: application/json
date: Thu, 10 Dec 2026 00:07:40 GMT
expires: 0
pragma: no-cache
referrer-policy: same-origin
server: uvicorn
vary: Origin, Access-Control-Request-Method, Access-Control-Request-Headers
x-content-type-options: nosniff
x-correlation-id: 55d669e5-4b9a-4ff8-8195-a1272fb38eea
x-frame-options: DENY
x-xss-protection: 0

[{"id":"2760b823-0d27-4e93-82ac-c1e363a8d535","fse_id":"DEMO-a4e0bd12-6c30-4fd0-a572-cea6e018b890","statut":"REJECTED","evaluation":{"statut_controle":"ALERTE","motif":"Consultation facturée sans trace correspondante dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":null,"praticien":null,"date":null,"actes":null,"validite_inpe":true,"montant":true,"base_tnr":true,"double_facturation":null,"frequence":null},"scoring":{"risk_score":0.7,"fraud_score":0.7,"risk_level":"HIGH","top_reasons":[{"feature":"controle","libelle":"Consultation facturée sans trace correspondante dans le DPI","valeur":"ALERTE","impact":0.51,"source":"REGLE"},{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":1.6666666666666667,"impact":0.0922,"source":"SHAP"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.0205,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0188,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":1.0,"impact":-0.007,"source":"SHAP"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":0.12,"impact":-0.0045,"source":"SHAP"}]},"dpi_statut":"ABSENT","encounter_id":null,"demonstration":true,"ins":"INS-MA-2026-88492014","inpe_praticien":"INPE-0451298","montant_total_facture":250.0,"base_tnr":150.0},"montant":"105.0","cree_le":"2026-12-05T21:35:47.697702+00:00","decide_le":"2026-12-05T21:36:07.701164+00:00","decide_par":"3","justification":"rejeter"},{"id":"45ed89e4-988d-41fe-b106-ab1cf23d540c","fse_id":"FSE-G1-TC12-20261209","statut":"REJECTED","evaluation":{"statut_controle":"CONTROLE_NON_EFFECTUE","motif":"Accès refusé par le patient. Contrôle clinique non effectué.","controles":{"consentement_dpi":false,"aiTrainingAllowed":false,"patient":null,"praticien":null,"date":null,"actes":null,"validite_inpe":true,"montant":null,"base_tnr":null,"double_facturation":null,"frequence":null},"scoring":{"risk_score":0.4,"fraud_score":0.4,"risk_level":"MEDIUM","top_reasons":[{"feature":"controle","libelle":"Accès refusé par le patient. Contrôle clinique non effectué.","valeur":"CONTROLE_NON_EFFECTUE","impact":0.4,"source":"REGLE"},{"feature":"consentement_ia","libelle":"Consentement IA non confirmé","valeur":false,"impact":null,"source":"REGLE"}]},"dpi_statut":"ACCES_REFUSE","encounter_id":null,"demonstration":false,"ins":"INS-MA-2026-77120345","inpe_praticien":"045129800","montant_total_facture":150.0,"base_tnr":150.0},"montant":"150","cree_le":"2026-12-09T23:50:16.536144+00:00","decide_le":"2026-12-09T23:51:53.140310+00:00","decide_par":"2","justification":"Motif de rejet de la FSE synthetique TC-12."}]
```

**24. AGENT_AMO · GET · HTTP 200**

```text
GET http://localhost:5173/api/v1/fraud/cases?statut=APPROVED&limit=100&offset=0
```

```http
HTTP 200 OK
cache-control: no-cache, no-store, max-age=0, must-revalidate
connection: close
content-length: 7241
content-type: application/json
date: Thu, 10 Dec 2026 00:07:40 GMT
expires: 0
pragma: no-cache
referrer-policy: same-origin
server: uvicorn
vary: Origin, Access-Control-Request-Method, Access-Control-Request-Headers
x-content-type-options: nosniff
x-correlation-id: 0e6fb65a-1bba-455e-9b28-1cf46db459b0
x-frame-options: DENY
x-xss-protection: 0

[{"id":"100063ee-2503-4bd8-adbb-72b82209db3f","fse_id":"DEMO-594527e7-3242-4862-a4b6-2d122b575061","statut":"APPROVED","evaluation":{"statut_controle":"ALERTE","motif":"Consultation facturée sans trace correspondante dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":null,"praticien":null,"date":null,"actes":null,"validite_inpe":true,"montant":true,"base_tnr":true,"double_facturation":null,"frequence":null},"scoring":{"risk_score":0.7,"fraud_score":0.7,"risk_level":"HIGH","top_reasons":[{"feature":"controle","libelle":"Consultation facturée sans trace correspondante dans le DPI","valeur":"ALERTE","impact":0.51,"source":"REGLE"},{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":1.6666666666666667,"impact":0.0922,"source":"SHAP"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.0205,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0188,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":1.0,"impact":-0.007,"source":"SHAP"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":0.12,"impact":-0.0045,"source":"SHAP"}]},"dpi_statut":"ABSENT","encounter_id":null,"demonstration":true,"ins":"INS-MA-2026-88492014","inpe_praticien":"INPE-0451298","montant_total_facture":250.0,"base_tnr":150.0},"montant":"105.0","cree_le":"2026-12-05T21:21:09.043689+00:00","decide_le":"2026-12-05T21:35:50.967419+00:00","decide_par":"3","justification":"je teste"},{"id":"a021b89a-b6fe-497f-be09-19f9015e40b5","fse_id":"FSE-VERIFICATION-309bc82337f7","statut":"APPROVED","evaluation":{"statut_controle":"ALERTE","motif":"Consultation facturée sans trace correspondante dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":false,"date":false,"actes":true,"validite_inpe":null,"montant":false,"base_tnr":true,"double_facturation":null,"frequence":null},"scoring":{"risk_score":0.7,"fraud_score":0.7,"risk_level":"HIGH","top_reasons":[{"feature":"controle","libelle":"Consultation facturée sans trace correspondante dans le DPI","valeur":"ALERTE","impact":0.57,"source":"REGLE"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.03,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0167,"source":"SHAP"},{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":1.0,"impact":0.0133,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":1.0,"impact":-0.0025,"source":"SHAP"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":0.12,"impact":0.0025,"source":"SHAP"}]},"dpi_statut":"ABSENT","encounter_id":null,"demonstration":false,"ins":"INS-MA-2026-88492014","inpe_praticien":"045123789","montant_total_facture":150.0,"base_tnr":150.0},"montant":"105","cree_le":"2026-12-05T21:21:10.752021+00:00","decide_le":"2026-12-05T21:21:10.908573+00:00","decide_par":"2","justification":"Validation de la fiche fictive de verification."},{"id":"9be05f2c-8024-4159-91e3-1924867e5122","fse_id":"FSE-VERIFICATION-2c56b46e2395","statut":"APPROVED","evaluation":{"statut_controle":"ALERTE","motif":"Consultation facturée sans trace correspondante dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":false,"date":false,"actes":true,"validite_inpe":null,"montant":false,"base_tnr":true,"double_facturation":null,"frequence":null},"scoring":{"risk_score":0.7,"fraud_score":0.7,"risk_level":"HIGH","top_reasons":[{"feature":"controle","libelle":"Consultation facturée sans trace correspondante dans le DPI","valeur":"ALERTE","impact":0.57,"source":"REGLE"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.03,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0167,"source":"SHAP"},{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":1.0,"impact":0.0133,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":1.0,"impact":-0.0025,"source":"SHAP"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":0.12,"impact":0.0025,"source":"SHAP"}]},"dpi_statut":"ABSENT","encounter_id":null,"demonstration":false,"ins":"INS-MA-2026-88492014","inpe_praticien":"045123789","montant_total_facture":150.0,"base_tnr":150.0},"montant":"105","cree_le":"2026-12-05T21:35:49.126926+00:00","decide_le":"2026-12-05T21:35:49.830502+00:00","decide_par":"4","justification":"Validation de la fiche fictive de verification."},{"id":"36db96ce-4a58-4185-841d-5517ce79f85b","fse_id":"FSE-G1-TC11-20261209","statut":"APPROVED","evaluation":{"statut_controle":"OK","motif":"Consultation correspondante trouvée dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":true,"date":true,"actes":true,"validite_inpe":true,"montant":null,"base_tnr":null,"double_facturation":true,"frequence":true},"scoring":{"risk_score":0.72,"fraud_score":0.72,"risk_level":"HIGH","top_reasons":[{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":1.0,"impact":0.4025,"source":"SHAP"},{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":3.0,"impact":0.2258,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0142,"source":"SHAP"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.0058,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":2.0,"impact":0.0017,"source":"SHAP"}]},"dpi_statut":"VERIFIE","encounter_id":"ENC-G1-TC11-20261209","demonstration":false,"ins":"INS-MA-2026-88492014","inpe_praticien":"045129800","montant_total_facture":450.0,"base_tnr":150.0},"montant":"105","cree_le":"2026-12-09T23:50:16.426305+00:00","decide_le":"2026-12-09T23:51:53.070386+00:00","decide_par":"2","justification":"Validation manuelle de la FSE synthetique TC-11."}]
```

**25. AGENT_AMO · POST · HTTP 200**

```text
POST http://localhost:5173/api/v1/fraud/cases/00231b13-9e7a-48c1-88a4-a85f0e2e293c/decision
{"decision":"APPROVED","justification":"Validation UI TC-18 — FSE synthetique."}
```

```http
HTTP 200 OK
Access-Control-Allow-Origin: http://localhost:5173
cache-control: no-cache, no-store, max-age=0, must-revalidate
connection: close
content-length: 1842
content-type: application/json
date: Thu, 10 Dec 2026 00:07:42 GMT
expires: 0
pragma: no-cache
referrer-policy: same-origin
server: uvicorn
vary: Origin, Access-Control-Request-Method, Access-Control-Request-Headers
x-content-type-options: nosniff
x-correlation-id: 60198724-caa2-4e46-86b9-682049ea24c7
x-frame-options: DENY
x-xss-protection: 0

{"id":"00231b13-9e7a-48c1-88a4-a85f0e2e293c","fse_id":"FSE-G1-TC18-APPROVE-20261209","statut":"APPROVED","evaluation":{"statut_controle":"ALERTE","motif":"Acte déjà facturé pour cette consultation.","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":true,"date":true,"actes":true,"validite_inpe":true,"montant":null,"base_tnr":null,"double_facturation":false,"frequence":null},"scoring":{"risk_score":0.74,"fraud_score":0.74,"risk_level":"HIGH","top_reasons":[{"feature":"controle","libelle":"Acte déjà facturé pour cette consultation.","valeur":"ALERTE","impact":0.0,"source":"REGLE"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":1.0,"impact":0.4072,"source":"SHAP"},{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":3.033333333333333,"impact":0.2188,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":3.0,"impact":0.028,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0105,"source":"SHAP"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.0055,"source":"SHAP"}]},"dpi_statut":"VERIFIE","encounter_id":"ENC-G1-TC11-20261209","demonstration":false,"ins":"INS-MA-2026-88492014","inpe_praticien":"045129800","montant_total_facture":455.0,"base_tnr":150.0},"montant":"105","cree_le":"2026-12-10T00:07:40.577697+00:00","decide_le":"2026-12-10T00:07:42.895791+00:00","decide_par":"2","justification":"Validation UI TC-18 — FSE synthetique."}
```

**26. AGENT_AMO · GET · HTTP 200**

```text
GET http://localhost:5173/api/v1/fraud/cases?statut=PENDING_REVIEW&limit=100&offset=0
```

```http
HTTP 200 OK
cache-control: no-cache, no-store, max-age=0, must-revalidate
connection: close
content-length: 3571
content-type: application/json
date: Thu, 10 Dec 2026 00:07:42 GMT
expires: 0
pragma: no-cache
referrer-policy: same-origin
server: uvicorn
vary: Origin, Access-Control-Request-Method, Access-Control-Request-Headers
x-content-type-options: nosniff
x-correlation-id: e15d6c9b-22ed-48a0-be41-6e81fc592e95
x-frame-options: DENY
x-xss-protection: 0

[{"id":"69e3f3d9-b006-4a3a-bac1-a5fbe27e9847","fse_id":"FSE-G1-TC07-20261209","statut":"PENDING_REVIEW","evaluation":{"statut_controle":"ALERTE","motif":"Consultation facturée sans trace correspondante dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":false,"date":false,"actes":true,"validite_inpe":null,"montant":true,"base_tnr":true,"double_facturation":null,"frequence":null},"scoring":{"risk_score":0.7,"fraud_score":0.7,"risk_level":"HIGH","top_reasons":[{"feature":"controle","libelle":"Consultation facturée sans trace correspondante dans le DPI","valeur":"ALERTE","impact":0.51,"source":"REGLE"},{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":1.6666666666666667,"impact":0.0922,"source":"SHAP"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.0205,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0188,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":1.0,"impact":-0.007,"source":"SHAP"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":0.12,"impact":-0.0045,"source":"SHAP"}]},"dpi_statut":"ABSENT","encounter_id":null,"demonstration":false,"ins":"INS-MA-2026-88492014","inpe_praticien":"045129800","montant_total_facture":250.0,"base_tnr":150.0},"montant":"105","cree_le":"2026-12-09T23:41:30.190423+00:00","decide_le":null,"decide_par":null,"justification":null},{"id":"677381cc-f0ee-432d-b795-350bbb00fefa","fse_id":"FSE-G1-TC18-REJECT-20261209","statut":"PENDING_REVIEW","evaluation":{"statut_controle":"ALERTE","motif":"Acte déjà facturé pour cette consultation.","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":true,"date":true,"actes":true,"validite_inpe":true,"montant":null,"base_tnr":null,"double_facturation":false,"frequence":null},"scoring":{"risk_score":0.74,"fraud_score":0.74,"risk_level":"HIGH","top_reasons":[{"feature":"controle","libelle":"Acte déjà facturé pour cette consultation.","valeur":"ALERTE","impact":0.0,"source":"REGLE"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":1.0,"impact":0.4072,"source":"SHAP"},{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":3.066666666666667,"impact":0.2188,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":3.0,"impact":0.028,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0105,"source":"SHAP"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.0055,"source":"SHAP"}]},"dpi_statut":"VERIFIE","encounter_id":"ENC-G1-TC11-20261209","demonstration":false,"ins":"INS-MA-2026-88492014","inpe_praticien":"045129800","montant_total_facture":460.0,"base_tnr":150.0},"montant":"105","cree_le":"2026-12-10T00:07:40.787569+00:00","decide_le":null,"decide_par":null,"justification":null}]
```

**27. AGENT_AMO · GET · HTTP 200**

```text
GET http://localhost:5173/api/v1/fraud/cases?statut=APPROVED&limit=100&offset=0
```

```http
HTTP 200 OK
cache-control: no-cache, no-store, max-age=0, must-revalidate
connection: close
content-length: 9084
content-type: application/json
date: Thu, 10 Dec 2026 00:07:42 GMT
expires: 0
pragma: no-cache
referrer-policy: same-origin
server: uvicorn
vary: Origin, Access-Control-Request-Method, Access-Control-Request-Headers
x-content-type-options: nosniff
x-correlation-id: e066c21a-0091-4b00-9531-ce8f12b84399
x-frame-options: DENY
x-xss-protection: 0

[{"id":"100063ee-2503-4bd8-adbb-72b82209db3f","fse_id":"DEMO-594527e7-3242-4862-a4b6-2d122b575061","statut":"APPROVED","evaluation":{"statut_controle":"ALERTE","motif":"Consultation facturée sans trace correspondante dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":null,"praticien":null,"date":null,"actes":null,"validite_inpe":true,"montant":true,"base_tnr":true,"double_facturation":null,"frequence":null},"scoring":{"risk_score":0.7,"fraud_score":0.7,"risk_level":"HIGH","top_reasons":[{"feature":"controle","libelle":"Consultation facturée sans trace correspondante dans le DPI","valeur":"ALERTE","impact":0.51,"source":"REGLE"},{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":1.6666666666666667,"impact":0.0922,"source":"SHAP"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.0205,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0188,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":1.0,"impact":-0.007,"source":"SHAP"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":0.12,"impact":-0.0045,"source":"SHAP"}]},"dpi_statut":"ABSENT","encounter_id":null,"demonstration":true,"ins":"INS-MA-2026-88492014","inpe_praticien":"INPE-0451298","montant_total_facture":250.0,"base_tnr":150.0},"montant":"105.0","cree_le":"2026-12-05T21:21:09.043689+00:00","decide_le":"2026-12-05T21:35:50.967419+00:00","decide_par":"3","justification":"je teste"},{"id":"a021b89a-b6fe-497f-be09-19f9015e40b5","fse_id":"FSE-VERIFICATION-309bc82337f7","statut":"APPROVED","evaluation":{"statut_controle":"ALERTE","motif":"Consultation facturée sans trace correspondante dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":false,"date":false,"actes":true,"validite_inpe":null,"montant":false,"base_tnr":true,"double_facturation":null,"frequence":null},"scoring":{"risk_score":0.7,"fraud_score":0.7,"risk_level":"HIGH","top_reasons":[{"feature":"controle","libelle":"Consultation facturée sans trace correspondante dans le DPI","valeur":"ALERTE","impact":0.57,"source":"REGLE"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.03,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0167,"source":"SHAP"},{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":1.0,"impact":0.0133,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":1.0,"impact":-0.0025,"source":"SHAP"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":0.12,"impact":0.0025,"source":"SHAP"}]},"dpi_statut":"ABSENT","encounter_id":null,"demonstration":false,"ins":"INS-MA-2026-88492014","inpe_praticien":"045123789","montant_total_facture":150.0,"base_tnr":150.0},"montant":"105","cree_le":"2026-12-05T21:21:10.752021+00:00","decide_le":"2026-12-05T21:21:10.908573+00:00","decide_par":"2","justification":"Validation de la fiche fictive de verification."},{"id":"9be05f2c-8024-4159-91e3-1924867e5122","fse_id":"FSE-VERIFICATION-2c56b46e2395","statut":"APPROVED","evaluation":{"statut_controle":"ALERTE","motif":"Consultation facturée sans trace correspondante dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":false,"date":false,"actes":true,"validite_inpe":null,"montant":false,"base_tnr":true,"double_facturation":null,"frequence":null},"scoring":{"risk_score":0.7,"fraud_score":0.7,"risk_level":"HIGH","top_reasons":[{"feature":"controle","libelle":"Consultation facturée sans trace correspondante dans le DPI","valeur":"ALERTE","impact":0.57,"source":"REGLE"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.03,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0167,"source":"SHAP"},{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":1.0,"impact":0.0133,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":1.0,"impact":-0.0025,"source":"SHAP"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":0.12,"impact":0.0025,"source":"SHAP"}]},"dpi_statut":"ABSENT","encounter_id":null,"demonstration":false,"ins":"INS-MA-2026-88492014","inpe_praticien":"045123789","montant_total_facture":150.0,"base_tnr":150.0},"montant":"105","cree_le":"2026-12-05T21:35:49.126926+00:00","decide_le":"2026-12-05T21:35:49.830502+00:00","decide_par":"4","justification":"Validation de la fiche fictive de verification."},{"id":"36db96ce-4a58-4185-841d-5517ce79f85b","fse_id":"FSE-G1-TC11-20261209","statut":"APPROVED","evaluation":{"statut_controle":"OK","motif":"Consultation correspondante trouvée dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":true,"date":true,"actes":true,"validite_inpe":true,"montant":null,"base_tnr":null,"double_facturation":true,"frequence":true},"scoring":{"risk_score":0.72,"fraud_score":0.72,"risk_level":"HIGH","top_reasons":[{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":1.0,"impact":0.4025,"source":"SHAP"},{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":3.0,"impact":0.2258,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0142,"source":"SHAP"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.0058,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":2.0,"impact":0.0017,"source":"SHAP"}]},"dpi_statut":"VERIFIE","encounter_id":"ENC-G1-TC11-20261209","demonstration":false,"ins":"INS-MA-2026-88492014","inpe_praticien":"045129800","montant_total_facture":450.0,"base_tnr":150.0},"montant":"105","cree_le":"2026-12-09T23:50:16.426305+00:00","decide_le":"2026-12-09T23:51:53.070386+00:00","decide_par":"2","justification":"Validation manuelle de la FSE synthetique TC-11."},{"id":"00231b13-9e7a-48c1-88a4-a85f0e2e293c","fse_id":"FSE-G1-TC18-APPROVE-20261209","statut":"APPROVED","evaluation":{"statut_controle":"ALERTE","motif":"Acte déjà facturé pour cette consultation.","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":true,"date":true,"actes":true,"validite_inpe":true,"montant":null,"base_tnr":null,"double_facturation":false,"frequence":null},"scoring":{"risk_score":0.74,"fraud_score":0.74,"risk_level":"HIGH","top_reasons":[{"feature":"controle","libelle":"Acte déjà facturé pour cette consultation.","valeur":"ALERTE","impact":0.0,"source":"REGLE"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":1.0,"impact":0.4072,"source":"SHAP"},{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":3.033333333333333,"impact":0.2188,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":3.0,"impact":0.028,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0105,"source":"SHAP"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.0055,"source":"SHAP"}]},"dpi_statut":"VERIFIE","encounter_id":"ENC-G1-TC11-20261209","demonstration":false,"ins":"INS-MA-2026-88492014","inpe_praticien":"045129800","montant_total_facture":455.0,"base_tnr":150.0},"montant":"105","cree_le":"2026-12-10T00:07:40.577697+00:00","decide_le":"2026-12-10T00:07:42.895791+00:00","decide_par":"2","justification":"Validation UI TC-18 — FSE synthetique."}]
```

**28. AGENT_AMO · GET · HTTP 200**

```text
GET http://localhost:5173/api/v1/fraud/cases?statut=AUTO_APPROVED&limit=100&offset=0
```

```http
HTTP 200 OK
cache-control: no-cache, no-store, max-age=0, must-revalidate
connection: close
content-length: 9949
content-type: application/json
date: Thu, 10 Dec 2026 00:07:42 GMT
expires: 0
pragma: no-cache
referrer-policy: same-origin
server: uvicorn
vary: Origin, Access-Control-Request-Method, Access-Control-Request-Headers
x-content-type-options: nosniff
x-correlation-id: edb8f098-308e-4d1f-932b-c274e65899e8
x-frame-options: DENY
x-xss-protection: 0

[{"id":"573bbf27-d0ac-4146-bbac-0958e67b8817","fse_id":"DEMO-b20542c4-583f-44b2-862e-20f6cc83dae1","statut":"AUTO_APPROVED","evaluation":{"statut_controle":"OK","motif":"Consultation correspondante trouvée dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":true,"date":true,"actes":true,"validite_inpe":true,"montant":true,"base_tnr":true,"double_facturation":true,"frequence":true},"scoring":{"risk_score":0.19,"fraud_score":0.19,"risk_level":"LOW","top_reasons":[{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":1.6666666666666667,"impact":0.0922,"source":"SHAP"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.0205,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0188,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":1.0,"impact":-0.007,"source":"SHAP"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":0.12,"impact":-0.0045,"source":"SHAP"}]},"dpi_statut":"VERIFIE","encounter_id":"ENC-2026-00412","demonstration":true,"ins":"INS-MA-2026-88492014","inpe_praticien":"INPE-0451298","montant_total_facture":250.0,"base_tnr":150.0},"montant":"105.0","cree_le":"2026-12-05T21:21:08.809839+00:00","decide_le":null,"decide_par":null,"justification":null},{"id":"f244220a-3733-4495-90cf-55076a9acd04","fse_id":"DEMO-3984c8e8-4512-4d47-b6ab-5d348152d6b3","statut":"AUTO_APPROVED","evaluation":{"statut_controle":"OK","motif":"Consultation correspondante trouvée dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":true,"date":true,"actes":true,"validite_inpe":true,"montant":true,"base_tnr":true,"double_facturation":true,"frequence":true},"scoring":{"risk_score":0.19,"fraud_score":0.19,"risk_level":"LOW","top_reasons":[{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":1.6666666666666667,"impact":0.0922,"source":"SHAP"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.0205,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0188,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":1.0,"impact":-0.007,"source":"SHAP"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":0.12,"impact":-0.0045,"source":"SHAP"}]},"dpi_statut":"VERIFIE","encounter_id":"ENC-2026-00412","demonstration":true,"ins":"INS-MA-2026-88492014","inpe_praticien":"INPE-0451298","montant_total_facture":250.0,"base_tnr":150.0},"montant":"105.0","cree_le":"2026-12-05T21:35:18.443598+00:00","decide_le":null,"decide_par":null,"justification":null},{"id":"a97be9ee-3288-477a-8b49-88190565c577","fse_id":"DEMO-f3e48ffa-c684-4eaf-a217-10927e32491b","statut":"AUTO_APPROVED","evaluation":{"statut_controle":"OK","motif":"Consultation correspondante trouvée dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":true,"date":true,"actes":true,"validite_inpe":true,"montant":true,"base_tnr":true,"double_facturation":true,"frequence":true},"scoring":{"risk_score":0.19,"fraud_score":0.19,"risk_level":"LOW","top_reasons":[{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":1.6666666666666667,"impact":0.0922,"source":"SHAP"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.0205,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0188,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":1.0,"impact":-0.007,"source":"SHAP"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":0.12,"impact":-0.0045,"source":"SHAP"}]},"dpi_statut":"VERIFIE","encounter_id":"ENC-2026-00412","demonstration":true,"ins":"INS-MA-2026-88492014","inpe_praticien":"INPE-0451298","montant_total_facture":250.0,"base_tnr":150.0},"montant":"105.0","cree_le":"2026-12-05T21:35:30.573203+00:00","decide_le":null,"decide_par":null,"justification":null},{"id":"da4b5541-cce6-4e04-afa9-0916c34b029c","fse_id":"DEMO-02bb01da-2f85-47e4-ad32-c55a78a8ea26","statut":"AUTO_APPROVED","evaluation":{"statut_controle":"OK","motif":"Consultation correspondante trouvée dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":true,"date":true,"actes":true,"validite_inpe":true,"montant":true,"base_tnr":true,"double_facturation":true,"frequence":true},"scoring":{"risk_score":0.19,"fraud_score":0.19,"risk_level":"LOW","top_reasons":[{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":1.6666666666666667,"impact":0.0922,"source":"SHAP"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.0205,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0188,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":1.0,"impact":-0.007,"source":"SHAP"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":0.12,"impact":-0.0045,"source":"SHAP"}]},"dpi_statut":"VERIFIE","encounter_id":"ENC-2026-00412","demonstration":true,"ins":"INS-MA-2026-88492014","inpe_praticien":"INPE-0451298","montant_total_facture":250.0,"base_tnr":150.0},"montant":"105.0","cree_le":"2026-12-05T21:35:47.521783+00:00","decide_le":null,"decide_par":null,"justification":null},{"id":"df7ef2e7-5b81-43fc-9794-bd01064fdb53","fse_id":"DEMO-3426bd97-a516-4748-b2a6-1ff2443a6d84","statut":"AUTO_APPROVED","evaluation":{"statut_controle":"OK","motif":"Consultation correspondante trouvée dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":true,"date":true,"actes":true,"validite_inpe":true,"montant":true,"base_tnr":true,"double_facturation":true,"frequence":true},"scoring":{"risk_score":0.19,"fraud_score":0.19,"risk_level":"LOW","top_reasons":[{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":1.6666666666666667,"impact":0.0922,"source":"SHAP"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.0205,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0188,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":1.0,"impact":-0.007,"source":"SHAP"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":0.12,"impact":-0.0045,"source":"SHAP"}]},"dpi_statut":"VERIFIE","encounter_id":"ENC-2026-00412","demonstration":true,"ins":"INS-MA-2026-88492014","inpe_praticien":"INPE-0451298","montant_total_facture":250.0,"base_tnr":150.0},"montant":"105.0","cree_le":"2026-12-05T21:35:55.094775+00:00","decide_le":null,"decide_par":null,"justification":null},{"id":"536f6ff3-59c4-473f-a2cd-f3915afb70e4","fse_id":"FSE-G1-TC10-20261209","statut":"AUTO_APPROVED","evaluation":{"statut_controle":"OK","motif":"Consultation correspondante trouvée dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":true,"date":true,"actes":true,"validite_inpe":true,"montant":null,"base_tnr":null,"double_facturation":true,"frequence":true},"scoring":{"risk_score":0.13,"fraud_score":0.13,"risk_level":"LOW","top_reasons":[{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.03,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0167,"source":"SHAP"},{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":1.0,"impact":0.0133,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":1.0,"impact":-0.0025,"source":"SHAP"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":0.12,"impact":0.0025,"source":"SHAP"}]},"dpi_statut":"VERIFIE","encounter_id":"ENC-G1-TC10-20261209","demonstration":false,"ins":"INS-MA-2026-88492014","inpe_praticien":"045129800","montant_total_facture":150.0,"base_tnr":150.0},"montant":"105","cree_le":"2026-12-09T23:50:16.246193+00:00","decide_le":null,"decide_par":null,"justification":null}]
```

**29. AGENT_AMO · GET · HTTP 200**

```text
GET http://localhost:5173/api/v1/fraud/cases?statut=REJECTED&limit=100&offset=0
```

```http
HTTP 200 OK
cache-control: no-cache, no-store, max-age=0, must-revalidate
connection: close
content-length: 3016
content-type: application/json
date: Thu, 10 Dec 2026 00:07:42 GMT
expires: 0
pragma: no-cache
referrer-policy: same-origin
server: uvicorn
vary: Origin, Access-Control-Request-Method, Access-Control-Request-Headers
x-content-type-options: nosniff
x-correlation-id: 97c846ae-2465-4c76-bddc-db5e19865965
x-frame-options: DENY
x-xss-protection: 0

[{"id":"2760b823-0d27-4e93-82ac-c1e363a8d535","fse_id":"DEMO-a4e0bd12-6c30-4fd0-a572-cea6e018b890","statut":"REJECTED","evaluation":{"statut_controle":"ALERTE","motif":"Consultation facturée sans trace correspondante dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":null,"praticien":null,"date":null,"actes":null,"validite_inpe":true,"montant":true,"base_tnr":true,"double_facturation":null,"frequence":null},"scoring":{"risk_score":0.7,"fraud_score":0.7,"risk_level":"HIGH","top_reasons":[{"feature":"controle","libelle":"Consultation facturée sans trace correspondante dans le DPI","valeur":"ALERTE","impact":0.51,"source":"REGLE"},{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":1.6666666666666667,"impact":0.0922,"source":"SHAP"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.0205,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0188,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":1.0,"impact":-0.007,"source":"SHAP"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":0.12,"impact":-0.0045,"source":"SHAP"}]},"dpi_statut":"ABSENT","encounter_id":null,"demonstration":true,"ins":"INS-MA-2026-88492014","inpe_praticien":"INPE-0451298","montant_total_facture":250.0,"base_tnr":150.0},"montant":"105.0","cree_le":"2026-12-05T21:35:47.697702+00:00","decide_le":"2026-12-05T21:36:07.701164+00:00","decide_par":"3","justification":"rejeter"},{"id":"45ed89e4-988d-41fe-b106-ab1cf23d540c","fse_id":"FSE-G1-TC12-20261209","statut":"REJECTED","evaluation":{"statut_controle":"CONTROLE_NON_EFFECTUE","motif":"Accès refusé par le patient. Contrôle clinique non effectué.","controles":{"consentement_dpi":false,"aiTrainingAllowed":false,"patient":null,"praticien":null,"date":null,"actes":null,"validite_inpe":true,"montant":null,"base_tnr":null,"double_facturation":null,"frequence":null},"scoring":{"risk_score":0.4,"fraud_score":0.4,"risk_level":"MEDIUM","top_reasons":[{"feature":"controle","libelle":"Accès refusé par le patient. Contrôle clinique non effectué.","valeur":"CONTROLE_NON_EFFECTUE","impact":0.4,"source":"REGLE"},{"feature":"consentement_ia","libelle":"Consentement IA non confirmé","valeur":false,"impact":null,"source":"REGLE"}]},"dpi_statut":"ACCES_REFUSE","encounter_id":null,"demonstration":false,"ins":"INS-MA-2026-77120345","inpe_praticien":"045129800","montant_total_facture":150.0,"base_tnr":150.0},"montant":"150","cree_le":"2026-12-09T23:50:16.536144+00:00","decide_le":"2026-12-09T23:51:53.140310+00:00","decide_par":"2","justification":"Motif de rejet de la FSE synthetique TC-12."}]
```

**30. AGENT_AMO · POST · HTTP 200**

```text
POST http://localhost:5173/api/v1/fraud/cases/677381cc-f0ee-432d-b795-350bbb00fefa/decision
{"decision":"REJECTED","justification":"Rejet UI TC-18 — FSE synthetique."}
```

```http
HTTP 200 OK
Access-Control-Allow-Origin: http://localhost:5173
cache-control: no-cache, no-store, max-age=0, must-revalidate
connection: close
content-length: 1836
content-type: application/json
date: Thu, 10 Dec 2026 00:07:43 GMT
expires: 0
pragma: no-cache
referrer-policy: same-origin
server: uvicorn
vary: Origin, Access-Control-Request-Method, Access-Control-Request-Headers
x-content-type-options: nosniff
x-correlation-id: 4c00a42c-9bb7-4929-9156-9f23b90c2c7e
x-frame-options: DENY
x-xss-protection: 0

{"id":"677381cc-f0ee-432d-b795-350bbb00fefa","fse_id":"FSE-G1-TC18-REJECT-20261209","statut":"REJECTED","evaluation":{"statut_controle":"ALERTE","motif":"Acte déjà facturé pour cette consultation.","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":true,"date":true,"actes":true,"validite_inpe":true,"montant":null,"base_tnr":null,"double_facturation":false,"frequence":null},"scoring":{"risk_score":0.74,"fraud_score":0.74,"risk_level":"HIGH","top_reasons":[{"feature":"controle","libelle":"Acte déjà facturé pour cette consultation.","valeur":"ALERTE","impact":0.0,"source":"REGLE"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":1.0,"impact":0.4072,"source":"SHAP"},{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":3.066666666666667,"impact":0.2188,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":3.0,"impact":0.028,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0105,"source":"SHAP"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.0055,"source":"SHAP"}]},"dpi_statut":"VERIFIE","encounter_id":"ENC-G1-TC11-20261209","demonstration":false,"ins":"INS-MA-2026-88492014","inpe_praticien":"045129800","montant_total_facture":460.0,"base_tnr":150.0},"montant":"105","cree_le":"2026-12-10T00:07:40.787569+00:00","decide_le":"2026-12-10T00:07:43.567583+00:00","decide_par":"2","justification":"Rejet UI TC-18 — FSE synthetique."}
```

##### Vérification des audits et indicateurs

Observations de l’interface :

```json
[
  {
    "case": "TC-17",
    "role": "AGENT_AMO",
    "claims": {
      "sub": "g1-tc01-amo@example.test",
      "roles": [
        "AGENT_AMO"
      ],
      "exp": 1796862223
    },
    "cards": [
      "",
      "2",
      "Gg1-tc01-amo@example.testg1-tc01-amo@example.test",
      "Assurance maladie3Inspecteur AMOConsultez les FSE signalées et enregistrez vos décisions de contrôle.Accéder à l’espace→Raccourci clavier : touche 3"
    ],
    "summary": "Plateforme hospitalière nationale · Maroc 2030\n2\nG\ng1-tc01-amo@example.test\ng1-tc01-amo@example.test\nBonjour, où travaillez-vous aujourd’hui ?\n\nSélectionnez l’espace auquel vous souhaitez accéder.\n\nAssurance maladie\n3\n\nInspecteur AMO\n\nConsultez les FSE signalées et enregistrez vos décisions de contrôle.\n\nAccéder à l’espace\n→\nRaccourci clavier : touche 3\nActivité récente\nReprendre où vous en étiez\n\nRetrouvez vos derniers dossiers en un clic."
  },
  {
    "case": "TC-18",
    "action": "Audit relu dans le portail",
    "id": "FSE-G1-TC18-APPROVE-20261209",
    "filter": "APPROVED",
    "note": "Validation UI TC-18 — FSE synthetique.",
    "audit": "FSE-G1-TC18-APPROVE-20261209\n\nActe déjà facturé pour cette consultation.\n\n74 %\nSeuil de revue 40 %\nVÉRIFIÉ — ENC-G1-TC11-20261209\nCONSENTEMENT IA · ACCORDÉ\n\nTNR 150,00 MAD · Part AMO 105,00 MAD\n\nContributions au score\nActe déjà facturé pour cette consultation.\nREGLE · observé ALERTE · 0.0 pts\nForte concentration relationnelle détectée par analyse graphe (collusion potentielle)\nSHAP · observé 1.00 · +40.7 pts\nDépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)\nSHAP · observé 3.03 · +21.9 pts\nFréquence anormale de consultations/actes sur 30 jours pour cet INS\nSHAP · observé 3.00 · +2.8 pts\nVolume journalier d'actes suspect pour ce praticien (INPE)\nSHAP · observé 15.00 · +1.1 pts\nCumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique\nSHAP · observé 1.00 · +0.5 pts\nAudit de la décision\n\nApprouvé · 10/12/2026 00:07\n\nAgent 2\n\nValidation UI TC-18 — FSE synthetique.",
    "kpis": [
      "En attente de revue1",
      "Alertes à haut risque1",
      "Approuvés aujourd’hui1",
      "Rejetés aujourd’hui1",
      "Montant en revue105,00 MAD"
    ]
  },
  {
    "case": "TC-18",
    "action": "Audit relu dans le portail",
    "id": "FSE-G1-TC18-REJECT-20261209",
    "filter": "REJECTED",
    "note": "Rejet UI TC-18 — FSE synthetique.",
    "audit": "FSE-G1-TC18-REJECT-20261209\n\nActe déjà facturé pour cette consultation.\n\n74 %\nSeuil de revue 40 %\nVÉRIFIÉ — ENC-G1-TC11-20261209\nCONSENTEMENT IA · ACCORDÉ\n\nTNR 150,00 MAD · Part AMO 105,00 MAD\n\nContributions au score\nActe déjà facturé pour cette consultation.\nREGLE · observé ALERTE · 0.0 pts\nForte concentration relationnelle détectée par analyse graphe (collusion potentielle)\nSHAP · observé 1.00 · +40.7 pts\nDépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)\nSHAP · observé 3.07 · +21.9 pts\nFréquence anormale de consultations/actes sur 30 jours pour cet INS\nSHAP · observé 3.00 · +2.8 pts\nVolume journalier d'actes suspect pour ce praticien (INPE)\nSHAP · observé 15.00 · +1.1 pts\nCumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique\nSHAP · observé 1.00 · +0.5 pts\nAudit de la décision\n\nRejeté · 10/12/2026 00:07\n\nAgent 2\n\nRejet UI TC-18 — FSE synthetique.",
    "kpis": [
      "En attente de revue1",
      "Alertes à haut risque1",
      "Approuvés aujourd’hui1",
      "Rejetés aujourd’hui1",
      "Montant en revue105,00 MAD"
    ]
  }
]
```

Console et échecs réseau :

```json
[
  {
    "role": "AGENT_AMO",
    "type": "debug",
    "text": "[vite] connecting...",
    "url": "http://localhost:5174/@vite/client"
  },
  {
    "role": "AGENT_AMO",
    "type": "debug",
    "text": "[vite] connected.",
    "url": "http://localhost:5174/@vite/client"
  },
  {
    "role": "AGENT_AMO",
    "type": "info",
    "text": "%cDownload the React DevTools for a better development experience: https://react.dev/link/react-devtools font-weight:bold",
    "url": "http://localhost:5174/node_modules/.vite/deps/react-dom_client.js?v=e96f1b38"
  },
  {
    "role": "AGENT_AMO",
    "type": "error",
    "text": "Failed to load resource: the server responded with a status of 404 (Not Found)",
    "url": "http://localhost:5174/favicon.ico"
  },
  {
    "role": "AGENT_AMO",
    "type": "error",
    "text": "Failed to load resource: the server responded with a status of 401 (Unauthorized)",
    "url": "http://localhost:8080/favicon.ico"
  },
  {
    "role": "AGENT_AMO",
    "type": "info",
    "text": "Autofocus processing was blocked because a document already has a focused element.",
    "url": "http://localhost:8080/login"
  },
  {
    "role": "AGENT_AMO",
    "type": "error",
    "text": "Failed to load resource: the server responded with a status of 401 (Unauthorized)",
    "url": "http://localhost:8080/favicon.ico"
  },
  {
    "role": "AGENT_AMO",
    "type": "debug",
    "text": "[vite] connecting...",
    "url": "http://localhost:5174/@vite/client"
  },
  {
    "role": "AGENT_AMO",
    "type": "debug",
    "text": "[vite] connected.",
    "url": "http://localhost:5174/@vite/client"
  },
  {
    "role": "AGENT_AMO",
    "type": "info",
    "text": "%cDownload the React DevTools for a better development experience: https://react.dev/link/react-devtools font-weight:bold",
    "url": "http://localhost:5174/node_modules/.vite/deps/react-dom_client.js?v=e96f1b38"
  },
  {
    "role": "AGENT_AMO",
    "type": "debug",
    "text": "[vite] connecting...",
    "url": "http://localhost:5173/@vite/client"
  },
  {
    "role": "AGENT_AMO",
    "type": "info",
    "text": "%cDownload the React DevTools for a better development experience: https://react.dev/link/react-devtools font-weight:bold",
    "url": "http://localhost:5173/node_modules/.vite/deps/react-dom_client.js?v=0a8f9556"
  },
  {
    "role": "AGENT_AMO",
    "type": "debug",
    "text": "[vite] connected.",
    "url": "http://localhost:5173/@vite/client"
  },
  {
    "role": "AGENT_AMO",
    "type": "error",
    "text": "Failed to load resource: the server responded with a status of 404 (Not Found)",
    "url": "http://localhost:5173/favicon.ico"
  }
]
```

Requêtes et réponses observées :

**1. AGENT_AMO · GET · HTTP 200**

```text
GET http://localhost:5174/
```

```http
HTTP 200 OK
Cache-Control: no-cache
Connection: keep-alive
Content-Length: 661
Content-Type: text/html
Date: Thu, 10 Dec 2026 00:08:40 GMT
Etag: W/"295-p0s7WF1uq8VlS7t6GqFG1eOxLyQ"
Keep-Alive: timeout=5
Vary: Origin
Vary: Sec-Fetch-Dest

<!doctype html>
<html lang="fr">
  <head>
    <script type="module">import { injectIntoGlobalHook } from "/@react-refresh";
injectIntoGlobalHook(window);
window.$RefreshReg$ = () => {};
window.$RefreshSig$ = () => (type) => type;</script>

    <script type="module" src="/@vite/client"></script>

    <meta charset="UTF-8" />
    <meta name="viewport" content="width=device-width, initial-scale=1.0" />
    <meta name="theme-color" content="#F5F8FC" />
    <title>Smart Health Nation – Maroc 2030 | Choix de l’espace</title>
  </head>
  <body>
    <div id="root"></div>
    <script type="module" src="/src/main.tsx"></script>
  </body>
</html>
```

**2. AGENT_AMO · GET · HTTP 302**

```text
GET http://localhost:8080/oauth2/authorize?response_type=code&client_id=g1-portal&redirect_uri=http%3A%2F%2Flocalhost%3A5174%2Fauth%2Fcallback&scope=openid+profile&state=[masque]&code_challenge=[masque]&code_challenge_method=S256
```

```http
HTTP 302 Found
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Content-Length: 0
Date: Thu, 10 Dec 2026 00:08:41 GMT
Expires: 0
Location: http://localhost:8080/login
Pragma: no-cache
Referrer-Policy: same-origin
Set-Cookie: SESSION=[masque]; Path=/; HttpOnly; SameSite=Lax
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-Content-Type-Options: nosniff
X-Correlation-ID: 2393f61d-d546-4df6-b88d-a3719508d726
X-Frame-Options: DENY
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Remaining: 19
X-RateLimit-Replenish-Rate: 10
X-RateLimit-Requested-Tokens: 1
X-XSS-Protection: 0

[Corps de redirection ou réponse inaccessible à Playwright]
```

**3. AGENT_AMO · GET · HTTP 200**

```text
GET http://localhost:8080/login
```

```http
HTTP 200 OK
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Content-Length: 1726
Content-Type: text/html;charset=UTF-8
Date: Thu, 10 Dec 2026 00:08:41 GMT
Expires: 0
Pragma: no-cache
Referrer-Policy: same-origin
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-Content-Type-Options: nosniff
X-Correlation-ID: 54d64318-762a-4473-9a6a-119e5b4d2223
X-Frame-Options: DENY
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Remaining: 18
X-RateLimit-Replenish-Rate: 10
X-RateLimit-Requested-Tokens: 1
X-XSS-Protection: 0

<!doctype html>
<html lang="fr">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <title>Connexion · Smart Health</title>
  <style>
    body { font-family: system-ui, sans-serif; max-width: 26rem; margin: 3rem auto; padding: 0 1rem; }
    label { display: block; margin-top: .75rem; }
    input { width: 100%; padding: .5rem; box-sizing: border-box; }
    button { margin-top: 1rem; padding: .5rem 1rem; }
    button.link { background: none; border: none; color: #0645ad; padding: 0; cursor: pointer; }
    details { margin-top: 2rem; }
    .error { color: #b00020; } .info { color: #1b5e20; }
  </style>
</head>
<body>
<h1>Connexion</h1>
<form method="post" action="login/otp/send">
  <label for="cin">Numéro de CIN</label>
  <input id="cin" name="cin" type="text" required autofocus autocomplete="username"
         placeholder="AB123456" maxlength="16" />
  <input name="_csrf" type="hidden" value="[masque]" />
  <button type="submit">Recevoir un code par e-mail</button>
</form>
<details>
  <summary>Administrateur</summary>
  <form method="post" action="login">
    <label for="username">E-mail</label>
    <input id="username" name="username" type="email" required autocomplete="email" />
    <label for="password">Mot de passe</label>
    <input id="password" name="password" type="password" required autocomplete="current-password" />
    <input name="_csrf" type="hidden" value="[masque]" />
    <button type="submit">Se connecter</button>
  </form>
</details>

</body>
</html>
```

**4. AGENT_AMO · POST · HTTP 302**

```text
POST http://localhost:8080/login/otp/send
[["cin","QA260001"],["_csrf","[masque]"]]
```

```http
HTTP 302 Found
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Content-Language: en-US
Content-Length: 0
Date: Thu, 10 Dec 2026 00:08:42 GMT
Expires: 0
Location: http://localhost:8080/login/otp
Pragma: no-cache
Referrer-Policy: same-origin
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-Content-Type-Options: nosniff
X-Correlation-ID: 6501cfbd-497b-4344-a818-abbd3f4310af
X-Frame-Options: DENY
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Remaining: 19
X-RateLimit-Replenish-Rate: 10
X-RateLimit-Requested-Tokens: 1
X-XSS-Protection: 0

[Corps de redirection ou réponse inaccessible à Playwright]
```

**5. AGENT_AMO · GET · HTTP 200**

```text
GET http://localhost:8080/login/otp
```

```http
HTTP 200 OK
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Content-Length: 1630
Content-Type: text/html;charset=UTF-8
Date: Thu, 10 Dec 2026 00:08:42 GMT
Expires: 0
Pragma: no-cache
Referrer-Policy: same-origin
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-Content-Type-Options: nosniff
X-Correlation-ID: 16fff600-473c-4b25-abbb-d2d3f5082651
X-Frame-Options: DENY
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Remaining: 18
X-RateLimit-Replenish-Rate: 10
X-RateLimit-Requested-Tokens: 1
X-XSS-Protection: 0

<!doctype html>
<html lang="fr">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <title>Code de connexion · Smart Health</title>
  <style>
    body { font-family: system-ui, sans-serif; max-width: 26rem; margin: 3rem auto; padding: 0 1rem; }
    label { display: block; margin-top: .75rem; }
    input { width: 100%; padding: .5rem; box-sizing: border-box; }
    button { margin-top: 1rem; padding: .5rem 1rem; }
    button.link { background: none; border: none; color: #0645ad; padding: 0; cursor: pointer; }
    details { margin-top: 2rem; }
    .error { color: #b00020; } .info { color: #1b5e20; }
  </style>
</head>
<body>
<p class="info">Si un compte correspond au CIN QA260001, un code a été envoyé à son adresse e-mail.</p><h1>Code de connexion</h1>
<form method="post" action="otp">
  <label for="code">Code reçu par e-mail</label>
  <input id="code" name="code" type="text" inputmode="numeric" pattern="[0-9]*" required autofocus
         autocomplete="one-time-code" maxlength="10" />
  <input name="_csrf" type="hidden" value="[masque]" />
  <button type="submit">Se connecter</button>
</form>
<form method="post" action="otp/send">
  <input name="cin" type="hidden" value="QA260001" />
  <input name="_csrf" type="hidden" value="[masque]" />
  <button type="submit" class="link">Renvoyer un code</button>
</form>
<p><a href="../login">Changer de CIN</a></p>

</body>
</html>
```

**6. AGENT_AMO · POST · HTTP 302**

```text
POST http://localhost:8080/login/otp
[["code","[masque]"],["_csrf","[masque]"]]
```

```http
HTTP 302 Found
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Content-Length: 0
Date: Thu, 10 Dec 2026 00:08:43 GMT
Expires: 0
Location: http://localhost:8080/oauth2/authorize?response_type=code&client_id=g1-portal&redirect_uri=http%3A%2F%2Flocalhost%3A5174%2Fauth%2Fcallback&scope=openid+profile&state=[masque]&code_challenge=[masque]&code_challenge_method=S256&continue
Pragma: no-cache
Referrer-Policy: same-origin
Set-Cookie: SESSION=[masque]; Path=/; HttpOnly; SameSite=Lax
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-Content-Type-Options: nosniff
X-Correlation-ID: 68f6f3c6-043c-48c3-9f71-34c70cad9d99
X-Frame-Options: DENY
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Remaining: 17
X-RateLimit-Replenish-Rate: 10
X-RateLimit-Requested-Tokens: 1
X-XSS-Protection: 0

[Corps de redirection ou réponse inaccessible à Playwright]
```

**7. AGENT_AMO · GET · HTTP 302**

```text
GET http://localhost:8080/oauth2/authorize?response_type=code&client_id=g1-portal&redirect_uri=http%3A%2F%2Flocalhost%3A5174%2Fauth%2Fcallback&scope=openid+profile&state=[masque]&code_challenge=[masque]&code_challenge_method=S256&continue
```

```http
HTTP 302 Found
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Content-Length: 0
Date: Thu, 10 Dec 2026 00:08:43 GMT
Expires: 0
Location: http://localhost:5174/auth/callback?code=[masque]&state=[masque]
Pragma: no-cache
Referrer-Policy: same-origin
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-Content-Type-Options: nosniff
X-Correlation-ID: e285d180-9451-4e7b-8ddf-c6bf8cbe8382
X-Frame-Options: DENY
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Remaining: 19
X-RateLimit-Replenish-Rate: 10
X-RateLimit-Requested-Tokens: 1
X-XSS-Protection: 0

[Corps de redirection ou réponse inaccessible à Playwright]
```

**8. AGENT_AMO · GET · HTTP 200**

```text
GET http://localhost:5174/auth/callback?code=[masque]&state=[masque]
```

```http
HTTP 200 OK
Cache-Control: no-cache
Connection: keep-alive
Content-Length: 661
Content-Type: text/html
Date: Thu, 10 Dec 2026 00:08:43 GMT
Etag: W/"295-p0s7WF1uq8VlS7t6GqFG1eOxLyQ"
Keep-Alive: timeout=5
Vary: Origin
Vary: Sec-Fetch-Dest

<!doctype html>
<html lang="fr">
  <head>
    <script type="module">import { injectIntoGlobalHook } from "/@react-refresh";
injectIntoGlobalHook(window);
window.$RefreshReg$ = () => {};
window.$RefreshSig$ = () => (type) => type;</script>

    <script type="module" src="/@vite/client"></script>

    <meta charset="UTF-8" />
    <meta name="viewport" content="width=device-width, initial-scale=1.0" />
    <meta name="theme-color" content="#F5F8FC" />
    <title>Smart Health Nation – Maroc 2030 | Choix de l’espace</title>
  </head>
  <body>
    <div id="root"></div>
    <script type="module" src="/src/main.tsx"></script>
  </body>
</html>
```

**9. AGENT_AMO · POST · HTTP 200**

```text
POST http://localhost:8080/oauth2/token
[["grant_type","authorization_code"],["client_id","g1-portal"],["code","[masque]"],["redirect_uri","http://localhost:5174/auth/callback"],["code_verifier","[masque]"]]
```

```http
HTTP 200 OK
Access-Control-Allow-Origin: http://localhost:5174
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Content-Type: application/json;charset=UTF-8
Date: Thu, 10 Dec 2026 00:08:43 GMT
Expires: 0
Pragma: no-cache
Referrer-Policy: same-origin
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
X-Content-Type-Options: nosniff
X-Correlation-ID: d67ec787-6bbb-42fa-bb1b-d58954102e40
X-Frame-Options: DENY
X-RateLimit-Burst-Capacity: 10
X-RateLimit-Remaining: 9
X-RateLimit-Replenish-Rate: 1
X-RateLimit-Requested-Tokens: 1
X-XSS-Protection: 0
transfer-encoding: chunked

{"access_token":"[masque]","refresh_token":"[masque]","scope":"openid profile","id_token":"[masque]","token_type":"Bearer","expires_in":899}
```

**10. AGENT_AMO · GET · HTTP 200**

```text
GET http://localhost:5173/inspecteur-amo
```

```http
HTTP 200 OK
Cache-Control: no-cache
Connection: keep-alive
Content-Length: 938
Content-Type: text/html
Date: Thu, 10 Dec 2026 00:08:43 GMT
Etag: W/"3aa-LycoJFa2NRygJXSz6IgJNmTDhtk"
Keep-Alive: timeout=5
Vary: Origin

<!doctype html>
<html lang="fr">
  <head>
    <script type="module">import { injectIntoGlobalHook } from "/@react-refresh";
injectIntoGlobalHook(window);
window.$RefreshReg$ = () => {};
window.$RefreshSig$ = () => (type) => type;</script>

    <script type="module" src="/@vite/client"></script>

    <meta charset="UTF-8" />
    <meta name="viewport" content="width=device-width, initial-scale=1.0" />
    <title>Maroc Smart Health Nation 2030 — Portail G1</title>
    <link rel="preconnect" href="https://fonts.googleapis.com" />
    <link rel="preconnect" href="https://fonts.gstatic.com" crossorigin />
    <link
      href="https://fonts.googleapis.com/css2?family=Inter:wght@300;400;500;600;700;800&family=Plus+Jakarta+Sans:wght@400;500;600;700;800&display=swap"
      rel="stylesheet"
    />
  </head>
  <body>
    <div id="root"></div>
    <script type="module" src="/src/main.tsx"></script>
  </body>
</html>
```

**11. AGENT_AMO · GET · HTTP 200**

```text
GET http://localhost:5173/api/v1/fraud/cases?statut=REJECTED&limit=100&offset=0
```

```http
HTTP 200 OK
cache-control: no-cache, no-store, max-age=0, must-revalidate
connection: close
content-length: 4853
content-type: application/json
date: Thu, 10 Dec 2026 00:08:43 GMT
expires: 0
pragma: no-cache
referrer-policy: same-origin
server: uvicorn
vary: Origin, Access-Control-Request-Method, Access-Control-Request-Headers
x-content-type-options: nosniff
x-correlation-id: a5f18097-1adb-42f4-84b6-99e882e2480b
x-frame-options: DENY
x-xss-protection: 0

[{"id":"2760b823-0d27-4e93-82ac-c1e363a8d535","fse_id":"DEMO-a4e0bd12-6c30-4fd0-a572-cea6e018b890","statut":"REJECTED","evaluation":{"statut_controle":"ALERTE","motif":"Consultation facturée sans trace correspondante dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":null,"praticien":null,"date":null,"actes":null,"validite_inpe":true,"montant":true,"base_tnr":true,"double_facturation":null,"frequence":null},"scoring":{"risk_score":0.7,"fraud_score":0.7,"risk_level":"HIGH","top_reasons":[{"feature":"controle","libelle":"Consultation facturée sans trace correspondante dans le DPI","valeur":"ALERTE","impact":0.51,"source":"REGLE"},{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":1.6666666666666667,"impact":0.0922,"source":"SHAP"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.0205,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0188,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":1.0,"impact":-0.007,"source":"SHAP"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":0.12,"impact":-0.0045,"source":"SHAP"}]},"dpi_statut":"ABSENT","encounter_id":null,"demonstration":true,"ins":"INS-MA-2026-88492014","inpe_praticien":"INPE-0451298","montant_total_facture":250.0,"base_tnr":150.0},"montant":"105.0","cree_le":"2026-12-05T21:35:47.697702+00:00","decide_le":"2026-12-05T21:36:07.701164+00:00","decide_par":"3","justification":"rejeter"},{"id":"45ed89e4-988d-41fe-b106-ab1cf23d540c","fse_id":"FSE-G1-TC12-20261209","statut":"REJECTED","evaluation":{"statut_controle":"CONTROLE_NON_EFFECTUE","motif":"Accès refusé par le patient. Contrôle clinique non effectué.","controles":{"consentement_dpi":false,"aiTrainingAllowed":false,"patient":null,"praticien":null,"date":null,"actes":null,"validite_inpe":true,"montant":null,"base_tnr":null,"double_facturation":null,"frequence":null},"scoring":{"risk_score":0.4,"fraud_score":0.4,"risk_level":"MEDIUM","top_reasons":[{"feature":"controle","libelle":"Accès refusé par le patient. Contrôle clinique non effectué.","valeur":"CONTROLE_NON_EFFECTUE","impact":0.4,"source":"REGLE"},{"feature":"consentement_ia","libelle":"Consentement IA non confirmé","valeur":false,"impact":null,"source":"REGLE"}]},"dpi_statut":"ACCES_REFUSE","encounter_id":null,"demonstration":false,"ins":"INS-MA-2026-77120345","inpe_praticien":"045129800","montant_total_facture":150.0,"base_tnr":150.0},"montant":"150","cree_le":"2026-12-09T23:50:16.536144+00:00","decide_le":"2026-12-09T23:51:53.140310+00:00","decide_par":"2","justification":"Motif de rejet de la FSE synthetique TC-12."},{"id":"677381cc-f0ee-432d-b795-350bbb00fefa","fse_id":"FSE-G1-TC18-REJECT-20261209","statut":"REJECTED","evaluation":{"statut_controle":"ALERTE","motif":"Acte déjà facturé pour cette consultation.","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":true,"date":true,"actes":true,"validite_inpe":true,"montant":null,"base_tnr":null,"double_facturation":false,"frequence":null},"scoring":{"risk_score":0.74,"fraud_score":0.74,"risk_level":"HIGH","top_reasons":[{"feature":"controle","libelle":"Acte déjà facturé pour cette consultation.","valeur":"ALERTE","impact":0.0,"source":"REGLE"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":1.0,"impact":0.4072,"source":"SHAP"},{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":3.066666666666667,"impact":0.2188,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":3.0,"impact":0.028,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0105,"source":"SHAP"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.0055,"source":"SHAP"}]},"dpi_statut":"VERIFIE","encounter_id":"ENC-G1-TC11-20261209","demonstration":false,"ins":"INS-MA-2026-88492014","inpe_praticien":"045129800","montant_total_facture":460.0,"base_tnr":150.0},"montant":"105","cree_le":"2026-12-10T00:07:40.787569+00:00","decide_le":"2026-12-10T00:07:43.567583+00:00","decide_par":"2","justification":"Rejet UI TC-18 — FSE synthetique."}]
```

**12. AGENT_AMO · GET · HTTP 200**

```text
GET http://localhost:5173/api/v1/fraud/cases?statut=AUTO_APPROVED&limit=100&offset=0
```

```http
HTTP 200 OK
cache-control: no-cache, no-store, max-age=0, must-revalidate
connection: close
content-length: 9949
content-type: application/json
date: Thu, 10 Dec 2026 00:08:43 GMT
expires: 0
pragma: no-cache
referrer-policy: same-origin
server: uvicorn
vary: Origin, Access-Control-Request-Method, Access-Control-Request-Headers
x-content-type-options: nosniff
x-correlation-id: f91e7e13-1e46-481d-bebc-25ae01c97ea9
x-frame-options: DENY
x-xss-protection: 0

[{"id":"573bbf27-d0ac-4146-bbac-0958e67b8817","fse_id":"DEMO-b20542c4-583f-44b2-862e-20f6cc83dae1","statut":"AUTO_APPROVED","evaluation":{"statut_controle":"OK","motif":"Consultation correspondante trouvée dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":true,"date":true,"actes":true,"validite_inpe":true,"montant":true,"base_tnr":true,"double_facturation":true,"frequence":true},"scoring":{"risk_score":0.19,"fraud_score":0.19,"risk_level":"LOW","top_reasons":[{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":1.6666666666666667,"impact":0.0922,"source":"SHAP"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.0205,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0188,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":1.0,"impact":-0.007,"source":"SHAP"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":0.12,"impact":-0.0045,"source":"SHAP"}]},"dpi_statut":"VERIFIE","encounter_id":"ENC-2026-00412","demonstration":true,"ins":"INS-MA-2026-88492014","inpe_praticien":"INPE-0451298","montant_total_facture":250.0,"base_tnr":150.0},"montant":"105.0","cree_le":"2026-12-05T21:21:08.809839+00:00","decide_le":null,"decide_par":null,"justification":null},{"id":"f244220a-3733-4495-90cf-55076a9acd04","fse_id":"DEMO-3984c8e8-4512-4d47-b6ab-5d348152d6b3","statut":"AUTO_APPROVED","evaluation":{"statut_controle":"OK","motif":"Consultation correspondante trouvée dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":true,"date":true,"actes":true,"validite_inpe":true,"montant":true,"base_tnr":true,"double_facturation":true,"frequence":true},"scoring":{"risk_score":0.19,"fraud_score":0.19,"risk_level":"LOW","top_reasons":[{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":1.6666666666666667,"impact":0.0922,"source":"SHAP"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.0205,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0188,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":1.0,"impact":-0.007,"source":"SHAP"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":0.12,"impact":-0.0045,"source":"SHAP"}]},"dpi_statut":"VERIFIE","encounter_id":"ENC-2026-00412","demonstration":true,"ins":"INS-MA-2026-88492014","inpe_praticien":"INPE-0451298","montant_total_facture":250.0,"base_tnr":150.0},"montant":"105.0","cree_le":"2026-12-05T21:35:18.443598+00:00","decide_le":null,"decide_par":null,"justification":null},{"id":"a97be9ee-3288-477a-8b49-88190565c577","fse_id":"DEMO-f3e48ffa-c684-4eaf-a217-10927e32491b","statut":"AUTO_APPROVED","evaluation":{"statut_controle":"OK","motif":"Consultation correspondante trouvée dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":true,"date":true,"actes":true,"validite_inpe":true,"montant":true,"base_tnr":true,"double_facturation":true,"frequence":true},"scoring":{"risk_score":0.19,"fraud_score":0.19,"risk_level":"LOW","top_reasons":[{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":1.6666666666666667,"impact":0.0922,"source":"SHAP"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.0205,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0188,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":1.0,"impact":-0.007,"source":"SHAP"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":0.12,"impact":-0.0045,"source":"SHAP"}]},"dpi_statut":"VERIFIE","encounter_id":"ENC-2026-00412","demonstration":true,"ins":"INS-MA-2026-88492014","inpe_praticien":"INPE-0451298","montant_total_facture":250.0,"base_tnr":150.0},"montant":"105.0","cree_le":"2026-12-05T21:35:30.573203+00:00","decide_le":null,"decide_par":null,"justification":null},{"id":"da4b5541-cce6-4e04-afa9-0916c34b029c","fse_id":"DEMO-02bb01da-2f85-47e4-ad32-c55a78a8ea26","statut":"AUTO_APPROVED","evaluation":{"statut_controle":"OK","motif":"Consultation correspondante trouvée dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":true,"date":true,"actes":true,"validite_inpe":true,"montant":true,"base_tnr":true,"double_facturation":true,"frequence":true},"scoring":{"risk_score":0.19,"fraud_score":0.19,"risk_level":"LOW","top_reasons":[{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":1.6666666666666667,"impact":0.0922,"source":"SHAP"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.0205,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0188,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":1.0,"impact":-0.007,"source":"SHAP"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":0.12,"impact":-0.0045,"source":"SHAP"}]},"dpi_statut":"VERIFIE","encounter_id":"ENC-2026-00412","demonstration":true,"ins":"INS-MA-2026-88492014","inpe_praticien":"INPE-0451298","montant_total_facture":250.0,"base_tnr":150.0},"montant":"105.0","cree_le":"2026-12-05T21:35:47.521783+00:00","decide_le":null,"decide_par":null,"justification":null},{"id":"df7ef2e7-5b81-43fc-9794-bd01064fdb53","fse_id":"DEMO-3426bd97-a516-4748-b2a6-1ff2443a6d84","statut":"AUTO_APPROVED","evaluation":{"statut_controle":"OK","motif":"Consultation correspondante trouvée dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":true,"date":true,"actes":true,"validite_inpe":true,"montant":true,"base_tnr":true,"double_facturation":true,"frequence":true},"scoring":{"risk_score":0.19,"fraud_score":0.19,"risk_level":"LOW","top_reasons":[{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":1.6666666666666667,"impact":0.0922,"source":"SHAP"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.0205,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0188,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":1.0,"impact":-0.007,"source":"SHAP"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":0.12,"impact":-0.0045,"source":"SHAP"}]},"dpi_statut":"VERIFIE","encounter_id":"ENC-2026-00412","demonstration":true,"ins":"INS-MA-2026-88492014","inpe_praticien":"INPE-0451298","montant_total_facture":250.0,"base_tnr":150.0},"montant":"105.0","cree_le":"2026-12-05T21:35:55.094775+00:00","decide_le":null,"decide_par":null,"justification":null},{"id":"536f6ff3-59c4-473f-a2cd-f3915afb70e4","fse_id":"FSE-G1-TC10-20261209","statut":"AUTO_APPROVED","evaluation":{"statut_controle":"OK","motif":"Consultation correspondante trouvée dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":true,"date":true,"actes":true,"validite_inpe":true,"montant":null,"base_tnr":null,"double_facturation":true,"frequence":true},"scoring":{"risk_score":0.13,"fraud_score":0.13,"risk_level":"LOW","top_reasons":[{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.03,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0167,"source":"SHAP"},{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":1.0,"impact":0.0133,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":1.0,"impact":-0.0025,"source":"SHAP"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":0.12,"impact":0.0025,"source":"SHAP"}]},"dpi_statut":"VERIFIE","encounter_id":"ENC-G1-TC10-20261209","demonstration":false,"ins":"INS-MA-2026-88492014","inpe_praticien":"045129800","montant_total_facture":150.0,"base_tnr":150.0},"montant":"105","cree_le":"2026-12-09T23:50:16.246193+00:00","decide_le":null,"decide_par":null,"justification":null}]
```

**13. AGENT_AMO · GET · HTTP 200**

```text
GET http://localhost:5173/api/v1/fraud/cases?statut=PENDING_REVIEW&limit=100&offset=0
```

```http
HTTP 200 OK
cache-control: no-cache, no-store, max-age=0, must-revalidate
connection: close
content-length: 1790
content-type: application/json
date: Thu, 10 Dec 2026 00:08:43 GMT
expires: 0
pragma: no-cache
referrer-policy: same-origin
server: uvicorn
vary: Origin, Access-Control-Request-Method, Access-Control-Request-Headers
x-content-type-options: nosniff
x-correlation-id: eb7629d8-02d1-4328-895e-a7c5689689d2
x-frame-options: DENY
x-xss-protection: 0

[{"id":"69e3f3d9-b006-4a3a-bac1-a5fbe27e9847","fse_id":"FSE-G1-TC07-20261209","statut":"PENDING_REVIEW","evaluation":{"statut_controle":"ALERTE","motif":"Consultation facturée sans trace correspondante dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":false,"date":false,"actes":true,"validite_inpe":null,"montant":true,"base_tnr":true,"double_facturation":null,"frequence":null},"scoring":{"risk_score":0.7,"fraud_score":0.7,"risk_level":"HIGH","top_reasons":[{"feature":"controle","libelle":"Consultation facturée sans trace correspondante dans le DPI","valeur":"ALERTE","impact":0.51,"source":"REGLE"},{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":1.6666666666666667,"impact":0.0922,"source":"SHAP"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.0205,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0188,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":1.0,"impact":-0.007,"source":"SHAP"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":0.12,"impact":-0.0045,"source":"SHAP"}]},"dpi_statut":"ABSENT","encounter_id":null,"demonstration":false,"ins":"INS-MA-2026-88492014","inpe_praticien":"045129800","montant_total_facture":250.0,"base_tnr":150.0},"montant":"105","cree_le":"2026-12-09T23:41:30.190423+00:00","decide_le":null,"decide_par":null,"justification":null}]
```

**14. AGENT_AMO · GET · HTTP 200**

```text
GET http://localhost:5173/api/v1/fraud/cases?statut=APPROVED&limit=100&offset=0
```

```http
HTTP 200 OK
cache-control: no-cache, no-store, max-age=0, must-revalidate
connection: close
content-length: 9084
content-type: application/json
date: Thu, 10 Dec 2026 00:08:43 GMT
expires: 0
pragma: no-cache
referrer-policy: same-origin
server: uvicorn
vary: Origin, Access-Control-Request-Method, Access-Control-Request-Headers
x-content-type-options: nosniff
x-correlation-id: dad05ffa-fb65-4f2b-9a97-0f37c5765b4e
x-frame-options: DENY
x-xss-protection: 0

[{"id":"100063ee-2503-4bd8-adbb-72b82209db3f","fse_id":"DEMO-594527e7-3242-4862-a4b6-2d122b575061","statut":"APPROVED","evaluation":{"statut_controle":"ALERTE","motif":"Consultation facturée sans trace correspondante dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":null,"praticien":null,"date":null,"actes":null,"validite_inpe":true,"montant":true,"base_tnr":true,"double_facturation":null,"frequence":null},"scoring":{"risk_score":0.7,"fraud_score":0.7,"risk_level":"HIGH","top_reasons":[{"feature":"controle","libelle":"Consultation facturée sans trace correspondante dans le DPI","valeur":"ALERTE","impact":0.51,"source":"REGLE"},{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":1.6666666666666667,"impact":0.0922,"source":"SHAP"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.0205,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0188,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":1.0,"impact":-0.007,"source":"SHAP"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":0.12,"impact":-0.0045,"source":"SHAP"}]},"dpi_statut":"ABSENT","encounter_id":null,"demonstration":true,"ins":"INS-MA-2026-88492014","inpe_praticien":"INPE-0451298","montant_total_facture":250.0,"base_tnr":150.0},"montant":"105.0","cree_le":"2026-12-05T21:21:09.043689+00:00","decide_le":"2026-12-05T21:35:50.967419+00:00","decide_par":"3","justification":"je teste"},{"id":"a021b89a-b6fe-497f-be09-19f9015e40b5","fse_id":"FSE-VERIFICATION-309bc82337f7","statut":"APPROVED","evaluation":{"statut_controle":"ALERTE","motif":"Consultation facturée sans trace correspondante dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":false,"date":false,"actes":true,"validite_inpe":null,"montant":false,"base_tnr":true,"double_facturation":null,"frequence":null},"scoring":{"risk_score":0.7,"fraud_score":0.7,"risk_level":"HIGH","top_reasons":[{"feature":"controle","libelle":"Consultation facturée sans trace correspondante dans le DPI","valeur":"ALERTE","impact":0.57,"source":"REGLE"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.03,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0167,"source":"SHAP"},{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":1.0,"impact":0.0133,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":1.0,"impact":-0.0025,"source":"SHAP"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":0.12,"impact":0.0025,"source":"SHAP"}]},"dpi_statut":"ABSENT","encounter_id":null,"demonstration":false,"ins":"INS-MA-2026-88492014","inpe_praticien":"045123789","montant_total_facture":150.0,"base_tnr":150.0},"montant":"105","cree_le":"2026-12-05T21:21:10.752021+00:00","decide_le":"2026-12-05T21:21:10.908573+00:00","decide_par":"2","justification":"Validation de la fiche fictive de verification."},{"id":"9be05f2c-8024-4159-91e3-1924867e5122","fse_id":"FSE-VERIFICATION-2c56b46e2395","statut":"APPROVED","evaluation":{"statut_controle":"ALERTE","motif":"Consultation facturée sans trace correspondante dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":false,"date":false,"actes":true,"validite_inpe":null,"montant":false,"base_tnr":true,"double_facturation":null,"frequence":null},"scoring":{"risk_score":0.7,"fraud_score":0.7,"risk_level":"HIGH","top_reasons":[{"feature":"controle","libelle":"Consultation facturée sans trace correspondante dans le DPI","valeur":"ALERTE","impact":0.57,"source":"REGLE"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.03,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0167,"source":"SHAP"},{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":1.0,"impact":0.0133,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":1.0,"impact":-0.0025,"source":"SHAP"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":0.12,"impact":0.0025,"source":"SHAP"}]},"dpi_statut":"ABSENT","encounter_id":null,"demonstration":false,"ins":"INS-MA-2026-88492014","inpe_praticien":"045123789","montant_total_facture":150.0,"base_tnr":150.0},"montant":"105","cree_le":"2026-12-05T21:35:49.126926+00:00","decide_le":"2026-12-05T21:35:49.830502+00:00","decide_par":"4","justification":"Validation de la fiche fictive de verification."},{"id":"36db96ce-4a58-4185-841d-5517ce79f85b","fse_id":"FSE-G1-TC11-20261209","statut":"APPROVED","evaluation":{"statut_controle":"OK","motif":"Consultation correspondante trouvée dans le DPI","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":true,"date":true,"actes":true,"validite_inpe":true,"montant":null,"base_tnr":null,"double_facturation":true,"frequence":true},"scoring":{"risk_score":0.72,"fraud_score":0.72,"risk_level":"HIGH","top_reasons":[{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":1.0,"impact":0.4025,"source":"SHAP"},{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":3.0,"impact":0.2258,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0142,"source":"SHAP"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.0058,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":2.0,"impact":0.0017,"source":"SHAP"}]},"dpi_statut":"VERIFIE","encounter_id":"ENC-G1-TC11-20261209","demonstration":false,"ins":"INS-MA-2026-88492014","inpe_praticien":"045129800","montant_total_facture":450.0,"base_tnr":150.0},"montant":"105","cree_le":"2026-12-09T23:50:16.426305+00:00","decide_le":"2026-12-09T23:51:53.070386+00:00","decide_par":"2","justification":"Validation manuelle de la FSE synthetique TC-11."},{"id":"00231b13-9e7a-48c1-88a4-a85f0e2e293c","fse_id":"FSE-G1-TC18-APPROVE-20261209","statut":"APPROVED","evaluation":{"statut_controle":"ALERTE","motif":"Acte déjà facturé pour cette consultation.","controles":{"consentement_dpi":true,"aiTrainingAllowed":true,"patient":true,"praticien":true,"date":true,"actes":true,"validite_inpe":true,"montant":null,"base_tnr":null,"double_facturation":false,"frequence":null},"scoring":{"risk_score":0.74,"fraud_score":0.74,"risk_level":"HIGH","top_reasons":[{"feature":"controle","libelle":"Acte déjà facturé pour cette consultation.","valeur":"ALERTE","impact":0.0,"source":"REGLE"},{"feature":"provider_pair_density","libelle":"Forte concentration relationnelle détectée par analyse graphe (collusion potentielle)","valeur":1.0,"impact":0.4072,"source":"SHAP"},{"feature":"amount_ratio_to_tnr","libelle":"Dépassement élevé du montant facturé par rapport au Tarif National de Référence (TNR)","valeur":3.033333333333333,"impact":0.2188,"source":"SHAP"},{"feature":"acts_last_30d","libelle":"Fréquence anormale de consultations/actes sur 30 jours pour cet INS","valeur":3.0,"impact":0.028,"source":"SHAP"},{"feature":"doctor_daily_volume","libelle":"Volume journalier d'actes suspect pour ce praticien (INPE)","valeur":15.0,"impact":0.0105,"source":"SHAP"},{"feature":"nb_actes","libelle":"Cumul inhabituel d'actes NGAP sur une même Feuille de Soins Électronique","valeur":1.0,"impact":0.0055,"source":"SHAP"}]},"dpi_statut":"VERIFIE","encounter_id":"ENC-G1-TC11-20261209","demonstration":false,"ins":"INS-MA-2026-88492014","inpe_praticien":"045129800","montant_total_facture":455.0,"base_tnr":150.0},"montant":"105","cree_le":"2026-12-10T00:07:40.577697+00:00","decide_le":"2026-12-10T00:07:42.895791+00:00","decide_par":"2","justification":"Validation UI TC-18 — FSE synthetique."}]
```

