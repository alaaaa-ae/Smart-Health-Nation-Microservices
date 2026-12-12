"""Contrat interne M4 pour l'explication locale du démonstrateur XGBoost.

Le score est celui de la cible simulée. Les contributions modifient sa marge
en log-odds. Elles ne représentent pas des points de pourcentage de probabilité.
"""

from __future__ import annotations

from collections.abc import Iterable, Mapping
from dataclasses import asdict, dataclass
from datetime import date
from enum import Enum
from math import fsum, isfinite, isinf
from numbers import Integral, Real
from typing import ClassVar, Literal, Protocol, TypeVar

MAX_FACTEURS_DEFAUT = 5
CIBLE_DEMONSTRATION = "cible_simulee"
ValeurClinique = bool | int | float | str | None


class MotifIndisponibilite(str, Enum):
    MODELE_INCOMPATIBLE = "modele_incompatible"
    FEATURES_MANQUANTES = "features_manquantes"
    FEATURES_INATTENDUES = "features_inattendues"
    ORDRE_FEATURES_INCORRECT = "ordre_features_incorrect"
    CONTRIBUTIONS_NON_FINIES = "contributions_non_finies"
    ECHEC_FIDELITE = "echec_fidelite"
    ERREUR_CALCUL = "erreur_calcul"


class ErreurContratExplicabilite(ValueError):
    def __init__(self, motif: MotifIndisponibilite, message: str) -> None:
        super().__init__(message)
        self.motif = motif


@dataclass(frozen=True)
class ContexteExplication:
    modele_version: str
    cible: Literal["cible_simulee"] = CIBLE_DEMONSTRATION
    classe_expliquee: Literal[1] = 1
    date_reference: date | None = None

    def __post_init__(self) -> None:
        if not self.modele_version.strip():
            raise ValueError("La version du modèle est obligatoire.")
        if (
            self.cible != CIBLE_DEMONSTRATION
            or type(self.classe_expliquee) is not int
            or self.classe_expliquee != 1
        ):
            raise ErreurContratExplicabilite(
                MotifIndisponibilite.MODELE_INCOMPATIBLE,
                "Le contrat actuel explique la classe 1 de la cible simulée.",
            )


@dataclass(frozen=True)
class ParametresPrediction:
    """Options d'inférence effectives fournies par l'appelant.

    None suit la plage par défaut du classifieur, y compris son arrêt anticipé.
    Une plage explicite est semi-ouverte. (0, 0) désigne tous les arbres.
    Un marqueur manquant à None reprend celui du classifieur.
    Un NaN explicite sélectionne le marqueur NaN de la DMatrix.
    """

    intervalle_iterations: tuple[int, int] | None = None
    marge_initiale: float | None = None
    marqueur_manquant: float | None = None

    def __post_init__(self) -> None:
        if self.intervalle_iterations is not None:
            debut, fin = self.intervalle_iterations
            if any(type(borne) is not int for borne in (debut, fin)) or debut < 0 or (
                (debut, fin) != (0, 0) and fin <= debut
            ):
                raise ValueError("Intervalle d'itérations invalide.")
        if self.marge_initiale is not None and not isfinite(self.marge_initiale):
            raise ValueError("La marge initiale doit être finie.")
        if self.marqueur_manquant is not None and isinf(self.marqueur_manquant):
            raise ValueError("Le marqueur de valeur manquante ne peut pas être infini.")


def _verifier_max_facteurs(max_facteurs: int) -> None:
    if type(max_facteurs) is not int or max_facteurs < 1:
        raise ValueError("max_facteurs doit être un entier strictement positif.")


def _verifier_features(attendues: tuple[str, ...], recues: tuple[str, ...]) -> None:
    if len(set(recues)) != len(recues):
        raise ErreurContratExplicabilite(
            MotifIndisponibilite.ORDRE_FEATURES_INCORRECT, "Des noms de features sont dupliqués."
        )
    if set(attendues) - set(recues):
        raise ErreurContratExplicabilite(
            MotifIndisponibilite.FEATURES_MANQUANTES, "Des features attendues manquent."
        )
    if set(recues) - set(attendues):
        raise ErreurContratExplicabilite(
            MotifIndisponibilite.FEATURES_INATTENDUES, "Des features inattendues sont présentes."
        )
    if recues != attendues:
        raise ErreurContratExplicabilite(
            MotifIndisponibilite.ORDRE_FEATURES_INCORRECT, "L'ordre des features est incorrect."
        )


