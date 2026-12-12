import math

import pandas as pd
import pytest

from app.features import catalogue as cat
from app.features import colonnes as col
from app.features.demographie import features_demographiques, milieu_tranche


@pytest.mark.parametrize("tranche, attendu", [("40-44", 42.0), ("0-4", 2.0), ("85+", 87.0), (" 50 - 54 ", 52.0)])
def test_milieu_de_tranche(tranche, attendu):
    assert milieu_tranche(tranche) == attendu


@pytest.mark.parametrize("tranche", [None, "", "inconnu", float("nan")])
def test_tranche_illisible(tranche):
    assert math.isnan(milieu_tranche(tranche))


def _cohorte(reference="2025-01-01", ids=(1,)):
    return pd.DataFrame({col.PERSON_ID: list(ids), col.DATE_REFERENCE: pd.Timestamp(reference)})


def test_la_tranche_est_recalee_sur_la_date_de_reference():
    # Tranche calculée par l'entrepôt en 2026 (extraction) ; on prédit en 2022 : 4 ans de moins
    personnes = pd.DataFrame({col.PERSON_ID: [1], col.SEXE: [cat.FEMME], col.TRANCHE_AGE: ["60-64"]})
    resultat = features_demographiques(personnes, _cohorte("2022-06-01"), date_extraction=pd.Timestamp("2026-12-11"))
    assert resultat.loc[1, "age"] == 58.0
    assert resultat.loc[1, "sexe_homme"] == 0.0


def test_l_annee_de_naissance_prime_sur_la_tranche():
    personnes = pd.DataFrame({col.PERSON_ID: [1, 2], col.SEXE: [cat.HOMME, cat.HOMME],
                              col.TRANCHE_AGE: ["60-64", "60-64"], col.ANNEE_NAISSANCE: [1970, None]})
    resultat = features_demographiques(personnes, _cohorte(ids=(1, 2)), date_extraction=pd.Timestamp("2025-06-01"))
    assert resultat["age"].tolist() == [55.0, 62.0]   # exact pour 1 ; tranche pour 2 (année absente)
    assert resultat["sexe_homme"].tolist() == [1.0, 1.0]


def test_patient_inconnu_ou_suivi_dans_deux_regions():
    personnes = pd.DataFrame({col.PERSON_ID: [1, 1], col.SEXE: [cat.HOMME, cat.HOMME],
                              col.TRANCHE_AGE: ["40-44", "40-44"]})
    resultat = features_demographiques(personnes, _cohorte(ids=(1, 2)), date_extraction=pd.Timestamp("2025-06-01"))
    assert resultat.index.tolist() == [1, 2]          # une ligne par patient de la cohorte, dans son ordre
    assert resultat.loc[2].isna().all()               # patient sans ligne personne : valeurs manquantes
