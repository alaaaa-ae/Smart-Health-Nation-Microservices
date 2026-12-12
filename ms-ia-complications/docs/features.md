# Features du modèle de risque de complication (M2)

Ce document décrit comment les données préparées par M1 deviennent les variables (features) du modèle
entraîné par M3. Il évolue à chaque étape.

## 1. Place de M2 dans le service

```
M1 : données          M2 : features                      M3 : modèle      M4 : explicabilité
entrepôt OMOP   ──►   1 ligne par patient,         ──►   entraînement ──► facteurs lisibles
(tables longues)      1 colonne par feature              évaluation       pour le médecin
                      (avant la date de référence)
```

- **Entrée** : des tables « longues » (une ligne par événement : mesure, diagnostic, médicament, visite)
  et une **cohorte** (un patient + sa **date de référence**, la date à laquelle on prédit).
- **Sortie** : un tableau **une ligne par patient**, une colonne par feature, que M3 utilise tel quel
  pour l'entraînement et que M5 réutilise pour `/predict`.

## 2. Données de M1 (`app/features/source_m1.py`)

Tous les noms de colonnes lus par les calculs sont dans **`app/features/colonnes.py`** (noms des vues
de l'entrepôt). Les calculs n'écrivent jamais un nom de colonne en dur. Le module `source_m1.py` lit les
CSV de M1 (`dataset/output/`, décrits dans `dataset/README.md`) et les convertit à ce format :

| Fichier de M1 | Table des features | Conversion |
|---|---|---|
| `cohorte.csv` | `cohorte`, `personnes` + **cible à part** | `t0` → `date_reference` ; `gender_concept_id`, `year_of_birth` |
| `measurements.csv` | `mesures` | `measurement_datetime` → `measurement_date` |
| `conditions.csv` | `diagnostics` | `condition_start_datetime` → `condition_start_date` |
| `drugs.csv` | `medicaments` | `drug_exposure_*_datetime` → `*_date` |

- Les colonnes de chaque fichier sont vérifiées : un fichier mal nommé est refusé avec un message qui
  indique ce qu'il contient vraiment.
- Les dates de M1 portent une heure (UTC) : on ne garde que la **date locale du Maroc** (UTC+1 fixe,
  comme les `*_date` de l'entrepôt). L'heure n'est jamais conservée.
- La **cible** (`cible` 0/1) est renvoyée à part : elle n'entre jamais dans le calcul des features.

Constats sur le jeu de M1 (373 patients, 128 avec complication) :

| Constat | Conséquence |
|---|---|
| Date de référence unique `t0` = 2021-01-01 ; événements déjà filtrés avant `t0` | notre fenêtre anti-fuite reste une sécurité |
| `year_of_birth` fourni | âge exact |
| Pas de table des visites | features de visites non calculées |
| **Tension artérielle absente** : panel `85354-9` sans valeur, composantes `8480-6` / `8462-4` non extraites | `pas_*` et `pad_*` vides, retirées par le préparateur : **limite acceptée** (pas de nouvelle extraction faute de temps) |
| **Médicaments : `quantity`, `days_supply`, date de fin toujours vides ; pas de `drug_type_concept_id`** | **observance (PDC) non calculable** : on ne distingue ni prescription ni délivrance ; indicateurs de renouvellement à la place (étape 4) |
| 476 DFG en `mL/min` au lieu de `mL/min/{1.73_m2}` | unité acceptée comme équivalente |

## 3. Catalogue des codes (`app/features/catalogue.py`)

Les codes sont au format des colonnes `*_source_value` de l'entrepôt : `"système|code"`
(ex. `http://loinc.org|4548-4`). On n'utilise pas les `*_concept_id` OMOP, souvent à 0.

| Groupe | Contenu | Usage |
|---|---|---|
| `ANALYSES` | HbA1c, glycémie, créatinine, DFG, microalbuminurie, urée, potassium, LDL, HDL, cholestérol total, triglycérides, PAS, PAD, IMC, poids, fréquence cardiaque, hémoglobine | statistiques par analyse ; unité attendue et bornes plausibles pour écarter les valeurs aberrantes |
| `COMORBIDITES` | diabète de type 2, prédiabète, hyperglycémie, hypertension, hyperlipidémie, hypertriglycéridémie, syndrome métabolique, obésité, anémie | drapeaux 0/1 |
| `COMPLICATIONS` | les 6 codes de la cible de M1 (`CODES_COMPLICATION` de `dataset/extract_dataset.py`, un test vérifie qu'ils restent identiques) | **jamais en feature** ; `CODES_EXCLUS_DES_FEATURES` y ajoute la maladie rénale chronique et la rétinopathie proliférante |
| `CLASSES_MEDICAMENTS` | metformine, insuline, agoniste GLP-1, inhibiteur SGLT2, IEC, diurétique thiazidique, inhibiteur calcique, statine | traitements en cours, observance |

Origine : codes relevés dans les données d'exemple de l'entrepôt (`ms-entrepot-omop/data/samples`,
dossiers de type Synthea) et codes usuels du diabète de type 2. Vérifié sur le jeu de M1 : les 17 analyses
sont présentes (sauf PAS / PAD), les codes de médicaments les plus fréquents (`860975`, `314076`, `310798`,
`308136`, `312961`) sont dans le catalogue. Les libellés des complications sont ceux de M1, **à vérifier
avec elle** (ils seront montrés au médecin par M4).

## 4. Règles qui viennent de l'entrepôt

| Règle (message de l'équipe Entrepôt OMOP) | Conséquence pour les features |
|---|---|
| `person_id` identique dans toutes les régions | les features sont calculées **par `person_id`**, toutes régions confondues ; les lignes recopiées d'une région à l'autre sont dédoublonnées |
| Médicament prescrit (32838) puis délivré (32825) = 2 lignes | on sépare les deux types ; l'observance se mesure sur les délivrances |
| `quantity` seulement pour les délivrances ; `days_supply` et date de fin parfois NULL | valeurs manquantes gérées explicitement |
| `*_concept_id` = 0 si code non traduit | on travaille sur les `*_source_value` |
| Pas d'heure exacte (risque de ré-identification) | seulement les colonnes `*_date` |
| Patients consentants uniquement | les performances du modèle ne valent que pour cette population (à écrire dans le rapport de M3) |

## 5. Règle anti-fuite

Une feature n'utilise **que des événements strictement antérieurs à la date de référence** du patient.
Un résultat d'analyse postérieur, ou un diagnostic de complication, donnerait la réponse au modèle :
ses performances seraient excellentes en test et mauvaises en réalité.

La fenêtre d'observation (`app/features/fenetre.py`) applique cette règle à toutes les tables :
on garde les événements situés **de 1 à 730 jours avant** la date de référence (2 ans, réglable).
Le jour même est exclu : on ne sait pas si l'analyse du jour était disponible au moment de la prédiction.

## 6. Features calculées

### Démographie (`demographie.py`)

| Feature | Calcul |
|---|---|
| `age` | `year_of_birth` si disponible ; sinon milieu de `tranche_age` (« 60-64 » → 62, « 85+ » → 87) **recalé sur la date de référence** |
| `sexe_homme` | 1 homme (8507), 0 femme (8532), vide si inconnu |

Pourquoi recaler l'âge : l'entrepôt calcule `tranche_age` **le jour de la requête**, pas à la date de
référence. Un patient « 60-64 » en 2026 avait environ 58 ans en 2022 :
`âge ≈ milieu de tranche − (année d'extraction − année de référence)`. La date d'extraction est un
paramètre (`date_extraction`) : M1 doit la fournir.

### Analyses (`analyses.py`)

Pour chacune des 17 analyses du catalogue, 7 features (119 au total) :

| Suffixe | Sens | Exemple d'usage |
|---|---|---|
| `_derniere` | dernière valeur avant la date de référence | HbA1c actuelle |
| `_moyenne`, `_min`, `_max` | sur la fenêtre | variabilité glycémique |
| `_pente_an` | tendance (régression linéaire), en unité par an ; vide s'il n'y a qu'un jour de mesure | DFG qui baisse : atteinte rénale débutante |
| `_nb` | nombre de jours de mesure (0 si jamais mesurée) | suivi biologique |
| `_jours_depuis` | délai depuis la dernière mesure | suivi irrégulier |

Nettoyage : seules les analyses du catalogue ; valeurs non numériques écartées ; unité renseignée mais
différente de l'unité attendue écartée (pas de conversion hasardeuse) ; valeurs hors bornes plausibles
écartées ; plusieurs valeurs le même jour remplacées par leur moyenne.

Toutes les colonnes existent toujours, même pour une analyse jamais mesurée : le modèle reçoit toujours
le même tableau.

### Visites (`analyses.py`)

| Feature | Calcul |
|---|---|
| `visites_nb` | nombre de jours de consultation dans la fenêtre |
| `visites_jours_depuis` | délai depuis la dernière consultation |

### Médicaments (`medicaments.py`)

Classes du catalogue : antidiabétiques (metformine, insuline, GLP-1, SGLT2), IEC, ARA2, diurétique
thiazidique, inhibiteur calcique, bêtabloquant, statine, antiagrégant, anticoagulant, nitré, AINS, opioïde.
Codes RxNorm relevés dans le jeu de M1, noms vérifiés sur RxNav (NLM). Une association (losartan +
hydrochlorothiazide) compte dans ses deux classes.

| Feature | Calcul |
|---|---|
| `med_<classe>_actif` | 1 si prescrite dans les **400 jours** avant la date de référence |
| `med_<classe>_nb` | jours de prescription dans la fenêtre de 2 ans |
| `med_nb_classes_actives`, `med_nb_codes_actifs` | charge thérapeutique |
| `antidiabetiques_nb_classes_actives` | intensité du traitement du diabète |
| `antidiabetiques_jours_depuis` | délai depuis la dernière prescription d'antidiabétique |
| `antidiabetiques_renouvellements_an` | prescriptions d'antidiabétique sur 365 jours |
| `antidiabetiques_ecart_max_jours` | plus long intervalle sans prescription (rupture de traitement) |
| `antidiabetiques_pdc` | **observance** : part des jours couverts par les délivrances (32825 + `days_supply`) sur 365 jours |

Pourquoi 400 jours pour « actif » : dans le jeu de M1, les prescriptions sont renouvelées tous les
**371 jours** (rythme annuel). Une limite de 365 jours ferait passer des patients traités pour non traités ;
400 jours = un an + une marge d'un mois (usage courant en pharmaco-épidémiologie).

Prescription ou délivrance : quand le type est connu (entrepôt), seules les prescriptions (32838) comptent
pour les indicateurs de prescription et seules les délivrances (32825) pour l'observance. Le jeu de M1 ne
fournit ni le type ni la durée : **`antidiabetiques_pdc` y reste vide** (jamais inventée) et les indicateurs
de renouvellement servent d'approximation de l'observance.

### Comorbidités (`comorbidites.py`)

| Feature | Calcul |
|---|---|
| `atcd_<comorbidite>` | 1 si diagnostiquée avant la date de référence, **sur tout l'historique** |
| `nb_comorbidites` | nombre d'antécédents du catalogue, hors diabète |
| `diabete_anciennete_ans` | années depuis le premier diagnostic de diabète de type 2 |

Comorbidités : diabète de type 2, prédiabète, hyperglycémie, hypertension, hyperlipidémie,
hypertriglycéridémie, syndrome métabolique, obésité, anémie, maladie coronarienne. Les codes de complication
n'apparaissent dans aucune liste (vérifié par un test).

### Assemblage et valeurs manquantes (`pipeline.py`, `valeurs_manquantes.py`)

`construire_features(tables)` assemble tous les blocs : une ligne par patient, colonnes dans un ordre fixe,
valeurs brutes. Le même appel sert à l'entraînement (M3) et à la prédiction (M5).

`PreparateurValeursManquantes` traite ensuite les valeurs manquantes, **ajusté sur l'entraînement seulement** :

| Ce qu'il apprend (`fit`) | Pourquoi |
|---|---|
| retire les colonnes toujours vides ou constantes | elles n'apportent rien (tension et observance absentes du jeu de M1 ; `atcd_diabete_type2` vaut 1 pour tous) |
| médiane de chaque colonne → valeur de remplacement | robuste aux valeurs extrêmes |
| indicateur `manquant_<colonne>` quand une valeur peut manquer | l'absence d'une donnée est une information ; pas d'indicateur si un compteur le dit déjà (`hba1c_nb = 0`) |

`transform` remet toujours les colonnes de l'entraînement, dans le même ordre, sans aucune valeur vide.
Sauvegarde en JSON lisible (`sauvegarder` / `charger`), sans pickle.

Sur le jeu de M1 : **170 features brutes → 150 colonnes pour le modèle** (13 toujours vides, 7 constantes).

### Cible semi-synthétique (`cible_simulee.py`)

La vraie cible de M1 n'est pas prévisible (AUC ≈ 0,5 avec nos features comme avec les mesures brutes :
voir `rapport-m2.md`, étape 6). Pour que M3 et M4 puissent démontrer la chaîne, `simuler_cible` tire une
seconde étiquette `cible_simulee` à partir des vraies features, selon une formule de risque connue :

```
logit = intercept + 1,2 × (HbA1c − 7) − 0,02 × (DFG − 90) + 0,12 × microalbuminurie
                  + 0,07 × ancienneté du diabète + 0,6 × hypertension + 0,025 × (âge − 50)
```

| Règle | Détail |
|---|---|
| prévalence | l'intercept est recalé pour égaler celle de la vraie cible (34 %) |
| aléa | l'étiquette est tirée selon la probabilité (graine 42) : plafond d'AUC ≈ 0,81 |
| reproductible | même graine et mêmes patients donnent la même étiquette, dans n'importe quel ordre |
| valeurs manquantes | remplacées par la médiane |
| sur le jeu de M1 | régression logistique 0,70, forêt 0,68 (contre 0,41 et 0,45 sur la vraie cible) |

**Ce n'est jamais une feature, et ce n'est pas un résultat clinique** : toujours présenter le résultat sur
la vraie `cible` à côté.

## 7. Étapes

| Étape | Contenu | État |
|---|---|---|
| 1 | Squelette, `colonnes.py`, catalogue des codes, données synthétiques de test | fait |
| 2 | Fenêtre d'observation, démographie, statistiques des analyses, visites | fait |
| 3 | Lecture des CSV de M1, catalogue aligné sur sa cible | fait |
| 4 | Médicaments (classes, renouvellements, observance PDC), comorbidités | fait |
| 5 | Pipeline complet, valeurs manquantes (`fit` / `transform`), sauvegarde, tableau pour M3 | fait |
| 6 | Cible semi-synthétique `cible_simulee` (démonstration de la chaîne) | fait |
| — | Adaptateur FHIR → tables pour `/predict` | après accord avec M5 |

## 8. Points à remonter à M1

1. Médicaments : `quantity`, `days_supply` et date de fin sont toujours vides, et le type prescrit /
   délivré n'est pas exporté. Sans eux, l'observance via `MedicationDispense` est impossible
   (`antidiabetiques_pdc` est prête mais reste vide sur son jeu).
2. Noms des complications erronés pour 5 codes sur 6 (vérifié sur `tx.fhir.org`) : par exemple
   `90781000119102` est la microalbuminurie due au diabète de type 2, pas une rétinopathie. Les libellés
   officiels sont en commentaire dans `COMPLICATIONS` (`catalogue.py`).
3. Dates exportées avec l'heure (`*_datetime`) : l'entrepôt demande de passer aux `*_date`.

## 9. Utilisation par M3 et M5

```python
from sklearn.model_selection import train_test_split
from app.features.construire import jeu_entrainement
from app.features.valeurs_manquantes import PreparateurValeursManquantes

X, y = jeu_entrainement()                                  # CSV de M1 -> 170 features brutes + cible
# X, y = jeu_entrainement(simulee=True)                    # mêmes X, cible semi-synthétique (démonstration)
X_train, X_test, y_train, y_test = train_test_split(X, y, stratify=y, random_state=42)
preparateur = PreparateurValeursManquantes().fit(X_train)  # sur l'entraînement SEULEMENT
X_train, X_test = preparateur.transform(X_train), preparateur.transform(X_test)
preparateur.sauvegarder("preparateur.json")                # à livrer avec le modèle (M5)
```

En validation croisée, ajuster le préparateur **dans chaque pli** (par exemple dans un `Pipeline` scikit-learn),
jamais une seule fois sur tout le jeu.

En ligne de commande : `python -m app.features.construire` écrit `dataset/output/features.csv`
(`person_id`, features brutes, puis `cible` et `cible_simulee`, à ne jamais utiliser comme features).
Ce fichier contient des identifiants : il n'est pas versionné.

Pour `/predict` (M5) : construire les tables du patient au format de `colonnes.py`, avec une cohorte d'une
ligne (date de référence = jour de la prédiction), puis `construire_features` et le préparateur rechargé.

## 10. Lancer les tests

```powershell
cd ms-ia-complications
python -m pip install -r requirements-dev.txt
python -m pytest
```
