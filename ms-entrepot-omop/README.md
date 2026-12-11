# ms-entrepot-omop

Service d'alimentation du **Health Data Hub** (G3). Il reçoit les dossiers cliniques au format **HL7 FHIR R4**, pseudonymise l'identité des patients, convertit les données au modèle **OMOP** et les range dans l'entrepôt PostgreSQL de leur région, après contrôle de qualité.

C'est le **seul service autorisé à écrire dans l'entrepôt**. `ms-ia-complications` lit les schémas régionaux en lecture seule (`entrepot_readonly`) et `ms-recherche` lit uniquement les vues du schéma `recherche_vues` (`ms_recherche_ro`).

> **État :** en développement. Les API et la configuration ci-dessous sont **prévues** et peuvent encore évoluer ; tout changement de contrat sera annoncé aux groupes concernés.

## 1. Rôle

**Ce que fait le service**
- Reçoit les Bundles FHIR R4 **poussés** par le DPI (`ms-mdp-clinique`) sur `POST /ingest/fhir` (via la gateway), **ou** consommés depuis Kafka (`app/kafka_consumer.py`, topic `g4.dossier.research-consented`).
- Rejette un Bundle qui n'est pas du FHIR R4 valide, et trace le rejet.
- **Pseudonymise l'INS dès l'entrée**, avant tout stockage : HMAC-SHA256 avec une clé secrète. Le même INS donne toujours le même pseudonyme (`P-` suivi de 8 caractères hexadécimaux, ex. `P-8F3A2C91`). L'INS n'est jamais stocké ni journalisé.
- Convertit les ressources FHIR au modèle **OMOP**, pour **toutes les pathologies**.
- Détermine la **région** à partir de l'établissement producteur et charge les données dans le schéma de cette région.
- Contrôle la qualité (complétude, cohérence, codage) et **journalise chaque ingestion**.

**Ce qu'il ne fait pas**
- Aucune gestion d'identité, de comptes ni de rôles : c'est `ms-identite-ins` (G1).
- Aucune **fusion d'identités** : les doublons sont résolus par les autres groupes avant l'envoi.
- Aucune conservation de texte libre, d'imagerie ni de données de facturation.
- Aucun accès chercheur : c'est `ms-recherche`.

## 2. Place dans l'architecture

```
ms-mdp-clinique ──POST Bundle FHIR──► api-gateway :8080 ──► ms-entrepot-omop :8006 ──écrit──► PostgreSQL « entrepot »
ms-health-data-exchange ──opposition──►─┘  (vérifie le JWT)    │ (revérifie le JWT)            ├─ region_fes
                                                                │                               ├─ region_rabat
ms-identite-ins :8001 ◄── clés publiques (JWKS) ────────────────┘                               ├─ region_tanger
service-registry :8761 ◄── inscription Eureka ─── ms-entrepot-omop                              ├─ vocab
                                                                                                 └─ admin
                                   ms-ia-complications ──lecture seule (régions)──┘
                                   ms-recherche ──lecture seule (recherche_vues)──┘
```

Le service consomme aussi les Bundles que le DPI publie sur **Kafka** (`kafka:9092`, topic `g4.dossier.research-consented`) via le worker `ms-entrepot-omop-kafka` (`app/kafka_consumer.py`), qui appelle le même pipeline central `traiter_bundle` (`source="kafka"`), avec DLQ sur le topic `g4.dossier.research-consented.dlq`.

**Traitement d'un Bundle, dans l'ordre :**
1. Vérifier le jeton (zero-trust) et le format FHIR R4.
2. Lire l'INS (jamais stocké ni journalisé).
3. Calculer le pseudonyme.
4. Trouver la région à partir de l'établissement.
5. Convertir en OMOP, en écartant les ressources non conservées.
6. Contrôler la qualité et insérer dans le schéma de la région.
7. Écrire la ligne du journal d'ingestion.

## 3. Stack technique

|                     |                                                                                      |
| ------------------- | ------------------------------------------------------------------------------------ |
| Langage / framework | Python 3.11, FastAPI (`Dockerfile` : `FROM python:3.11-slim`)                         |
| Base de données     | PostgreSQL 16                                                                        |
| Exécution locale    | Docker Compose racine (PostgreSQL + service)                                          |
| Vérification JWT    | PyJWT (`PyJWT[crypto]`) — RS256 + JWKS                                                |
| Ingestion           | HTTP (`POST /ingest/fhir`) **et** Kafka (`app/kafka_consumer.py`, `confluent-kafka`)  |
| Données de test     | Synthea (~1 000 patients FHIR R4), marocanisés par `scripts/marocaniser.py`           |
| Documentation API   | OpenAPI / Swagger sur `/docs`                                                         |

