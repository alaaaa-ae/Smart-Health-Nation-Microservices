"""Tests de l'orchestration avec un backend contrôlé, sans entraîner de modèle."""

import json
import sys
from dataclasses import replace
from math import fsum
from pathlib import Path
from types import SimpleNamespace

import numpy as np
import pandas as pd
import pytest

from app.explicabilite import (
    ContexteExplication, DemandeExplication, ErreurContratExplicabilite,
    MotifIndisponibilite as Motif, ParametresPrediction,
)
from app.libelles_features import decrire_feature
from app.tree_shap import expliquer_prediction, sigmoide


FEATURES = (
    "age", "dfg_derniere", "atcd_hypertension", "hba1c_derniere",
    "antidiabetiques_renouvellements_an", "microalbuminurie_derniere",
    "diabete_anciennete_ans", "ldl_moyenne",
)
CONTRIBUTIONS = (0.125, 0.0, -0.5, 0.0625, 0.875, 0.0, -0.125, -0.5, -0.25)
MARGE = -0.3125
CONTEXT = ContexteExplication("model_v1")


class ErreurXGBoost(ValueError):
    pass


class Matrice:
    def __init__(self, ligne, **options):
        self.ligne = ligne
        self.options = options


class Booster:
    def __init__(self, features=FEATURES):
        self.feature_names = list(features)
        self.feature_types = None
        self.nombre_features = len(features)
        self.objectif = "binary:logistic"
        self.famille = "gbtree"
        self.cibles = "1"
        self.meilleure_iteration = None
        self.contributions = np.array([CONTRIBUTIONS], dtype=np.float32)
        self.marge = np.array([MARGE], dtype=np.float32)
        self.probabilite = np.array([sigmoide(MARGE)], dtype=np.float32)
        self.appels = []
        self.tranches = []
        self.erreur = None

    def attr(self, nom):
        assert nom == "best_iteration"
        return self.meilleure_iteration

    def num_boosted_rounds(self):
        return 10

    def save_config(self):
        return json.dumps({"learner": {
            "objective": {"name": self.objectif}, "gradient_booster": {"name": self.famille},
            "learner_model_param": {"num_target": self.cibles},
        }})

    def num_features(self):
        return self.nombre_features

    def predict(self, matrice, **options):
        self.appels.append((matrice, options))
        if self.erreur is not None:
            raise self.erreur
        if options.get("pred_contribs"):
            return self.contributions
        if options.get("output_margin"):
            return self.marge
        return self.probabilite

    def __getitem__(self, tranche):
        self.tranches.append(tranche)
        self.booster_tranche = Booster(self.feature_names)
        self.booster_tranche.contributions = self.contributions
        return self.booster_tranche


class Classifieur:
    def __init__(self, booster):
        self.booster = booster
        self.classes_ = np.array([0, 1])
        self.missing = np.nan

    def get_booster(self):
        return self.booster


@pytest.fixture
def demande(monkeypatch):
    monkeypatch.setitem(sys.modules, "xgboost", SimpleNamespace(
        XGBClassifier=Classifieur, Booster=Booster, DMatrix=Matrice,
        core=SimpleNamespace(XGBoostError=ErreurXGBoost),
    ))
    return _demande(Booster())


def _demande(booster, *, features=FEATURES):
    preparee = dict(zip(FEATURES, (52.0, 60.0, 0.0, 8.4, 3.0, 2.0, 5.0, 100.0), strict=True))
    preparee = {nom: preparee.get(nom, 0.0) for nom in features}
    brute = {nom: valeur for nom, valeur in preparee.items() if nom != "ldl_moyenne"}
    return DemandeExplication(
        Classifieur(booster),
        {"modele": "XGBoost", "version": "model_v1", "cible": "cible_simulee", "colonnes_modele": features},
        CONTEXT, brute, preparee, features,
    )


def _verifier_indisponible(demande, motif, **options):
    explication = expliquer_prediction(demande, **options)
    assert explication.statut == "indisponible"
    assert explication.motif_indisponibilite is motif
    assert explication.facteurs == ()
    assert explication.marge_reference is None
    assert explication.contribution_restante is None
    return explication


