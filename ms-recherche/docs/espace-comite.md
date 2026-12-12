# Espace Comité — notes personnelles (Personne 2)

# Espace Comité — notes personnelles (Personne 2)

> Document personnel, non versionné (`.gitignore` : `/ms-recherche/docs/espace-comite.md`).

---

## 2026-12-09 — Alignement sur les vues `recherche_vues` étendues (ms-entrepot-omop)

Branche : `feat/recherche-jeton-selecteur` (pas encore fusionnée dans `main` : PR à ouvrir).

### Contexte

L'équipe Entrepôt OMOP a étendu `ms-entrepot-omop/db/init/10_recherche_vues.sh` :

- colonnes **ajoutées en fin de vue** (rien retiré ni renommé) : `*_date` (date locale du Maroc, UTC+1 fixe),
  `*_concept_id`, `v_drug.drug_type_concept_id` / `days_supply`, `v_measurement.visit_occurrence_id` ;
- nouvelle vue `v_procedure` (non utilisée par nous) ;
- `v_person.tranche_age` désormais **calculée à chaque requête** depuis `year_of_birth`.

Leurs précisions importantes :

- **`person_id` est identique dans toutes les régions** : un patient suivi dans 2 régions figure dans les 2.
  Effectif global = `COUNT(DISTINCT person_id)`, jamais la somme des régions.