## 4. Données

### 4.1 Ce qu'on garde et ce qu'on jette

Liste blanche réelle (`app/services/lecture_bundle.py`) : `Patient`, `Organization`, `Encounter`, `Condition`, `Observation`, `Procedure`, `MedicationRequest`, `MedicationDispense`.

| On garde (toutes pathologies)                                                                                   | On ne garde jamais                                                                                        |
| --------------------------------------------------------------------------------------------------------------- | --------------------------------------------------------------------------------------------------------- |
| `Patient` : pseudonyme, `gender`, **année** de naissance (`tranche_age`, jamais la date exacte)                   | Nom, adresse, téléphone, CNIE, INS, date de naissance exacte                                              |
| `Organization` (référentiel établissement), `Encounter`, `Condition`, `Observation`, `Procedure`, `MedicationRequest`, `MedicationDispense` | Texte libre : notes, comptes rendus (`DocumentReference`) ; tout type hors liste blanche (`DiagnosticReport`, `Claim`, …) |
| Résultats chiffrés des `Observation` (`value_as_number`, tension `85354-9`)                                       | Facturation : `Claim`, `ExplanationOfBenefit`, `Coverage`                                                  |
|                                                                                                                 | Imagerie DICOM                                                                                            |

Les ressources non conservées sont ignorées et comptées dans `ressources_ecartees` du journal d'ingestion.

### 4.2 Organisation de la base `entrepot`

| Schéma                                        | Contenu                                                                                            | Accès                                                                        |
| --------------------------------------------- | -------------------------------------------------------------------------------------------------- | ---------------------------------------------------------------------------- |
| `region_fes`, `region_rabat`, `region_tanger` | Entrepôt OMOP, mêmes tables dans chaque région (12 régions à terme)                                | Écriture : ce service. Lecture seule : `ms-ia-complications` (`entrepot_readonly`). `ms-recherche` passe uniquement par `recherche_vues` (`ms_recherche_ro`) |
| `vocab`                                       | Vocabulaires OMOP officiels (OHDSI Athena) : `concept`, `concept_relationship`, `concept_ancestor` | Lecture seule pour tous                                                      |
| `admin`                                       | Fonctionnement du service                                                                          | Ce service uniquement                                                        |

### 4.3 Tables de l'entrepôt (dans chaque schéma régional)

Colonnes telles que déclarées dans `db/omop_schema.sql` et remplies par `app/services/conversion_dpi.py`.

