import math

import pandas as pd
import pytest

from app.features import catalogue as cat
from app.features import colonnes as col
from app.features.analyses import (colonnes_analyses, features_analyses, features_visites, nettoyer_mesures)
from tests.donnees_synthetiques import generer

REF = pd.Timestamp("2025-01-01")
HBA1C = cat.code(cat.LOINC, "4548-4")
LDL = cat.code(cat.LOINC, "18262-6")


def _cohorte(*ids):
    return pd.DataFrame({col.PERSON_ID: list(ids), col.DATE_REFERENCE: REF})


def _mesures(*lignes):
    """lignes : (patient, code, jours avant la référence, valeur, unité)"""
    return pd.DataFrame([{col.PERSON_ID: p, col.MESURE_CODE: c, col.MESURE_DATE: REF - pd.Timedelta(days=j),
                          col.MESURE_VALEUR: v, col.MESURE_UNITE: u} for p, c, j, v, u in lignes])


def test_statistiques_d_une_analyse():
    # HbA1c : 8.0 il y a 365 jours, puis 7.0 il y a 0.5 an environ : baisse d'environ 2 points par an
    mesures = _mesures((1, HBA1C, 365, 8.0, "%"), (1, HBA1C, 183, 7.0, "%"))
    ligne = features_analyses(mesures, _cohorte(1)).loc[1]
    assert ligne["hba1c_derniere"] == 7.0
    assert ligne["hba1c_moyenne"] == 7.5
    assert (ligne["hba1c_min"], ligne["hba1c_max"]) == (7.0, 8.0)
    assert ligne["hba1c_nb"] == 2
    assert ligne["hba1c_jours_depuis"] == 183
    assert ligne["hba1c_pente_an"] == pytest.approx(-1.0 / ((365 - 183) / 365.25))


def test_aucune_mesure_a_partir_de_la_date_de_reference():
    mesures = _mesures((1, HBA1C, 30, 7.0, "%"), (1, HBA1C, 0, 12.0, "%"), (1, HBA1C, -10, 13.0, "%"))
    ligne = features_analyses(mesures, _cohorte(1)).loc[1]
    assert ligne["hba1c_derniere"] == 7.0 and ligne["hba1c_nb"] == 1


def test_plusieurs_valeurs_le_meme_jour_comptent_pour_une_mesure():
    mesures = _mesures((1, HBA1C, 10, 7.0, "%"), (1, HBA1C, 10, 8.0, "%"))
    ligne = features_analyses(mesures, _cohorte(1)).loc[1]
    assert ligne["hba1c_derniere"] == 7.5 and ligne["hba1c_nb"] == 1
    assert math.isnan(ligne["hba1c_pente_an"])        # une seule date : pas de tendance


def test_nettoyage_valeur_absente_unite_differente_et_aberrante():
    mesures = _mesures(
        (1, HBA1C, 10, None, None),                    # résultat non numérique
        (1, HBA1C, 11, 53.0, "mmol/mol"),              # autre unité : pas de conversion hasardeuse
        (1, HBA1C, 12, 70.0, "%"),                     # hors bornes plausibles (erreur de saisie)
        (1, HBA1C, 13, 6.5, None),                     # unité absente : gardée
        (1, cat.code(cat.LOINC, "99999-9"), 14, 1.0, "x"),   # hors catalogue
    )
    propres = nettoyer_mesures(mesures)
    assert propres[col.MESURE_VALEUR].tolist() == [6.5]


def test_toutes_les_colonnes_existent_meme_sans_mesure():
    resultat = features_analyses(_mesures((1, LDL, 20, 130.0, "mg/dL")), _cohorte(1, 2))
    assert resultat.columns.tolist() == colonnes_analyses()
    assert resultat.index.tolist() == [1, 2]
    assert resultat.loc[2, "ldl_nb"] == 0 and math.isnan(resultat.loc[2, "ldl_derniere"])
    assert resultat.loc[1, "hba1c_nb"] == 0


def test_table_de_mesures_vide():
    vide = _mesures((1, HBA1C, 10, 7.0, "%")).iloc[0:0]
    resultat = features_analyses(vide, _cohorte(1))
    assert resultat.shape == (1, len(colonnes_analyses()))


def test_visites():
    visites = pd.DataFrame({col.PERSON_ID: [1, 1, 1, 1],
                            col.VISITE_DATE: [REF - pd.Timedelta(days=d) for d in (5, 5, 40, -3)]})
    resultat = features_visites(visites, _cohorte(1, 2))
    assert resultat.loc[1].tolist() == [2.0, 5.0]      # 2 jours de visite (le 5e en double), dernière il y a 5 j
    assert resultat.loc[2, "visites_nb"] == 0 and math.isnan(resultat.loc[2, "visites_jours_depuis"])


def test_sur_les_donnees_synthetiques():
    tables = generer(50)
    resultat = features_analyses(tables["mesures"], tables["cohorte"])
    assert len(resultat) == 50
    assert resultat["hba1c_nb"].ge(1).all()             # chaque patient a au moins une HbA1c
    assert resultat["hba1c_max"].lt(12.0).all()          # l'HbA1c à 12 postérieure à la référence est ignorée
