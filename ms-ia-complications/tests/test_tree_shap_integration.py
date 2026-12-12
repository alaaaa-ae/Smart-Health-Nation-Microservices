"""Validation native de V1 sur des lignes agrégées M2 entièrement fictives."""

from dataclasses import replace
from datetime import date
from hashlib import sha256
from io import BytesIO
import json
from math import fsum, isclose
from pathlib import Path
from types import SimpleNamespace
import warnings

import pytest

np = pytest.importorskip("numpy", reason="NumPy requis pour la validation native de V1")
pd = pytest.importorskip("pandas", reason="pandas requis pour le préparateur M2")
xgb = pytest.importorskip("xgboost", reason="XGBoost natif absent, utiliser le venv M4")
pytest.importorskip("sklearn", reason="scikit-learn requis pour le classifieur XGBoost V1")
joblib = pytest.importorskip("joblib", reason="joblib requis pour le chargement du modèle V1")
expit = pytest.importorskip("scipy.special", reason="SciPy requis pour le calcul de référence").expit

from app.explicabilite import ContexteExplication, DemandeExplication, MotifIndisponibilite
from app.features import catalogue
from app.features.medicaments import JOURS_ACTIF, JOURS_AN
from app.features.valeurs_manquantes import PreparateurValeursManquantes
from app.libelles_features import decrire_feature
from app.tree_shap import expliquer_prediction


MODELE = Path(__file__).resolve().parents[1] / "modele"
EMPREINTES = {
    "model_v1_cible_simulee.joblib": "705195c36e787ac891b22e21f987eb528cb63819861e3711d93ca37355cb2dcc",
    "preparateur_cible_simulee.json": "ef6b9c6bd0c60385370bd783835f6cd515b6fdfb12df9d4291ca4e1a6368c8f8",
    "model_v1_cible_simulee.json": "1df015a12e92d216ffaa015ffb6a45bc254f3cd5e0d4def8728ebf939f82c92b",
}
ANALYSES_A = {
    "hba1c": 7.2, "glycemie": 132, "creatinine": 1.04, "dfg": 84, "microalbuminurie": 24,
    "uree": 31, "potassium": 4.2, "ldl": 107, "hdl": 48, "cholesterol_total": 184,
    "triglycerides": 140, "pas": 130, "pad": 78, "imc": 28.4, "poids": 76,
    "frequence_cardiaque": 73, "hemoglobine": 13.8,
}
ANALYSES_C = {
    **ANALYSES_A, "hba1c": 9.6, "glycemie": 198, "creatinine": 1.55, "dfg": 51,
    "microalbuminurie": 105, "uree": 48, "ldl": 131, "hdl": 40, "cholesterol_total": 211,
    "triglycerides": 196, "pas": 146, "pad": 86, "imc": 32.1, "poids": 88,
    "frequence_cardiaque": 79, "hemoglobine": 12.1,
}
ANALYSES_MANQUANTES_B = ("hba1c", "dfg", "microalbuminurie", "ldl")


@pytest.fixture(scope="module")
def artefacts():
    contenus = {nom: (MODELE / nom).read_bytes() for nom in EMPREINTES}
    assert {nom: sha256(contenu).hexdigest() for nom, contenu in contenus.items()} == EMPREINTES
    with warnings.catch_warnings(record=True) as avertissements:
        warnings.simplefilter("always")
        # Désérialise uniquement les octets du joblib V1 dont l'empreinte vient d'être vérifiée.
        modele = joblib.load(BytesIO(contenus["model_v1_cible_simulee.joblib"]))
        preparateur = PreparateurValeursManquantes.charger(MODELE / "preparateur_cible_simulee.json")
        meta = json.loads(contenus["model_v1_cible_simulee.json"])
    assert isinstance(modele, xgb.XGBClassifier)
    booster = modele.get_booster()
    config = json.loads(booster.save_config())["learner"]
    features = tuple(meta["colonnes_modele"])
    assert (meta["modele"], meta["version"], meta["cible"], meta["seuil"]) == (
        "XGBoost", "model_v1", "cible_simulee", 0.35,
    )
    assert config["objective"]["name"] == modele.objective == "binary:logistic"
    assert config["generic_param"]["device"] == "cpu"
    assert tuple(modele.classes_) == (0, 1)
    assert len(features) == booster.num_features() == modele.n_features_in_ == 148
    assert features == tuple(booster.feature_names) == tuple(preparateur.colonnes_sortie)
    assert len(meta["colonnes_entree"]) == 170 and len(preparateur.retirees_) == 22
    assert set(meta["colonnes_entree"]) == set(features) | set(preparateur.retirees_)
    assert len(preparateur.medianes_) == 148 and not preparateur.indicateurs_
    arbres = len(booster.get_dump())
    assert arbres == booster.num_boosted_rounds() == meta["parametres"]["n_estimators"] == 200
    meilleure = booster.attr("best_iteration")
    plage = (0, arbres if meilleure is None else int(meilleure) + 1)
    print("4B_CHARGEMENT", json.dumps({
        "type": type(modele).__name__, "objectif": modele.objective, "classes": modele.classes_.tolist(),
        "arbres": arbres, "plage": plage, "best_iteration": meilleure, "seuil": meta["seuil"],
        "avertissements": [
            {"categorie": item.category.__name__, "message": str(item.message)} for item in avertissements
        ],
    }, ensure_ascii=True, allow_nan=False))

    with xgb.config_context(nthread=1):
        yield SimpleNamespace(
            modele=modele, booster=booster, preparateur=preparateur, meta=meta, features=features, plage=plage,
        )


