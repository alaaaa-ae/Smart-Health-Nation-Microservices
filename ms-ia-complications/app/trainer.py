"""Service d'entraînement et d'évaluation du modèle pour POST /models/train."""

from __future__ import annotations

from pathlib import Path
from typing import Any

from sklearn.ensemble import RandomForestClassifier
from sklearn.linear_model import LogisticRegression
from sklearn.metrics import (
    average_precision_score,
    f1_score,
    precision_score,
    recall_score,
    roc_auc_score,
)
from sklearn.model_selection import train_test_split
from sklearn.pipeline import Pipeline
from sklearn.preprocessing import StandardScaler
from xgboost import XGBClassifier

from app.features.construire import ENTREE_DEFAUT, jeu_entrainement
from app.features.valeurs_manquantes import PreparateurValeursManquantes
from app.registry import ModelRegistry
from app.schemas import ModelInfo, TrainRequest


def _construire_estimateur(
    algorithme: str, random_state: int
) -> tuple[str, dict[str, Any], Any]:
    if algorithme == "xgboost":
        params = {
            "n_estimators": 200,
            "max_depth": 3,
            "learning_rate": 0.05,
            "subsample": 0.9,
            "colsample_bytree": 0.9,
            "min_child_weight": 5,
            "random_state": random_state,
            "eval_metric": "logloss",
        }
        return "XGBoost", params, XGBClassifier(**params)

    if algorithme == "logistic_regression":
        params = {"max_iter": 1000, "class_weight": "balanced", "random_state": random_state}
        modele = Pipeline([
            ("scaler", StandardScaler()),
            ("clf", LogisticRegression(**params)),
        ])
        return "LogisticRegression", params, modele

    if algorithme == "random_forest":
        params = {
            "n_estimators": 200,
            "max_depth": 6,
            "class_weight": "balanced",
            "random_state": random_state,
        }
        return "RandomForest", params, RandomForestClassifier(**params)

    raise ValueError(f"Algorithme non pris en charge : {algorithme}")


def entrainer_modele(requete: TrainRequest, registry: ModelRegistry) -> ModelInfo:
    """Exécute le pipeline complet M2 -> préparation -> entraînement -> sauvegarde versionnée."""
    dossier = Path(requete.dossier_donnees) if requete.dossier_donnees else ENTREE_DEFAUT
    if not dossier.exists():
        raise FileNotFoundError(f"Dossier de données introuvable : {dossier}")

    X, y = jeu_entrainement(
        dossier=dossier,
        simulee=(requete.cible == "cible_simulee"),
    )

    X_train, X_test, y_train, y_test = train_test_split(
        X,
        y,
        test_size=requete.test_size,
        random_state=requete.random_state,
        stratify=y,
    )

    preparateur = PreparateurValeursManquantes().fit(X_train)
    X_train_pret = preparateur.transform(X_train)
    X_test_pret = preparateur.transform(X_test)

    modele_nom, parametres, estimateur = _construire_estimateur(
        requete.algorithme, requete.random_state
    )
    estimateur.fit(X_train_pret, y_train)

    probas_test = estimateur.predict_proba(X_test_pret)[:, 1]
    preds_test = (probas_test >= requete.seuil).astype(int)

    metriques_test = {
        "AUC": float(roc_auc_score(y_test, probas_test)),
        "AP (précision-rappel)": float(average_precision_score(y_test, probas_test)),
        "Rappel": float(recall_score(y_test, preds_test, zero_division=0)),
        "Précision": float(precision_score(y_test, preds_test, zero_division=0)),
        "F1": float(f1_score(y_test, preds_test, zero_division=0)),
    }

    version = registry.next_version()
    return registry.save_model(
        version=version,
        cible=requete.cible,
        modele_nom=modele_nom,
        parametres=parametres,
        seuil=requete.seuil,
        colonnes_entree=list(preparateur.colonnes_ or []),
        metriques_test=metriques_test,
        model=estimateur,
        preparateur=preparateur,
        activer=requete.activer,
    )
