"""
Features des analyses biologiques, des constantes et des visites : une ligne par patient de la cohorte.

Pour chaque analyse du catalogue (HbA1c, créatinine, DFG, LDL, PAS…), dans la fenêtre d'observation :

    <nom>_derniere          dernière valeur connue avant la date de référence
    <nom>_moyenne           moyenne
    <nom>_min, <nom>_max    extrêmes
    <nom>_pente_an          tendance : variation par an (régression linéaire ; il faut 2 jours de mesure)
    <nom>_nb                nombre de jours de mesure (0 si jamais mesurée)
    <nom>_jours_depuis      jours entre la dernière mesure et la date de référence

Nettoyage avant calcul :
- seules les analyses du catalogue sont gardées (par code LOINC « système|code ») ;
- valeur non numérique (NULL) : écartée ;
- unité renseignée mais différente de l'unité attendue : écartée (pas de conversion hasardeuse) ;
- valeur hors des bornes plausibles du catalogue : écartée (erreur de saisie) ;
- plusieurs valeurs le même jour : leur moyenne (un jour = une mesure).

Toutes les colonnes existent pour toutes les analyses, même jamais mesurées (NaN, et 0 pour ``_nb``) :
le modèle reçoit toujours le même tableau, quelles que soient les données.
"""

from __future__ import annotations

import numpy as np
import pandas as pd

from app.features import catalogue as cat
from app.features import colonnes as col
from app.features.fenetre import FENETRE_JOURS, JOURS_AVANT, dans_la_fenetre

STATISTIQUES = ("derniere", "moyenne", "min", "max", "pente_an", "nb", "jours_depuis")
COLONNES_VISITES = ("visites_nb", "visites_jours_depuis")

_ANALYSE = "_analyse"


def colonnes_analyses() -> list[str]:
    """Noms des features d'analyses, dans un ordre stable."""
    return [f"{a.nom}_{s}" for a in cat.ANALYSES for s in STATISTIQUES]


def nettoyer_mesures(mesures: pd.DataFrame) -> pd.DataFrame:
    """Mesures du catalogue, numériques, dans la bonne unité et plausibles ; colonne ``_analyse`` ajoutée."""
    table = mesures.copy()
    table[_ANALYSE] = table[col.MESURE_CODE].map(lambda c: getattr(cat.ANALYSE_PAR_CODE.get(c), "nom", None))
    table[col.MESURE_VALEUR] = pd.to_numeric(table[col.MESURE_VALEUR], errors="coerce")
    table = table[table[_ANALYSE].notna() & table[col.MESURE_VALEUR].notna()]

    analyses = {a.nom: a for a in cat.ANALYSES}
    minimum = table[_ANALYSE].map(lambda n: analyses[n].minimum)
    maximum = table[_ANALYSE].map(lambda n: analyses[n].maximum)
    unite = table[col.MESURE_UNITE].astype("string").str.strip()
    acceptee = [pd.isna(u) or u in analyses[n].unites_acceptees for n, u in zip(table[_ANALYSE], unite)]
    bonne_unite = pd.Series(acceptee, index=table.index, dtype=bool)
    plausible = table[col.MESURE_VALEUR].between(minimum, maximum)
    return table[bonne_unite & plausible]


def features_analyses(mesures: pd.DataFrame, cohorte: pd.DataFrame, jours: int | None = FENETRE_JOURS
                      ) -> pd.DataFrame:
    """:return: index ``person_id`` (patients de la cohorte, dans son ordre), colonnes ``colonnes_analyses()``"""
    index = pd.Index(cohorte[col.PERSON_ID], name=col.PERSON_ID)
    table = dans_la_fenetre(nettoyer_mesures(mesures), cohorte, col.MESURE_DATE, jours)

    # Un jour = une mesure (moyenne des valeurs du même jour)
    journalier = (table.groupby([col.PERSON_ID, _ANALYSE, JOURS_AVANT], as_index=False)[col.MESURE_VALEUR]
                  .mean())
    groupes = journalier.sort_values(JOURS_AVANT).groupby([col.PERSON_ID, _ANALYSE])

    stats = pd.DataFrame({
        "derniere": groupes[col.MESURE_VALEUR].first(),       # trié du plus récent au plus ancien
        "moyenne": groupes[col.MESURE_VALEUR].mean(),
        "min": groupes[col.MESURE_VALEUR].min(),
        "max": groupes[col.MESURE_VALEUR].max(),
        "pente_an": _pente_par_an(journalier),
        "nb": groupes[col.MESURE_VALEUR].size().astype("float64"),
        "jours_depuis": groupes[JOURS_AVANT].min().astype("float64"),
    })

    large = stats.unstack(_ANALYSE)                           # colonnes (statistique, analyse)
    large.columns = [f"{analyse}_{stat}" for stat, analyse in large.columns]
    resultat = large.reindex(index=index, columns=colonnes_analyses())
    nb = [c for c in resultat.columns if c.endswith("_nb")]
    resultat[nb] = resultat[nb].fillna(0.0)
    return resultat


def features_visites(visites: pd.DataFrame, cohorte: pd.DataFrame, jours: int | None = FENETRE_JOURS
                     ) -> pd.DataFrame:
    """Nombre de jours de consultation dans la fenêtre et délai depuis la dernière (suivi médical)."""
    index = pd.Index(cohorte[col.PERSON_ID], name=col.PERSON_ID)
    table = dans_la_fenetre(visites, cohorte, col.VISITE_DATE, jours)
    groupes = table.drop_duplicates([col.PERSON_ID, JOURS_AVANT]).groupby(col.PERSON_ID)[JOURS_AVANT]
    resultat = pd.DataFrame({"visites_nb": groupes.size().astype("float64"),
                             "visites_jours_depuis": groupes.min().astype("float64")}).reindex(index)
    resultat["visites_nb"] = resultat["visites_nb"].fillna(0.0)
    return resultat


def _pente_par_an(journalier: pd.DataFrame) -> pd.Series:
    """Pente de la droite des moindres carrés valeur = a × temps + b, en unité par an, par (patient, analyse)."""
    t = -journalier[JOURS_AVANT].astype("float64") / 365.25   # temps en années (0 = date de référence)
    y = journalier[col.MESURE_VALEUR]
    cles = [journalier[col.PERSON_ID], journalier[_ANALYSE]]
    sommes = pd.DataFrame({"n": 1.0, "t": t, "y": y, "tt": t * t, "ty": t * y}).groupby(cles).sum()
    denominateur = sommes["n"] * sommes["tt"] - sommes["t"] ** 2
    pente = (sommes["n"] * sommes["ty"] - sommes["t"] * sommes["y"]) / denominateur
    return pente.where(denominateur > 1e-12, np.nan).rename_axis([col.PERSON_ID, _ANALYSE])
