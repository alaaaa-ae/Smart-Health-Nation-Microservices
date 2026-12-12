import json
from dataclasses import replace
from datetime import date
from fractions import Fraction

import pytest

from app.explicabilite import (
    ContexteExplication,
    DemandeExplication,
    ErreurContratExplicabilite,
    Explication,
    FacteurExplicatif,
    MotifIndisponibilite,
    OrigineValeur,
    ParametresPrediction,
    selectionner_facteurs,
)


CONTEXTE = ContexteExplication("model_v1", date_reference=date(2021, 1, 1))


def facteur(feature, contribution, valeur=8.4, origine=OrigineValeur.DISPONIBLE):
    return FacteurExplicatif(feature, "Mesure fictive", valeur, "%", origine, contribution)


def test_explication_disponible_serialisee_en_json_strict():
    explication = Explication.disponible(
        CONTEXTE, Fraction(-1, 1), [facteur("hba1c_derniere", Fraction(7, 10))]
    )
    contenu = json.loads(json.dumps(explication.vers_dict(), allow_nan=False))
    assert contenu == {
        "statut": "disponible",
        "modele_version": "model_v1",
        "cible": "cible_simulee",
        "usage": "demonstration",
        "classe_expliquee": 1,
        "methode": "tree_shap_xgboost",
        "echelle_contribution": "log_odds",
        "date_reference": "2021-01-01",
        "marge_reference": -1.0,
        "contribution_restante": 0.0,
        "motif_indisponibilite": None,
        "facteurs": [{
            "feature": "hba1c_derniere",
            "libelle": "Mesure fictive",
            "valeur_clinique": 8.4,
            "unite_clinique": "%",
            "origine_valeur": "disponible",
            "contribution": 0.7,
            "sens": "augmente_le_score",
        }],
    }


@pytest.mark.parametrize("motif", list(MotifIndisponibilite))
def test_explication_indisponible_sans_facteur(motif):
    contexte = ContexteExplication("model_v1")
    indisponible = Explication.indisponible(contexte, motif)
    contenu = json.loads(json.dumps(indisponible.vers_dict(), allow_nan=False))
    assert contenu["statut"] == "indisponible"
    assert contenu["motif_indisponibilite"] == motif.value
    assert contenu["facteurs"] == []
    assert contenu["marge_reference"] is None
    assert contenu["contribution_restante"] is None
    assert contenu["cible"] == "cible_simulee"
    assert contenu["usage"] == "demonstration"
    assert contenu["date_reference"] is None


def test_un_echec_ne_peut_pas_contenir_de_resultat():
    with pytest.raises(ValueError, match="aucun résultat"):
        Explication(
            CONTEXTE, "indisponible", facteurs=(facteur("age", 0.1),),
            motif_indisponibilite=MotifIndisponibilite.ERREUR_CALCUL,
        )


@pytest.mark.parametrize("origine", [OrigineValeur.IMPUTEE, OrigineValeur.MANQUANTE])
def test_une_valeur_non_disponible_est_nulle_en_json(origine):
    ligne = facteur("hba1c_derniere", 0.4, None, origine)
    contenu = Explication.disponible(CONTEXTE, 0.0, [ligne]).vers_dict()
    resultat = json.loads(json.dumps(contenu, allow_nan=False))["facteurs"][0]
    assert resultat["valeur_clinique"] is None
    assert resultat["origine_valeur"] == origine.value


@pytest.mark.parametrize(
    ("valeur", "origine"),
    [(7.2, OrigineValeur.IMPUTEE), (None, OrigineValeur.DISPONIBLE)],
)
def test_valeur_clinique_et_origine_doivent_concorder(valeur, origine):
    with pytest.raises(ValueError, match="valeur disponible"):
        facteur("hba1c_derniere", 0.1, valeur, origine)


@pytest.mark.parametrize(
    ("contribution", "sens"),
    [(0.4, "augmente_le_score"), (-0.4, "diminue_le_score"), (0, "neutre"), (-0.0, "neutre")],
)
def test_sens_est_deduit_de_la_contribution(contribution, sens):
    assert facteur("age", contribution).sens == sens


