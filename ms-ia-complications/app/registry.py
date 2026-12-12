"""Gestion du registre et du versionnage des modèles dans modele/."""

from __future__ import annotations

import json
import re
from dataclasses import dataclass
from datetime import datetime, timezone
from pathlib import Path
from typing import Any

import joblib

from app.features.valeurs_manquantes import PreparateurValeursManquantes
from app.schemas import ModelInfo

SERVICE_DIR = Path(__file__).resolve().parents[1]
DEFAULT_MODELS_DIR = SERVICE_DIR / "modele"
ACTIVE_POINTER_FILE = "active_model.json"
_VERSION_RE = re.compile(r"^model_v(\d+)$")
_MODEL_CACHE: dict[tuple[str, str], LoadedModel] = {}


class ModelNotFoundError(FileNotFoundError):
    """Levée lorsqu'aucun modèle ou version demandée n'existe."""


@dataclass(frozen=True)
class LoadedModel:
    """Artefacts complets d'une version de modèle prête pour l'inférence."""

    version: str
    metadata: dict[str, Any]
    model: Any
    preparateur: PreparateurValeursManquantes


def _lire_json(chemin: Path) -> dict[str, Any]:
    return json.loads(chemin.read_text(encoding="utf-8"))


def _ecrire_json(chemin: Path, contenu: dict[str, Any]) -> None:
    chemin.write_text(json.dumps(contenu, ensure_ascii=False, indent=2), encoding="utf-8")


def _trier_version(version: str) -> tuple[int, str]:
    match = _VERSION_RE.match(version)
    if match:
        return (int(match.group(1)), version)
    return (0, version)


