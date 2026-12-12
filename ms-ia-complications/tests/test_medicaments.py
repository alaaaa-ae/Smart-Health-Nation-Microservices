import math

import pandas as pd
import pytest

from app.features import catalogue as cat
from app.features import colonnes as col
from app.features.medicaments import colonnes_medicaments, features_medicaments
from tests.donnees_synthetiques import generer

REF = pd.Timestamp("2025-01-01")
METFORMINE = cat.code(cat.RXNORM, "860975")
LIRAGLUTIDE = cat.code(cat.RXNORM, "897122")
LOSARTAN_HCTZ = cat.code(cat.RXNORM, "979471")
INCONNU = cat.code(cat.RXNORM, "1")


def _cohorte(*ids):
    return pd.DataFrame({col.PERSON_ID: list(ids), col.DATE_REFERENCE: REF})


def _medicaments(*lignes):
    """lignes : (patient, code, jours avant la référence, type ou None, durée ou None)"""
    return pd.DataFrame([{col.PERSON_ID: p, col.MEDICAMENT_CODE: c, col.MEDICAMENT_TYPE: t,
                          col.MEDICAMENT_DEBUT: REF - pd.Timedelta(days=j), col.MEDICAMENT_FIN: pd.NaT,
                          col.MEDICAMENT_DUREE: d, col.MEDICAMENT_QUANTITE: None}
                         for p, c, j, t, d in lignes])


def test_classes_actives_et_nombre_de_prescriptions():
    meds = _medicaments((1, METFORMINE, 30, None, None), (1, METFORMINE, 400, None, None),
                        (1, LIRAGLUTIDE, 500, None, None), (1, INCONNU, 20, None, None))
    ligne = features_medicaments(meds, _cohorte(1)).loc[1]
    assert ligne["med_metformine_actif"] == 1 and ligne["med_metformine_nb"] == 2
    assert ligne["med_agoniste_glp1_actif"] == 0 and ligne["med_agoniste_glp1_nb"] == 1   # > 400 j : plus actif
    assert ligne["antidiabetiques_nb_classes_actives"] == 1
    assert ligne["med_nb_codes_actifs"] == 2                       # metformine + médicament hors catalogue


def test_un_renouvellement_annuel_reste_actif():
    # Renouvellement tous les 371 jours (rythme du jeu de M1) : toujours traité
    ligne = features_medicaments(_medicaments((1, METFORMINE, 371, None, None)), _cohorte(1)).loc[1]
    assert ligne["med_metformine_actif"] == 1
    assert ligne["antidiabetiques_renouvellements_an"] == 0          # mais aucun dans les 365 derniers jours


def test_une_association_compte_dans_ses_deux_classes():
    ligne = features_medicaments(_medicaments((1, LOSARTAN_HCTZ, 10, None, None)), _cohorte(1)).loc[1]
    assert ligne["med_ara2_actif"] == 1 and ligne["med_diuretique_thiazidique_actif"] == 1
    assert ligne["med_nb_classes_actives"] == 2


def test_renouvellements_et_rupture_de_traitement():
    meds = _medicaments((1, METFORMINE, 300, None, None), (1, METFORMINE, 200, None, None),
                        (1, METFORMINE, 10, None, None))
    ligne = features_medicaments(meds, _cohorte(1)).loc[1]
    assert ligne["antidiabetiques_jours_depuis"] == 10
    assert ligne["antidiabetiques_renouvellements_an"] == 3
    assert ligne["antidiabetiques_ecart_max_jours"] == 190         # de J-200 à J-10


def test_seules_les_prescriptions_comptent_quand_le_type_est_connu():
    meds = _medicaments((1, METFORMINE, 100, cat.PRESCRIT, 90), (1, METFORMINE, 98, cat.DELIVRE, 30))
    ligne = features_medicaments(meds, _cohorte(1)).loc[1]
    assert ligne["med_metformine_nb"] == 1                          # la délivrance ne double pas le compte


def test_observance_pdc_sur_les_delivrances():
    # Délivrances de 30 jours à J-120 et J-60 : 60 jours couverts sur 120 depuis la première délivrance
    meds = _medicaments((1, METFORMINE, 120, cat.DELIVRE, 30), (1, METFORMINE, 60, cat.DELIVRE, 30),
                        (1, METFORMINE, 121, cat.PRESCRIT, 90))
    assert features_medicaments(meds, _cohorte(1)).loc[1, "antidiabetiques_pdc"] == pytest.approx(0.5)


def test_observance_chevauchements_comptes_une_fois():
    meds = _medicaments((1, METFORMINE, 100, cat.DELIVRE, 60), (1, METFORMINE, 80, cat.DELIVRE, 60))
    # Jours couverts : de J-100 à J-21 = 80 jours sur 100
    assert features_medicaments(meds, _cohorte(1)).loc[1, "antidiabetiques_pdc"] == pytest.approx(0.8)


def test_sans_delivrance_ni_duree_l_observance_reste_vide():
    # Cas du jeu de M1 : ni type ni durée
    ligne = features_medicaments(_medicaments((1, METFORMINE, 30, None, None)), _cohorte(1)).loc[1]
    assert math.isnan(ligne["antidiabetiques_pdc"])


def test_patient_sans_medicament_et_futur_ignore():
    meds = _medicaments((1, METFORMINE, 0, None, None), (1, METFORMINE, -30, None, None))
    resultat = features_medicaments(meds, _cohorte(1, 2))
    assert resultat.columns.tolist() == colonnes_medicaments()
    for pid in (1, 2):
        assert resultat.loc[pid, "med_metformine_nb"] == 0
        assert math.isnan(resultat.loc[pid, "antidiabetiques_jours_depuis"])


def test_sur_les_donnees_synthetiques():
    tables = generer(50)
    resultat = features_medicaments(tables["medicaments"], tables["cohorte"])
    assert resultat["med_metformine_actif"].eq(1).all()
    # Observance calculée seulement pour les patients ayant une délivrance (environ 70 %), entre 0 et 1
    meds = tables["medicaments"]
    avec_delivrance = set(meds.loc[meds[col.MEDICAMENT_TYPE] == cat.DELIVRE, col.PERSON_ID])
    pdc = resultat["antidiabetiques_pdc"]
    assert set(pdc.dropna().index) == avec_delivrance
    assert pdc.dropna().between(0, 1).all()
