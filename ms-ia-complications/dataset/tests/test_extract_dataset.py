# -*- coding: utf-8 -*-
"""Tests des règles métier pures : cible, anti-fuite, nettoyage."""

from datetime import datetime, timezone

import extract_dataset as ex

T0 = datetime(2021, 1, 1, tzinfo=timezone.utc)
HORIZON = datetime(2026, 1, 1, tzinfo=timezone.utc)
DIAG = datetime(2019, 5, 1, tzinfo=timezone.utc)


def _d(annee, mois=1, jour=1):
    return datetime(annee, mois, jour, tzinfo=timezone.utc)


# --------------------------------------------------------------------------
# Règles de cible
# --------------------------------------------------------------------------
def test_cible_1_complication_dans_fenetre():
    complication = _d(2023, 6, 1)
    assert ex.classer_cible(DIAG, complication, False, T0, HORIZON) == "cible_1"


def test_exclu_avant_complication_avant_ou_egale_t0():
    assert ex.classer_cible(DIAG, _d(2020, 12, 31), True, T0, HORIZON) == "exclu_avant"
    assert ex.classer_cible(DIAG, T0, True, T0, HORIZON) == "exclu_avant"


def test_cible_0_aucune_complication_et_visite_2026():
    assert ex.classer_cible(DIAG, None, True, T0, HORIZON) == "cible_0"


def test_cible_0_complication_a_l_horizon_exactement():
    # Complication non strictement avant l'horizon -> cible_0 si visite.
    assert ex.classer_cible(DIAG, HORIZON, True, T0, HORIZON) == "cible_0"


def test_exclu_suivi_sans_visite_2026():
    assert ex.classer_cible(DIAG, None, False, T0, HORIZON) == "exclu_suivi"
    assert ex.classer_cible(DIAG, _d(2027, 3, 1), False, T0, HORIZON) == "exclu_suivi"


def test_cible_1_prime_sur_visite_2026():
    # Complication dans la fenêtre -> cible_1, même si visite après l'horizon.
    assert ex.classer_cible(DIAG, _d(2022, 1, 1), True, T0, HORIZON) == "cible_1"


# --------------------------------------------------------------------------
# Anti-fuite
# --------------------------------------------------------------------------
def test_est_strictement_avant():
    assert ex.est_strictement_avant(_d(2020, 12, 31), T0) is True
    assert ex.est_strictement_avant(T0, T0) is False          # égalité exclue
    assert ex.est_strictement_avant(_d(2021, 1, 2), T0) is False
    assert ex.est_strictement_avant(None, T0) is False


def test_vider_date_fin():
    assert ex.vider_date_fin(_d(2020, 6, 1), T0) == (_d(2020, 6, 1), False)
    fin, videe = ex.vider_date_fin(T0, T0)
    assert fin is None and videe is True                      # >= T0 -> vidée
    fin, videe = ex.vider_date_fin(_d(2021, 5, 1), T0)
    assert fin is None and videe is True
    assert ex.vider_date_fin(None, T0) == (None, False)


# --------------------------------------------------------------------------
# Nettoyage : doublons, bornes, unités
# --------------------------------------------------------------------------
def test_dedupliquer():
    lignes = [(1, "a"), (1, "a"), (2, "b"), (1, "a")]
    resultat, nb = ex.dedupliquer(lignes)
    assert resultat == [(1, "a"), (2, "b")]
    assert nb == 2


def test_valeur_hors_bornes():
    hba1c = "http://loinc.org|4548-4"
    assert ex.valeur_hors_bornes(hba1c, 7.0) is False
    assert ex.valeur_hors_bornes(hba1c, 999.0) is True     # au-dessus de la borne
    assert ex.valeur_hors_bornes(hba1c, -1.0) is True      # négatif hors bornes HbA1c
    assert ex.valeur_hors_bornes(hba1c, None) is False     # pas d'imputation
    # Code inconnu (ex. T-score, négatif valide) : pas de borne -> non signalé.
    assert ex.valeur_hors_bornes("http://loinc.org|38265-5", -2.5) is False


def test_unite_inattendue():
    hba1c = "http://loinc.org|4548-4"
    assert ex.unite_inattendue(hba1c, "%") is False
    assert ex.unite_inattendue(hba1c, "mg/dL") is True
    # Code inconnu : non signalé.
    assert ex.unite_inattendue("http://loinc.org|0000-0", "x") is False


# --------------------------------------------------------------------------
# Cohérence des constantes métier
# --------------------------------------------------------------------------
def test_codes_prefixes_snomed():
    assert ex.CODE_DIABETE == "http://snomed.info/sct|44054006"
    assert all(code.startswith("http://snomed.info/sct|") for code in ex.CODES_COMPLICATION)
    assert len(ex.CODES_COMPLICATION) == 6