def test_calcul_filtre_et_assemble_l_explication_sans_modifier_la_prediction(demande):
    resultat = expliquer_prediction(demande, probabilite_predite=sigmoide(MARGE))
    assert resultat.statut == "disponible"
    assert resultat.marge_reference == -0.25
    assert resultat.contribution_restante == 0.0625
    assert [facteur.feature for facteur in resultat.facteurs] == [
        "antidiabetiques_renouvellements_an", "atcd_hypertension", "ldl_moyenne", "age",
        "diabete_anciennete_ans",
    ]
    assert [facteur.contribution for facteur in resultat.facteurs] == [0.875, -0.5, -0.5, 0.125, -0.125]
    assert fsum((resultat.marge_reference, resultat.contribution_restante,
                 *(facteur.contribution for facteur in resultat.facteurs))) == MARGE
    compte, diagnostic, imputation, *_ = resultat.facteurs
    assert compte.libelle == decrire_feature(compte.feature).libelle
    assert compte.unite_clinique == "jours" and compte.valeur_clinique == 3
    assert diagnostic.valeur_clinique == 0 and diagnostic.sens == "diminue_le_score"
    assert imputation.valeur_clinique is None and imputation.origine_valeur.value == "imputee"
    ratio = json.loads(json.dumps(resultat.vers_dict(), allow_nan=False))
    assert ratio["usage"] == "demonstration"
    assert ratio["cible"] == "cible_simulee"
    assert ratio["echelle_contribution"] == "log_odds"
    assert ratio["classe_expliquee"] == 1

    appels = demande.modele.booster.appels
    assert len(appels) == 3
    matrice = appels[0][0]
    assert matrice.ligne.shape == (1, len(FEATURES))
    assert matrice.options["feature_names"] == list(FEATURES)
    assert all(m is matrice for m, _ in appels)
    commun = {"iteration_range": (0, 0), "validate_features": True, "training": False}
    assert [options for _, options in appels] == [
        {**commun, "pred_contribs": True, "approx_contribs": False},
        {**commun, "output_margin": True},
        commun,
    ]


def test_limite_configurable_et_contributions_nulles(demande):
    resultat = expliquer_prediction(replace(demande, max_facteurs=8))
    neutres = [facteur.feature for facteur in resultat.facteurs if facteur.sens == "neutre"]
    assert neutres == ["dfg_derniere", "microalbuminurie_derniere"]
    assert resultat.contribution_restante == 0.0
    hba = next(facteur for facteur in resultat.facteurs if facteur.feature == "hba1c_derniere")
    assert hba.valeur_clinique == 8.4


def _dimensions_v1():
    meta = Path(__file__).resolve().parents[1] / "modele" / "model_v1_cible_simulee.json"
    features = tuple(json.loads(meta.read_text(encoding="utf-8"))["colonnes_modele"])
    assert len(features) == 148
    booster = Booster(features)
    booster.contributions = np.zeros((1, 1, len(features) + 1), dtype=np.float32)
    booster.marge = np.zeros((1, 1), dtype=np.float32)
    booster.probabilite = np.full((1, 1), 0.5, dtype=np.float32)
    return booster, features


def test_modele_aux_dimensions_v1_sans_charger_l_artefact(demande):
    booster, features = _dimensions_v1()
    resultat = expliquer_prediction(_demande(booster, features=features), probabilite_predite=0.5)
    assert resultat.statut == "disponible"
    assert len(resultat.facteurs) == 5
    assert [facteur.feature for facteur in resultat.facteurs] == sorted(features)[:5]
    assert booster.appels[0][0].ligne.shape == (1, 148)


@pytest.mark.parametrize("marge,probabilite", [(-1000.0, 0.0), (0.0, 0.5), (1000.0, 1.0)])
def test_sigmoide_stable(marge, probabilite):
    assert sigmoide(marge) == probabilite


@pytest.mark.parametrize(
    "sortie",
    [np.zeros((1, 8)), np.zeros(9), np.zeros((2, 9)), np.zeros((1, 2, 9)), np.zeros((1, 9), dtype=complex)],
)
def test_dimensions_de_contribution_incompatibles(demande, sortie):
    demande.modele.booster.contributions = sortie
    _verifier_indisponible(demande, Motif.MODELE_INCOMPATIBLE)


@pytest.mark.parametrize("position", [0, -1])
@pytest.mark.parametrize("valeur", [np.nan, np.inf, -np.inf])
def test_contribution_ou_biais_non_fini(demande, position, valeur):
    demande.modele.booster.contributions[0, position] = valeur
    _verifier_indisponible(demande, Motif.CONTRIBUTIONS_NON_FINIES)


@pytest.mark.parametrize(
    ("attribut", "valeur"),
    [("marge", [MARGE + 0.001]), ("marge", [np.nan]), ("probabilite", [0.1]),
     ("probabilite", [np.inf]), ("probabilite", [1.001])],
)
def test_divergence_native(demande, attribut, valeur):
    setattr(demande.modele.booster, attribut, valeur)
    _verifier_indisponible(demande, Motif.ECHEC_FIDELITE)