@dataclass(frozen=True)
class DemandeExplication:
    """Entrée à une seule ligne, sans chargement du modèle ni transformation M2.

    La ligne brute peut omettre des valeurs. Les entrées brutes manquantes
    peuvent être transmises avec None. La ligne préparée conserve l'ordre
    et les valeurs de la ligne passée au modèle.
    """

    modele: object
    metadonnees_modele: Mapping[str, object]
    contexte: ContexteExplication
    ligne_brute: Mapping[str, ValeurClinique]
    ligne_preparee: Mapping[str, float]
    features: tuple[str, ...]
    parametres_prediction: ParametresPrediction = ParametresPrediction()
    max_facteurs: int = MAX_FACTEURS_DEFAUT

    def __post_init__(self) -> None:
        self.verifier()

    def verifier(self) -> None:
        """Valide la structure et l'ordre sans appeler le modèle."""
        _verifier_max_facteurs(self.max_facteurs)
        if not isinstance(self.ligne_preparee, Mapping) or not isinstance(self.ligne_brute, Mapping):
            raise ErreurContratExplicabilite(
                MotifIndisponibilite.ERREUR_CALCUL, "Chaque ligne doit être un mapping de scalaires."
            )
        metadonnees = self.metadonnees_modele
        if self.modele is None or (
            metadonnees.get("modele"), metadonnees.get("version"), metadonnees.get("cible")
        ) != ("XGBoost", self.contexte.modele_version, self.contexte.cible):
            raise ErreurContratExplicabilite(
                MotifIndisponibilite.MODELE_INCOMPATIBLE, "Le modèle et son contexte ne concordent pas."
            )
        attendues = metadonnees.get("colonnes_modele")
        if (
            not isinstance(attendues, (list, tuple))
            or not attendues
            or any(not isinstance(nom, str) or not nom.strip() for nom in attendues)
            or len(set(attendues)) != len(attendues)
        ):
            raise ErreurContratExplicabilite(
                MotifIndisponibilite.MODELE_INCOMPATIBLE, "Les métadonnées de features sont invalides."
            )
        _verifier_features(tuple(attendues), self.features)
        _verifier_features(self.features, tuple(self.ligne_preparee))


class OrigineValeur(str, Enum):
    DISPONIBLE = "disponible"
    IMPUTEE = "imputee"
    MANQUANTE = "manquante"


def _nombre_fini(valeur: float, champ: str) -> float:
    if not isinstance(valeur, Real) or isinstance(valeur, bool) or not isfinite(valeur):
        raise ErreurContratExplicabilite(
            MotifIndisponibilite.CONTRIBUTIONS_NON_FINIES, f"{champ} doit être un nombre fini."
        )
    return float(valeur)


@dataclass(frozen=True)
class FacteurExplicatif:
    feature: str
    libelle: str
    valeur_clinique: ValeurClinique
    unite_clinique: str | None
    origine_valeur: OrigineValeur
    contribution: float

    def __post_init__(self) -> None:
        object.__setattr__(self, "contribution", _nombre_fini(self.contribution, "La contribution"))
        if not isinstance(self.origine_valeur, OrigineValeur):
            raise ValueError("Origine de la valeur inconnue.")
        if (self.valeur_clinique is not None) != (self.origine_valeur is OrigineValeur.DISPONIBLE):
            raise ValueError("Seule une valeur disponible peut être affichée comme valeur clinique.")
        valeur = self.valeur_clinique
        if valeur is None or isinstance(valeur, (bool, str)):
            return
        if isinstance(valeur, Integral):
            object.__setattr__(self, "valeur_clinique", int(valeur))
        elif isinstance(valeur, Real) and isfinite(valeur):
            object.__setattr__(self, "valeur_clinique", float(valeur))
        else:
            raise ValueError("La valeur clinique doit être compatible avec JSON strict.")

    @property
    def sens(self) -> Literal["augmente_le_score", "diminue_le_score", "neutre"]:
        if self.contribution > 0:
            return "augmente_le_score"
        if self.contribution < 0:
            return "diminue_le_score"
        return "neutre"


