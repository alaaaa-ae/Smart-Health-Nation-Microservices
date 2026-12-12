"""Explication locale à partir d'un XGBClassifier déjà entraîné et chargé."""

from __future__ import annotations

import json
from math import exp, fsum, isclose, isinf, isnan
from numbers import Real
from typing import NamedTuple

import numpy as np
from pandas import NA

from app.explicabilite import (
    DemandeExplication,
    ErreurContratExplicabilite,
    Explication,
    FacteurExplicatif,
    MotifIndisponibilite as Motif,
    OrigineValeur,
    _verifier_features,
    selectionner_facteurs,
)
from app.features.valeurs_manquantes import PREFIXE_INDICATEUR
from app.libelles_features import FeatureInconnue, decrire_feature, presenter_valeur, verifier_couverture

# Les prédictions et contributions natives sont en float32.
TOL_MARGE_ABS = 1e-5
TOL_MARGE_REL = 2e-6
TOL_PROBABILITE_ABS = 3e-6
# La sélection et son reste sont additionnés côté Python en float64.
TOL_RECOMPOSITION = 1e-12
_MAX_FLOAT32 = float(np.finfo(np.float32).max)


class _ContributionNative(NamedTuple):
    feature: str
    contribution: float


def sigmoide(marge: float) -> float:
    """Évalue la sigmoïde sans débordement, même pour une grande marge négative."""
    if marge >= 0:
        return 1.0 / (1.0 + exp(-marge))
    exponentielle = exp(marge)
    return exponentielle / (1.0 + exponentielle)


def _charger_xgboost():
    try:
        import xgboost
    except (ImportError, OSError) as exc:
        raise ErreurContratExplicabilite(Motif.ERREUR_CALCUL, "XGBoost est indisponible.") from exc
    return xgboost


def _booster_verifie(demande: DemandeExplication, xgb):
    modele = demande.modele
    if not isinstance(modele, xgb.XGBClassifier):
        raise ErreurContratExplicabilite(Motif.MODELE_INCOMPATIBLE, "Un XGBClassifier est requis.")
    try:
        booster = modele.get_booster()
    except ValueError as exc:
        raise ErreurContratExplicabilite(Motif.MODELE_INCOMPATIBLE, "Modèle XGBoost non ajusté.") from exc
    if not isinstance(booster, xgb.Booster):
        raise ErreurContratExplicabilite(Motif.MODELE_INCOMPATIBLE, "Booster XGBoost incompatible.")

    # La marge binary:logistic vise la classe 1. Les classes doivent le confirmer.
    classes = np.asarray(modele.classes_)
    if classes.dtype.kind not in "iu" or not np.array_equal(classes, [0, demande.contexte.classe_expliquee]):
        raise ErreurContratExplicabilite(Motif.MODELE_INCOMPATIBLE, "Ordre des classes binaires incompatible.")
    try:
        configuration = json.loads(booster.save_config())["learner"]
        objectif = configuration["objective"]["name"]
        famille = configuration["gradient_booster"]["name"]
        cibles = configuration["learner_model_param"].get("num_target", "1")
    except (KeyError, TypeError, json.JSONDecodeError) as exc:
        raise ErreurContratExplicabilite(Motif.MODELE_INCOMPATIBLE, "Configuration du Booster illisible.") from exc
    if objectif != "binary:logistic" or famille not in {"gbtree", "dart"} or cibles not in (1, "1"):
        raise ErreurContratExplicabilite(Motif.MODELE_INCOMPATIBLE, "Objectif ou famille XGBoost incompatible.")
    if booster.num_features() != len(demande.features):
        raise ErreurContratExplicabilite(Motif.MODELE_INCOMPATIBLE, "Nombre de features différent du Booster.")
    if booster.feature_names is not None:
        _verifier_features(tuple(booster.feature_names), demande.features)
    if any(type_ in {"c", "categorical"} for type_ in (booster.feature_types or ())):
        raise ErreurContratExplicabilite(Motif.MODELE_INCOMPATIBLE, "Le modèle M4 attend des features numériques.")
    return booster


def _plage_iterations(demande: DemandeExplication, booster) -> tuple[int, int]:
    plage = demande.parametres_prediction.intervalle_iterations
    if plage is None:
        best_iteration = booster.attr("best_iteration")
        if best_iteration is None:
            return (0, 0)
        try:
            meilleure = int(best_iteration)
        except (TypeError, ValueError) as exc:
            raise ErreurContratExplicabilite(Motif.MODELE_INCOMPATIBLE, "best_iteration invalide.") from exc
        if meilleure < 0:
            raise ErreurContratExplicabilite(Motif.MODELE_INCOMPATIBLE, "best_iteration invalide.")
        plage = (0, meilleure + 1)
    if plage[1] > booster.num_boosted_rounds():
        raise ErreurContratExplicabilite(Motif.MODELE_INCOMPATIBLE, "Plage hors des itérations disponibles.")
    return plage