class ModelRegistry:
    """Registre local des versions de modèles et du modèle actif."""

    def __init__(self, models_dir: str | Path = DEFAULT_MODELS_DIR) -> None:
        self.models_dir = Path(models_dir)
        self.models_dir.mkdir(parents=True, exist_ok=True)

    def _fichiers_metadata(self) -> list[Path]:
        candidats: list[Path] = []
        for chemin in sorted(self.models_dir.glob("*.json")):
            if chemin.name == ACTIVE_POINTER_FILE or chemin.name.startswith("preparateur"):
                continue
            try:
                data = _lire_json(chemin)
            except (OSError, json.JSONDecodeError):
                continue
            if "version" in data and "colonnes_entree" in data:
                candidats.append(chemin)
        return candidats

    def _trouver_fichier_metadata(self, version: str) -> Path:
        for chemin in self._fichiers_metadata():
            data = _lire_json(chemin)
            if data.get("version") == version:
                return chemin
        raise ModelNotFoundError(f"Version de modèle introuvable : '{version}'")

    def _chemin_modele_joblib(self, meta_path: Path, meta: dict[str, Any]) -> Path:
        if "fichier_modele" in meta:
            return self.models_dir / str(meta["fichier_modele"])
        return meta_path.with_suffix(".joblib")

    def _chemin_preparateur(self, meta: dict[str, Any]) -> Path:
        if "preparateur" in meta:
            chemin = self.models_dir / str(meta["preparateur"])
            if chemin.exists():
                return chemin
        version = meta["version"]
        cible = meta.get("cible", "cible_simulee")
        specifique = self.models_dir / f"preparateur_{version}_{cible}.json"
        if specifique.exists():
            return specifique
        generique = self.models_dir / f"preparateur_{cible}.json"
        if generique.exists():
            return generique
        raise ModelNotFoundError(
            f"Préparateur introuvable pour la version '{version}' (cible '{cible}')."
        )

    def get_active_version(self) -> str | None:
        pointer = self.models_dir / ACTIVE_POINTER_FILE
        if pointer.exists():
            try:
                version = _lire_json(pointer).get("version")
                if version and self._version_existe(version):
                    return str(version)
            except (OSError, json.JSONDecodeError):
                pass
        modeles = self.list_models()
        if not modeles:
            return None
        return modeles[-1].version

    def _version_existe(self, version: str) -> bool:
        try:
            self._trouver_fichier_metadata(version)
            return True
        except ModelNotFoundError:
            return False

    def set_active_version(self, version: str) -> None:
        self._trouver_fichier_metadata(version)
        _ecrire_json(
            self.models_dir / ACTIVE_POINTER_FILE,
            {
                "version": version,
                "mis_a_jour_le": datetime.now(timezone.utc).isoformat(),
            },
        )

    def next_version(self) -> str:
        numeros = []
        for meta_path in self._fichiers_metadata():
            version = str(_lire_json(meta_path).get("version", ""))
            match = _VERSION_RE.match(version)
            if match:
                numeros.append(int(match.group(1)))
        prochain = (max(numeros) + 1) if numeros else 1
        return f"model_v{prochain}"

    def list_models(self) -> list[ModelInfo]:
        pointer = self.models_dir / ACTIVE_POINTER_FILE
        actif_explicite: str | None = None
        if pointer.exists():
            try:
                actif_explicite = _lire_json(pointer).get("version")
            except (OSError, json.JSONDecodeError):
                actif_explicite = None

        items: list[dict[str, Any]] = []
        for chemin in self._fichiers_metadata():
            data = _lire_json(chemin)
            if self._chemin_modele_joblib(chemin, data).exists():
                items.append(data)

        items.sort(key=lambda d: _trier_version(str(d["version"])))
        if not items:
            return []

        versions = {str(d["version"]) for d in items}
        version_active = (
            actif_explicite if actif_explicite in versions else str(items[-1]["version"])
        )

        return [
            ModelInfo(
                version=str(d["version"]),
                cible=str(d.get("cible", "cible_simulee")),
                modele=str(d.get("modele", "inconnu")),
                seuil=float(d.get("seuil", 0.35)),
                colonnes_entree=list(d.get("colonnes_entree", [])),
                nb_colonnes_entree=len(d.get("colonnes_entree", [])),
                metriques_test={
                    str(k): float(v) for k, v in d.get("metriques_test", {}).items()
                },
                actif=(str(d["version"]) == version_active),
                cree_le=d.get("cree_le"),
            )
            for d in items
        ]

    def load_model(self, version: str | None = None) -> LoadedModel:
        cible_version = version or self.get_active_version()
        if not cible_version:
            raise ModelNotFoundError("Aucun modèle disponible dans le registre.")

        cache_key = (str(self.models_dir.resolve()), cible_version)
        if cache_key in _MODEL_CACHE:
            return _MODEL_CACHE[cache_key]

        meta_path = self._trouver_fichier_metadata(cible_version)
        meta = _lire_json(meta_path)
        joblib_path = self._chemin_modele_joblib(meta_path, meta)
        if not joblib_path.exists():
            raise ModelNotFoundError(f"Fichier modèle manquant : {joblib_path.name}")

        prep_path = self._chemin_preparateur(meta)
        model = joblib.load(joblib_path)
        preparateur = PreparateurValeursManquantes.charger(prep_path)
        loaded = LoadedModel(
            version=str(meta["version"]),
            metadata=meta,
            model=model,
            preparateur=preparateur,
        )
        _MODEL_CACHE[cache_key] = loaded
        return loaded

    def save_model(
        self,
        *,
        version: str,
        cible: str,
        modele_nom: str,
        parametres: dict[str, Any],
        seuil: float,
        colonnes_entree: list[str],
        metriques_test: dict[str, float],
        model: Any,
        preparateur: PreparateurValeursManquantes,
        activer: bool = True,
    ) -> ModelInfo:
        prefix = f"{version}_{cible}"
        joblib_name = f"{prefix}.joblib"
        prep_name = f"preparateur_{prefix}.json"
        meta_name = f"{prefix}.json"
        cree_le = datetime.now(timezone.utc).isoformat()

        joblib.dump(model, self.models_dir / joblib_name)
        preparateur.sauvegarder(self.models_dir / prep_name)

        metadata = {
            "version": version,
            "cible": cible,
            "modele": modele_nom,
            "parametres": parametres,
            "seuil": seuil,
            "colonnes_entree": colonnes_entree,
            "metriques_test": metriques_test,
            "fichier_modele": joblib_name,
            "preparateur": prep_name,
            "cree_le": cree_le,
        }
        _ecrire_json(self.models_dir / meta_name, metadata)

        if activer:
            self.set_active_version(version)

        est_actif = self.get_active_version() == version
        return ModelInfo(
            version=version,
            cible=cible,
            modele=modele_nom,
            seuil=seuil,
            colonnes_entree=colonnes_entree,
            nb_colonnes_entree=len(colonnes_entree),
            metriques_test=metriques_test,
            actif=est_actif,
            cree_le=cree_le,
        )
