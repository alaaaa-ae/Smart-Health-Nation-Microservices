# Jeu de données — `ms-ia-complications`

Ce dossier construit le jeu de données d'entraînement du service `ms-ia-complications` (prédiction des complications du diabète de type 2) à partir de la base `hdh_ia`, en **lecture seule**. Le script est [extract_dataset.py](extract_dataset.py) ; les règles ci-dessous sont celles du code, pas des suppositions.

## 1. Objectif et rôle du jeu

- **Objectif** : produire une table de patients diabétiques de type 2 étiquetés (complication oui/non) et leurs événements antérieurs, pour entraîner un modèle de prédiction.
- **M1** : le premier module/modèle qui **s'entraîne** sur ces CSV.

## 2. Définitions

- **Population** : patients des 3 schémas régionaux `region_fes`, `region_rabat`, `region_tanger` ayant un diagnostic de diabète de type 2
  (`http://snomed.info/sct|44054006`).
- **T0** = `2021-01-01` (défaut `--t0`) : date d'index, début de la fenêtre cible.
- **Diagnostic retenu** : premier diagnostic de diabète de type 2 **≤  `2020-01-01`** (défaut `--diagnostic-horizon`).
- **Cible** : `1` ou `0`, calculée par `classer_cible` :
  - `cible_1` : première complication **strictement après T0** et strictement avant `2026-01-01`** (défaut `--horizon`) ;
  - `cible_0` : aucune complication avant `2026-01-01` **et** au moins une visite à partir du `2026-01-01` ;
  - `exclu_avant` : complication ≤ T0 ;
  - `exclu_suivi` : tous les autres cas (dont les patients sans visite en 2026). `cohorte.csv` ne contient que `cible_0` et `cible_1`.
- **Codes de complication** (SNOMED préfixé, dans `CODES_COMPLICATION`) : `127013003` néphropathie, `90781000119102` rétinopathie, `157141000119108` neuropathie autonome, `1551000119108` neuropathie, `368581000119106` pied diabétique, `97331000119101` vasculaire périphérique.
- **Anti-fuite** (`est_strictement_avant`, `vider_date_fin`) : seuls les événements **strictement antérieurs à T0** sont exportés ; toute date de fin (`condition_end_datetime`, `drug_exposure_end_datetime`) `>= T0` est vidée (mise à vide). Aucune colonne n'est calculée depuis des données postérieures, hormis `cible`.

## 3. Dictionnaire des 4 CSV

Les dates sont au format ISO-8601 (UTC). Un champ absent est écrit vide.

**`cohorte.csv`** — un patient retenu par ligne

| Colonne | Type | Sens |
| :--- | :--- | :--- |
| `person_id` | entier | identifiant du patient (identique dans les 3 régions) |
| `region` | texte | `region_fes` / `region_rabat` / `region_tanger` |
| `t0` | date | date d'index, constante (`2021-01-01`) |
| `cible` | 0/1 | `1` complication, `0` non |
| `gender_concept_id` | entier | `8507` homme, `8532` femme |
| `year_of_birth` | entier | année de naissance |
| `date_diagnostic` | date | 1er diagnostic de diabète de type 2 (≤ `2020-01-01`) |

**`measurements.csv`** — mesures strictement avant T0

| Colonne | Type | Sens |
| :--- | :--- | :--- |
| `person_id` | entier | patient |
| `region` | texte | schéma d'origine |
| `measurement_source_value` | texte | code de mesure préfixé (ex. `http://loinc.org|4548-4`) |
| `measurement_datetime` | date | horodatage de la mesure |
| `value_as_number` | nombre | valeur mesurée |
| `unit_source_value` | texte | unité d'origine |
| `valeur_hors_bornes` | 0/1 | `1` si hors des bornes du code (`BORNES_PLAUSIBLES`) |
| `unite_inattendue` | 0/1 | `1` si l'unité diffère de l'unité attendue du code |

**`conditions.csv`** — diagnostics strictement avant T0

| Colonne | Type | Sens |
| :--- | :--- | :--- |
| `person_id` | entier | patient |
| `region` | texte | schéma d'origine |
| `condition_source_value` | texte | code préfixé (ex. `http://snomed.info/sct|44054006`) |
| `condition_start_datetime` | date | début du diagnostic |
| `condition_end_datetime` | date | fin ; **vidée si `>= T0`** (anti-fuite) |

**`drugs.csv`** — expositions médicamenteuses strictement avant T0

| Colonne | Type | Sens |
| :--- | :--- | :--- |
| `person_id` | entier | patient |
| `region` | texte | schéma d'origine |
| `drug_source_value` | texte | code préfixé (ex. `http://www.nlm.nih.gov/research/umls/rxnorm|...`) |
| `drug_exposure_start_datetime` | date | début d'exposition |
| `drug_exposure_end_datetime` | date | fin ; **vidée si `>= T0`** (anti-fuite) |
| `quantity` | nombre | quantité délivrée |
| `days_supply` | entier | durée de traitement (jours) |

## 4. Résultats (dernière exécution)

