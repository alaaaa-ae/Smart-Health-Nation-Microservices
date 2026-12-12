"""Schémas Pydantic et validation des entrées/sorties de l'API ms-ia-complications."""

from __future__ import annotations

import math
from typing import Any, Literal

from pydantic import BaseModel, ConfigDict, Field, field_validator


class TrainRequest(BaseModel):
    """Paramètres d'entraînement d'une nouvelle version du modèle."""

    model_config = ConfigDict(extra="forbid")

    cible: Literal["cible_simulee", "cible"] = Field(
        default="cible_simulee",
        description="Cible d'entraînement : 'cible_simulee' (démonstration) ou 'cible' (OMOP).",
    )
    algorithme: Literal["xgboost", "logistic_regression", "random_forest"] = Field(
        default="xgboost",
        description="Algorithme de classification binaire à entraîner.",
    )
    seuil: float = Field(
        default=0.35,
        ge=0.05,
        le=0.95,
        description="Seuil de décision sur la probabilité prédite.",
    )
    test_size: float = Field(
        default=0.2,
        ge=0.1,
        le=0.4,
        description="Proportion du jeu de test (stratifié).",
    )
    random_state: int = Field(
        default=42,
        ge=0,
        description="Graine aléatoire pour la reproductibilité.",
    )
    dossier_donnees: str | None = Field(
        default=None,
        description="Chemin optionnel vers le dossier des CSV de M1 (défaut : dataset/output).",
    )
    activer: bool = Field(
        default=True,
        description="Définir la nouvelle version entraînée comme modèle actif.",
    )


class ModelInfo(BaseModel):
    """Métadonnées d'une version de modèle enregistrée."""

    version: str
    cible: str
    modele: str
    seuil: float
    colonnes_entree: list[str]
    nb_colonnes_entree: int
    metriques_test: dict[str, float] = Field(default_factory=dict)
    actif: bool = False
    cree_le: str | None = None


class ModelsListResponse(BaseModel):
    """Réponse de GET /models listant toutes les versions disponibles."""

    modele_actif: str | None
    total: int
    modeles: list[ModelInfo]


class TrainResponse(BaseModel):
    """Réponse de POST /models/train."""

    statut: Literal["trained"] = "trained"
    modele: ModelInfo


class PredictRequest(BaseModel):
    """Requête de prédiction du risque de complication pour un patient."""

    model_config = ConfigDict(extra="forbid")

    patient_id: str | int | None = Field(
        default=None,
        description="Identifiant optionnel du patient (non utilisé comme feature).",
    )
    version_modele: str | None = Field(
        default=None,
        min_length=1,
        description="Version de modèle demandée (ex. 'model_v1'). Par défaut : modèle actif.",
    )
    features: dict[str, float | int | bool | None] = Field(
        ...,
        min_length=1,
        description="Dictionnaire des variables cliniques du patient (pipeline M2).",
    )

    @field_validator("features")
    @classmethod
    def valider_valeurs_features(
        cls, valeur: dict[str, float | int | bool | None]
    ) -> dict[str, float | None]:
        """Vérifie que chaque feature est finie et respecte les bornes cliniques de base."""
        nettoyees: dict[str, float | None] = {}
        for cle, brut in valeur.items():
            if brut is None:
                nettoyees[cle] = None
                continue
            if isinstance(brut, bool):
                num = float(int(brut))
            else:
                num = float(brut)
            if not math.isfinite(num):
                raise ValueError(f"La variable '{cle}' doit être un nombre fini.")
            if cle == "age" and not (0.0 <= num <= 120.0):
                raise ValueError("La variable 'age' doit être comprise entre 0 et 120.")
            if cle == "sexe_homme" and num not in (0.0, 1.0):
                raise ValueError("La variable 'sexe_homme' doit valoir 0 ou 1.")
            if (cle.endswith("_nb") or cle.endswith("_jours_depuis") or cle == "diabete_anciennete_ans") and num < 0:
                raise ValueError(f"La variable '{cle}' ne peut pas être négative.")
            nettoyees[cle] = num
        return nettoyees


class FacteurExplicatif(BaseModel):
    """Un facteur contribuant à la prédiction (interface compatible M4)."""

    variable: str
    valeur: float | None = None
    contribution: float
    impact: Literal["augmente_risque", "diminue_risque", "neutre"]
    description: str | None = None


class PredictResponse(BaseModel):
    """Réponse de POST /predict avec score de risque et facteurs explicatifs."""

    patient_id: str | int | None = None
    version_modele: str
    cible: str
    probabilite_complication: float = Field(..., ge=0.0, le=1.0)
    risque_eleve: bool
    niveau_risque: Literal["FAIBLE", "MODERE", "ELEVE"]
    seuil_decision: float
    facteurs_explicatifs: list[FacteurExplicatif] = Field(default_factory=list)
    avertissement: str | None = None


class HealthResponse(BaseModel):
    """Réponse de GET /health."""

    status: Literal["UP"] = "UP"
    service: str = "ms-ia-complications"
    modele_actif: str | None = None
    details: dict[str, Any] = Field(default_factory=dict)
