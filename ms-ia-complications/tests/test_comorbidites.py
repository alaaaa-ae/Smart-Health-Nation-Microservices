import math

import pandas as pd
import pytest

from app.features import catalogue as cat
from app.features import colonnes as col
from app.features.comorbidites import colonnes_comorbidites, features_comorbidites

REF = pd.Timestamp("2025-01-01")
DIABETE = cat.code(cat.SNOMED, "44054006")
HTA = cat.code(cat.SNOMED, "59621000")
OBESITE = cat.code(cat.SNOMED, "162864005")
NEPHROPATHIE = cat.code(cat.SNOMED, "127013003")


def _cohorte(*ids):
    return pd.DataFrame({col.PERSON_ID: list(ids), col.DATE_REFERENCE: REF})


def _diagnostics(*lignes):
    """lignes : (patient, code, jours avant la référence)"""
    return pd.DataFrame([{col.PERSON_ID: p, col.DIAGNOSTIC_CODE: c,
                          col.DIAGNOSTIC_DATE: REF - pd.Timedelta(days=j)} for p, c, j in lignes])


def test_antecedents_sur_tout_l_historique():
    diags = _diagnostics((1, DIABETE, 3652), (1, DIABETE, 100), (1, HTA, 4000), (1, OBESITE, -10))
    ligne = features_comorbidites(diags, _cohorte(1)).loc[1]
    assert ligne["atcd_hypertension"] == 1                     # il y a 11 ans : reste un antécédent
    assert ligne["atcd_obesite"] == 0                          # après la date de référence : ignoré
    assert ligne["nb_comorbidites"] == 1                       # hors diabète
    assert ligne["diabete_anciennete_ans"] == pytest.approx(3652 / 365.25)   # premier diagnostic


def test_une_complication_n_est_jamais_une_feature():
    ligne = features_comorbidites(_diagnostics((1, NEPHROPATHIE, 30)), _cohorte(1)).loc[1]
    assert ligne.drop("diabete_anciennete_ans").sum() == 0
    assert not [c for c in colonnes_comorbidites() if any(n in c for n in cat.COMPLICATIONS)]


def test_patient_sans_diagnostic():
    resultat = features_comorbidites(_diagnostics((1, HTA, 10)), _cohorte(1, 2))
    assert resultat.columns.tolist() == colonnes_comorbidites()
    assert resultat.loc[2, "nb_comorbidites"] == 0
    assert math.isnan(resultat.loc[2, "diabete_anciennete_ans"])
