"""
Construit le tableau d'entraînement de M3 à partir des CSV de M1.

    python -m app.features.construire                         # dataset/output → dataset/output/features.csv
    python -m app.features.construire --entree D --sortie F

Le fichier produit contient une ligne par patient : ``person_id``, les features BRUTES (valeurs manquantes
laissées vides), puis les deux étiquettes en dernières colonnes :
- ``cible`` : la vraie cible de M1 (résultat à présenter comme résultat réel) ;
- ``cible_simulee`` : cible semi-synthétique tirée d'une formule de risque connue (voir cible_simulee.py),
  pour démontrer la chaîne modèle + explications. Ce n'est JAMAIS une feature, ni un résultat clinique.

Les valeurs manquantes ne sont pas remplacées ici, volontairement : M3 doit ajuster
``PreparateurValeursManquantes`` sur sa partie d'entraînement seulement (voir valeurs_manquantes.py).
Le fichier contient des identifiants de patients : il reste dans dataset/output (non versionné).
"""

from __future__ import annotations

import argparse
from pathlib import Path

import pandas as pd

from app.features.cible_simulee import CIBLE_SIMULEE, simuler_cible
from app.features.pipeline import construire_features
from app.features.source_m1 import CIBLE, lire_dossier

SERVICE = Path(__file__).resolve().parents[2]
ENTREE_DEFAUT = SERVICE / "dataset" / "output"


def jeu_entrainement(dossier: str | Path = ENTREE_DEFAUT, simulee: bool = False) -> tuple[pd.DataFrame, pd.Series]:
    """
    (X, y) : features brutes indexées par person_id, et cible 0/1 dans le même ordre.

    ``simulee=False`` : vraie cible de M1. ``simulee=True`` : cible semi-synthétique, de même prévalence que
    la vraie (voir cible_simulee.py) ; X est identique dans les deux cas.
    """
    donnees = lire_dossier(dossier)
    X = construire_features(donnees.tables)
    y = donnees.cible.reindex(X.index)
    if simulee:
        y = simuler_cible(X, prevalence=float(y.mean()))
    return X, y


def main(arguments: list[str] | None = None) -> Path:
    parser = argparse.ArgumentParser(description="Construit les features d'entraînement depuis les CSV de M1.")
    parser.add_argument("--entree", type=Path, default=ENTREE_DEFAUT, help="dossier des CSV de M1")
    parser.add_argument("--sortie", type=Path, default=None, help="fichier CSV produit (défaut : <entree>/features.csv)")
    options = parser.parse_args(arguments)
    sortie = options.sortie or options.entree / "features.csv"

    X, y = jeu_entrainement(options.entree)
    y_simulee = simuler_cible(X, prevalence=float(y.mean()))
    X.assign(**{CIBLE: y, CIBLE_SIMULEE: y_simulee}).to_csv(sortie, index=True)

    vides = [c for c in X.columns if X[c].isna().all()]
    print(f"{len(X)} patients, {X.shape[1]} features, {int(y.sum())} avec complication "
          f"({int(y_simulee.sum())} dans la cible simulée) -> {sortie}")
    if vides:
        print(f"{len(vides)} features toujours vides dans ce jeu (retirées par le préparateur) : {', '.join(vides)}")
    return sortie


if __name__ == "__main__":
    main()
