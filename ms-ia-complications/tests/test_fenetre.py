import pandas as pd

from app.features import colonnes as col
from app.features.fenetre import JOURS_AVANT, dans_la_fenetre

REF = pd.Timestamp("2025-01-01")


def _cohorte(*ids):
    return pd.DataFrame({col.PERSON_ID: list(ids), col.DATE_REFERENCE: REF})


def _visites(*lignes):
    return pd.DataFrame([{col.PERSON_ID: p, col.VISITE_DATE: pd.Timestamp(d)} for p, d in lignes])


def test_seuls_les_evenements_strictement_anterieurs_sont_gardes():
    visites = _visites((1, "2024-12-31"), (1, "2025-01-01"), (1, "2025-03-01"))
    garde = dans_la_fenetre(visites, _cohorte(1), col.VISITE_DATE)
    # Le jour de la date de référence et après : exclus (fuite d'information)
    assert garde[col.VISITE_DATE].tolist() == [pd.Timestamp("2024-12-31")]
    assert garde[JOURS_AVANT].tolist() == [1]


def test_la_profondeur_d_historique_est_limitee():
    visites = _visites((1, "2024-12-01"), (1, "2022-01-01"))
    assert len(dans_la_fenetre(visites, _cohorte(1), col.VISITE_DATE, jours=365)) == 1
    assert len(dans_la_fenetre(visites, _cohorte(1), col.VISITE_DATE, jours=None)) == 2


def test_chaque_patient_a_sa_propre_date_de_reference():
    cohorte = pd.DataFrame({col.PERSON_ID: [1, 2],
                            col.DATE_REFERENCE: [pd.Timestamp("2024-06-01"), pd.Timestamp("2025-06-01")]})
    visites = _visites((1, "2025-01-01"), (2, "2025-01-01"))
    assert dans_la_fenetre(visites, cohorte, col.VISITE_DATE)[col.PERSON_ID].tolist() == [2]


def test_hors_cohorte_et_doublons_entre_regions_ecartes():
    visites = _visites((1, "2024-12-01"), (1, "2024-12-01"), (9, "2024-12-01"))
    garde = dans_la_fenetre(visites, _cohorte(1), col.VISITE_DATE)
    assert garde[col.PERSON_ID].tolist() == [1]
