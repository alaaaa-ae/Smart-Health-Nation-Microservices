"""Interface d'explicabilité des prédictions (branchement du module M4 Tree SHAP)."""

from __future__ import annotations

from typing import Any

import numpy as np
import pandas as pd

from app.explicabilite import ContexteExplication, DemandeExplication
from app.schemas import FacteurExplicatif
from app.tree_shap import expliquer_prediction as expliquer_tree_shap


def _extraire_importances(model: Any) -> np.ndarray | None:
    if hasattr(model, "feature_importances_"):
        return np.asarray(model.feature_importances_, dtype=float)
    if hasattr(model, "coef_"):
        return np.asarray(model.coef_[0], dtype=float)
    if hasattr(model, "named_steps") and "clf" in model.named_steps:
        return _extraire_importances(model.named_steps["clf"])
    return None


def _expliquer_par_tree_shap(
    model: Any,
    X_pret: pd.DataFrame,
    features_brutes: dict[str, float | None],
    metadata: dict[str, Any],
    probabilite_predite: float | None,
    top_k: int,
) -> list[FacteurExplicatif] | None:
    if metadata.get("modele") != "XGBoost" or metadata.get("cible") != "cible_simulee":
        return None

    colonnes_modele = list(X_pret.columns)
    ligne_preparee = {col: float(X_pret.iloc[0][col]) for col in colonnes_modele}
    contexte = ContexteExplication(
        modele_version=str(metadata.get("version", "model_v1")),
        cible="cible_simulee",
    )
    demande = DemandeExplication(
        modele=model,
        metadonnees_modele={**metadata, "colonnes_modele": colonnes_modele},
        contexte=contexte,
        ligne_brute=features_brutes,
        ligne_preparee=ligne_preparee,
        features=tuple(colonnes_modele),
        max_facteurs=top_k,
    )
    explication = expliquer_tree_shap(demande, probabilite_predite=probabilite_predite)
    if explication.statut != "disponible":
        return None

    resultats: list[FacteurExplicatif] = []
    for facteur in explication.facteurs:
        impact = (
            "augmente_risque"
            if facteur.contribution > 0
            else ("diminue_risque" if facteur.contribution < 0 else "neutre")
        )
        valeur = (
            float(facteur.valeur_clinique)
            if isinstance(facteur.valeur_clinique, (int, float))
            and not isinstance(facteur.valeur_clinique, bool)
            else features_brutes.get(facteur.feature)
        )
        unite = f" ({facteur.unite_clinique})" if facteur.unite_clinique else ""
        resultats.append(
            FacteurExplicatif(
                variable=facteur.feature,
                valeur=valeur,
                contribution=round(float(facteur.contribution), 6),
                impact=impact,
                description=f"{facteur.libelle}{unite} [{facteur.origine_valeur.value}]",
            )
        )
    return resultats


def expliquer_prediction(
    model: Any,
    X_pret: pd.DataFrame,
    features_brutes: dict[str, float | None],
    *,
    metadata: dict[str, Any] | None = None,
    probabilite_predite: float | None = None,
    top_k: int = 5,
) -> list[FacteurExplicatif]:
    """
    Retourne les principaux facteurs expliquant la prédiction.

    Utilise le module M4 Tree SHAP (``app.tree_shap``) pour les modèles XGBoost
    compatibles, et se replie sur les importances du modèle dans les autres cas.
    """
    if metadata is not None:
        facteurs_shap = _expliquer_par_tree_shap(
            model, X_pret, features_brutes, metadata, probabilite_predite, top_k
        )
        if facteurs_shap is not None:
            return facteurs_shap

    importances = _extraire_importances(model)
    if importances is None:
        return []

    colonnes = list(X_pret.columns)
    fournies = set(features_brutes.keys())
    paires = [
        (col, float(imp))
        for col, imp in zip(colonnes, importances)
        if not col.startswith("manquant_") and col in fournies
    ]
    if not paires:
        paires = [
            (col, float(imp))
            for col, imp in zip(colonnes, importances)
            if not col.startswith("manquant_")
        ]

    paires.sort(key=lambda item: abs(item[1]), reverse=True)
    resultats: list[FacteurExplicatif] = []
    for col, imp in paires[:top_k]:
        impact = "augmente_risque" if imp > 0 else ("diminue_risque" if imp < 0 else "neutre")
        resultats.append(
            FacteurExplicatif(
                variable=col,
                valeur=features_brutes.get(col),
                contribution=round(imp, 6),
                impact=impact,
                description="Importance globale du modèle (repli)",
            )
        )
    return resultats
