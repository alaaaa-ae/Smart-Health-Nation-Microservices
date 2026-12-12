"""Tests de l'API FastAPI ms-ia-complications (M5).

Les routes métier sont servies sous le préfixe /api/v1/complications et
protégées par JWT + rôle. Ces tests neutralisent la vérification du jeton via
``app.dependency_overrides`` (les cas 401 / 403 et le contrôle des rôles sont
couverts par tests/test_securite.py).
"""

from __future__ import annotations

from pathlib import Path

import pytest
from fastapi.testclient import TestClient

from app.config import ROUTE_PREFIX
from app.features.construire import ENTREE_DEFAUT
from app.main import app, get_registry
from app.registry import ModelRegistry
from app.security.jwt_auth import verify_jwt

client = TestClient(app)


@pytest.fixture(autouse=True)
def _authentification_neutralisee():
    """Court-circuite la vérification JWT en injectant directement les claims."""
    app.dependency_overrides[verify_jwt] = lambda: {"roles": ["medecin", "SUPER_ADMIN"]}
    yield
    app.dependency_overrides.pop(verify_jwt, None)


def test_health_et_docs() -> None:
    resp_health = client.get("/health")
    assert resp_health.status_code == 200
    data = resp_health.json()
    assert data["status"] == "UP"
    assert data["service"] == "ms-ia-complications"
    assert data["modele_actif"] == "model_v1"

    assert client.get("/docs").status_code == 200
    assert client.get("/openapi.json").status_code == 200


def test_get_models_liste_model_v1() -> None:
    resp = client.get(f"{ROUTE_PREFIX}/models")
    assert resp.status_code == 200
    body = resp.json()
    assert body["total"] >= 1
    assert body["modele_actif"] == "model_v1"
    versions = {m["version"]: m for m in body["modeles"]}
    assert "model_v1" in versions
    assert versions["model_v1"]["actif"] is True
    assert versions["model_v1"]["nb_colonnes_entree"] > 0


def test_predict_nominal_sur_model_v1() -> None:
    payload = {
        "patient_id": "PAT-TEST-01",
        "features": {
            "age": 65,
            "sexe_homme": 1,
            "hba1c_derniere": 8.9,
            "dfg_derniere": 48.0,
            "microalbuminurie_derniere": 60.0,
            "diabete_anciennete_ans": 12.0,
            "atcd_hypertension": 1,
        },
    }
    resp = client.post(f"{ROUTE_PREFIX}/predict", json=payload)
    assert resp.status_code == 200
    body = resp.json()
    assert body["patient_id"] == "PAT-TEST-01"
    assert body["version_modele"] == "model_v1"
    assert 0.0 <= body["probabilite_complication"] <= 1.0
    assert body["niveau_risque"] in {"FAIBLE", "MODERE", "ELEVE"}
    assert len(body["facteurs_explicatifs"]) > 0
    assert body["avertissement"] is not None


def test_predict_validation_entrees() -> None:
    # Variable inconnue
    resp_inconnue = client.post(
        f"{ROUTE_PREFIX}/predict",
        json={"features": {"age": 60, "colonne_inventee": 1.0}},
    )
    assert resp_inconnue.status_code == 422

    # Âge hors bornes
    resp_age = client.post(
        f"{ROUTE_PREFIX}/predict",
        json={"features": {"age": 150}},
    )
    assert resp_age.status_code == 422

    # Sexe invalide
    resp_sexe = client.post(
        f"{ROUTE_PREFIX}/predict",
        json={"features": {"sexe_homme": 3}},
    )
    assert resp_sexe.status_code == 422

    # Dictionnaire vide
    resp_vide = client.post(f"{ROUTE_PREFIX}/predict", json={"features": {}})
    assert resp_vide.status_code == 422

    # Version introuvable
    resp_version = client.post(
        f"{ROUTE_PREFIX}/predict",
        json={"version_modele": "model_v999", "features": {"age": 60}},
    )
    assert resp_version.status_code == 404


def test_train_et_versionnage_isole(tmp_path: Path) -> None:
    if not ENTREE_DEFAUT.exists():
        pytest.skip(f"Dataset M1 absent ({ENTREE_DEFAUT}) : entraînement réel non exécutable ici.")
    registre_temp = ModelRegistry(models_dir=tmp_path)
    app.dependency_overrides[get_registry] = lambda: registre_temp
    try:
        resp_train_1 = client.post(
            f"{ROUTE_PREFIX}/models/train",
            json={
                "cible": "cible_simulee",
                "algorithme": "logistic_regression",
                "seuil": 0.4,
                "activer": True,
            },
        )
        assert resp_train_1.status_code == 201
        m1 = resp_train_1.json()["modele"]
        assert m1["version"] == "model_v1"
        assert m1["actif"] is True
        assert "AUC" in m1["metriques_test"]

        resp_train_2 = client.post(
            f"{ROUTE_PREFIX}/models/train",
            json={
                "cible": "cible_simulee",
                "algorithme": "random_forest",
                "seuil": 0.35,
                "activer": True,
            },
        )
        assert resp_train_2.status_code == 201
        m2 = resp_train_2.json()["modele"]
        assert m2["version"] == "model_v2"
        assert m2["actif"] is True

        resp_list = client.get(f"{ROUTE_PREFIX}/models")
        assert resp_list.status_code == 200
        assert resp_list.json()["total"] == 2
        assert resp_list.json()["modele_actif"] == "model_v2"

        resp_pred = client.post(
            f"{ROUTE_PREFIX}/predict",
            json={"version_modele": "model_v1", "features": {"age": 58, "hba1c_derniere": 7.4}},
        )
        assert resp_pred.status_code == 200
        assert resp_pred.json()["version_modele"] == "model_v1"
    finally:
        app.dependency_overrides.pop(get_registry, None)
