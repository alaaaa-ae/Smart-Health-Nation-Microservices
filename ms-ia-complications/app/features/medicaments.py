"""
Features des médicaments : traitements en cours, intensité du traitement du diabète, régularité des
renouvellements et observance. Une ligne par patient de la cohorte.

Par classe thérapeutique du catalogue (metformine, insuline, IEC, statine…) :

    med_<classe>_actif    1 si prescrite dans les 400 jours avant la date de référence, sinon 0
    med_<classe>_nb       nombre de jours de prescription dans la fenêtre d'observation

Indicateurs globaux :

    med_nb_classes_actives               nombre de classes actives (charge thérapeutique)
    med_nb_codes_actifs                  nombre de médicaments différents prescrits sur 400 jours
    antidiabetiques_nb_classes_actives   intensité du traitement du diabète (1 = metformine seule…)
    antidiabetiques_jours_depuis         délai depuis la dernière prescription d'antidiabétique
    antidiabetiques_renouvellements_an   jours de prescription d'antidiabétique sur 365 jours
    antidiabetiques_ecart_max_jours      plus long intervalle entre deux prescriptions dans la fenêtre,
                                         y compris jusqu'à la date de référence (rupture de traitement)
    antidiabetiques_pdc                  observance : proportion de jours couverts par les délivrances

Prescription ou délivrance : l'entrepôt donne deux lignes pour un médicament prescrit (32838) puis délivré
(32825). Les indicateurs de prescription n'utilisent que les prescriptions ; si le type est inconnu (jeu de
M1, qui ne l'exporte pas), toutes les lignes comptent comme des prescriptions.

Observance (PDC, « proportion of days covered ») : sur les 365 jours avant la date de référence, part des
jours couverts par au moins une délivrance d'antidiabétique (début + durée ``days_supply``), comptée depuis
la première délivrance de la période. Elle demande des délivrances AVEC leur durée : sans elles (jeu de M1),
elle reste vide plutôt que d'être inventée ; les indicateurs de renouvellement servent alors d'approximation.
"""

from __future__ import annotations

import numpy as np
import pandas as pd

from app.features import catalogue as cat
from app.features import colonnes as col
from app.features.fenetre import FENETRE_JOURS, JOURS_AVANT, dans_la_fenetre

# Traitement « actif » : prescrit dans l'année, plus une marge d'un mois. Les renouvellements sont annuels
# (tous les 371 jours dans le jeu de M1) : une limite de 365 jours ferait passer des patients traités pour
# non traités.
JOURS_ACTIF = 400
JOURS_AN = 365
_CLASSE = "_classe"

COLONNES_GLOBALES = (
    "med_nb_classes_actives",
    "med_nb_codes_actifs",
    "antidiabetiques_nb_classes_actives",
    "antidiabetiques_jours_depuis",
    "antidiabetiques_renouvellements_an",
    "antidiabetiques_ecart_max_jours",
    "antidiabetiques_pdc",
)


def colonnes_medicaments() -> list[str]:
    par_classe = [f"med_{c}_{s}" for c in cat.CLASSES_MEDICAMENTS for s in ("actif", "nb")]
    return par_classe + list(COLONNES_GLOBALES)


def features_medicaments(medicaments: pd.DataFrame, cohorte: pd.DataFrame, jours: int | None = FENETRE_JOURS
                         ) -> pd.DataFrame:
    """:return: index ``person_id`` (patients de la cohorte, dans son ordre), colonnes ``colonnes_medicaments()``"""
    index = pd.Index(cohorte[col.PERSON_ID], name=col.PERSON_ID)
    resultat = pd.DataFrame(index=index, columns=colonnes_medicaments(), dtype="float64")

    type_ = pd.to_numeric(medicaments[col.MEDICAMENT_TYPE], errors="coerce")
    prescriptions = dans_la_fenetre(medicaments[type_.ne(cat.DELIVRE) | type_.isna()], cohorte,
                                    col.MEDICAMENT_DEBUT, jours)
    prescriptions = prescriptions.drop_duplicates([col.PERSON_ID, col.MEDICAMENT_CODE, JOURS_AVANT])

    # Une ligne par (prescription, classe) : une association compte dans chacune de ses classes
    prescriptions[_CLASSE] = prescriptions[col.MEDICAMENT_CODE].map(
        lambda c: sorted(cat.CLASSES_PAR_CODE.get(c, ())))
    par_classe = prescriptions.explode(_CLASSE).dropna(subset=[_CLASSE])
    jours_classe = par_classe.drop_duplicates([col.PERSON_ID, _CLASSE, JOURS_AVANT])
    recentes = jours_classe[jours_classe[JOURS_AVANT] <= JOURS_ACTIF]

    nb = jours_classe.groupby([col.PERSON_ID, _CLASSE]).size().unstack(_CLASSE)
    actif = recentes.groupby([col.PERSON_ID, _CLASSE]).size().unstack(_CLASSE).gt(0)
    for classe in cat.CLASSES_MEDICAMENTS:
        resultat[f"med_{classe}_nb"] = _colonne(nb, classe, index)
        resultat[f"med_{classe}_actif"] = _colonne(actif, classe, index).astype("float64")

    actives = [f"med_{c}_actif" for c in cat.CLASSES_MEDICAMENTS]
    resultat["med_nb_classes_actives"] = resultat[actives].sum(axis=1)
    resultat["antidiabetiques_nb_classes_actives"] = resultat[[f"med_{c}_actif" for c in cat.ANTIDIABETIQUES]
                                                              ].sum(axis=1)
    codes_recents = prescriptions[prescriptions[JOURS_AVANT] <= JOURS_ACTIF]
    resultat["med_nb_codes_actifs"] = (codes_recents.groupby(col.PERSON_ID)[col.MEDICAMENT_CODE].nunique()
                                       .reindex(index).fillna(0).astype("float64"))

    _renouvellements(resultat, jours_classe[jours_classe[_CLASSE].isin(cat.ANTIDIABETIQUES)], index, jours)
    resultat["antidiabetiques_pdc"] = _pdc(medicaments, cohorte, index)
    return resultat[colonnes_medicaments()]