Effectifs de la cohorte (vérifiés dans `cohorte.csv`) :

| Classe | Effectif |
| :--- | ---: |
| `cible_1` | 128 |
| `cible_0` | 245 |
| **Total retenu** | **373** |

Répartition régionale : `region_fes` 132, `region_rabat` 119, `region_tanger` 122.

Volume des fichiers :

| Fichier | Lignes écrites | Lu | Supprimé (non avant T0) | Doublons | Dates de fin vidées |
| :--- | ---: | ---: | ---: | ---: | ---: |
| `cohorte.csv` | 373 | — | — | — | — |
| `measurements.csv` | 67 027 | 209 438 | 142 325 | 86 | — |
| `conditions.csv` | 9 649 | 17 518 | 7 869 | 0 | 0 |
| `drugs.csv` | 7 210 | 20 867 | 13 373 | 284 | 0 |

**Nettoyage** (`dedupliquer`, `vider_date_fin`) : suppression des doublons exacts ; suppression des dates incohérentes (fin < début) ; aucune valeur manquante n'est imputée.
 
**Signalements `measurements.csv`** (colonne à `1`, ligne non supprimée) : `valeur_hors_bornes = 3` (LDL `18262-6` : 9,73 / 9,74 ; HDL `2085-9` : 4,98), `unite_inattendue = 476` (débit de filtration `33914-3` avec unité `mL/min` au lieu de `mL/min/{1.73_m2}`).

## 5. Utiliser les CSV sans base (pour M2)

M2 n'a pas besoin de PostgreSQL : les 4 CSV suffisent.

- `cohorte.csv` = table de référence (clé `(person_id, region)` + `cible`).
- `measurements.csv`, `conditions.csv`, `drugs.csv` = événements, à joindre sur `(person_id, region)`.
- Toutes les colonnes portent des données **strictement antérieures à T0**, sauf `cible` : le jeu est prêt à l'emploi, sans fuite temporelle.
- Dates en ISO-8601 UTC, `cible` en entier `0`/`1`. Aucun secret dans les CSV (données synthétiques).

## 6. Obtenir la base `hdh_ia`

### a. Recommandé — export / import (`pg_dump` / `pg_restore`)

Format personnalisé (`-Fc`) ; l'export utilise `-f` **dans le conteneur**, puis `docker cp` — **pas de redirection PowerShell**.

Export :

```bash
docker exec data-hub-postgres pg_dump -U hdh -Fc -f /tmp/hdh_ia.dump hdh_ia
docker cp data-hub-postgres:/tmp/hdh_ia.dump ./hdh_ia.dump
```

Import :

```bash
docker cp ./hdh_ia.dump <conteneur_cible>:/tmp/hdh_ia.dump
docker exec <conteneur_cible> pg_restore -U <utilisateur> -d hdh_ia \
  --no-owner --no-privileges /tmp/hdh_ia.dump
```

### b. Reconstruction (sans dump)

Prérequis et génération (voir [ms-entrepot-omop/data/README.md](../../ms-entrepot-omop/data/README.md)) :

1. Prérequis : **Java 17+**, **Python 3**, **Git**.
2. Cloner Synthea et se placer au commit utilisé :
   `git checkout 5441eef7de9867babcde1551640b78f3e0119594`.
3. Générer (graine 42) :
   `.\run_synthea.bat -p 1000 -s 42 --exporter.baseDirectory=./output_1000`.
4. Marocaniser (graine 42) : 
   `marocaniser.py --input output_1000\fhir --output ...\data\generated --etablissements ...\etablissements.csv --seed 42`.
5. Contrôler : `controler.py ...\data\generated`.

- **Correction `fix/references-urn-uuid`** : requise avant chargement.
  **à vérifier** : cette branche/correction est introuvable dans le dépôt.
- **Graine 43 / jeu 600b** : **à vérifier** (seul le `.gitignore` mentionne
  `generated_600*/` ; la graine 43 n'est pas confirmée dans le code).
- **Création des tables** : le schéma OMOP régional est créé au **premier démarrage** sur un volume vide, depuis
  [omop_schema.sql](../../ms-entrepot-omop/db/omop_schema.sql) ; migrations
  [002_cible_dpi.sql](../../ms-entrepot-omop/db/migrations/002_cible_dpi.sql),
  [003_vocab.sql](../../ms-entrepot-omop/db/migrations/003_vocab.sql),
  [004_analytics.sql](../../ms-entrepot-omop/db/migrations/004_analytics.sql).
- **Chargement** : via l'ingestion `POST /api/v1/entrepot/ingest/fhir` (HTTP) ou le consommateur Kafka `ms-entrepot-omop-kafka` (topic d'ingestion) ; seul `ms-entrepot-omop` écrit.
- **Kafka** : arrêter puis relancer le consommateur autour d'un chargement.
- **Authentification** : JWT RS256 vérifié (`iss`, `aud`, `exp`) via `ms-identite-ins` ; ingestion d'un service en `client_credentials` avec un scope dédié. Aucun secret n'est écrit dans le dépôt.


