"""
Features démographiques : âge et sexe, une ligne par patient de la cohorte.

Âge : l'entrepôt ne fournit pas la date de naissance dans recherche_vues, seulement ``tranche_age``
(« 40-44 », …, « 85+ »). Cette tranche est CALCULÉE LE JOUR DE LA REQUÊTE (message de l'équipe
Entrepôt OMOP), pas à la date de référence. Pour un patient dont la date de référence est en 2022 et
des données extraites en 2026, la tranche donne son âge de 2026 : il faut retirer les années écoulées.

    age ≈ milieu de la tranche − (année d'extraction − année de la date de référence)

Si ``year_of_birth`` est disponible (accès IA aux schémas régionaux), on l'utilise : c'est exact à un an près.
"""

from __future__ import annotations

import re

import numpy as np
import pandas as pd

from app.features import catalogue as cat
from app.features import colonnes as col

COLONNES = ("age", "sexe_homme")

_TRANCHE = re.compile(r"^\s*(\d+)\s*-\s*(\d+)\s*$")
_TRANCHE_OUVERTE = re.compile(r"^\s*(\d+)\s*\+\s*$")


def milieu_tranche(tranche) -> float:
    """« 40-44 » → 42.0 ; « 85+ » → 87.0 (milieu d'une tranche de 5 ans) ; illisible → NaN."""
    if not isinstance(tranche, str):
        return np.nan
    if m := _TRANCHE.match(tranche):
        return (int(m.group(1)) + int(m.group(2))) / 2
    if m := _TRANCHE_OUVERTE.match(tranche):
        return int(m.group(1)) + 2.0
    return np.nan


def features_demographiques(personnes: pd.DataFrame, cohorte: pd.DataFrame,
                            date_extraction: pd.Timestamp | None = None) -> pd.DataFrame:
    """
    :param date_extraction: jour où M1 a lu l'entrepôt (sert à recaler ``tranche_age``) ; défaut : aujourd'hui
    :return: index ``person_id`` (patients de la cohorte, dans son ordre), colonnes ``age`` et ``sexe_homme``
             (1 homme, 0 femme, NaN inconnu)
    """
    annee_extraction = pd.Timestamp(date_extraction or pd.Timestamp.today()).year

    # Un patient suivi dans plusieurs régions a une ligne par région : on en garde une.
    infos = personnes.drop_duplicates(col.PERSON_ID, keep="first")
    table = cohorte[[col.PERSON_ID, col.DATE_REFERENCE]].merge(infos, on=col.PERSON_ID, how="left")
    annee_reference = pd.to_datetime(table[col.DATE_REFERENCE]).dt.year

    age = table[col.TRANCHE_AGE].map(milieu_tranche) - (annee_extraction - annee_reference)
    if col.ANNEE_NAISSANCE in table.columns:
        exact = annee_reference - pd.to_numeric(table[col.ANNEE_NAISSANCE], errors="coerce")
        age = exact.where(exact.notna(), age)

    sexe = pd.to_numeric(table[col.SEXE], errors="coerce")
    sexe_homme = np.select([sexe == cat.HOMME, sexe == cat.FEMME], [1.0, 0.0], default=np.nan)

    resultat = pd.DataFrame({"age": age.astype("float64").clip(lower=0).to_numpy(), "sexe_homme": sexe_homme},
                            index=pd.Index(table[col.PERSON_ID], name=col.PERSON_ID))
    return resultat
