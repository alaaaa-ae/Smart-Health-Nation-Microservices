import numpy as np
import pandas as pd
import pytest

from app.features.cible_simulee import (
    CIBLE_SIMULEE, COLONNES_REQUISES, FACTEURS, probabilite_simulee, score_lineaire, simuler_cible)


def _patients(n: int = 2000, graine: int = 0) -> pd.DataFrame:
    """Features cliniques plausibles, dans des plages proches du jeu de M1."""
    rng = np.random.default_rng(graine)
    return pd.DataFrame({
        "hba1c_derniere": rng.normal(6.5, 0.7, n),
        "dfg_derniere": rng.normal(107, 34, n),
        "microalbuminurie_derniere": rng.uniform(0, 17, n),
        "diabete_anciennete_ans": rng.uniform(1, 38, n),
        "atcd_hypertension": rng.integers(0, 2, n),
        "age": rng.uniform(35, 79, n),
        "autre_variable": rng.normal(size=n),
    }, index=pd.Index(np.arange(1000, 1000 + n), name="person_id"))


def test_etiquette_binaire_meme_index_et_nom():
    X = _patients(200)
    y = simuler_cible(X, prevalence=0.3)
    assert y.name == CIBLE_SIMULEE and y.index.equals(X.index)
    assert set(y.unique()) <= {0, 1}


def test_reproductible_et_independante_de_l_ordre_des_lignes():
    X = _patients(300)
    y = simuler_cible(X, prevalence=0.3)
    pd.testing.assert_series_equal(simuler_cible(X, prevalence=0.3), y)
    melange = X.sample(frac=1, random_state=1)
    pd.testing.assert_series_equal(simuler_cible(melange, prevalence=0.3).sort_index(), y.sort_index())
    assert not simuler_cible(X, prevalence=0.3, graine=7).equals(y)


def test_prevalence_respectee():
    X = _patients()
    assert probabilite_simulee(X, 0.34).mean() == pytest.approx(0.34, abs=1e-6)
    assert simuler_cible(X, prevalence=0.34).mean() == pytest.approx(0.34, abs=0.03)


def test_chaque_facteur_pousse_le_risque_dans_le_sens_attendu():
    base = _patients(1)
    for f in FACTEURS:
        pire = base.copy()
        pire[f.colonne] = pire[f.colonne] + (1 if f.poids > 0 else -1)
        assert score_lineaire(pire).iloc[0] > score_lineaire(base).iloc[0], f.colonne


def test_les_autres_variables_n_ont_aucun_effet():
    X = _patients(50)
    modifie = X.assign(autre_variable=X["autre_variable"] * 100)
    pd.testing.assert_series_equal(score_lineaire(modifie), score_lineaire(X))


def test_valeur_manquante_remplacee_par_la_mediane():
    X = _patients(101)
    avec_trou = X.copy()
    avec_trou.iloc[0, avec_trou.columns.get_loc("hba1c_derniere")] = np.nan
    attendu = X.copy()
    attendu.iloc[0, attendu.columns.get_loc("hba1c_derniere")] = avec_trou["hba1c_derniere"].median()
    assert np.isfinite(score_lineaire(avec_trou)).all()
    assert score_lineaire(avec_trou).iloc[0] == pytest.approx(score_lineaire(attendu).iloc[0])


def test_le_signal_place_est_retrouvable_mais_pas_parfait():
    X = _patients()
    y = simuler_cible(X, prevalence=0.34)
    proba = probabilite_simulee(X, 0.34)
    # AUC de la probabilité vraie (plafond de tout modèle) : nette, mais loin de 1 à cause du tirage
    positifs, negatifs = proba[y == 1].to_numpy(), proba[y == 0].to_numpy()
    auc = (positifs[:, None] > negatifs[None, :]).mean()
    assert 0.70 < auc < 0.92


def test_colonne_requise_absente_refusee():
    with pytest.raises(ValueError, match="hba1c_derniere"):
        simuler_cible(_patients(10).drop(columns="hba1c_derniere"), prevalence=0.3)
    assert "hba1c_derniere" in COLONNES_REQUISES


@pytest.mark.parametrize("prevalence", [0.0, 1.0, -0.1])
def test_prevalence_hors_bornes_refusee(prevalence):
    with pytest.raises(ValueError):
        simuler_cible(_patients(10), prevalence=prevalence)