def _colonne(large: pd.DataFrame, classe: str, index: pd.Index) -> pd.Series:
    if classe not in large.columns:
        return pd.Series(0.0, index=index)
    return large[classe].reindex(index).fillna(0).astype("float64")


def _renouvellements(resultat: pd.DataFrame, antidiabetiques: pd.DataFrame, index: pd.Index,
                     jours: int | None) -> None:
    """Jours de prescription d'antidiabétique : délai, rythme annuel, plus long intervalle sans prescription."""
    dates = antidiabetiques.drop_duplicates([col.PERSON_ID, JOURS_AVANT])
    groupes = dates.groupby(col.PERSON_ID)[JOURS_AVANT]
    resultat["antidiabetiques_jours_depuis"] = groupes.min().reindex(index).astype("float64")
    resultat["antidiabetiques_renouvellements_an"] = (
        dates[dates[JOURS_AVANT] <= JOURS_AN].groupby(col.PERSON_ID).size()
        .reindex(index).fillna(0).astype("float64"))

    def ecart_max(jours_avant: pd.Series) -> float:
        # Intervalles entre prescriptions successives, puis de la dernière jusqu'à la date de référence
        points = np.sort(jours_avant.to_numpy())[::-1]           # du plus ancien au plus récent
        ecarts = np.append(-np.diff(points), points[-1])
        return float(ecarts.max())

    resultat["antidiabetiques_ecart_max_jours"] = (groupes.apply(ecart_max) if not dates.empty
                                                   else pd.Series(dtype="float64")).reindex(index)


def _pdc(medicaments: pd.DataFrame, cohorte: pd.DataFrame, index: pd.Index) -> pd.Series:
    """Proportion de jours couverts par les délivrances d'antidiabétiques sur les 365 jours avant la référence."""
    type_ = pd.to_numeric(medicaments[col.MEDICAMENT_TYPE], errors="coerce")
    duree = pd.to_numeric(medicaments[col.MEDICAMENT_DUREE], errors="coerce")
    est_antidiabetique = medicaments[col.MEDICAMENT_CODE].map(
        lambda c: bool(cat.CLASSES_PAR_CODE.get(c, frozenset()) & cat.ANTIDIABETIQUES)).astype(bool)
    delivrances = medicaments[type_.eq(cat.DELIVRE) & duree.gt(0) & est_antidiabetique]
    delivrances = dans_la_fenetre(delivrances, cohorte, col.MEDICAMENT_DEBUT, JOURS_AN)
    if delivrances.empty:
        return pd.Series(np.nan, index=index)

    def proportion(lignes: pd.DataFrame) -> float:
        debut_periode = int(lignes[JOURS_AVANT].max())          # première délivrance de la période
        couverts = np.zeros(debut_periode, dtype=bool)          # case i = jour (debut_periode - i) avant la réf.
        for jours_avant, jours_couverts in zip(lignes[JOURS_AVANT], lignes[col.MEDICAMENT_DUREE]):
            debut = debut_periode - int(jours_avant)
            couverts[debut:debut + int(jours_couverts)] = True
        return float(couverts.mean())

    return delivrances.groupby(col.PERSON_ID)[[JOURS_AVANT, col.MEDICAMENT_DUREE]].apply(proportion).reindex(index)