- Médicament prescrit puis délivré = **2 lignes** (`32838` prescrit, `32825` délivré).
- Identifiants (`person_id`, …) **non stables** si le dossier est réingéré : ne pas les stocker durablement.
- Données = **patients consentants uniquement** : non représentatives de la population générale.
- Demande : passer de `*_datetime` à `*_date` (l'heure exacte aide à ré-identifier un patient).

### Commits

| Commit                                                                                                    | Contenu                                                                                                                                                                                |
| --------------------------------------------------------------------------------------------------------- | -------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `8bee604` chore(recherche): jeton de dev hors de git et suppression des journaux JVM                      | `VITE_DEV_TOKEN` déplacé de `recherche-ui/.env.development` vers `recherche-ui/.env.development.local` (ignoré) ; suppression de `hs_err_pid*.log` ; nouveau `ms-recherche/.gitignore` |
| `4b76bb6` fix(recherche): patients distincts, dates locales du Maroc et type de médicament                | Effectifs en `count(DISTINCT person_id)` ; période filtrée sur `*_date` ; extractions sans `*_datetime` ; DRUG avec `drug_type_concept_id` et `days_supply`                            |
| `f2249f0` fix(recherche): total du registre en patients distincts et limites des données dans l'interface | Total du registre calculé par l'entrepôt (plus de somme des régions) ; encadré « À savoir sur ces données » dans l'UI                                                                  |

### Détail des changements

**Requêtes (`RequeteOmopBuilder`, `VueOmop`)**
- `comptage` : `SELECT count(DISTINCT person_id) FROM cohorte`.
- `statistiques` : `count(DISTINCT p.person_id) AS effectif` dans les `GROUPING SETS`.
  ⇒ la somme des effectifs par région peut dépasser le total (normal).
- La CTE `cohorte` garde le couple `(region, person_id)` pour les jointures avec les vues.
- Période : paramètres `debut` / `finExclue` en `LocalDate`, filtres sur `visit_start_date`,
  `condition_start_date`, `measurement_date`, `drug_exposure_start_date`.
  (Avant : minuit **UTC** sur les `*_datetime` → un acte le 1er janvier à 00h30 au Maroc était exclu.)
- Colonnes extraites :
  - VISIT : `…, visit_start_date, visit_end_date`
  - CONDITION : `…, condition_source_value, condition_start_date`
  - MEASUREMENT : `…, measurement_date, value_as_number, unit_source_value`
  - DRUG : `region, drug_exposure_id, person_id, drug_source_value, drug_type_concept_id,
    drug_exposure_start_date, drug_exposure_end_date, days_supply, quantity`
  - Aucune colonne `*_datetime` (vérifié par un test).

**Extraction (`ExtractionService`)**
- `java.sql.Date` → `LocalDate` : dates au format `2024-09-01` en JSON et en CSV.
- Vérifié : l'historique des extractions ne stocke que des métadonnées (domaine, nb de lignes, périmètre),
  **aucun `person_id`**.

**Registre (`RegistreService`)**
- Requête unique avec `GROUP BY GROUPING SETS ((), (region))` et `GROUPING(region) AS g_region`.
- « Effectif total » = ligne `g_region = 1` (patients distincts), plus la somme des régions.
- Code absent : `GROUPING SETS` renvoie quand même la ligne du total (à 0) → « non trouvé » si aucune région.

**Interface (`recherche-ui`)**
- Nouveau composant `components/ui/AvertissementDonnees.tsx` (`contexte` : `cohorte` | `registre` | `extraction`).
  - Cohortes : consentement, régions non additives, tranches d'âge évolutives.
  - Registres : consentement, régions non additives.
  - Extraction (aperçu + après téléchargement CSV) : consentement, dates locales sans heure,
    médicaments sur 2 lignes (32838 / 32825), identifiants valables pour l'extraction seulement.
- Libellés : « Patients de la cohorte » → « Patients distincts, toutes régions » ;
  « Effectif extrait » → « Lignes extraites » (c'est un nombre de lignes).

### Tests

- Jeu de données de `RequeteOmopBuilderIntegrationTest` réécrit : l'ancien supposait que `person_id = 1`
  désignait 3 patients différents (faux). Couvre désormais : patient suivi à Fès et Rabat (compté 1 fois),
  acte au 1er janvier 00h30 heure du Maroc (inclus) / au 1er janvier 2025 00h30 (exclu),
  médicament prescrit + délivré.
- `ParcoursExtractionIntegrationTest` : patients avec des `person_id` distincts, CSV attendu en `measurement_date`.
- ✅ `RequeteOmopBuilderIntegrationTest` 9/9 contre les vrais scripts de l'entrepôt (Testcontainers).
- ✅ Tests unitaires (`RequeteOmopBuilderTest`, `ExtractionServiceTest`, `CohorteServiceTest`, `RegistreServiceTest`).
- ✅ **Suite complète : 144 tests, 0 échec** (avec ms-identite-ins démarré sur `localhost:8001`), dont
  `EntrepotConnexionIntegrationTest` 4/4 (accès refusé aux tables régionales, écriture refusée).
- Sans G1 démarré, les tests Spring (contrôleurs, intégration) ne démarrent pas : `SecurityConfig` résout
  l'issuer au démarrage. Problème préexistant, correctif volontairement non appliqué.
- Tests corrigés au passage (problème préexistant) : le commit `a802d34` (« 12 régions du Maroc ») a renommé
  les régions `FES` / `RABAT` / `TANGER` en `FES_MEKNES` / `RABAT_SALE_KENITRA` / `TANGER_TETOUAN_AL_HOCEIMA`
  sans mettre à jour `ProjetControllerTest`, `ComiteIntegrationTest` et `ParcoursExtractionIntegrationTest`.
  ⚠️ Un projet déjà enregistré en base avec les anciens noms dans `perimetre_structure` donne
  « Périmètre illisible pour le projet N » : à vérifier sur les bases de dev partagées.

### Lancer les tests en local

```powershell
# JAVA_HOME n'est pas défini sur ce poste
$env:JAVA_HOME = "C:\Users\PC\.jdks\temurin-21.0.10"

# G1 (terminal 1)
cd ms-identite-ins
docker compose up -d mysql
.\mvnw.cmd spring-boot:run "-Dspring-boot.run.profiles=dev"
curl.exe http://localhost:8001/.well-known/openid-configuration   # doit répondre

# ms-recherche (terminal 2)
cd ms-recherche
.\mvnw.cmd test "-Dtest=EntrepotConnexionIntegrationTest,ParcoursExtractionIntegrationTest"
```

### Git / OneDrive

- Le dépôt est dans OneDrive : `git gc` échoue à supprimer `.git/objects/xx` (fichiers verrouillés).
  → `git config gc.auto 0` appliqué. Si l'invite « Should I try again? (y/n) » réapparaît : `Ctrl+C`.
- Le jeton de dev reste dans l'historique git (déjà poussé) : changer `DEV_JWT_SECRET` s'il sert ailleurs
  qu'en local.

### Reste à faire

- [x] Commiter l’étape 3 (registre + interface) : `f2249f0`.
- [x] Lancer les tests d'intégration avec G1 démarré : 144/144.
- [ ] Commiter la correction des noms de régions dans les tests.
- [ ] Envoyer la réponse à l'équipe Entrepôt (points 7a à 7e + questions README et accès IA).
- [ ] Ouvrir la PR `feat/recherche-jeton-selecteur` → `main`.
- [ ] **Après la fusion** : confirmer à l'Entrepôt qu'ils peuvent retirer les `*_datetime` des vues.
- [ ] Côté Entrepôt : mise à jour de leur README (`entrepot_readonly` → `ms_recherche_ro` / `recherche_vues`)
      et accès pour `ms-ia-complications`.

### Service IA `ms-ia-complications` — je suis M2 (features)

- Dépendances : M1 (données + variable cible), M5 (format d'entrée de `/predict`), M6 (accès base).
- Ne pas attendre : fixer avec M1 un contrat de données (1 ligne par patient + date de référence),
  coder les features sur les colonnes des vues avec des données synthétiques.
- Observance = délivrances (`32825`, `days_supply`, `quantity`) vs prescriptions (`32838`), ex. PDC.
- `*_concept_id` souvent à 0 → se baser sur `*_source_value` (LOINC, SNOMED).
- Question clé avec M5 : à la prédiction, les données viennent du DPI (FHIR), pas de l'entrepôt
  (`person_id` inconnu du médecin) → même pipeline de features pour OMOP (entraînement) et FHIR (prédiction).
- Avec M1 : date de référence, fenêtre de prédiction, aucune donnée postérieure à la date de référence.

---

## 2026-12-09 — Alignement sur les vues `recherche_vues` étendues (ms-entrepot-omop)

Branche : `feat/recherche-jeton-selecteur` (pas encore fusionnée dans `main` : PR à ouvrir).

### Contexte

L'équipe Entrepôt OMOP a étendu `ms-entrepot-omop/db/init/10_recherche_vues.sh` :

- colonnes **ajoutées en fin de vue** (rien retiré ni renommé) : `*_date` (date locale du Maroc, UTC+1 fixe),
  `*_concept_id`, `v_drug.drug_type_concept_id` / `days_supply`, `v_measurement.visit_occurrence_id` ;
- nouvelle vue `v_procedure` (non utilisée par nous) ;
- `v_person.tranche_age` désormais **calculée à chaque requête** depuis `year_of_birth`.

Leurs précisions importantes :

- **`person_id` est identique dans toutes les régions** : un patient suivi dans 2 régions figure dans les 2.
  Effectif global = `COUNT(DISTINCT person_id)`, jamais la somme des régions.
- Médicament prescrit puis délivré = **2 lignes** (`32838` prescrit, `32825` délivré).
- Identifiants (`person_id`, …) **non stables** si le dossier est réingéré : ne pas les stocker durablement.
- Données = **patients consentants uniquement** : non représentatives de la population générale.
- Demande : passer de `*_datetime` à `*_date` (l'heure exacte aide à ré-identifier un patient).

### Commits

| Commit | Contenu |
|---|---|
| `8bee604` chore(recherche): jeton de dev hors de git et suppression des journaux JVM | `VITE_DEV_TOKEN` déplacé de `recherche-ui/.env.development` vers `recherche-ui/.env.development.local` (ignoré) ; suppression de `hs_err_pid*.log` ; nouveau `ms-recherche/.gitignore` |
| `4b76bb6` fix(recherche): patients distincts, dates locales du Maroc et type de médicament | Effectifs en `count(DISTINCT person_id)` ; période filtrée sur `*_date` ; extractions sans `*_datetime` ; DRUG avec `drug_type_concept_id` et `days_supply` |
| `f2249f0` fix(recherche): total du registre en patients distincts et limites des données dans l'interface | Total du registre calculé par l'entrepôt (plus de somme des régions) ; encadré « À savoir sur ces données » dans l'UI |

### Détail des changements

**Requêtes (`RequeteOmopBuilder`, `VueOmop`)**
- `comptage` : `SELECT count(DISTINCT person_id) FROM cohorte`.
- `statistiques` : `count(DISTINCT p.person_id) AS effectif` dans les `GROUPING SETS`.
  ⇒ la somme des effectifs par région peut dépasser le total (normal).
- La CTE `cohorte` garde le couple `(region, person_id)` pour les jointures avec les vues.
- Période : paramètres `debut` / `finExclue` en `LocalDate`, filtres sur `visit_start_date`,
  `condition_start_date`, `measurement_date`, `drug_exposure_start_date`.
  (Avant : minuit **UTC** sur les `*_datetime` → un acte le 1er janvier à 00h30 au Maroc était exclu.)
- Colonnes extraites :
  - VISIT : `…, visit_start_date, visit_end_date`
  - CONDITION : `…, condition_source_value, condition_start_date`
  - MEASUREMENT : `…, measurement_date, value_as_number, unit_source_value`
  - DRUG : `region, drug_exposure_id, person_id, drug_source_value, drug_type_concept_id,
    drug_exposure_start_date, drug_exposure_end_date, days_supply, quantity`
  - Aucune colonne `*_datetime` (vérifié par un test).

**Extraction (`ExtractionService`)**
- `java.sql.Date` → `LocalDate` : dates au format `2024-09-01` en JSON et en CSV.
- Vérifié : l'historique des extractions ne stocke que des métadonnées (domaine, nb de lignes, périmètre),
  **aucun `person_id`**.

**Registre (`RegistreService`)**
- Requête unique avec `GROUP BY GROUPING SETS ((), (region))` et `GROUPING(region) AS g_region`.
- « Effectif total » = ligne `g_region = 1` (patients distincts), plus la somme des régions.
- Code absent : `GROUPING SETS` renvoie quand même la ligne du total (à 0) → « non trouvé » si aucune région.

**Interface (`recherche-ui`)**
- Nouveau composant `components/ui/AvertissementDonnees.tsx` (`contexte` : `cohorte` | `registre` | `extraction`).
  - Cohortes : consentement, régions non additives, tranches d'âge évolutives.
  - Registres : consentement, régions non additives.
  - Extraction (aperçu + après téléchargement CSV) : consentement, dates locales sans heure,
    médicaments sur 2 lignes (32838 / 32825), identifiants valables pour l'extraction seulement.
- Libellés : « Patients de la cohorte » → « Patients distincts, toutes régions » ;
  « Effectif extrait » → « Lignes extraites » (c'est un nombre de lignes).

### Tests

- Jeu de données de `RequeteOmopBuilderIntegrationTest` réécrit : l'ancien supposait que `person_id = 1`
  désignait 3 patients différents (faux). Couvre désormais : patient suivi à Fès et Rabat (compté 1 fois),
  acte au 1er janvier 00h30 heure du Maroc (inclus) / au 1er janvier 2025 00h30 (exclu),
  médicament prescrit + délivré.
- `ParcoursExtractionIntegrationTest` : patients avec des `person_id` distincts, CSV attendu en `measurement_date`.
- ✅ `RequeteOmopBuilderIntegrationTest` 9/9 contre les vrais scripts de l'entrepôt (Testcontainers).
- ✅ Tests unitaires (`RequeteOmopBuilderTest`, `ExtractionServiceTest`, `CohorteServiceTest`, `RegistreServiceTest`).
- ⏳ `EntrepotConnexionIntegrationTest`, `ParcoursExtractionIntegrationTest` et tests de contrôleurs :
  nécessitent **ms-identite-ins sur `localhost:8001`** (`SecurityConfig` résout l'issuer au démarrage).
  Problème préexistant, correctif volontairement non appliqué.

### Lancer les tests en local

```powershell
# JAVA_HOME n'est pas défini sur ce poste
$env:JAVA_HOME = "C:\Users\PC\.jdks\temurin-21.0.10"

# G1 (terminal 1)
cd ms-identite-ins
docker compose up -d mysql
.\mvnw.cmd spring-boot:run "-Dspring-boot.run.profiles=dev"
curl.exe http://localhost:8001/.well-known/openid-configuration   # doit répondre

# ms-recherche (terminal 2)
cd ms-recherche
.\mvnw.cmd test "-Dtest=EntrepotConnexionIntegrationTest,ParcoursExtractionIntegrationTest"
```

### Git / OneDrive

- Le dépôt est dans OneDrive : `git gc` échoue à supprimer `.git/objects/xx` (fichiers verrouillés).
  → `git config gc.auto 0` appliqué. Si l'invite « Should I try again? (y/n) » réapparaît : `Ctrl+C`.
- Le jeton de dev reste dans l'historique git (déjà poussé) : changer `DEV_JWT_SECRET` s'il sert ailleurs
  qu'en local.

### Reste à faire

- [x] Commiter l’étape 3 (registre + interface) : `f2249f0`.
- [x] Lancer les tests d'intégration avec G1 démarré : 144/144.
- [ ] Commiter la correction des noms de régions dans les tests.
- [ ] Envoyer la réponse à l'équipe Entrepôt (points 7a à 7e + questions README et accès IA).
- [ ] Ouvrir la PR `feat/recherche-jeton-selecteur` → `main`.
- [ ] **Après la fusion** : confirmer à l'Entrepôt qu'ils peuvent retirer les `*_datetime` des vues.
- [ ] Côté Entrepôt : mise à jour de leur README (`entrepot_readonly` → `ms_recherche_ro` / `recherche_vues`)
      et accès pour `ms-ia-complications`.

### Service IA `ms-ia-complications` — je suis M2 (features)

- Dépendances : M1 (données + variable cible), M5 (format d'entrée de `/predict`), M6 (accès base).
- Ne pas attendre : fixer avec M1 un contrat de données (1 ligne par patient + date de référence),
  coder les features sur les colonnes des vues avec des données synthétiques.
- Observance = délivrances (`32825`, `days_supply`, `quantity`) vs prescriptions (`32838`), ex. PDC.
- `*_concept_id` souvent à 0 → se baser sur `*_source_value` (LOINC, SNOMED).
- Question clé avec M5 : à la prédiction, les données viennent du DPI (FHIR), pas de l'entrepôt
  (`person_id` inconnu du médecin) → même pipeline de features pour OMOP (entraînement) et FHIR (prédiction).
- Avec M1 : date de référence, fenêtre de prédiction, aucune donnée postérieure à la date de référence.
