"""
Cible SEMI-SYNTHÉTIQUE : une étiquette « complication » simulée à partir des vraies features des patients.

POURQUOI
    Sur le jeu de M1, la vraie cible n'est pas prévisible : aucune variable, ni dans nos features ni dans
    les CSV bruts, ne sépare les patients avec et sans complication (AUC ≈ 0,5). Le générateur Synthea
    semble déclencher les complications au hasard, indépendamment des analyses. Le modèle (M3) et les
    explications (M4) ne peuvent donc rien démontrer sur cette cible.

CE QUE FAIT CE MODULE
    Il garde les vraies features des 373 patients et tire une nouvelle étiquette selon une formule de risque
    connue et médicalement plausible (diabète mal équilibré, fonction rénale basse, albuminurie, ancienneté
    du diabète, hypertension, âge). Le tirage est aléatoire : la formule fixe une PROBABILITÉ, pas le résultat,
    si bien que même un modèle parfait ne devine pas tout (AUC plafonnée vers 0,8).
    M3 peut alors vérifier que son modèle retrouve un signal connu, et M4 que ses explications désignent
    les bons facteurs.

CE QU'IL NE FAUT JAMAIS FAIRE
    Présenter une performance obtenue sur ``cible_simulee`` comme une performance clinique. Elle mesure
    seulement la capacité de la chaîne à retrouver un signal que nous avons nous-mêmes placé. Le résultat
    sur la vraie ``cible`` doit toujours être présenté à côté.
"""

from __future__ import annotations

from dataclasses import dataclass

import numpy as np
import pandas as pd

CIBLE_SIMULEE = "cible_simulee"
GRAINE = 42


@dataclass(frozen=True)
class Facteur:
    """Un terme de la formule : ``poids`` × (valeur − ``reference``), en log-odds."""
    colonne: str
    poids: float
    reference: float
    unite: str
    raison: str


# Poids exprimés par unité clinique, pour qu'on puisse les lire et les discuter (pas par écart-type).
# La référence est une valeur « normale » : elle ne change pas le classement des patients (l'intercept est
# recalé ensuite), elle rend seulement chaque terme lisible (0 = patient à la valeur de référence).
FACTEURS: tuple[Facteur, ...] = (
    Facteur("hba1c_derniere", 1.2, 7.0, "par % d'HbA1c",
            "équilibre glycémique : premier facteur des complications microvasculaires (UKPDS)"),
    Facteur("dfg_derniere", -0.02, 90.0, "par mL/min de DFG",
            "fonction rénale : plus le débit de filtration est bas, plus le risque rénal est élevé"),
    Facteur("microalbuminurie_derniere", 0.12, 0.0, "par unité d'albuminurie",
            "atteinte rénale débutante, marqueur de souffrance microvasculaire"),
    Facteur("diabete_anciennete_ans", 0.07, 0.0, "par année de diabète",
            "les complications apparaissent avec la durée d'exposition à l'hyperglycémie"),
    Facteur("atcd_hypertension", 0.6, 0.0, "si hypertension",
            "l'hypertension accélère l'atteinte rénale et rétinienne"),
    Facteur("age", 0.025, 50.0, "par année d'âge",
            "le risque augmente avec l'âge"),
)

COLONNES_REQUISES: tuple[str, ...] = tuple(f.colonne for f in FACTEURS)


def score_lineaire(X: pd.DataFrame) -> pd.Series:
    """Somme des termes de la formule, sans intercept. Une valeur manquante est remplacée par la médiane."""
    manquantes = [c for c in COLONNES_REQUISES if c not in X.columns]
    if manquantes:
        raise ValueError(f"Colonnes absentes pour la cible simulée : {', '.join(manquantes)}")
    score = pd.Series(0.0, index=X.index)
    for f in FACTEURS:
        valeurs = X[f.colonne].astype(float)
        mediane = valeurs.median()
        valeurs = valeurs.fillna(f.reference if np.isnan(mediane) else mediane)
        score += f.poids * (valeurs - f.reference)
    return score


def _intercept(score: pd.Series, prevalence: float) -> float:
    """Intercept tel que la probabilité moyenne vaille ``prevalence`` (recherche par dichotomie)."""
    bas, haut = -50.0, 50.0
    for _ in range(100):
        milieu = (bas + haut) / 2
        if _sigmoide(score + milieu).mean() < prevalence:
            bas = milieu
        else:
            haut = milieu
    return (bas + haut) / 2


def _sigmoide(z: pd.Series) -> pd.Series:
    return 1.0 / (1.0 + np.exp(-z))


def probabilite_simulee(X: pd.DataFrame, prevalence: float) -> pd.Series:
    """Probabilité de complication selon la formule, calée pour que sa moyenne vaille ``prevalence``."""
    if not 0.0 < prevalence < 1.0:
        raise ValueError("La prévalence doit être strictement comprise entre 0 et 1.")
    score = score_lineaire(X)
    return _sigmoide(score + _intercept(score, prevalence)).rename("probabilite_simulee")


def simuler_cible(X: pd.DataFrame, prevalence: float, graine: int = GRAINE) -> pd.Series:
    """
    Étiquette 0/1 tirée selon ``probabilite_simulee`` ; même index que ``X``, nom ``cible_simulee``.

    Reproductible : même graine et mêmes patients donnent la même étiquette, quel que soit l'ordre des lignes.
    """
    proba = probabilite_simulee(X, prevalence)
    ordre = proba.sort_index()
    tirage = np.random.default_rng(graine).random(len(ordre))
    cible = pd.Series((tirage < ordre.to_numpy()).astype("int64"), index=ordre.index, name=CIBLE_SIMULEE)
    return cible.reindex(X.index)
