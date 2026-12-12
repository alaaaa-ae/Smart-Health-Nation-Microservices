import re
from pathlib import Path

import pandas as pd
import pytest

from app.features import catalogue as cat
from app.features import colonnes as col
from app.features.analyses import features_analyses
from app.features.demographie import features_demographiques
from app.features.source_m1 import ErreurFormatM1, date_locale, depuis_m1, lire_dossier

SERVICE = Path(__file__).resolve().parents[1]
DOSSIER_M1 = SERVICE / "dataset" / "output"
SCRIPT_M1 = SERVICE / "dataset" / "extract_dataset.py"


def _tables_m1():
    cohorte = pd.DataFrame({"person_id": [11, 22], "region": ["region_fes", "region_rabat"],
                            "t0": ["2021-01-01", "2021-01-01"], "cible": [1, 0],
                            "gender_concept_id": [8507, 8532], "year_of_birth": [1950, 1970],
                            "date_diagnostic": ["2010-05-01T10:00:00+00:00", "2015-01-01T08:00:00+00:00"]})
    mesures = pd.DataFrame({"person_id": [11, 11], "region": ["region_fes"] * 2,
                            "measurement_source_value": ["http://loinc.org|4548-4", "http://loinc.org|33914-3"],
                            "measurement_datetime": ["2020-06-01T10:00:00+00:00", "2020-12-31T23:30:00+00:00"],
                            "value_as_number": [7.4, 55.0], "unit_source_value": ["%", "mL/min"],
                            "valeur_hors_bornes": [0, 0], "unite_inattendue": [0, 1]})
    diagnostics = pd.DataFrame({"person_id": [11], "region": ["region_fes"],
                                "condition_source_value": ["http://snomed.info/sct|59621000"],
                                "condition_start_datetime": ["2018-03-01T09:00:00+00:00"],
                                "condition_end_datetime": [None]})
    medicaments = pd.DataFrame({"person_id": [22], "region": ["region_rabat"],
                                "drug_source_value": ["http://www.nlm.nih.gov/research/umls/rxnorm|860975"],
                                "drug_exposure_start_datetime": ["2020-02-01T08:00:00+00:00"],
                                "drug_exposure_end_datetime": [None], "quantity": [None], "days_supply": [None]})
    return {"cohorte": cohorte, "mesures": mesures, "diagnostics": diagnostics, "medicaments": medicaments}


def test_conversion_au_format_des_features():
    donnees = depuis_m1(**_tables_m1())
    t = donnees.tables
    assert set(t) == {"cohorte", "personnes", "mesures", "diagnostics", "medicaments"}   # pas de visites
    assert t["cohorte"][col.DATE_REFERENCE].tolist() == [pd.Timestamp("2021-01-01")] * 2
    assert t["personnes"][col.ANNEE_NAISSANCE].tolist() == [1950, 1970]
    assert t["mesures"][col.MESURE_CODE].iloc[0] == "http://loinc.org|4548-4"
    assert t["medicaments"][col.MEDICAMENT_TYPE].isna().all()   # M1 ne distingue pas prescrit / délivré
    assert not [c for table in t.values() for c in table.columns if c.endswith("_datetime")]


def test_la_cible_est_separee_des_tables():
    donnees = depuis_m1(**_tables_m1())
    assert donnees.cible.to_dict() == {11: 1, 22: 0}
    assert all("cible" not in table.columns for table in donnees.tables.values())


def test_les_dates_sont_des_dates_locales_du_maroc_sans_heure():
    dates = date_locale(pd.Series(["2020-12-31T23:30:00+00:00", "2020-06-01T10:00:00+00:00", "2021-01-01", None]))
    # 23h30 UTC le 31/12 = 00h30 le 1er janvier au Maroc
    assert dates.tolist()[:3] == [pd.Timestamp("2021-01-01"), pd.Timestamp("2020-06-01"), pd.Timestamp("2021-01-01")]
    assert pd.isna(dates.iloc[3])


def test_les_features_se_calculent_sur_les_donnees_de_m1():
    t = depuis_m1(**_tables_m1()).tables
    analyses = features_analyses(t["mesures"], t["cohorte"])
    assert analyses.loc[11, "hba1c_derniere"] == 7.4
    # DFG noté « mL/min » accepté ; mais daté du 1er janvier au Maroc = jour de t0 : exclu (anti-fuite)
    assert analyses.loc[11, "dfg_nb"] == 0
    assert features_demographiques(t["personnes"], t["cohorte"]).loc[11, "age"] == 71.0


def test_un_fichier_mal_nomme_est_refuse_avec_un_message_clair():
    tables = _tables_m1()
    tables["mesures"] = tables["medicaments"]   # médicaments enregistrés sous measurements.csv
    with pytest.raises(ErreurFormatM1, match=r"measurements\.csv.*contient en fait les données de drugs\.csv"):
        depuis_m1(**tables)


def test_patient_en_double_ou_cible_invalide_refuses():
    tables = _tables_m1()
    tables["cohorte"] = pd.concat([tables["cohorte"], tables["cohorte"].iloc[[0]]])
    with pytest.raises(ErreurFormatM1, match="plusieurs fois"):
        depuis_m1(**tables)
    tables = _tables_m1()
    tables["cohorte"]["cible"] = [1, 2]
    with pytest.raises(ErreurFormatM1, match="0 ou 1"):
        depuis_m1(**tables)


def test_fichier_absent(tmp_path):
    with pytest.raises(ErreurFormatM1, match="introuvable"):
        lire_dossier(tmp_path)


def test_les_codes_de_complication_sont_ceux_de_m1():
    # La cible est définie par M1 : notre liste d'exclusion doit rester identique à la sienne
    bloc = re.search(r"CODES_COMPLICATION = \[(.*?)\]", SCRIPT_M1.read_text(encoding="utf-8"), re.S).group(1)
    codes_m1 = {cat.code(cat.SNOMED, c) for c in re.findall(r'"(\d+)"', bloc)}
    assert codes_m1 == cat.CODES_COMPLICATION


@pytest.mark.skipif(not (DOSSIER_M1 / "cohorte.csv").is_file(), reason="CSV de M1 absents (non versionnés)")
def test_lecture_des_vrais_fichiers_de_m1():
    donnees = lire_dossier(DOSSIER_M1)
    t = donnees.tables
    assert len(t["cohorte"]) == len(donnees.cible) > 0
    assert set(donnees.cible.unique()) <= {0, 1}
    analyses = features_analyses(t["mesures"], t["cohorte"])
    assert analyses["hba1c_nb"].gt(0).mean() > 0.9   # quasiment tous les patients ont une HbA1c
    # Aucun diagnostic de complication avant t0 (anti-fuite côté M1)
    assert not t["diagnostics"][col.DIAGNOSTIC_CODE].isin(cat.CODES_COMPLICATION).any()