def _ligne_m2(autre_profil):
    """Produit les agrégats de trois jours fictifs pour chaque analyse."""
    centres = ANALYSES_C if autre_profil else ANALYSES_A
    jours = (345, 170, 15) if autre_profil else (360, 180, 30)
    positifs = (
        {"diabete_type2", "hypertension", "hyperlipidemie", "obesite"}
        if autre_profil else {"diabete_type2", "hypertension"}
    )
    expositions = {"metformine": (520, 340, 80), "statine": (90,), "iec": (100,)}
    if autre_profil:
        expositions.update(metformine=(680, 390, 120, 25), agoniste_glp1=(280, 60))
    ligne = {
        "age": 70 if autre_profil else 54,
        "sexe_homme": 0 if autre_profil else 1,
        "diabete_anciennete_ans": 16 if autre_profil else 6,
        "nb_comorbidites": len(positifs - {"diabete_type2"}),
    }
    for analyse in catalogue.ANALYSES:
        derniere = centres[analyse.nom]
        pente = derniere * (0.08 if autre_profil else -0.04)
        valeurs = [derniere + pente * (jours[-1] - jour) / 365.25 for jour in jours]
        assert all(analyse.minimum <= v <= analyse.maximum for v in valeurs)
        stats = {
            "derniere": derniere, "moyenne": fsum(valeurs) / len(valeurs),
            "min": min(valeurs), "max": max(valeurs), "pente_an": pente,
            "nb": len(valeurs), "jours_depuis": jours[-1],
        }
        ligne.update({f"{analyse.nom}_{suffixe}": valeur for suffixe, valeur in stats.items()})
    for nom in catalogue.COMORBIDITES:
        ligne[f"atcd_{nom}"] = int(nom in positifs)
    for classe in catalogue.CLASSES_MEDICAMENTS:
        dates = expositions.get(classe, ())
        ligne[f"med_{classe}_actif"] = int(any(jour <= JOURS_ACTIF for jour in dates))
        ligne[f"med_{classe}_nb"] = len(dates)
    antidiabetiques = sorted({j for c in catalogue.ANTIDIABETIQUES for j in expositions.get(c, ())})
    recentes = {c for c, dates in expositions.items() if min(dates) <= JOURS_ACTIF}
    ligne.update(
        med_nb_classes_actives=len(recentes),
        med_nb_codes_actifs=len(recentes),  # Un code fictif distinct par classe utilisée.
        antidiabetiques_nb_classes_actives=len(recentes & catalogue.ANTIDIABETIQUES),
        antidiabetiques_jours_depuis=min(antidiabetiques),
        antidiabetiques_renouvellements_an=sum(j <= JOURS_AN for j in antidiabetiques),
        antidiabetiques_ecart_max_jours=max(np.diff([0, *antidiabetiques])),
        antidiabetiques_pdc=0.6,  # Hypothèse fictive sur une colonne retirée de V1.
    )
    return ligne


def _cas_fictifs():
    a = _ligne_m2(autre_profil=False)
    b = a.copy()
    for nom in ANALYSES_MANQUANTES_B:
        for suffixe in ("derniere", "moyenne", "min", "max", "pente_an", "jours_depuis"):
            b[f"{nom}_{suffixe}"] = np.nan
        b[f"{nom}_nb"] = 0
    return {"A": a, "B": b, "C": _ligne_m2(autre_profil=True)}