def _nombre_xgboost(valeur: object) -> float:
    if not isinstance(valeur, Real):
        raise ErreurContratExplicabilite(Motif.ERREUR_CALCUL, "Une ligne doit contenir des scalaires numériques.")
    try:
        nombre = float(valeur)
    except OverflowError as exc:
        raise ErreurContratExplicabilite(Motif.ERREUR_CALCUL, "Valeur hors du domaine float32.") from exc
    if isinf(nombre) or abs(nombre) > _MAX_FLOAT32:
        raise ErreurContratExplicabilite(Motif.ERREUR_CALCUL, "Valeur hors du domaine float32.")
    return nombre


def _valeur_brute_manquante(valeur: object) -> bool:
    return valeur is None or valeur is NA or isnan(_nombre_xgboost(valeur))


def _ligne_et_origines(
    demande: DemandeExplication, marqueur: float,
) -> tuple[np.ndarray, dict[str, OrigineValeur]]:
    ligne = np.asarray([[_nombre_xgboost(demande.ligne_preparee[nom]) for nom in demande.features]],
                       dtype=np.float32)
    origines = {}
    for nom, preparee in zip(demande.features, ligne[0], strict=True):
        manquante_modele = isnan(preparee) or preparee == marqueur
        if nom.startswith(PREFIXE_INDICATEUR):
            source = nom.removeprefix(PREFIXE_INDICATEUR)
            attendu = _valeur_brute_manquante(demande.ligne_brute.get(source))
            if manquante_modele or preparee != int(attendu):
                raise ErreurContratExplicabilite(Motif.ERREUR_CALCUL, "Indicateur de disponibilité incohérent.")
            origines[nom] = OrigineValeur.DISPONIBLE
            continue

        brute = demande.ligne_brute.get(nom)
        if _valeur_brute_manquante(brute):
            origines[nom] = OrigineValeur.MANQUANTE if manquante_modele else OrigineValeur.IMPUTEE
        elif np.float32(_nombre_xgboost(brute)) != preparee:
            raise ErreurContratExplicabilite(Motif.ERREUR_CALCUL, "Lignes brute et préparée incohérentes.")
        else:
            origines[nom] = OrigineValeur.MANQUANTE if manquante_modele else OrigineValeur.DISPONIBLE
    return ligne, origines


def _sortie_binaire(sortie: object, largeur: int, *, contributions: bool = False) -> np.ndarray:
    """Accepte une seule ligne et un seul groupe de sortie."""
    formes = ((1, largeur), (1, 1, largeur)) if contributions else ((1,), (1, 1))
    try:
        tableau = np.asarray(sortie)
    except ValueError as exc:
        raise ErreurContratExplicabilite(Motif.MODELE_INCOMPATIBLE, "Sortie XGBoost irrégulière.") from exc
    if tableau.shape not in formes or tableau.dtype.kind not in "fiu":
        raise ErreurContratExplicabilite(Motif.MODELE_INCOMPATIBLE, "Dimensions de sortie XGBoost incompatibles.")
    if not np.isfinite(tableau).all():
        motif = Motif.CONTRIBUTIONS_NON_FINIES if contributions else Motif.ECHEC_FIDELITE
        raise ErreurContratExplicabilite(motif, "Sortie XGBoost non finie.")
    return tableau.reshape(largeur)


def _proba_concordante(probabilite: float, reference: float) -> bool:
    return 0.0 <= reference <= 1.0 and isclose(
        probabilite, reference, rel_tol=0.0, abs_tol=TOL_PROBABILITE_ABS,
    )


def _verifier_fidelite(
    valeurs: np.ndarray, marge_native: float, probabilite_native: float, probabilite_predite: float | None,
) -> float:
    try:
        marge = fsum(float(valeur) for valeur in valeurs)
    except OverflowError as exc:
        raise ErreurContratExplicabilite(Motif.CONTRIBUTIONS_NON_FINIES, "Marge reconstruite non finie.") from exc
    if not isclose(marge, marge_native, rel_tol=TOL_MARGE_REL, abs_tol=TOL_MARGE_ABS):
        raise ErreurContratExplicabilite(Motif.ECHEC_FIDELITE, "Marge reconstruite incohérente.")
    probabilite = sigmoide(marge)
    if not _proba_concordante(probabilite, probabilite_native):
        raise ErreurContratExplicabilite(Motif.ECHEC_FIDELITE, "Probabilité native incohérente.")
    if probabilite_predite is not None and (
        not isinstance(probabilite_predite, Real)
        or isinstance(probabilite_predite, bool)
        or not _proba_concordante(probabilite, probabilite_predite)
    ):
        raise ErreurContratExplicabilite(Motif.ECHEC_FIDELITE, "Probabilité fournie incohérente.")
    return marge


