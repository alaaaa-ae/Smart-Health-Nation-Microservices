# Compte rendu M2 : construction des features

**Service :** `ms-ia-complications` (G3 — Health Data Hub), prédiction du risque de complication du diabète de type 2
**Rôle :** M2, Features
**Branche :** `feat/AI-Features`

Ce document décrit tout le travail réalisé pour la tâche M2 : ce qui a été construit, comment, pourquoi
chaque choix a été fait, ce qui a été vérifié et ce qui reste ouvert. La référence technique détaillée
(liste des features, utilisation) est dans [features.md](features.md).

---

## 1. La tâche

Extrait de la répartition des tâches du service :

| Membre | Tâche | Livrable |
|---|---|---|
| M1 | Données : lecture de l'entrepôt OMOP, variable cible, nettoyage | Jeu de données d'entraînement |
| **M2** | **Features : âge, résultats d'analyses, médicaments, observance via `MedicationDispense`, gestion des valeurs manquantes** | **Pipeline de features réutilisable** |
| M3 | Modèle : algorithme, entraînement, évaluation | Modèle entraîné et rapport de performance |
| M4 | Explicabilité : facteurs du risque, lisibles par le médecin | Module d'explication |
| M5 | API : `/models/train`, `/models`, `/predict` | Endpoints et contrat |
| M6 | Sécurité et intégration | Service déployable |

M2 transforme les données de M1 (une ligne par événement médical) en un tableau **une ligne par patient,
une colonne par variable** que le modèle de M3 peut apprendre, et que M5 réutilise à l'identique pour
prédire.

```
 M1 : données              M2 : features                        M3 : modèle        M4 : explications
 CSV de l'entrepôt   ──►   170 variables par patient     ──►    entraînement  ──►  facteurs lisibles
 (événements)              calculées AVANT la date de           évaluation         pour le médecin
                           référence, prêtes pour le modèle
```

---

## 2. Démarche générale

### 2.1 Travailler avant que M1 ait fini

M1 avait commencé avant M2 et son format de sortie n'était pas encore connu. Pour ne pas attendre :

- tous les noms de colonnes lus par les calculs ont été regroupés dans **un seul fichier**
  (`colonnes.py`), avec par défaut les noms des vues de l'entrepôt OMOP ;
- les calculs ont été écrits et testés sur des **données synthétiques** qui reproduisent les pièges
  annoncés par l'équipe Entrepôt (patient présent dans deux régions, médicament prescrit puis délivré,
  résultat non numérique, événement postérieur à la date de prédiction) ;
- quand le jeu de M1 est arrivé, il a suffi d'ajouter un module de lecture (`source_m1.py`) qui convertit
  ses fichiers vers ce format. **Aucun calcul n'a eu à être réécrit.**

### 2.2 Six étapes, un commit chacune

| Étape | Contenu | Commit |
|---|---|---|
| 1 | Squelette Python, `colonnes.py`, catalogue des codes médicaux, données synthétiques | `0f83ddc` |
| 2 | Fenêtre d'observation (anti-fuite), âge et sexe, statistiques des analyses, visites | `392913e` |
| 3 | Lecture des CSV de M1, catalogue aligné sur sa variable cible | `31b76cb` |
| 4 | Médicaments (classes, renouvellements, observance), comorbidités | `94f1cba` |
| 5 | Pipeline complet, valeurs manquantes, tableau d'entraînement pour M3, ce compte rendu | `81086ad` |
| 6 | Cible semi-synthétique pour démontrer la chaîne malgré l'absence de signal | 'ee11569' |

### 2.3 Choix techniques

- **Python + pandas**, comme `ms-entrepot-omop` et `ms-ia-fraude`, compatible Python 3.11 (version de
  leurs images Docker) et pandas 3.
- **Aucune dépendance au modèle** : M2 produit des tableaux pandas ; M3 choisit librement son algorithme.
- **Tests automatiques** (pytest) pour chaque règle, sur des cas calculés à la main.

---