@pytest.mark.parametrize("score", [0.1, np.nan, np.inf, -0.01])
def test_divergence_du_score_fourni(demande, score):
    _verifier_indisponible(demande, Motif.ECHEC_FIDELITE, probabilite_predite=score)


def test_ecarts_d_arrondi_float32_admis(demande):
    demande.modele.booster.marge = [MARGE + 1e-7]
    demande.modele.booster.probabilite = [sigmoide(MARGE) + 1e-7]
    assert expliquer_prediction(demande, probabilite_predite=sigmoide(MARGE) - 1e-7).statut == "disponible"


@pytest.mark.parametrize("intervalle,meilleure,attendu", [
    (None, "2", (0, 3)),
    ((0, 0), "2", (0, 0)),
    ((0, 5), "2", (0, 5)),
])
def test_plage_effective_et_parametres_dmatrix(demande, intervalle, meilleure, attendu):
    booster = demande.modele.booster
    booster.meilleure_iteration = meilleure
    options = ParametresPrediction(
        intervalle_iterations=intervalle, marge_initiale=0.22, marqueur_manquant=-999.0,
    )
    assert expliquer_prediction(replace(demande, parametres_prediction=options)).statut == "disponible"
    for matrice, kwargs in booster.appels:
        assert kwargs["iteration_range"] == attendu
        assert matrice.options["base_margin"] == [0.22]
        assert matrice.options["missing"] == -999.0


def test_plage_a_debut_non_nul_calcule_l_attribution_sur_la_tranche(demande):
    booster = demande.modele.booster
    parametres = ParametresPrediction(intervalle_iterations=(2, 4))
    assert expliquer_prediction(replace(demande, parametres_prediction=parametres)).statut == "disponible"
    assert booster.tranches == [slice(2, 4)]
    matrice_tranche, options = booster.booster_tranche.appels[0]
    assert options["pred_contribs"] is True and options["iteration_range"] == (0, 0)
    assert [options["iteration_range"] for _, options in booster.appels] == [(2, 4), (2, 4)]
    assert all(matrice is matrice_tranche for matrice, _ in booster.appels)


def test_plage_hors_modele_refusee(demande):
    options = ParametresPrediction(intervalle_iterations=(0, 11))
    _verifier_indisponible(replace(demande, parametres_prediction=options), Motif.MODELE_INCOMPATIBLE)


def test_marqueur_nan_explicite_remplace_le_marqueur_du_classifieur(demande):
    demande.modele.missing = -999.0
    options = ParametresPrediction(marqueur_manquant=np.nan)
    assert expliquer_prediction(replace(demande, parametres_prediction=options)).statut == "disponible"
    assert np.isnan(demande.modele.booster.appels[0][0].options["missing"])


def test_marqueur_infini_refuse():
    with pytest.raises(ValueError, match="infini"):
        ParametresPrediction(marqueur_manquant=np.inf)


@pytest.mark.parametrize("classes", [[1, 0], [0, 2], [0, 1, 2], [True, False]])
def test_classe_positive_verifiee(demande, classes):
    demande.modele.classes_ = np.asarray(classes)
    _verifier_indisponible(demande, Motif.MODELE_INCOMPATIBLE)
    assert demande.modele.booster.appels == []


@pytest.mark.parametrize(("attribut", "valeur"), [
    ("objectif", "binary:hinge"), ("objectif", "multi:softprob"), ("famille", "gblinear"),
    ("cibles", "2"), ("nombre_features", 9), ("feature_types", ["c"]),
])
def test_configuration_modele_non_prise_en_charge(demande, attribut, valeur):
    setattr(demande.modele.booster, attribut, valeur)
    _verifier_indisponible(demande, Motif.MODELE_INCOMPATIBLE)


def test_modele_incompatible(demande):
    _verifier_indisponible(replace(demande, modele=object()), Motif.MODELE_INCOMPATIBLE)


@pytest.mark.parametrize(("noms", "motif"), [
    (FEATURES[::-1], Motif.ORDRE_FEATURES_INCORRECT),
    (FEATURES + (FEATURES[-1],), Motif.ORDRE_FEATURES_INCORRECT),
    (FEATURES[:-1] + ("poids_min",), Motif.FEATURES_MANQUANTES),
    (FEATURES + ("poids_min",), Motif.FEATURES_MANQUANTES),
    (FEATURES[:-1], Motif.FEATURES_INATTENDUES),
])
def test_ordre_et_noms_du_booster(demande, noms, motif):
    demande.modele.booster.feature_names = list(noms)
    _verifier_indisponible(demande, motif)