@pytest.fixture(scope="module")
def references(artefacts):
    mesures = {}
    for cas, ligne in _cas_fictifs().items():
        entrees = artefacts.meta["colonnes_entree"]
        assert set(ligne) == set(entrees) and len(ligne) == 170
        brute = pd.DataFrame([ligne], columns=entrees, dtype="float64")
        preparee = artefacts.preparateur.transform(brute)
        assert preparee.shape == (1, 148) and tuple(preparee.columns) == artefacts.features
        assert np.isfinite(preparee.to_numpy()).all()

        matrice = xgb.DMatrix(preparee, missing=artefacts.modele.missing, nthread=1)
        options = {"iteration_range": artefacts.plage, "validate_features": True}
        colonne_positive, = np.flatnonzero(artefacts.modele.classes_ == 1)
        probabilite = float(artefacts.modele.predict_proba(preparee, **options)[0, colonne_positive])
        probabilite_defaut = float(artefacts.modele.predict_proba(preparee)[0, colonne_positive])
        assert isclose(probabilite, probabilite_defaut, rel_tol=0.0, abs_tol=3e-6)
        marge = float(artefacts.booster.predict(matrice, output_margin=True, **options)[0])
        probabilite_booster = float(artefacts.booster.predict(matrice, **options)[0])
        shap = artefacts.booster.predict(matrice, pred_contribs=True, approx_contribs=False, **options)
        assert shap.shape == (1, 149) and np.isfinite(shap).all()
        contributions = dict(zip(artefacts.features, map(float, shap[0, :-1]), strict=True))
        biais = float(shap[0, -1])
        reconstruite = fsum((biais, *contributions.values()))
        demande = DemandeExplication(
            modele=artefacts.modele, metadonnees_modele=artefacts.meta,
            contexte=ContexteExplication(artefacts.meta["version"], cible=artefacts.meta["cible"],
                                         date_reference=date(2021, 1, 1)),
            ligne_brute=brute.iloc[0].to_dict(), ligne_preparee=preparee.iloc[0].to_dict(),
            features=artefacts.features,
        )
        mesures[cas] = SimpleNamespace(
            demande=demande, contributions=contributions, biais=biais, marge=marge,
            marge_reconstruite=reconstruite, probabilite=probabilite, probabilite_booster=probabilite_booster,
            probabilite_reconstruite=float(expit(reconstruite)),
        )
    return mesures


@pytest.mark.parametrize("cas", ("A", "B", "C"))
def test_fidelite_native(artefacts, references, cas):
    reference = references[cas]
    explication = expliquer_prediction(reference.demande, probabilite_predite=reference.probabilite)
    marge_affichee = None
    if explication.statut == "disponible":
        marge_affichee = fsum((explication.marge_reference, explication.contribution_restante,
                               *(fac.contribution for fac in explication.facteurs)))
    print("4B_FIDELITE", json.dumps({
        "cas": cas, "features": len(reference.demande.features), "contributions": len(reference.contributions),
        "classe_seuil": int(reference.probabilite >= artefacts.meta["seuil"]),
        "marge_native": reference.marge, "marge_reconstruite": reference.marge_reconstruite,
        "ecart_marge": abs(reference.marge - reference.marge_reconstruite),
        "probabilite_native": reference.probabilite, "probabilite_booster": reference.probabilite_booster,
        "probabilite_reconstruite": reference.probabilite_reconstruite,
        "ecart_probabilite": abs(reference.probabilite - reference.probabilite_reconstruite),
        "ecart_recomposition": None if marge_affichee is None else abs(marge_affichee - reference.marge_reconstruite),
        "statut": explication.statut, "motif": explication.motif_indisponibilite,
    }, ensure_ascii=True, allow_nan=False))
    assert isclose(reference.marge, reference.marge_reconstruite, abs_tol=1e-5, rel_tol=2e-6)
    assert isclose(reference.probabilite, reference.probabilite_reconstruite, abs_tol=3e-6, rel_tol=0)
    assert isclose(reference.probabilite_booster, reference.probabilite_reconstruite, abs_tol=3e-6, rel_tol=0)
    assert explication.statut == "disponible", explication.motif_indisponibilite
    assert isclose(marge_affichee, reference.marge_reconstruite, abs_tol=1e-12, rel_tol=1e-12)

    tri = sorted(reference.contributions, key=lambda nom: (-abs(reference.contributions[nom]), nom))
    assert [fac.feature for fac in explication.facteurs] == tri[:5]
    assert isclose(explication.marge_reference, reference.biais, abs_tol=1e-12, rel_tol=1e-12)
    assert isclose(explication.contribution_restante, fsum(reference.contributions[nom] for nom in tri[5:]),
                   abs_tol=1e-12, rel_tol=1e-12)
    for fac in explication.facteurs:
        definition = decrire_feature(fac.feature)
        brute = reference.demande.ligne_brute[fac.feature]
        assert fac.libelle == definition.libelle and fac.unite_clinique == definition.unite
        assert fac.contribution == reference.contributions[fac.feature]
        assert fac.sens == {1.0: "augmente_le_score", -1.0: "diminue_le_score", 0.0: "neutre"}[
            float(np.sign(reference.contributions[fac.feature]))
        ]
        if np.isnan(brute):
            assert fac.valeur_clinique is None and fac.origine_valeur == "imputee"
        else:
            assert fac.valeur_clinique == brute and fac.origine_valeur == "disponible"

    serialise = json.dumps(explication.vers_dict(), ensure_ascii=True, allow_nan=False)
    contenu = json.loads(serialise)
    assert (contenu["modele_version"], contenu["cible"], contenu["usage"], contenu["classe_expliquee"],
            contenu["methode"], contenu["echelle_contribution"]) == (
        "model_v1", "cible_simulee", "demonstration", 1, "tree_shap_xgboost", "log_odds",
    )
    if cas in {"A", "B"}:
        print(f"4B_JSON_{cas}", serialise)


