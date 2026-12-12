# Collecte des ventes et réseau sentinelle

## Besoin couvert

- Un pharmacien transmet chaque jour les ventes de son officine, **agrégées par médicament**. Le fichier ne contient aucune donnée patient : pas de CIN, d'INS, de nom ni d'ordonnance.
- L'officine vient toujours du jeton et de l'affectation active du pharmacien, jamais du corps de la requête.
- L'import se fait en deux temps : **vérification** (rien n'est enregistré), puis **import**.
- L'import est **idempotent** : renvoyer le même fichier pour la même date ne crée pas de second lot.
- L'administration choisit les officines du **réseau sentinelle**. Ce sont elles qui comptent dans le taux de participation quotidien.

## Modules

- `entity/SalesBatchStatus` : statut d'un lot (`ACCEPTED`, `REJECTED`, `PENDING`).
- `dto/SalesImportRequest`, `dto/SalesBatchResponse` : contrat HTTP.
- `repository/SalesRepository`, `repository/SentinelNetworkRepository` : persistance avec `JdbcTemplate`.
- `service/SalesImportService` : contrôles ligne par ligne, somme de contrôle et idempotence.
- `service/SentinelNetworkService` : inscription et retrait du réseau.
- `controller/SalesImportController`, `controller/SentinelNetworkController` : API REST.
- `db/migration/V20__sales_collection.sql` : tables `sentinel_enrollment`, `sales_ingestion_batch` et `sales_line`.
- Front :
  - `frontend/src/features/collecte/pages/SalesImportPage.jsx` (`/pharmacien/collecte/ventes`) ;
  - `SentinelNetworkPage.jsx` (`/admin/collecte/reseau-sentinelle`).

Le membre 3 a réservé la plage de migrations **V20 à V29**.

## Format du fichier CSV

Séparateur `;` ou `,`, avec un en-tête obligatoire. On choisit la date des ventes dans le formulaire ; elle n'est pas dans le fichier.

```
system;code;quantite
http://www.whocc.no/atc;N02BE01;42
http://www.whocc.no/atc;J01CA04;7
```

La page propose un modèle téléchargeable (« Modèle CSV »).

## Règles de validation

1. Entre 1 et 500 lignes par import.
2. La date des ventes ne doit pas être dans le futur ni dater de plus de 30 jours. Les dates suivent l'heure du Maroc (`Africa/Casablanca`).
3. Chaque couple `system` / `code` doit exister dans `medication_catalog` et être actif.
4. Un médicament ne doit apparaître qu'une fois par fichier.
5. La quantité est un entier strictement positif, au maximum 10 000 boîtes par ligne (garde-fou contre les fautes de frappe).
6. La somme de contrôle SHA-256 est calculée sur les lignes triées :
   - même officine, même date et même contenu : le lot existant est renvoyé (`ALREADY_IMPORTED`) ;
   - contenu différent pour une date qui a déjà un lot accepté : refus `409`.
7. Un fichier invalide est conservé comme lot `REJECTED`, avec son motif mais sans ses lignes. Il est ainsi compté dans l'indicateur `importations_par_statut`.

## API

Toutes les routes exigent un JWT G1.

### Pharmacien

Pour toutes ces routes, le jeton doit porter le rôle `PHARMACIEN`, `uid` et `inpe`, et le pharmacien doit avoir une affectation active sur `{office}`.

| Méthode | Chemin | Réponse |
| --- | --- | --- |
| POST | `/api/v1/sentinel/pharmacist/offices/{office}/sales/imports/preview` | `200` avec `{valid, dateErrors, rows[{row, errors}]}`. Rien n'est enregistré |
| POST | `/api/v1/sentinel/pharmacist/offices/{office}/sales/imports` | `201` lot accepté, `200` déjà importé, `422` lot rejeté (erreurs par ligne), `409` autre fichier déjà accepté pour cette date |
| GET | `/api/v1/sentinel/pharmacist/offices/{office}/sales/imports?limit=50` | Historique des lots de l'officine |
| GET | `/api/v1/sentinel/pharmacist/offices/{office}/sales/imports/{batch}/lines` | Lignes d'un lot |

Corps de la vérification et de l'import :

```json
{ "salesDate": "2026-12-06", "lines": [ { "system": "http://www.whocc.no/atc", "code": "N02BE01", "quantity": 42 } ] }
```

### Administration

Pour ces routes, le jeton doit porter le rôle `ADMIN_PHARMACIE`.

| Méthode | Chemin | Effet |
| --- | --- | --- |
| GET | `/api/v1/sentinel/sales/imports?date=2026-12-06` | Tous les lots reçus pour une journée |
| GET | `/api/v1/sentinel/sentinel-network` | Officines inscrites au réseau |
| GET | `/api/v1/sentinel/pharmacies/{code}/sentinel` | Statut d'une officine |
| PUT | `/api/v1/sentinel/pharmacies/{code}/sentinel` | Inscription, idempotente. `404` si l'officine est inconnue, `422` si elle est inactive |
| DELETE | `/api/v1/sentinel/pharmacies/{code}/sentinel` | Retrait du réseau. La période d'inscription est conservée |

## Données de démonstration

`dev/seed-demo-surveillance.sql` crée, **en local uniquement** :

- 7 officines de démonstration inscrites au réseau ;
- 70 jours de ventes ;
- les cas qui déclenchent la détection (voir `SANITARY-SURVEILLANCE.md`).

Depuis le dossier `ms-pharmacy-sentinel`, sous PowerShell :

```powershell
Get-Content dev/seed-demo-surveillance.sql -Raw | docker exec -i ms-pharmacy-sentinel-pharmacy-db-1 psql -U pharmacy -d pharmacy
```

Le script peut être relancé sans créer de doublons. Ne l'exécutez jamais sur une base partagée ou de production.