def test_modele_sans_noms_conserve_ceux_de_la_demande(demande):
    demande.modele.booster.feature_names = None
    assert expliquer_prediction(demande).statut == "disponible"
    assert demande.modele.booster.appels[0][0].options["feature_names"] == list(FEATURES)


@pytest.mark.parametrize(("ligne", "motif"), [
    ({nom: 1.0 for nom in FEATURES[::-1]}, Motif.ORDRE_FEATURES_INCORRECT),
    ({nom: 1.0 for nom in FEATURES[:-1]}, Motif.FEATURES_MANQUANTES),
    ({nom: 1.0 for nom in FEATURES + ("poids_min",)}, Motif.FEATURES_INATTENDUES),
])
def test_revalide_la_ligne_a_l_entree_du_calcul(demande, ligne, motif):
    demande.ligne_preparee.clear()
    demande.ligne_preparee.update(ligne)
    _verifier_indisponible(demande, motif)


def test_plusieurs_lignes_patient_refusees(demande):
    lignes = pd.DataFrame([demande.ligne_preparee, demande.ligne_preparee])
    with pytest.raises(ErreurContratExplicabilite) as exc:
        replace(demande, ligne_preparee=lignes)
    assert exc.value.motif is Motif.ERREUR_CALCUL


@pytest.mark.parametrize("valeur", [float("inf"), float("-inf"), 1e39, [52.0, 53.0], 53.0])
def test_rejet_valeur_preparee_invalide_ou_incoherente(demande, valeur):
    proposee = replace(demande, ligne_preparee={**demande.ligne_preparee, "age": valeur})
    _verifier_indisponible(proposee, Motif.ERREUR_CALCUL)
    assert demande.modele.booster.appels == []


@pytest.mark.parametrize("marqueur", [np.nan, -999.0])
def test_marqueur_manquant_conserve_et_non_affiche(demande, marqueur):
    demande.modele.missing = marqueur
    proposee = replace(demande, ligne_preparee={**demande.ligne_preparee, "ldl_moyenne": marqueur})
    resultat = expliquer_prediction(proposee)
    assert resultat.statut == "disponible"
    ldl = next(facteur for facteur in resultat.facteurs if facteur.feature == "ldl_moyenne")
    assert ldl.origine_valeur.value == "manquante"
    assert ldl.valeur_clinique is None


def test_indicateur_de_disponibilite_decrit_par_sa_valeur_preparee(demande):
    nom = "manquant_ldl_moyenne"
    features = FEATURES + (nom,)
    booster = Booster(features)
    booster.contributions = np.array([(*CONTRIBUTIONS[:-1], 0.0, CONTRIBUTIONS[-1])])
    cas = _demande(booster, features=features)
    correct = replace(cas, ligne_preparee={**cas.ligne_preparee, nom: 1.0}, max_facteurs=9)
    resultat = expliquer_prediction(correct)
    indicateur = next(facteur for facteur in resultat.facteurs if facteur.feature == nom)
    assert indicateur.valeur_clinique == 1
    assert indicateur.origine_valeur.value == "disponible"
    _verifier_indisponible(cas, Motif.ERREUR_CALCUL)


def test_feature_inconnue_indisponible_meme_avec_une_contribution_faible(demande):
    features = FEATURES[:-1] + ("inconnue",)
    booster = Booster(features)
    _verifier_indisponible(_demande(booster, features=features), Motif.FEATURES_INATTENDUES)
    assert booster.appels == []


def test_erreur_natif_sans_trace_ni_donnee_dans_le_resultat(demande):
    demande.modele.booster.erreur = ErreurXGBoost("contenu brut qui ne doit pas sortir")
    resultat = _verifier_indisponible(demande, Motif.ERREUR_CALCUL)
    assert "contenu brut" not in json.dumps(resultat.vers_dict(), allow_nan=False)


def test_erreur_de_programmation_reste_visible(demande):
    demande.modele.booster.erreur = RuntimeError("défaut de programmation du double")
    with pytest.raises(RuntimeError, match="défaut de programmation"):
        expliquer_prediction(demande)


def test_xgboost_absent(demande, monkeypatch):
    monkeypatch.setitem(sys.modules, "xgboost", None)
    _verifier_indisponible(demande, Motif.ERREUR_CALCUL)