## 3. Ce qui a été construit, étape par étape

### Étape 1 : fondations

**`colonnes.py`** : noms des tables et colonnes lues par les calculs. Les modules de calcul n'écrivent
jamais un nom de colonne en dur.

**`catalogue.py`** : les codes médicaux utilisés, au format des colonnes `*_source_value` de l'entrepôt
(`"http://loinc.org|4548-4"`). On n'utilise pas les `*_concept_id` OMOP, souvent à 0 (code non traduit).

- **17 analyses** (codes LOINC), chacune avec son unité attendue et des bornes plausibles :
  HbA1c, glycémie, créatinine, DFG, microalbuminurie, urée, potassium, LDL, HDL, cholestérol total,
  triglycérides, tension systolique et diastolique, IMC, poids, fréquence cardiaque, hémoglobine.
- **Comorbidités** (codes SNOMED), qui deviennent des antécédents 0/1.
- **Complications** : codes de la variable cible, mis à part car **ils ne doivent jamais servir de
  variable** (ce serait donner la réponse au modèle).
- **Classes de médicaments** (codes RxNorm).

**Données synthétiques** (`tests/donnees_synthetiques.py`) : générateur reproductible de patients fictifs.

### Étape 2 : la règle anti-fuite et les premières variables

**Fenêtre d'observation** (`fenetre.py`). C'est la règle la plus importante de la tâche : une variable
n'utilise que des événements **strictement antérieurs à la date de référence** (le jour où l'on prédit).

- Le jour même est exclu : on ne sait pas si l'analyse du jour était disponible au moment de prédire,
  et un diagnostic posé ce jour-là peut être la complication elle-même.
- Historique limité à **2 ans** pour les analyses et les médicaments (une HbA1c d'il y a dix ans renseigne
  peu sur le risque actuel) ; les antécédents utilisent tout l'historique.
- Les lignes recopiées d'une région à l'autre sont dédoublonnées (`person_id` est le même dans toutes les
  régions de l'entrepôt).

Sans cette règle, un modèle peut sembler excellent en test et échouer en réalité, parce qu'il a « vu
l'avenir ».

**Âge et sexe** (`demographie.py`).

- `age` : exact si l'année de naissance est fournie (cas de M1). Sinon, l'entrepôt ne donne qu'une
  tranche (« 60-64 ») **calculée le jour de la requête** et non à la date de référence. Le code prend le
  milieu de la tranche et retire les années écoulées entre la date de référence et la date d'extraction.
- `sexe_homme` : 1 homme, 0 femme.

**Analyses** (`analyses.py`) : pour chacune des 17 analyses, **7 variables** :

| Variable | Sens |
|---|---|
| `_derniere` | dernière valeur avant la date de référence |
| `_moyenne`, `_min`, `_max` | niveau et variabilité |
| `_pente_an` | tendance par an (régression linéaire) : un DFG qui baisse signale une atteinte rénale débutante |
| `_nb` | nombre de jours de mesure |
| `_jours_depuis` | délai depuis la dernière mesure (régularité du suivi) |

Nettoyage avant calcul : valeurs non numériques écartées ; unité différente de l'unité attendue écartée
(pas de conversion hasardeuse) ; valeurs impossibles écartées (une HbA1c à 70 %) ; plusieurs valeurs le
même jour remplacées par leur moyenne.

**Visites** : `visites_nb` et `visites_jours_depuis` (le jeu de M1 n'a pas de table des visites : ces
variables sont alors simplement absentes).

### Étape 3 : brancher le jeu de M1

M1 a livré quatre CSV dans `dataset/output/` : `cohorte.csv`, `measurements.csv`, `conditions.csv`,
`drugs.csv` (373 diabétiques de type 2, date de référence `t0` = 2021-01-01, 128 avec complication).

**`source_m1.py`** les convertit au format des calculs :

- **Vérification des colonnes** : un fichier mal nommé est refusé avec un message qui dit ce qu'il
  contient vraiment. Cela s'est produit à la réception : les fichiers étaient décalés (les médicaments
  enregistrés sous `measurements.csv`, etc.) et les mesures manquaient. Le problème a été repéré grâce
  au contenu des fichiers, puis corrigé.
