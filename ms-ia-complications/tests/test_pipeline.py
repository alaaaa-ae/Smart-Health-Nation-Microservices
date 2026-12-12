import json
from pathlib import Path

import numpy as np
import pandas as pd
import pytest

from app.features import catalogue as cat
from app.features import colonnes as col
from app.features.construire import jeu_entrainement, main
from app.features.pipeline import construire_features
from app.features.valeurs_manquantes import PreparateurNonAjuste, PreparateurValeursManquantes
from tests.donnees_synthetiques import DATE_REFERENCE, generer

DOSSIER_M1 = Path(__file__).resolve().parents[1] / "dataset" / "output"


# ---------------------------------------------------------------------------------------------------
# construire_features
# ---------------------------------------------------------------------------------------------------

def test_une_ligne_par_patient_dans_l_ordre_de_la_cohorte():
    tables = generer(30)
    X = construire_features(tables)
    assert X.index.tolist() == tables["cohorte"][col.PERSON_ID].tolist()
    assert X.columns.is_unique
    assert (X.dtypes == "float64").all()
    assert not [c for c in X.columns if "cible" in c or c.endswith("_datetime")]


def test_les_colonnes_ne_dependent_pas_des_donnees():
    # Même tableau de colonnes pour 30 patients riches ou 1 patient sans aucun événement
    tables = generer(30)
    vide = {nom: table.iloc[0:0] for nom, table in tables.items()}
    vide["cohorte"] = tables["cohorte"].iloc[[0]]
    vide["personnes"] = tables["personnes"].iloc[[0]]
    assert construire_features(vide).columns.tolist() == construire_features(tables).columns.tolist()


def test_aucune_feature_ne_change_quand_on_ajoute_l_avenir():
    # Règle anti-fuite de bout en bout : des événements à partir de la date de référence n'ont aucun effet
    tables = generer(30)
    avant = construire_features(tables)

    futur = {nom: table.copy() for nom, table in tables.items()}
    jour_j, plus_tard = DATE_REFERENCE, DATE_REFERENCE + pd.Timedelta(days=90)
    for date in (jour_j, plus_tard):
        futur["mesures"] = pd.concat([futur["mesures"], pd.DataFrame([{
            col.PERSON_ID: 1, col.MESURE_CODE: cat.code(cat.LOINC, "4548-4"), col.MESURE_DATE: date,
            col.MESURE_VALEUR: 14.0, col.MESURE_UNITE: "%"}])], ignore_index=True)
        futur["diagnostics"] = pd.concat([futur["diagnostics"], pd.DataFrame([{
            col.PERSON_ID: 1, col.DIAGNOSTIC_CODE: cat.code(cat.SNOMED, "59621000"), col.DIAGNOSTIC_DATE: date}])],
            ignore_index=True)
        futur["medicaments"] = pd.concat([futur["medicaments"], pd.DataFrame([{
            col.PERSON_ID: 1, col.MEDICAMENT_CODE: cat.code(cat.RXNORM, "865098"), col.MEDICAMENT_TYPE: cat.PRESCRIT,
            col.MEDICAMENT_DEBUT: date, col.MEDICAMENT_FIN: pd.NaT, col.MEDICAMENT_DUREE: 30.0,
            col.MEDICAMENT_QUANTITE: None}])], ignore_index=True)
        futur["visites"] = pd.concat([futur["visites"], pd.DataFrame([{col.PERSON_ID: 1, col.VISITE_DATE: date}])],
                                     ignore_index=True)

    pd.testing.assert_frame_equal(construire_features(futur), avant)


def test_visites_facultatives_et_tables_obligatoires():
    tables = generer(10)
    sans_visites = {k: v for k, v in tables.items() if k != "visites"}
    assert "visites_nb" not in construire_features(sans_visites).columns
    with pytest.raises(ValueError, match="medicaments"):
        construire_features({k: v for k, v in tables.items() if k != "medicaments"})


def test_cohorte_avec_doublon_refusee():
    tables = generer(5)
    tables["cohorte"] = pd.concat([tables["cohorte"], tables["cohorte"].iloc[[0]]])
    with pytest.raises(ValueError, match="plusieurs fois"):
        construire_features(tables)


# ---------------------------------------------------------------------------------------------------
# PreparateurValeursManquantes
# ---------------------------------------------------------------------------------------------------

def _X(**colonnes):
    return pd.DataFrame(colonnes, index=pd.Index(range(1, len(next(iter(colonnes.values()))) + 1), name="person_id"),
                        dtype="float64")


def test_medianes_apprises_sur_l_entrainement_seulement():
    entrainement = _X(age=[40.0, 50.0, np.nan, 60.0])
    test = _X(age=[np.nan, 100.0])
    preparateur = PreparateurValeursManquantes().fit(entrainement)
    sortie = preparateur.transform(test)
    assert sortie["age"].tolist() == [50.0, 100.0]          # médiane de l'entraînement, pas du test
    assert sortie["manquant_age"].tolist() == [1.0, 0.0]


