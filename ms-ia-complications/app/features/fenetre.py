"""
Fenêtre d'observation : ne garder que les événements utilisables pour prédire.

Règle anti-fuite : un événement sert aux features seulement s'il a eu lieu STRICTEMENT AVANT la date de
référence du patient (la date à laquelle on prédit). Le jour même est exclu : on ne sait pas si l'analyse
du jour était disponible au moment de la prédiction, et un diagnostic posé ce jour-là peut être la
complication elle-même.

On limite aussi l'historique aux ``jours`` précédant la date de référence : une HbA1c d'il y a dix ans
renseigne peu sur le risque actuel.
"""

from __future__ import annotations

import pandas as pd

from app.features import colonnes as col

FENETRE_JOURS = 730  # 2 ans d'historique par défaut
JOURS_AVANT = "jours_avant"  # colonne ajoutée : nombre de jours entre l'événement et la date de référence


def dans_la_fenetre(evenements: pd.DataFrame, cohorte: pd.DataFrame, colonne_date: str,
                    jours: int | None = FENETRE_JOURS) -> pd.DataFrame:
    """
    Événements des patients de la cohorte, antérieurs à leur date de référence et au plus ``jours`` avant.

    Les lignes identiques (recopiées d'une région à l'autre de l'entrepôt) sont dédoublonnées.

    :param jours: profondeur d'historique ; ``None`` = tout l'historique antérieur
    :return: les colonnes d'origine, plus ``date_reference`` et ``jours_avant`` (entier >= 1)
    """
    references = cohorte[[col.PERSON_ID, col.DATE_REFERENCE]].copy()
    references[col.DATE_REFERENCE] = pd.to_datetime(references[col.DATE_REFERENCE]).dt.normalize()

    table = evenements.drop_duplicates().copy()
    table[colonne_date] = pd.to_datetime(table[colonne_date]).dt.normalize()
    table = table.merge(references, on=col.PERSON_ID, how="inner")

    table[JOURS_AVANT] = (table[col.DATE_REFERENCE] - table[colonne_date]).dt.days
    garder = table[JOURS_AVANT] >= 1
    if jours is not None:
        garder &= table[JOURS_AVANT] <= jours
    return table[garder].reset_index(drop=True)