def _presenter_facteur(
    contribution: _ContributionNative, demande: DemandeExplication, origine: OrigineValeur,
) -> FacteurExplicatif:
    nom = contribution.feature
    info = decrire_feature(nom)
    brute = demande.ligne_preparee[nom] if info.type_valeur == "indicateur_disponibilite" else (
        demande.ligne_brute.get(nom)
    )
    try:
        valeur = presenter_valeur(nom, brute, origine)
    except ValueError as exc:
        raise ErreurContratExplicabilite(Motif.ERREUR_CALCUL, "Valeur clinique incompatible.") from exc
    return FacteurExplicatif(
        nom, info.libelle, valeur.valeur_clinique, valeur.unite_clinique,
        valeur.origine_valeur, contribution.contribution,
    )


def _expliquer(demande: DemandeExplication, xgb, probabilite_predite: float | None) -> Explication:
    booster = _booster_verifie(demande, xgb)
    plage = _plage_iterations(demande, booster)
    parametres = demande.parametres_prediction
    marqueur = parametres.marqueur_manquant
    if marqueur is None:
        marqueur = demande.modele.missing
    marqueur = float("nan") if marqueur is None else float(np.float32(_nombre_xgboost(marqueur)))
    base_margin = None if parametres.marge_initiale is None else [
        _nombre_xgboost(parametres.marge_initiale)
    ]
    ligne, origines = _ligne_et_origines(demande, marqueur)
    matrice = xgb.DMatrix(
        ligne, feature_names=list(demande.features), missing=marqueur, base_margin=base_margin, nthread=1,
    )
    options = {"iteration_range": plage, "validate_features": True, "training": False}

    # L'attribution native accepte une borne haute. Pour un début non nul,
    # le Booster tranché contient précisément les arbres à expliquer.
    debut, fin = plage
    attribution = booster[debut:fin] if debut else booster
    options_attribution = {**options, "iteration_range": (0, 0)} if debut else options
    sortie = attribution.predict(matrice, pred_contribs=True, approx_contribs=False, **options_attribution)
    valeurs = _sortie_binaire(sortie, len(demande.features) + 1, contributions=True)
    marge_native, = _sortie_binaire(booster.predict(matrice, output_margin=True, **options), 1)
    probabilite_native, = _sortie_binaire(booster.predict(matrice, **options), 1)
    marge = _verifier_fidelite(valeurs, marge_native, probabilite_native, probabilite_predite)

    biais = float(valeurs[-1])
    contributions = (_ContributionNative(nom, float(valeur))
                     for nom, valeur in zip(demande.features, valeurs[:-1], strict=True))
    retenues, reste = selectionner_facteurs(contributions, demande.max_facteurs)
    marge_affichee = fsum((biais, reste, *(item.contribution for item in retenues)))
    if not isclose(marge_affichee, marge, rel_tol=TOL_RECOMPOSITION, abs_tol=TOL_RECOMPOSITION):
        raise ErreurContratExplicabilite(Motif.ECHEC_FIDELITE, "Facteurs et reste incohérents.")
    facteurs = tuple(_presenter_facteur(item, demande, origines[item.feature]) for item in retenues)
    return Explication(demande.contexte, "disponible", biais, reste, facteurs)


def expliquer_prediction(
    demande: DemandeExplication, *, probabilite_predite: float | None = None,
) -> Explication:
    """Explique la probabilité native, avec contrôle du score de l'appelant si fourni."""
    try:
        demande.verifier()
        if verifier_couverture(demande.features).inconnues:
            raise ErreurContratExplicabilite(Motif.FEATURES_INATTENDUES, "Feature sans présentation M4.")
        xgb = _charger_xgboost()
        try:
            return _expliquer(demande, xgb, probabilite_predite)
        except xgb.core.XGBoostError:
            return Explication.indisponible(demande.contexte, Motif.ERREUR_CALCUL)
    except ErreurContratExplicabilite as exc:
        return Explication.indisponible(demande.contexte, exc.motif)
    except FeatureInconnue:
        return Explication.indisponible(demande.contexte, Motif.FEATURES_INATTENDUES)