| Table                  | Source FHIR                                    | Colonnes                                                                                                                                                                                                                                                                                                                                                       |
| ---------------------- | ---------------------------------------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `person`               | `Patient`                                      | `person_id` (calculé : `id_deterministe("person", pseudonyme)`, identique dans toutes les régions), `person_source_value` (pseudonyme, `UNIQUE`), `gender_concept_id` (`8507` homme, `8532` femme, `0` sinon), `tranche_age` (`"0-4"` … `"85+"`, `'inconnu'` si date absente/invalide), `year_of_birth`, `race_concept_id` (défaut `0`), `ethnicity_concept_id` (défaut `0`) |
| `care_site`            | `Organization`                                 | `care_site_id` (PK sans séquence : `id_deterministe("care_site", <id Organization>)`), `care_site_source_value` (établissement, ex. `CHU-FES-01`), `care_site_source_id` (id FHIR), `care_site_name` (déclaré mais non rempli par la conversion), `place_of_service_concept_id` (défaut `0`)                                                                     |
| `visit_occurrence`     | `Encounter`                                    | `visit_occurrence_id`, `person_id`, `visit_concept_id` (`9202` AMB / `9201` IMP / `9203` EMER, `0` sinon), `visit_start_datetime`, `visit_end_datetime`, `visit_type_concept_id` (défaut `32817`), `visit_source_value` (id FHIR de l'`Encounter`), `care_site_source_value` (établissement)                                                                 |
| `condition_occurrence` | `Condition`                                    | `condition_occurrence_id`, `person_id`, `visit_occurrence_id`, `condition_concept_id`, `condition_start_datetime`, `condition_end_datetime` (déclaré, jamais rempli : le DPI n'envoie pas de date de fin), `condition_type_concept_id` (défaut `32020`), `condition_source_value` (`système\|code`), `condition_source_concept_id` (défaut `0`)                   |
| `measurement`          | `Observation` (dont tension `85354-9`)         | `measurement_id`, `person_id`, `visit_occurrence_id`, `measurement_concept_id`, `measurement_datetime`, `measurement_type_concept_id` (défaut `32817`), `value_as_number`, `unit_concept_id` (défaut `0`), `unit_source_value`, `measurement_source_value` (`système\|code`), `value_source_value`                                                               |
| `drug_exposure`        | `MedicationRequest` (prescrit) / `MedicationDispense` (délivré) | `drug_exposure_id`, `person_id`, `visit_occurrence_id` (`NULL` pour une dispensation), `drug_concept_id`, `drug_exposure_start_datetime`, `drug_exposure_end_datetime`, `drug_type_concept_id` (`32838` prescrit / `32825` délivré, valeurs **provisoires**), `drug_source_value`, `drug_source_concept_id` (défaut `0`), `quantity`, `days_supply`              |
| `procedure_occurrence` | `Procedure`                                    | `procedure_occurrence_id` (PK sans séquence), `person_id`, `visit_occurrence_id`, `procedure_concept_id`, `procedure_datetime`, `procedure_end_datetime` (déclaré, non rempli), `procedure_type_concept_id` (défaut `32817`), `procedure_source_value`, `procedure_source_concept_id` (défaut `0`), `procedure_source_id`                                      |

**Codes :** les codes reçus (SNOMED, LOINC, RxNorm, CIM-10, ATC) sont traduits en concepts OMOP standards grâce au schéma `vocab`. Le code d'origine est toujours conservé dans `*_source_value`. Un code sans équivalent est gardé avec `concept_id = 0`. Les rares codes marocains locaux passent par une petite table de correspondance (`source_to_concept_map`).

**Identifiants :** les identifiants OMOP (`person_id`, `*_occurrence_id`, `measurement_id`, `drug_exposure_id`, ...) sont **déterministes**. Réingérer le **même dossier** produit les **mêmes identifiants** : ils sont **stables** d'une ingestion à l'autre (le dossier du patient est remplacé à l'identique), et `person_id` reste identique dans toutes les régions.

### 4.4 Vues de recherche (`recherche_vues`)

`ms-recherche` **ne lit pas** les schémas régionaux : il lit uniquement le schéma `recherche_vues` (rôle `ms_recherche_ro`). Chaque vue fusionne les trois régions en `UNION ALL` et ajoute en tête une colonne `region` (code court `fes`, `rabat`, `tanger`). Le SQL est généré à partir d'une seule liste de régions, en tête de `db/init/10_recherche_vues.sh`.

| Vue             | Colonnes (dans l'ordre)                                                                                                                                                                                                                                            |
| --------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `v_person`      | `region`, `person_id`, `gender_concept_id`, `tranche_age`                                                                                                                                                                                                        |
| `v_visit`       | `region`, `visit_occurrence_id`, `person_id`, `visit_concept_id`, `visit_start_datetime`, `visit_end_datetime`, `visit_start_date`, `visit_end_date`                                                                                                             |
| `v_condition`   | `region`, `condition_occurrence_id`, `person_id`, `visit_occurrence_id`, `condition_source_value`, `condition_start_datetime`, `condition_concept_id`, `condition_start_date`                                                                                   |
| `v_measurement` | `region`, `measurement_id`, `person_id`, `measurement_source_value`, `measurement_datetime`, `value_as_number`, `unit_source_value`, `visit_occurrence_id`, `measurement_concept_id`, `measurement_date`                                                         |
| `v_drug`        | `region`, `drug_exposure_id`, `person_id`, `drug_source_value`, `drug_exposure_start_datetime`, `drug_exposure_end_datetime`, `quantity`, `drug_concept_id`, `drug_type_concept_id`, `days_supply`, `drug_exposure_start_date`, `drug_exposure_end_date`          |
| `v_procedure`   | `region`, `procedure_occurrence_id`, `person_id`, `visit_occurrence_id`, `procedure_concept_id`, `procedure_source_value`, `procedure_datetime`, `procedure_date`                                                                                               |

**Contrat figé (compatibilité).** Les colonnes existantes gardent leur nom, leur type et leur **position** : toute nouvelle colonne est **ajoutée en fin de vue**. `CREATE OR REPLACE VIEW` ne peut ni retirer ni réordonner une colonne (échec `cannot drop columns from view`) ; pour **supprimer** une colonne il faut un `DROP VIEW` explicite puis rejouer le script (voir §12). Tout changement de colonne doit être **annoncé à l'équipe `ms-recherche`** (`VueOmop.java`).

**`tranche_age`** (`v_person`) est **calculée à la requête** depuis `year_of_birth` (tranches de 5 ans, `85+`), avec **repli sur la valeur stockée** si `year_of_birth` est `NULL` ou si l'âge calculé est négatif. Comme elle ne repose que sur l'année de naissance, la tranche calculée peut différer d'**un an** de la tranche exacte d'un patient (anniversaire non encore passé).

**Dates.** Les colonnes `*_date` sont dérivées des `*_datetime` avec un **décalage fixe UTC+1** (fuseau du Maroc ; jamais `Africa/Casablanca`, qui dépend du tzdata de l'image). Les colonnes `*_datetime` (avec fuseau) sont **provisoires**, en attendant la confirmation du format attendu par `ms-recherche`.

**Limites à connaître (lecture des vues).**
- Seuls les **patients consentants** sont présents : le flux amont ne transmet que les dossiers consentis à la recherche.
- Un même patient peut exister dans **plusieurs régions** : pour compter des patients, utiliser `COUNT(DISTINCT person_id)`, jamais `COUNT(*)`.
- `drug_type_concept_id` vaut `32838` (**prescrit**, issu de `MedicationRequest`) ou `32825` (**délivré**, issu de `MedicationDispense`) ; ces valeurs sont **provisoires**.

### 4.5 Tables du schéma `admin`

Colonnes telles que déclarées dans `db/omop_schema.sql` et `db/01_supervision_dwh.sh`.

| Table                 | Colonnes                                                                                                                                                                                                                                  | Sert à                                                       |
| --------------------- | --------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | ------------------------------------------------------------ |
| `journal_ingestion`   | `id`, `recu_le`, `source` (`kafka` \| `http`), `pseudonyme`, `regions` (`TEXT[]`), `lignes_par_table` (`JSONB`), `ressources_ecartees` (`JSONB`), `statut` (`accepte`, `sans_region`, `rejete`, `erreur`), `duree_ms`, `erreur`            | Une ligne par Bundle traité (jamais l'INS ni le contenu du message) |
| `anomalies`           | `id`, `journal_id`, `type_ressource`, `id_ressource_fhir`, `etablissement_id`, `motif`, `cree_le`                                                                                                                                          | Anomalies de routage/ressource rattachées à une ingestion     |
| `journal_collecte`    | `id`, `collecte_le`, `source`, `statut` (`ok`, `echec`, `rejete`), `nb_elements`, `duree_ms`, `erreur`                                                                                                                                     | Historique des collectes par source (supervision)             |
| `journal_supervision` | `id`, `appele_le`, `client_sub`, `route`, `source`                                                                                                                                                                                         | Trace des appels aux routes de supervision                    |
| `rapport_qualite`     | `id`, `date`, `region`, `table_cible`, `regle`, `nb_lignes`, `nb_anomalies`, `bloquant`                                                                                                                                                    | `GET /quality/reports`                                        |

## 5. Configuration

Variables de service (documentées dans `ms-entrepot-omop/.env.example` ; lues par `app/config.py` sauf `SERVER_PORT`, qui n'est pas lue par le code) :

| Variable d'environnement | Valeur par défaut                                        | Description                                                                 |
| ------------------------ | -------------------------------------------------------- | --------------------------------------------------------------------------- |
| `SERVER_PORT`            | `8006`                                                   | Port HTTP. Déclaré dans `.env.example`, mais **non lu** par `app/config.py` : le port effectif est fixé à `8006` dans le `Dockerfile` (`CMD uvicorn … --port 8006`) |
| `DATABASE_URL`           | *(aucune — **obligatoire**)*                             | Connexion PostgreSQL d'écriture (`app/config.py` lève si absente). Exemple `.env.example` : `postgresql://hdh:change_me@localhost:5432/hdh` |
| `PSEUDONYM_KEY`          | *(aucune — **obligatoire**)*                             | Clé secrète HMAC. Le service refuse de démarrer sans elle                   |
| `INS_FHIR_SYSTEM`        | `urn:ma:ins`                                             | `system` de l'identifiant `Patient` qui porte l'INS                         |
| `ETABLISSEMENTS_CSV`     | `<service>/data/etablissements.csv`                      | Référentiel `etablissement_id,nom,region`                                   |
| `IDENTITY_ISSUER`        | `http://localhost:8001`                                  | `iss` attendu dans les jetons                                               |
| `IDENTITY_JWK_SET_URI`   | `http://localhost:8001/oauth2/jwks`                      | Clés publiques de `ms-identite-ins` (URL directe)                           |
| `JWT_AUDIENCE`           | `platform-api`                                           | `aud` attendu                                                               |
| `ROLES_CLAIM`            | `roles`                                                  | Nom du claim qui porte la liste des rôles                                   |
| `INGEST_SCOPE`           | `entrepot.ingest`                                        | Scope requis pour appeler `/ingest/fhir`                                    |
| `ROLE_SUPERVISION`       | `SUPER_ADMIN`                                            | Rôle requis pour `/quality/reports`, `/stats` et `/supervision/*`           |

Variables de supervision, collecte et Kafka (également lues par `app/config.py` ; injectées par le Compose racine, elles ne figurent pas dans le `.env.example` du service) :

| Variable d'environnement          | Valeur par défaut                     | Description                                                        |
| --------------------------------- | ------------------------------------- | ------------------------------------------------------------------ |
| `SOURCES_STATS`                   | *(vide)*                              | Liste `nom=URL` des sources de statistiques à aspirer périodiquement |
| `STATS_SCOPE`                     | `stats.read`                          | Scope demandé pour appeler `/stats` des autres groupes             |
| `COLLECTE_DATABASE_URL`           | *(aucune — **obligatoire** si collecte)* | Connexion du rôle `collecte_hdh` (schemas `dwh`/`admin`)        |
| `COLLECTE_TIMEOUT_CONNEXION_S`    | `5`                                   | Délai de connexion des sources (s)                                 |
| `COLLECTE_TIMEOUT_LECTURE_S`      | `10`                                  | Délai de lecture des sources (s)                                   |
| `COLLECTE_TAILLE_MAX_OCTETS`      | `1048576`                             | Taille maximale d'une réponse de statistiques (octets)             |
| `COLLECTE_INTERVALLE_MIN`         | `60`                                  | Intervalle de la collecte planifiée (minutes)                      |
| `HUB_TOKEN_URL`                   | *(aucune — **obligatoire** si collecte)* | Endpoint `client_credentials` pour aspirer le Hub                |
| `HUB_CLIENT_ID`                   | *(aucune — **obligatoire** si collecte)* | `client_id` du collecteur                                        |
| `HUB_CLIENT_SECRET`               | *(aucune — **obligatoire** si collecte)* | `client_secret` du collecteur                                    |
| `KAFKA_BOOTSTRAP_SERVERS`         | `kafka:9092`                          | Brokers Kafka du consommateur d'ingestion                          |
| `KAFKA_TOPIC_INGEST`              | `g4.dossier.research-consented`       | Topic d'entrée des Bundles FHIR R4                                 |
| `KAFKA_TOPIC_DLQ`                 | `g4.dossier.research-consented.dlq`   | Topic DLQ (métadonnées techniques non sensibles uniquement)        |
| `KAFKA_GROUP_ID`                  | `ms-entrepot-omop-ingest`             | Groupe de consommateurs                                            |
| `KAFKA_MAX_MESSAGE_BYTES`         | `1048576`                             | Taille maximale d'un message avant envoi en DLQ                    |
| `KAFKA_RETRY_MAX`                 | `3`                                   | Nombre maximal de tentatives sur erreur temporaire                 |
| `KAFKA_DLQ_FLUSH_S`               | `10.0`                                | Délai maximal d'attente de confirmation d'écriture en DLQ (s)      |
| `KAFKA_AUTO_OFFSET_RESET`         | `earliest`                            | Positionnement initial (`earliest` \| `latest`)                     |

`ms-entrepot-omop/.env.example` documente aussi `READONLY_DB_USER` / `READONLY_DB_PASSWORD` / `READONLY_DATABASE_URL` (rôle `entrepot_readonly`, placeholder d'exemple) : ces valeurs ne sont **pas** lues par `app/config.py`.

Le vrai fichier `.env` n'est jamais poussé sur GitHub ; seul `.env.example` l'est.

## 6. Lancement en local

Le Compose du dépôt racine construit et démarre le service (`build: ./ms-entrepot-omop`, port `8006:8006`).

```bash
# depuis la racine du dépôt
docker compose up -d --build ms-entrepot-omop
# Swagger : http://localhost:8006/docs
```

Les vocabulaires OMOP (fichiers Athena, sous licence OHDSI) ne sont pas dans git. Ils se chargent **manuellement** dans le schéma `vocab` (pas au démarrage) :

```bash
python -m scripts.charger_vocab /chemin/vers/athena
```

## 7. Endpoints

Le service FastAPI expose les routes ci-dessous (voir `app/main.py`). Toutes exigent un JWT valide, sauf `/health` et `/docs`. La gateway (`api-gateway`) publie la route `ms-entrepot-omop` sur le chemin `/api/v1/entrepot/**`.

| Méthode et route               | Appelant            | Autorisation         | Rôle                                                            |
| ------------------------------ | ------------------- | -------------------- | --------------------------------------------------------------- |
| `POST /ingest/fhir`            | DPI (G4)            | scope d'ingestion    | Recevoir un Bundle FHIR R4 (un patient par Bundle)              |
| `GET /quality/reports`         | super admin système | rôle de supervision  | Derniers rapports de qualité                                    |
| `GET /stats`                   | super admin système | rôle de supervision  | Volumes par région et par table                                 |
| `GET /supervision/sources`     | super admin système | rôle de supervision  | État des sources collectées                                     |
| `GET /supervision/indicateurs` | super admin système | rôle de supervision  | Dernière valeur des indicateurs (`dwh.fait_element`)            |
| `GET /supervision/historique`  | super admin système | rôle de supervision  | Série temporelle d'un indicateur                                |
| `POST /supervision/collecte`   | super admin système | rôle de supervision  | Déclenche une collecte manuelle                                 |
| `GET /supervision/hub`         | collecteur          | rôle de supervision  | Enveloppe d'indicateurs du Hub Analytics                        |
| `GET /health`                  | infrastructure      | —                    | Sonde de vie                                                    |
| `GET /docs`                    | développeurs        | —                    | Documentation OpenAPI                                           |

> **Chemin via la gateway :** la route gateway `ms-entrepot-omop` (`Path=/api/v1/entrepot/**`, `lb://ms-entrepot-omop`, `api-gateway/src/main/resources/application.yml`) transmet le chemin **sans le modifier**. Le service servant ses routes sans préfixe (`/ingest/fhir`, …), la correspondance exacte préfixe/route reste **à confirmer** avec G1.

**Réponses de `POST /api/v1/entrepot/ingest/fhir`**

> ⚠️ **Changement de contrat HTTP ** — à communiquer 
> consommateur de l'API : le succès renvoie désormais **`200`** (et non `201`) avec le
> nouveau format ci-dessous ; les rejets utilisent `400` / `422` ; une erreur interne
> renvoie `500`. Les codes `401` / `403` (sécurité JWT) sont inchangés.

Corps de réponse en cas de succès (`200`) :

```json
{
  "statut": "accepte",
  "regions": ["region_fes"],
  "inseres":  {"region_fes": {"person": 1, "visit_occurrence": 2}},
  "supprimes": {"region_fes": {"person": 0}},
  "nb_anomalies": 3
}
```

| Code  | Cas                                                                                                                                                                                                                                             |
| ----- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `200` | Bundle traité. `"statut": "accepte"` : données écrites (voir le format ci-dessus). `"statut": "sans_region"` : aucune région n'a pu être déterminée depuis le référentiel → `regions: []`, aucune écriture ; **ce n'est pas une ingestion réussie**, c'est un trou de référentiel signalé explicitement. |
| `400` | Bundle **illisible** (pas un FHIR R4 exploitable).                                                                                                                                                                                              |
| `401` | Jeton absent ou invalide.                                                                                                                                                                                                                       |
| `403` | Jeton valide, mais scope d'ingestion (`INGEST_SCOPE`) absent.                                                                                                                                                                                    |
| `422` | Bundle **inutilisable** (structure FHIR lisible mais inexploitable : entrées invalides, etc.).                                                                                                                                                  |
| `500` | Erreur interne (écriture OMOP, journal d'ingestion, erreur de programmation). Réponse **générique**, sans aucune donnée sensible (ni INS, ni pseudonyme, ni contenu médical).                                                                    |

Les réponses d'erreur (`400`, `422`, `500`) ont la forme générique `{"detail": "..."}` et n'exposent **jamais** de donnée patient ni d'identifiant interne. Un JSON syntaxiquement invalide est rejeté directement par FastAPI (`422`).

Le contrat détaillé sera publié dans `doc/payloads/g3-ms-entrepot-omop.json`.

## 8. Sécurité

- **Zero-trust :** comme le demandent les README de la gateway et de `ms-identite-ins`, le service **revérifie lui-même chaque JWT** : signature RS256 avec les clés du JWKS (mises en cache, rechargées quand un `kid` est inconnu), `iss`, `aud`, `exp`, `nbf`.
- **Rôles et scopes :** lus dans le jeton, **gérés uniquement par G1**. Aucune correspondance locale.
- **Pseudonymisation :** irréversible sans la clé ; la clé n'est jamais dans le code ni dans git.
- **Aucune donnée nominative** dans l'entrepôt, les journaux ou les réponses.
- **Accès PostgreSQL :** un rôle d'écriture pour ce service ; un rôle en lecture seule (`entrepot_readonly`), limité aux schémas régionaux (`region_fes`, `region_rabat`, `region_tanger`) et à `vocab`, pour `ms-ia-complications` ; et un rôle dédié (`ms_recherche_ro`) limité au schéma `recherche_vues` pour `ms-recherche`.

### 8.1 Rôle PostgreSQL en lecture seule (`ms-ia-complications`)

Le script idempotent `db/02_roles_readonly.sql` crée le rôle `entrepot_readonly` et applique les droits minimaux :
- `CONNECT` sur la base, `USAGE` et `SELECT` (tables actuelles et futures) sur `region_fes`, `region_rabat`, `region_tanger` (et `vocab` s'il existe).
- Aucun droit d'écriture (`INSERT`, `UPDATE`, `DELETE`) et révocation explicite de tout accès à `admin` (ainsi que `analytics` et `dwh` s'ils existent).

Dans le Compose racine, `db/02_roles_readonly.sql` et `db/init/10_recherche_vues.sh` s'exécutent après la création des schémas. Les scripts d'initialisation Compose ne sont **pas** rejoués sur un volume PostgreSQL déjà initialisé : pour les (re)appliquer à la main :

```bash
docker compose exec -T data-hub-postgres psql -U hdh -d hdh \
  -v ON_ERROR_STOP=1 -f /docker-entrypoint-initdb.d/02_roles_readonly.sql
# Côté ms-ia-complications :
# DATABASE_URL=postgresql://entrepot_readonly:<mot_de_passe>@data-hub-postgres:5432/hdh
```
Si `vocab` ou un schéma protégé comme `analytics` est créé ultérieurement, relancer le script pour appliquer les droits. Les scripts d'initialisation Compose ne sont pas rejoués sur un volume PostgreSQL déjà initialisé.

Après les migrations et l'application des droits, vérifier la configuration avec le script SQL de contrôle :
```powershell
Get-Content -Raw .\ms-entrepot-omop\tests\sql\assert_readonly_role.sql |
  docker compose exec -T data-hub-postgres psql -U hdh -d hdh -v ON_ERROR_STOP=1
```
Le script échoue avec le privilège ou schéma concerné si les droits ne correspondent pas aux attentes.

## 9. Ce dont nous avons besoin des autres groupes

### G1 — `ms-identite-ins` et `api-gateway`
- Un **claim de rôles** dans les jetons : nom et valeurs (`chercheur`, `comite`, `admin`, `medecin`), sous forme de liste. Les jetons actuels n'en contiennent pas.
- Un moyen d'autoriser un **service** appelant avec `client_credentials` (donc sans rôle) : par exemple un scope `entrepot.ingest` pour le client du DPI.
- Le **format de l'INS** dans FHIR : `system` et format de la valeur.
- La confirmation que l'issuer reste `http://localhost:8001` et que le JWKS est joignable depuis nos conteneurs.
- La confirmation que les doublons d'identité sont résolus **avant** l'envoi des dossiers.

### G4 — `ms-mdp-clinique` (dossier médical)
- **Envoi** des Bundles FHIR R4 vers `POST /ingest/fhir` (via la gateway), avec un jeton `client_credentials`. Un Bundle par patient ; fréquence à convenir.
- **`Patient`** : identifiant INS, `gender`, `birthDate`.
- **Établissement producteur** : `serviceProvider` (Encounter) ou `custodian`, avec un identifiant du référentiel commun (ex. `CHU-FES-01`).
- **Codes** : diagnostics en SNOMED ou CIM-10, analyses en LOINC avec unité UCUM, médicaments en RxNorm, ATC ou code national, actes en SNOMED.

### G2 — `ms-pharmacy-sentinel` (pharmacie)
- Pas d'échange direct. Les dispensations nous arrivent par le DPI, sous forme de `MedicationDispense`. Nous avons besoin qu'elles contiennent le **code du médicament**, la **date**, la **quantité** et le **lien vers la prescription** (`authorizingPrescription`).
- Les ventes agrégées par province sont **optionnelles** et ne sont pas nécessaires pour démarrer.

### G5 — `ms-health-data-exchange` (consentements)
- La confirmation que **seuls les dossiers de patients consentants à la recherche** nous sont transmis : l'entrepôt et les vues `recherche_vues` ne contiennent que ces patients.
- Le **format du consentement** et, si besoin, un moyen de vérifier ou resynchroniser la liste des patients consentants.

## 10. Tests prévus

| Test             | Vérifie                                                                                                 |
| ---------------- | ------------------------------------------------------------------------------------------------------- |
| Pseudonymisation | Même INS → même pseudonyme ; clé différente → pseudonyme différent ; aucune donnée nominative en sortie |
| Routage          | Établissement connu → bon schéma ; établissement inconnu → statut `sans_region` (HTTP `200`, aucune écriture) |
| Conversion       | Un Bundle d'exemple produit les bonnes lignes dans les bonnes tables, avec les bons concepts OMOP       |
| Sécurité         | Jeton absent, expiré, mauvais `iss` ou mauvais `aud` → `401` ; client non autorisé → `403`              |
| Qualité          | Un défaut volontairement introduit apparaît dans `GET /api/v1/entrepot/quality/reports`                 |

## 11. Points ouverts

| Sujet                                                                            | Avec      |
| -------------------------------------------------------------------------------- | --------- |
| Nom et valeurs du claim de rôles ; autorisation des clients de service           | G1        |
| Format de l'INS                                                                  | G1        |
| Fréquence et mode d'envoi des Bundles                                            | G4        |
| Contenu des `MedicationDispense`                                                 | G2, G4    |
| Format du consentement ; liste des patients consentants, pour expliquer le périmètre des vues | G5        |

## 12. Rejeu de scripts sur une base existante

Les scripts montés dans `/docker-entrypoint-initdb.d/` ne s'exécutent **qu'au premier démarrage**, sur un volume PostgreSQL vide. Pour les (re)appliquer sur une base déjà initialisée :

**Supervision** (`dwh`, `admin`, rôle `collecte_hdh`) :
```bash
docker compose exec data-hub-postgres sh /docker-entrypoint-initdb.d/01_supervision_dwh.sh
```

**Vues de recherche** (`recherche_vues`, rôle `ms_recherche_ro`) — script idempotent, rejouable sur un volume existant (`CREATE INDEX IF NOT EXISTS`, `CREATE OR REPLACE VIEW`) :
```bash
docker exec -i -e RECHERCHE_RO_PASSWORD=<mot_de_passe> data-hub-postgres \
  sh < ms-entrepot-omop/db/init/10_recherche_vues.sh
```

**Retirer une colonne d'une vue.** `CREATE OR REPLACE VIEW` ne peut pas supprimer une colonne (échec `cannot drop columns from view`). Il faut supprimer explicitement la vue concernée, puis rejouer le script (le `GRANT` final restitue les droits à `ms_recherche_ro`) :
```bash
docker compose exec -T data-hub-postgres psql -U hdh -d hdh \
  -c 'DROP VIEW recherche_vues.v_condition;'   # adapter : v_person, v_visit, v_measurement, v_drug, v_procedure
docker exec -i -e RECHERCHE_RO_PASSWORD=<mot_de_passe> data-hub-postgres \
  sh < ms-entrepot-omop/db/init/10_recherche_vues.sh
```