@pytest.mark.parametrize("valeur", [float("nan"), float("inf"), -float("inf")])
def test_les_nombres_non_finis_sont_refuses_avant_la_serialisation(valeur):
    with pytest.raises(ErreurContratExplicabilite) as exc:
        facteur("age", valeur)
    assert exc.value.motif is MotifIndisponibilite.CONTRIBUTIONS_NON_FINIES
    with pytest.raises(ErreurContratExplicabilite) as exc:
        Explication.disponible(CONTEXTE, valeur, [facteur("age", 0.1)])
    assert exc.value.motif is MotifIndisponibilite.CONTRIBUTIONS_NON_FINIES
    with pytest.raises(ValueError, match="JSON strict"):
        facteur("age", 0.1, valeur)


def test_tri_par_amplitude_egalite_et_reste_signe():
    facteurs = [
        facteur("z", 0.5), facteur("reste_negatif", -0.25),
        facteur("a", -0.5), facteur("x", -0.75), facteur("reste_positif", 0.125),
    ]
    retenus, reste = selectionner_facteurs(facteurs, max_facteurs=3)
    assert [ligne.feature for ligne in retenus] == ["x", "a", "z"]
    assert reste == -0.125
    assert selectionner_facteurs(reversed(facteurs), max_facteurs=3) == (retenus, reste)


def test_fabrique_retient_cinq_facteurs_par_defaut():
    facteurs = [facteur(str(i), i / 10) for i in range(7)]
    explication = Explication.disponible(CONTEXTE, 0.0, facteurs)
    assert len(explication.facteurs) == 5
    assert explication.contribution_restante == 0.1


@pytest.mark.parametrize("max_facteurs", [0, -1, 1.5, True])
def test_limite_doit_etre_un_entier_strictement_positif(max_facteurs):
    with pytest.raises(ValueError, match="max_facteurs"):
        selectionner_facteurs([], max_facteurs=max_facteurs)


def test_cible_clinique_refusee_par_ce_contrat_de_demonstration():
    with pytest.raises(ErreurContratExplicabilite) as exc:
        ContexteExplication("model_v1", cible="cible")
    assert exc.value.motif is MotifIndisponibilite.MODELE_INCOMPATIBLE


@pytest.fixture
def demande():
    return DemandeExplication(
        modele=object(),
        metadonnees_modele={
            "modele": "XGBoost", "version": "model_v1", "cible": "cible_simulee",
            "colonnes_modele": ["age", "hba1c_derniere"],
        },
        contexte=CONTEXTE,
        ligne_brute={"age": 52, "hba1c_derniere": None},
        ligne_preparee={"age": 52.0, "hba1c_derniere": 7.1},
        features=("age", "hba1c_derniere"),
        parametres_prediction=ParametresPrediction(intervalle_iterations=(0, 200), marge_initiale=0.2),
    )


def test_demande_conserve_les_deux_lignes_et_les_parametres(demande):
    assert demande.ligne_brute["hba1c_derniere"] is None
    assert demande.ligne_preparee["hba1c_derniere"] == 7.1
    assert demande.max_facteurs == 5
    assert demande.parametres_prediction.intervalle_iterations == (0, 200)
    assert demande.parametres_prediction.marge_initiale == 0.2


@pytest.mark.parametrize(
    ("modifications", "motif"),
    [
        ({"features": ("hba1c_derniere", "age")}, MotifIndisponibilite.ORDRE_FEATURES_INCORRECT),
        ({"ligne_preparee": {"hba1c_derniere": 7.1, "age": 52.0}},
         MotifIndisponibilite.ORDRE_FEATURES_INCORRECT),
        ({"ligne_preparee": {"age": 52.0}}, MotifIndisponibilite.FEATURES_MANQUANTES),
        ({"ligne_preparee": {"age": 52.0, "hba1c_derniere": 7.1, "cible": 1}},
         MotifIndisponibilite.FEATURES_INATTENDUES),
        ({"modele": None}, MotifIndisponibilite.MODELE_INCOMPATIBLE),
    ],
)
def test_diagnostic_d_un_contrat_incompatible(demande, modifications, motif):
    with pytest.raises(ErreurContratExplicabilite) as exc:
        replace(demande, **modifications)
    assert exc.value.motif is motif


@pytest.mark.parametrize("intervalle", [(-1, 4), (4, 4), (4, 2), (0, 2.5)])
def test_intervalle_iterations_invalide_refuse(intervalle):
    with pytest.raises(ValueError, match="Intervalle"):
        ParametresPrediction(intervalle_iterations=intervalle)