def test_imputations_b_et_recalcul_a_c(artefacts, references):
    b = references["B"]
    imputees = {nom for nom in artefacts.features if np.isnan(b.demande.ligne_brute[nom])}
    assert len(imputees) == 24
    assert all(b.demande.ligne_preparee[nom] == artefacts.preparateur.medianes_[nom] for nom in imputees)
    demande_integrale = replace(b.demande, max_facteurs=len(artefacts.features))
    explication = expliquer_prediction(demande_integrale, probabilite_predite=b.probabilite)
    assert explication.statut == "disponible", explication.motif_indisponibilite
    assert {fac.feature: fac.contribution for fac in explication.facteurs} == b.contributions
    assert {fac.feature for fac in explication.facteurs if fac.origine_valeur == "imputee"} == imputees
    assert all(fac.valeur_clinique is None for fac in explication.facteurs if fac.feature in imputees)
    assert references["A"].contributions != references["C"].contributions
    print("4B_IMPUTATIONS", json.dumps({nom: b.demande.ligne_preparee[nom]
                                       for nom in sorted(imputees)}, allow_nan=False))


@pytest.mark.parametrize(("erreur", "motif"), [
    ("ordre", MotifIndisponibilite.ORDRE_FEATURES_INCORRECT),
    ("manquante", MotifIndisponibilite.FEATURES_MANQUANTES),
    ("supplementaire", MotifIndisponibilite.FEATURES_INATTENDUES),
    ("infini", MotifIndisponibilite.ERREUR_CALCUL),
    ("score", MotifIndisponibilite.ECHEC_FIDELITE),
])
def test_rejets_d(references, erreur, motif):
    a = references["A"]
    ligne = dict(a.demande.ligne_preparee)
    demande = replace(a.demande, ligne_preparee=ligne)
    probabilite = a.probabilite
    if erreur == "ordre":
        items = list(ligne.items())
        ligne.clear()
        ligne.update(reversed(items))
    elif erreur == "manquante":
        del ligne["age"]
    elif erreur == "supplementaire":
        ligne["feature_en_trop"] = 0.0
    elif erreur == "infini":
        ligne["age"] = float("inf")
    else:
        probabilite = 0.0 if probabilite >= 0.5 else 1.0
    explication = expliquer_prediction(demande, probabilite_predite=probabilite)
    assert explication.statut == "indisponible"
    assert explication.motif_indisponibilite is motif
    assert explication.facteurs == () and explication.marge_reference is None
    assert explication.contribution_restante is None
    json.dumps(explication.vers_dict(), allow_nan=False)
    print("4B_REJET", erreur, explication.motif_indisponibilite.value)