class ContributionNommee(Protocol):
    @property
    def feature(self) -> str: ...

    @property
    def contribution(self) -> float: ...


_Contribution = TypeVar("_Contribution", bound=ContributionNommee)


def selectionner_facteurs(
    facteurs: Iterable[_Contribution], max_facteurs: int = MAX_FACTEURS_DEFAUT,
) -> tuple[tuple[_Contribution, ...], float]:
    """Classe par amplitude puis par nom, et somme les contributions omises."""
    _verifier_max_facteurs(max_facteurs)
    tries = sorted(facteurs, key=lambda facteur: (-abs(facteur.contribution), facteur.feature))
    if len({facteur.feature for facteur in tries}) != len(tries):
        raise ValueError("Chaque feature doit avoir une seule contribution.")
    try:
        reste = fsum(facteur.contribution for facteur in tries[max_facteurs:])
    except OverflowError as exc:
        raise ErreurContratExplicabilite(
            MotifIndisponibilite.CONTRIBUTIONS_NON_FINIES, "La somme des contributions omises déborde."
        ) from exc
    return tuple(tries[:max_facteurs]), reste


@dataclass(frozen=True)
class Explication:
    usage: ClassVar[str] = "demonstration"
    methode: ClassVar[str] = "tree_shap_xgboost"
    echelle_contribution: ClassVar[str] = "log_odds"

    contexte: ContexteExplication
    statut: Literal["disponible", "indisponible"]
    marge_reference: float | None = None
    contribution_restante: float | None = None
    facteurs: tuple[FacteurExplicatif, ...] = ()
    motif_indisponibilite: MotifIndisponibilite | None = None

    def __post_init__(self) -> None:
        if self.statut == "disponible":
            if self.motif_indisponibilite is not None:
                raise ValueError("Une explication disponible ne porte pas de motif d'indisponibilité.")
            if self.marge_reference is None or self.contribution_restante is None:
                raise ValueError("La marge de référence et la contribution restante sont requises.")
            object.__setattr__(self, "marge_reference", _nombre_fini(self.marge_reference, "La marge"))
            object.__setattr__(
                self, "contribution_restante", _nombre_fini(self.contribution_restante, "Le reste")
            )
        elif self.statut == "indisponible":
            if not isinstance(self.motif_indisponibilite, MotifIndisponibilite):
                raise ValueError("Une explication indisponible exige un motif.")
            if self.facteurs or self.marge_reference is not None or self.contribution_restante is not None:
                raise ValueError("Une explication indisponible ne contient aucun résultat numérique.")
        else:
            raise ValueError("Statut d'explication inconnu.")

    @classmethod
    def disponible(
        cls, contexte: ContexteExplication, marge_reference: float,
        facteurs: Iterable[FacteurExplicatif], max_facteurs: int = MAX_FACTEURS_DEFAUT,
    ) -> Explication:
        retenus, reste = selectionner_facteurs(facteurs, max_facteurs)
        return cls(contexte, "disponible", marge_reference, reste, retenus)

    @classmethod
    def indisponible(cls, contexte: ContexteExplication, motif: MotifIndisponibilite) -> Explication:
        return cls(contexte, "indisponible", motif_indisponibilite=motif)

    def vers_dict(self) -> dict[str, object]:
        """Projette le résultat interne en types sérialisables en JSON strict."""
        date_reference = self.contexte.date_reference
        return {
            "statut": self.statut,
            "modele_version": self.contexte.modele_version,
            "cible": self.contexte.cible,
            "usage": self.usage,
            "classe_expliquee": self.contexte.classe_expliquee,
            "methode": self.methode,
            "echelle_contribution": self.echelle_contribution,
            "date_reference": date_reference.isoformat() if date_reference is not None else None,
            "marge_reference": self.marge_reference,
            "contribution_restante": self.contribution_restante,
            "facteurs": [
                {**asdict(facteur), "origine_valeur": facteur.origine_valeur.value, "sens": facteur.sens}
                for facteur in self.facteurs
            ],
            "motif_indisponibilite": (
                self.motif_indisponibilite.value if self.motif_indisponibilite is not None else None
            ),
        }
