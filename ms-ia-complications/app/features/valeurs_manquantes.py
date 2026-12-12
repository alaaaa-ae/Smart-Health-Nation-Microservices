"""
Gestion des valeurs manquantes, apprise sur les patients d'ENTRAÎNEMENT seulement.

    preparateur = PreparateurValeursManquantes().fit(X_entrainement)
    X_entrainement_pret = preparateur.transform(X_entrainement)
    X_test_pret = preparateur.transform(X_test)          # mêmes colonnes, mêmes valeurs de remplacement
    preparateur.sauvegarder("modele/preparateur.json")    # repris par M5 pour /predict

Ce que ``fit`` apprend :
1. les colonnes qui n'apportent rien sont retirées : TOUJOURS vides à l'entraînement (ex. la tension, non
   extraite par M1, ou l'observance, sans délivrances dans son jeu) ou CONSTANTES (même valeur pour tous,
   aucune manquante : ex. ``atcd_diabete_type2`` vaut 1 dans toute la cohorte de diabétiques) ;
2. la MÉDIANE de chaque colonne, valeur de remplacement d'une valeur manquante (robuste aux extrêmes) ;
3. les colonnes qui reçoivent un indicateur ``manquant_<colonne>`` (1 si la valeur était absente) : le fait
   qu'une donnée manque est souvent informatif (patient peu suivi). Pas d'indicateur quand un compteur
   donne déjà l'information : ``hba1c_nb = 0`` dit déjà que l'HbA1c n'a jamais été mesurée.

Pourquoi seulement sur l'entraînement : calculer les médianes sur tous les patients ferait entrer des
informations des patients de test dans le modèle (fuite), et l'évaluation de M3 serait trop optimiste.

La sauvegarde est un fichier JSON lisible (pas de pickle : rien n'est exécuté au chargement).
"""

from __future__ import annotations

import json
from pathlib import Path

import pandas as pd

from app.features import catalogue as cat

VERSION = 1
PREFIXE_INDICATEUR = "manquant_"

# Colonnes dont l'absence est déjà décrite par un compteur (préfixe → compteur correspondant)
_COMPTEURS = {f"{a.nom}_": f"{a.nom}_nb" for a in cat.ANALYSES}
_COMPTEURS.update({"antidiabetiques_jours_depuis": "antidiabetiques_renouvellements_an",
                   "antidiabetiques_ecart_max_jours": "antidiabetiques_renouvellements_an",
                   "visites_jours_depuis": "visites_nb"})


class PreparateurNonAjuste(RuntimeError):
    """``transform`` appelé avant ``fit``."""


class PreparateurValeursManquantes:

    def __init__(self) -> None:
        self.colonnes_: list[str] | None = None        # colonnes gardées, dans l'ordre
        self.medianes_: dict[str, float] = {}
        self.indicateurs_: list[str] = []              # colonnes qui reçoivent manquant_<colonne>
        self.retirees_: list[str] = []                 # colonnes vides ou constantes à l'entraînement

    def fit(self, X: pd.DataFrame) -> "PreparateurValeursManquantes":
        if X.empty:
            raise ValueError("Aucun patient d'entraînement")
        X = X.astype("float64")
        inutiles = X.isna().all() | ((X.nunique(dropna=True) <= 1) & X.notna().all())
        self.retirees_ = [c for c in X.columns if inutiles[c]]
        self.colonnes_ = [c for c in X.columns if not inutiles[c]]
        self.medianes_ = {c: float(X[c].median()) for c in self.colonnes_}
        self.indicateurs_ = [c for c in self.colonnes_
                             if X[c].isna().any() and not _absence_decrite_par_un_compteur(c, self.colonnes_)]
        return self

    def transform(self, X: pd.DataFrame) -> pd.DataFrame:
        if self.colonnes_ is None:
            raise PreparateurNonAjuste("Appeler fit (sur les patients d'entraînement) avant transform")
        # Colonnes de l'entraînement, dans le même ordre ; une colonne absente est entièrement manquante
        X = X.reindex(columns=self.colonnes_).astype("float64")
        indicateurs = pd.DataFrame({f"{PREFIXE_INDICATEUR}{c}": X[c].isna().astype("float64")
                                    for c in self.indicateurs_}, index=X.index)
        return pd.concat([X.fillna(self.medianes_), indicateurs], axis=1)

    def fit_transform(self, X: pd.DataFrame) -> pd.DataFrame:
        return self.fit(X).transform(X)

    @property
    def colonnes_sortie(self) -> list[str]:
        if self.colonnes_ is None:
            raise PreparateurNonAjuste("Appeler fit avant de lire les colonnes de sortie")
        return self.colonnes_ + [f"{PREFIXE_INDICATEUR}{c}" for c in self.indicateurs_]

    def sauvegarder(self, chemin: str | Path) -> None:
        if self.colonnes_ is None:
            raise PreparateurNonAjuste("Rien à sauvegarder : appeler fit d'abord")
        contenu = {"version": VERSION, "colonnes": self.colonnes_, "medianes": self.medianes_,
                   "indicateurs": self.indicateurs_, "retirees": self.retirees_}
        Path(chemin).write_text(json.dumps(contenu, ensure_ascii=False, indent=2), encoding="utf-8")

    @classmethod
    def charger(cls, chemin: str | Path) -> "PreparateurValeursManquantes":
        contenu = json.loads(Path(chemin).read_text(encoding="utf-8"))
        if contenu.get("version") != VERSION:
            raise ValueError(f"Version de préparateur non prise en charge : {contenu.get('version')}")
        preparateur = cls()
        preparateur.colonnes_ = list(contenu["colonnes"])
        preparateur.medianes_ = {k: float(v) for k, v in contenu["medianes"].items()}
        preparateur.indicateurs_ = list(contenu["indicateurs"])
        preparateur.retirees_ = list(contenu["retirees"])
        return preparateur


def _absence_decrite_par_un_compteur(colonne: str, colonnes: list[str]) -> bool:
    for prefixe, compteur in _COMPTEURS.items():
        if colonne.startswith(prefixe) and colonne != compteur and compteur in colonnes:
            return True
    return False