- **Dates** : M1 exporte des dates avec l'heure (UTC). On ne garde que la **date locale du Maroc**
  (UTC+1 fixe, comme l'entrepôt). L'heure n'est jamais conservée (risque de ré-identification).
- **Cible séparée** : la colonne `cible` est renvoyée à part, pour qu'elle ne puisse jamais entrer dans
  le calcul d'une variable.

**Alignement du catalogue sur M1** :

- les codes de complication sont **exactement ceux de M1** (c'est elle qui définit la cible) ; un test
  relit son script `extract_dataset.py` et échoue si les deux listes divergent un jour ;
- 476 DFG notés `mL/min` au lieu de `mL/min/{1.73_m2}` : unité acceptée comme équivalente.

### Étape 4 : médicaments et comorbidités

**Médicaments** (`medicaments.py`), 37 variables :

- **15 classes de traitement** : antidiabétiques (metformine, insuline, GLP-1, SGLT2), IEC, ARA2, diurétique
  thiazidique, inhibiteur calcique, bêtabloquant, statine, antiagrégant, anticoagulant, nitré, AINS,
  opioïde. **Les noms de tous les codes ont été vérifiés sur RxNav**, la base officielle de la NLM. Une
  association (losartan + diurétique) compte dans ses deux classes.
- Par classe : `med_<classe>_actif` et `med_<classe>_nb`.
- Charge thérapeutique, intensité du traitement du diabète.
- **Renouvellements** : délai depuis la dernière prescription d'antidiabétique, nombre par an, plus long
  intervalle sans prescription (rupture de traitement).
- **Observance (PDC)**, demandée par la tâche : part des jours couverts par les délivrances en pharmacie
  (type 32825 et durée `days_supply`) sur les 365 jours avant la date de référence. Codée et testée.

Décision guidée par les données : chez M1, les prescriptions sont renouvelées **tous les 371 jours**.
Avec une limite de 365 jours, des patients traités auraient été comptés comme non traités. « Actif »
signifie donc « prescrit dans les **400 jours** » (un an + un mois de marge, usage courant en
pharmaco-épidémiologie).

Prescription ou délivrance : l'entrepôt produit deux lignes pour un médicament prescrit puis délivré.
Quand le type est connu, les indicateurs de prescription n'utilisent que les prescriptions et
l'observance que les délivrances, pour ne rien compter deux fois.

**Comorbidités** (`comorbidites.py`), 12 variables : antécédents `atcd_*` sur tout l'historique
(hypertension, obésité, maladie coronarienne…), `nb_comorbidites`, `diabete_anciennete_ans`.

### Étape 5 : le pipeline réutilisable

**`pipeline.py`** : `construire_features(tables)` assemble tous les blocs. Une ligne par patient, colonnes
toujours dans le même ordre, même pour un patient sans aucune donnée. **Le même appel sert à
l'entraînement (M3) et à la prédiction (M5)** : le modèle reçoit en production exactement les variables
qu'il a apprises.

**`valeurs_manquantes.py`** : `PreparateurValeursManquantes`, sur le modèle `fit` / `transform` :

| Ce qu'il apprend sur l'entraînement | Pourquoi |
|---|---|
| retire les colonnes toujours vides ou constantes | elles n'apportent rien au modèle |
| médiane de chaque colonne, pour remplacer une valeur manquante | robuste aux valeurs extrêmes |
| indicateur `manquant_<colonne>` quand une valeur peut manquer | l'absence d'une donnée est une information ; pas d'indicateur si un compteur le dit déjà (`hba1c_nb = 0`) |

Il est ajusté **sur les patients d'entraînement seulement** : calculer les médianes sur tous les patients
ferait entrer de l'information des patients de test dans le modèle, et l'évaluation de M3 serait trop
optimiste. Il se sauvegarde en **JSON lisible** (pas de pickle : rien n'est exécuté au chargement), pour
que M5 le recharge avec le modèle.

**`construire.py`** : `python -m app.features.construire` écrit `dataset/output/features.csv`
(`person_id`, variables brutes, `cible`). Ce fichier contient des identifiants : il n'est pas versionné.

---

### Étape 6 : cible semi-synthétique (`cible_simulee.py`)

**Le constat.** Une fois le tableau construit, un contrôle rapide a montré que la vraie cible de M1
n'est pas prévisible :

| Contrôle (validation croisée 5 plis, préparateur ajusté dans chaque pli) | AUC |
|---|---|
| Régression logistique sur nos 150 variables | 0,41 |
| Forêt aléatoire sur nos 150 variables | 0,45 |
| Mesures brutes de M1, sans notre pipeline : microalbuminurie / HbA1c / DFG | 0,50 / 0,53 / 0,59 |

0,5 correspond au hasard. Le problème n'est donc ni dans nos features ni dans l'extraction de M1, dont la
définition de la cible est correcte (date d'index, horizon de 5 ans, exclusion des complications
antérieures, suivi exigé pour les négatifs). Il vient des données : le générateur Synthea semble
déclencher les complications au hasard, indépendamment des analyses. Une nouvelle extraction ne
changerait rien et n'était de toute façon pas possible dans les délais.

**La décision (option C, choisie par l'équipe).** Garder les vraies features des 373 patients et
ajouter une seconde étiquette, `cible_simulee`, tirée d'une **formule de risque connue** :

| Facteur | Poids (log-odds) | Pourquoi |
|---|---|---|
| HbA1c (dernière valeur) | +1,2 par % au-dessus de 7 | premier facteur des complications microvasculaires (UKPDS) |
| DFG (dernière valeur) | −0,02 par mL/min au-dessus de 90 | fonction rénale basse, risque rénal |
| Microalbuminurie (dernière valeur) | +0,12 par unité | atteinte rénale débutante |
| Ancienneté du diabète | +0,07 par année | durée d'exposition à l'hyperglycémie |
| Hypertension (antécédent) | +0,6 | accélère l'atteinte rénale et rétinienne |
| Âge | +0,025 par année au-dessus de 50 | risque croissant avec l'âge |

**Comment :**
- les poids sont exprimés **par unité clinique**, pour être lisibles et discutables par l'équipe ;
- l'intercept est recalé par dichotomie pour que la **prévalence soit celle de la vraie cible** (34 %) :
  le déséquilibre des classes reste le même pour M3 ;
- la formule donne une **probabilité**, puis l'étiquette est **tirée au hasard** (graine 42) : même un
  modèle parfait ne devine pas tout, comme dans la réalité ;
- une valeur manquante est remplacée par la médiane, pour ne pas faire planter le tirage ;
- le tirage se fait dans l'ordre des `person_id` : même résultat quel que soit l'ordre des lignes.

**Résultat sur le jeu de M1** (mêmes features, même protocole que ci-dessus) :

| | Vraie cible | Cible simulée |
|---|---|---|
| Patients positifs | 128 / 373 | 130 / 373 |
| Régression logistique | 0,41 | **0,70** |
| Forêt aléatoire | 0,45 | **0,68** |
| Plafond (AUC de la probabilité vraie) | — | 0,81 |

Le signal placé est retrouvé, sans être parfait. Les variables que la forêt juge les plus importantes
sont bien celles de la formule (DFG, microalbuminurie, ancienneté, HbA1c) : M4 pourra vérifier que ses
explications désignent les bons facteurs.

**Règle d'usage, non négociable :** une performance obtenue sur `cible_simulee` mesure seulement la
capacité de la chaîne à retrouver un signal **que nous avons placé**. Ce n'est pas une performance
clinique. Le résultat sur la vraie `cible` est toujours présenté à côté.

## 4. Résultats sur le jeu de M1

| Indicateur | Valeur |
|---|---|
| Patients | 373 (128 avec complication, 245 sans) |
| Variables brutes par patient | **170** : âge et sexe 2, analyses 119, médicaments 37, comorbidités 12 |
| Variables utiles après le préparateur | **150** (13 toujours vides, 7 constantes) |
| Âge à la date de référence | 35 à 79 ans (médiane 57) |
| Ancienneté du diabète | 1 à 38 ans (médiane 7,5) |
| Analyses présentes dans la fenêtre de 2 ans | 15 sur 17 chez 100 % des patients ; hémoglobine chez 43 % ; tension chez aucun |

Variables retirées car toujours vides : les 12 variables de tension (`pas_*`, `pad_*`) et l'observance
(`antidiabetiques_pdc`). Variables constantes : `pas_nb`, `pad_nb`, insuline et SGLT2 (aucun patient
traité), `atcd_diabete_type2` (toute la cohorte est diabétique).

Absence de signal sur la vraie cible : les variables diffèrent peu entre les deux groupes
(hypertension chez 55 % des patients dans les deux groupes, ancienneté du diabète de 9,2 ans contre 9,7)
et les modèles de contrôle restent au niveau du hasard (AUC 0,41 à 0,45). D'où la cible semi-synthétique
de l'étape 6, sur laquelle les mêmes modèles atteignent 0,68 à 0,70.

---

## 5. Garanties de qualité

**Anti-fuite, à trois niveaux :**
1. M1 n'exporte que des événements antérieurs à `t0` (aucun diagnostic de complication avant `t0`, vérifié) ;
2. la fenêtre d'observation de M2 refait ce filtre pour chaque patient, jour de référence exclu ;
3. un test de bout en bout ajoute des analyses, diagnostics, médicaments et visites **le jour J et après**,
   et vérifie que **pas une seule** des variables ne change.

Les codes de complication ne figurent dans aucune liste de variables (vérifié par un test), et la liste
est synchronisée avec celle de M1 (vérifié par un test).

**96 tests automatiques**, tous au vert :

| Fichier | Tests | Ce qui est vérifié |
|---|---|---|
| `test_catalogue.py` | 24 | format des codes, pas de doublon, aucune complication en variable, associations de médicaments |
| `test_demographie.py` | 11 | tranches d'âge, recalage de l'âge, année de naissance prioritaire |
| `test_analyses.py` | 8 | statistiques calculées à la main, pente, nettoyage, jour de référence exclu |
| `test_medicaments.py` | 10 | classes actives, renouvellement annuel, rupture, observance (dont chevauchements) |
| `test_comorbidites.py` | 3 | antécédents sur tout l'historique, complications ignorées |
| `test_fenetre.py` | 4 | règle anti-fuite, profondeur d'historique, doublons entre régions |
| `test_source_m1.py` | 9 | conversion des CSV, fichier mal nommé refusé, dates locales, cible séparée |
| `test_pipeline.py` | 13 | une ligne par patient, colonnes stables, **anti-fuite de bout en bout**, préparateur |
| `test_cible_simulee.py` | 11 | reproductible, indépendante de l'ordre, prévalence respectée, sens de chaque facteur, signal retrouvable mais pas parfait |
| `test_donnees_synthetiques.py` | 3 | le générateur couvre bien les cas de l'entrepôt |

Les tests qui lisent les vrais CSV de M1 s'exécutent quand ces fichiers sont présents (ils ne sont pas
versionnés) et sont ignorés sinon.

**Vérifications sur sources externes** : noms des codes de médicaments vérifiés sur RxNav (NLM) ;
codes SNOMED des comorbidités et des complications vérifiés sur le serveur de terminologie HL7
`tx.fhir.org` (SNOMED CT International, version 20260701). Les libellés des comorbidités sont
conformes ; `15777000` (prédiabète) est inactif mais conservé car Synthea l'utilise encore.

---

## 6. Limites et points ouverts

### À remonter à M1

| Point | Impact |
|---|---|
| **Médicaments sans quantité, durée, date de fin ni type prescrit / délivré** | **observance via `MedicationDispense` non calculable** : la variable est prête mais reste vide ; les indicateurs de renouvellement servent d'approximation |
| **Noms des complications erronés pour 5 codes sur 6** (vérifié sur tx.fhir.org) : `90781000119102` « rétinopathie » = microalbuminurie ; `157141000119108` « neuropathie autonome » = protéinurie ; `1551000119108` « neuropathie » = rétinopathie non proliférante ; `368581000119106` « pied diabétique » = neuropathie ; `97331000119101` « complication vasculaire » = œdème maculaire et rétinopathie | cible binaire non affectée, mais M4 montrera ces noms au médecin : à renommer avec M1 |
| Dates exportées avec l'heure (`*_datetime`) | l'entrepôt demande de passer aux `*_date` (ré-identification) |

### Autres limites

- **Vraie cible non prévisible** (AUC ≈ 0,5, données Synthea) : la démonstration du modèle et des
  explications repose sur `cible_simulee` (étape 6), dont les performances ne sont **pas** cliniques.

- **Tension artérielle absente du modèle (limite acceptée)** : le jeu de M1 ne contient que le panel
  `85354-9`, sans valeur ; les composantes `8480-6` (systolique) et `8462-4` (diastolique) n'ont pas été
  extraites. Une nouvelle extraction n'est pas possible dans les délais du projet : les 12 variables
  `pas_*` / `pad_*` restent dans le pipeline mais sont retirées par le préparateur car toujours vides.
  C'est un facteur de risque majeur des complications du diabète qui manque au modèle de M3. Le code
  est prêt : si une extraction ultérieure fournit ces mesures, elles seront calculées sans modification.
- **Données synthétiques** (Synthea) : rythmes de soins très réguliers (prescriptions tous les 371 jours),
  signal probablement faible. Les performances de M3 ne vaudront que pour cette population ; de même,
  l'entrepôt ne contient que des patients consentants.
- **Date de référence unique** (`t0` = 2021-01-01) dans le jeu de M1 : le pipeline gère des dates
  différentes par patient, ce qui sera nécessaire pour `/predict`.

### Reste à faire, avec M5

**Adaptateur pour `/predict`** : au moment de prédire, les données du patient viendront du dossier
clinique (FHIR) et non des CSV de M1. Il faudra construire ses tables au format de `colonnes.py` (une
cohorte d'une ligne, date de référence = jour de la prédiction), puis appeler `construire_features` et le
préparateur sauvegardé. Le format d'entrée de `/predict` est à décider avec M5.

---

## 7. Fichiers produits

```
ms-ia-complications/
├── app/features/
│   ├── colonnes.py            noms des colonnes lues par les calculs
│   ├── catalogue.py           codes LOINC, SNOMED, RxNorm ; bornes et unités
│   ├── source_m1.py           lecture et vérification des CSV de M1
│   ├── fenetre.py             fenêtre d'observation (anti-fuite)
│   ├── demographie.py         âge, sexe
│   ├── analyses.py            statistiques des analyses, visites
│   ├── medicaments.py         classes, renouvellements, observance
│   ├── comorbidites.py        antécédents, ancienneté du diabète
│   ├── pipeline.py            construire_features()
│   ├── valeurs_manquantes.py  PreparateurValeursManquantes
│   ├── cible_simulee.py       cible semi-synthétique (démonstration)
│   └── construire.py          tableau d'entraînement pour M3
├── tests/                     96 tests + générateur de données synthétiques
├── docs/features.md           référence technique
├── docs/rapport-m2.md         ce document
├── requirements.txt, requirements-dev.txt, pytest.ini
```

## 8. Reproduire

```powershell
cd ms-ia-complications
python -m pip install -r requirements-dev.txt
python -m pytest                       # 96 tests
python -m app.features.construire      # dataset/output/features.csv (nécessite les CSV de M1)
```