def test_colonnes_toujours_vides_retirees_et_ordre_fixe():
    entrainement = _X(pas_derniere=[np.nan, np.nan], age=[40.0, 50.0])
    preparateur = PreparateurValeursManquantes().fit(entrainement)
    assert preparateur.retirees_ == ["pas_derniere"]
    # Colonnes en désordre, en trop ou absentes à la prédiction : on retrouve celles de l'entraînement
    sortie = preparateur.transform(_X(nouvelle=[1.0], pas_derniere=[120.0]))
    assert sortie.columns.tolist() == preparateur.colonnes_sortie == ["age"]
    assert sortie["age"].tolist() == [45.0]


def test_colonnes_constantes_retirees_sauf_si_des_valeurs_manquent():
    entrainement = _X(atcd_diabete_type2=[1.0, 1.0, 1.0], age=[40.0, 50.0, 60.0],
                      diabete_anciennete_ans=[5.0, np.nan, 5.0])
    preparateur = PreparateurValeursManquantes().fit(entrainement)
    # Constante sans manquant : rien à apprendre. Constante avec manquants : l'absence est une information
    assert preparateur.retirees_ == ["atcd_diabete_type2"]
    assert preparateur.indicateurs_ == ["diabete_anciennete_ans"]


def test_pas_d_indicateur_quand_un_compteur_dit_deja_que_la_donnee_manque():
    entrainement = _X(hba1c_nb=[0.0, 2.0], hba1c_derniere=[np.nan, 7.0], hba1c_pente_an=[np.nan, -0.5],
                      diabete_anciennete_ans=[np.nan, 4.0])
    preparateur = PreparateurValeursManquantes().fit(entrainement)
    assert preparateur.indicateurs_ == ["diabete_anciennete_ans"]


def test_sauvegarde_json_et_rechargement(tmp_path):
    entrainement = _X(age=[40.0, np.nan, 60.0], hba1c_nb=[1.0, 0.0, 2.0])
    preparateur = PreparateurValeursManquantes().fit(entrainement)
    chemin = tmp_path / "preparateur.json"
    preparateur.sauvegarder(chemin)
    assert json.loads(chemin.read_text(encoding="utf-8"))["medianes"]["age"] == 50.0
    recharge = PreparateurValeursManquantes.charger(chemin)
    test = _X(age=[np.nan], hba1c_nb=[3.0])
    pd.testing.assert_frame_equal(recharge.transform(test), preparateur.transform(test))


def test_transform_avant_fit_refuse():
    with pytest.raises(PreparateurNonAjuste):
        PreparateurValeursManquantes().transform(_X(age=[1.0]))


def test_pret_pour_un_modele_sur_les_donnees_synthetiques():
    X = construire_features(generer(60))
    entrainement, test = X.iloc[:40], X.iloc[40:]
    preparateur = PreparateurValeursManquantes().fit(entrainement)
    for partie in (preparateur.transform(entrainement), preparateur.transform(test)):
        assert not partie.isna().any().any()
        assert partie.columns.tolist() == preparateur.colonnes_sortie


# ---------------------------------------------------------------------------------------------------
# Jeu de M1 (si ses CSV, non versionnés, sont présents)
# ---------------------------------------------------------------------------------------------------

@pytest.mark.skipif(not (DOSSIER_M1 / "cohorte.csv").is_file(), reason="CSV de M1 absents (non versionnés)")
def test_jeu_d_entrainement_de_m1(tmp_path):
    X, y = jeu_entrainement(DOSSIER_M1)
    assert X.index.equals(y.index) and len(X) == len(y) > 0
    preparateur = PreparateurValeursManquantes().fit(X)
    assert not preparateur.transform(X).isna().any().any()
    # Tension non extraite et observance non calculable dans le jeu de M1 : retirées
    assert {"pas_derniere", "pad_derniere", "antidiabetiques_pdc", "atcd_diabete_type2"} <= set(preparateur.retirees_)

    sortie = main(["--entree", str(DOSSIER_M1), "--sortie", str(tmp_path / "features.csv")])
    relu = pd.read_csv(sortie, index_col=col.PERSON_ID)
    assert relu.columns[-2:].tolist() == ["cible", "cible_simulee"] and len(relu) == len(X)
    assert (relu["cible"] == y).all()

    # Cible simulée : mêmes features, même prévalence (à quelques patients près), étiquette différente
    X_sim, y_sim = jeu_entrainement(DOSSIER_M1, simulee=True)
    pd.testing.assert_frame_equal(X_sim, X)
    assert abs(y_sim.mean() - y.mean()) < 0.06 and not y_sim.equals(y)
    assert (relu["cible_simulee"] == y_sim).all()
