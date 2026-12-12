"""
Pipeline de features : assemble tous les calculs en un tableau « une ligne par patient ».

    construire_features(tables)  →  DataFrame (index person_id, une colonne par feature, valeurs brutes)

Le même appel sert à l'entraînement (M3, tables lues depuis les CSV de M1) et à la prédiction (M5, tables
construites à partir du dossier du patient) : c'est ce qui garantit que le modèle reçoit en production
exactement les features qu'il a vues à l'entraînement.

Les valeurs manquantes ne sont PAS traitées ici : elles le sont par ``PreparateurValeursManquantes``
(``valeurs_manquantes.py``), qui apprend ses valeurs de remplacement sur les patients d'entraînement seulement.
"""

from __future__ import annotations

import pandas as pd

from app.features import colonnes as col
from app.features.analyses import features_analyses, features_visites
from app.features.comorbidites import features_comorbidites
from app.features.demographie import features_demographiques
from app.features.fenetre import FENETRE_JOURS
from app.features.medicaments import features_medicaments

TABLES_OBLIGATOIRES = ("cohorte", "personnes", "mesures", "diagnostics", "medicaments")


def construire_features(tables: dict[str, pd.DataFrame], date_extraction: pd.Timestamp | None = None,
                        jours: int | None = FENETRE_JOURS) -> pd.DataFrame:
    """
    :param tables: tables au format de ``colonnes.py`` ; ``visites`` est facultative (absente du jeu de M1)
    :param date_extraction: date de lecture de l'entrepôt (sert seulement si l'âge vient de ``tranche_age``)
    :param jours: profondeur d'historique des analyses et des médicaments (les antécédents utilisent tout)
    :return: une ligne par patient de la cohorte, dans son ordre ; colonnes dans un ordre stable
    """
    manquantes = [t for t in TABLES_OBLIGATOIRES if t not in tables]
    if manquantes:
        raise ValueError(f"Tables manquantes : {', '.join(manquantes)}")
    cohorte = tables["cohorte"]
    if cohorte[col.PERSON_ID].duplicated().any():
        raise ValueError("cohorte : un patient apparaît plusieurs fois (une seule date de référence par patient)")

    blocs = [
        features_demographiques(tables["personnes"], cohorte, date_extraction),
        features_analyses(tables["mesures"], cohorte, jours),
        features_medicaments(tables["medicaments"], cohorte, jours),
        features_comorbidites(tables["diagnostics"], cohorte),
    ]
    if "visites" in tables:
        blocs.append(features_visites(tables["visites"], cohorte, jours))
    return pd.concat(blocs, axis=1).astype("float64")
