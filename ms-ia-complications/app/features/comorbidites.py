"""
Features des diagnostics : antécédents et ancienneté du diabète. Une ligne par patient de la cohorte.

    atcd_<comorbidite>        1 si le diagnostic a été posé avant la date de référence, sinon 0
    nb_comorbidites           nombre d'antécédents du catalogue (hors diabète de type 2)
    diabete_anciennete_ans    années entre le premier diagnostic de diabète de type 2 et la date de référence

Les antécédents utilisent TOUT l'historique antérieur à la date de référence (pas seulement la fenêtre de
2 ans) : une hypertension diagnostiquée il y a dix ans reste un antécédent.

Les codes de complication (variable cible) et les atteintes trop proches (``CODES_EXCLUS_DES_FEATURES``)
ne sont jamais lus ici : ils ne figurent dans aucune liste de comorbidités (vérifié par un test).
"""

from __future__ import annotations

import pandas as pd

from app.features import catalogue as cat
from app.features import colonnes as col
from app.features.fenetre import JOURS_AVANT, dans_la_fenetre

_COMORBIDITE = "_comorbidite"


def colonnes_comorbidites() -> list[str]:
    return [f"atcd_{nom}" for nom in cat.COMORBIDITES] + ["nb_comorbidites", "diabete_anciennete_ans"]


def features_comorbidites(diagnostics: pd.DataFrame, cohorte: pd.DataFrame) -> pd.DataFrame:
    """:return: index ``person_id`` (patients de la cohorte, dans son ordre), colonnes ``colonnes_comorbidites()``"""
    index = pd.Index(cohorte[col.PERSON_ID], name=col.PERSON_ID)
    nom_par_code = {c: nom for nom, codes in cat.COMORBIDITES.items() for c in codes}

    table = dans_la_fenetre(diagnostics, cohorte, col.DIAGNOSTIC_DATE, jours=None)
    table[_COMORBIDITE] = table[col.DIAGNOSTIC_CODE].map(nom_par_code)
    presents = table.dropna(subset=[_COMORBIDITE])
    large = presents.groupby([col.PERSON_ID, _COMORBIDITE]).size().unstack(_COMORBIDITE)

    resultat = pd.DataFrame(index=index)
    for nom in cat.COMORBIDITES:
        valeurs = large[nom] if nom in large.columns else pd.Series(dtype="float64")
        resultat[f"atcd_{nom}"] = valeurs.reindex(index).notna().astype("float64")

    autres = [f"atcd_{nom}" for nom in cat.COMORBIDITES if nom != "diabete_type2"]
    resultat["nb_comorbidites"] = resultat[autres].sum(axis=1)

    diabete = presents[presents[_COMORBIDITE] == "diabete_type2"]
    resultat["diabete_anciennete_ans"] = (diabete.groupby(col.PERSON_ID)[JOURS_AVANT].max() / 365.25
                                          ).reindex(index).astype("float64")
    return resultat[colonnes_comorbidites()]
