"""
Lecture du jeu de données préparé par M1 (``dataset/output/``, voir ``dataset/README.md``).

M1 produit quatre CSV ; ce module les convertit au format de ``colonnes.py`` et sépare la variable cible.

    Fichier de M1        Table des features   Conversion
    -------------------  -------------------  ------------------------------------------------------------
    cohorte.csv          cohorte, personnes   t0 → date_reference ; gender_concept_id, year_of_birth
    measurements.csv     mesures              measurement_datetime → measurement_date
    conditions.csv       diagnostics          condition_start_datetime → condition_start_date
    drugs.csv            medicaments          drug_exposure_*_datetime → *_date ; pas de type (prescrit / délivré)

Règles :
- les colonnes de chaque fichier sont vérifiées : un fichier mal nommé (ex. les médicaments enregistrés sous
  measurements.csv) est refusé avec un message qui dit ce qu'il contient vraiment ;
- les dates de M1 ont une heure (UTC) : on ne garde que la DATE locale du Maroc (décalage fixe UTC+1,
  comme les colonnes *_date de l'entrepôt). L'heure exacte n'est jamais conservée ;
- la cible (``cible`` 0/1) est renvoyée À PART : elle ne doit jamais entrer dans le calcul des features ;
- M1 ne fournit pas de table des visites : ``visites`` est absente du résultat.
"""

from __future__ import annotations

from dataclasses import dataclass
from datetime import timedelta, timezone
from pathlib import Path

import pandas as pd

from app.features import colonnes as col

FUSEAU_MAROC = timezone(timedelta(hours=1))  # décalage fixe, comme l'entrepôt (jamais « UTC+1 » en POSIX)

FICHIERS: dict[str, str] = {
    "cohorte": "cohorte.csv",
    "mesures": "measurements.csv",
    "diagnostics": "conditions.csv",
    "medicaments": "drugs.csv",
}

COLONNES_M1: dict[str, tuple[str, ...]] = {
    "cohorte": ("person_id", "t0", "cible", "gender_concept_id", "year_of_birth"),
    "mesures": ("person_id", "measurement_source_value", "measurement_datetime", "value_as_number",
                "unit_source_value"),
    "diagnostics": ("person_id", "condition_source_value", "condition_start_datetime"),
    "medicaments": ("person_id", "drug_source_value", "drug_exposure_start_datetime",
                    "drug_exposure_end_datetime", "quantity", "days_supply"),
}

CIBLE = "cible"


class ErreurFormatM1(ValueError):
    """Un fichier de M1 n'a pas les colonnes attendues."""


@dataclass(frozen=True)
class DonneesM1:
    """Tables au format de colonnes.py, et cible indexée par person_id (0 = pas de complication, 1 = complication)."""

    tables: dict[str, pd.DataFrame]
    cible: pd.Series


def lire_dossier(dossier: str | Path) -> DonneesM1:
    """Lit les quatre CSV de M1 dans ``dossier`` (par défaut ``dataset/output``)."""
    dossier = Path(dossier)
    brutes = {}
    for table, fichier in FICHIERS.items():
        chemin = dossier / fichier
        if not chemin.is_file():
            raise ErreurFormatM1(f"Fichier introuvable : {chemin}")
        brutes[table] = pd.read_csv(chemin, dtype={"person_id": "int64"})
    return depuis_m1(**brutes)


def depuis_m1(cohorte: pd.DataFrame, mesures: pd.DataFrame, diagnostics: pd.DataFrame,
              medicaments: pd.DataFrame) -> DonneesM1:
    """Convertit les tables de M1 (déjà chargées) au format de colonnes.py."""
    for table, donnees in (("cohorte", cohorte), ("mesures", mesures), ("diagnostics", diagnostics),
                           ("medicaments", medicaments)):
        _verifier_colonnes(table, donnees)

    if cohorte["person_id"].duplicated().any():
        raise ErreurFormatM1("cohorte.csv : un patient apparaît plusieurs fois")

    tables = {
        "cohorte": pd.DataFrame({
            col.PERSON_ID: cohorte["person_id"],
            col.DATE_REFERENCE: date_locale(cohorte["t0"]),
        }),
        "personnes": pd.DataFrame({
            col.PERSON_ID: cohorte["person_id"],
            col.SEXE: cohorte["gender_concept_id"],
            col.TRANCHE_AGE: pd.Series(pd.NA, index=cohorte.index, dtype="string"),  # inutile : année fournie
            col.ANNEE_NAISSANCE: cohorte["year_of_birth"],
        }),
        "mesures": pd.DataFrame({
            col.PERSON_ID: mesures["person_id"],
            col.MESURE_CODE: mesures["measurement_source_value"],
            col.MESURE_DATE: date_locale(mesures["measurement_datetime"]),
            col.MESURE_VALEUR: pd.to_numeric(mesures["value_as_number"], errors="coerce"),
            col.MESURE_UNITE: mesures["unit_source_value"],
        }),
        "diagnostics": pd.DataFrame({
            col.PERSON_ID: diagnostics["person_id"],
            col.DIAGNOSTIC_CODE: diagnostics["condition_source_value"],
            col.DIAGNOSTIC_DATE: date_locale(diagnostics["condition_start_datetime"]),
        }),
        "medicaments": pd.DataFrame({
            col.PERSON_ID: medicaments["person_id"],
            col.MEDICAMENT_CODE: medicaments["drug_source_value"],
            col.MEDICAMENT_TYPE: pd.Series(pd.NA, index=medicaments.index, dtype="Int64"),  # non fourni par M1
            col.MEDICAMENT_DEBUT: date_locale(medicaments["drug_exposure_start_datetime"]),
            col.MEDICAMENT_FIN: date_locale(medicaments["drug_exposure_end_datetime"]),
            col.MEDICAMENT_DUREE: pd.to_numeric(medicaments["days_supply"], errors="coerce"),
            col.MEDICAMENT_QUANTITE: pd.to_numeric(medicaments["quantity"], errors="coerce"),
        }),
    }
    cible = pd.Series(cohorte[CIBLE].astype("int64").to_numpy(), index=pd.Index(cohorte["person_id"],
                      name=col.PERSON_ID), name=CIBLE)
    if not cible.isin([0, 1]).all():
        raise ErreurFormatM1("cohorte.csv : la cible doit valoir 0 ou 1")
    return DonneesM1(tables=tables, cible=cible)


def date_locale(valeurs: pd.Series) -> pd.Series:
    """Date locale du Maroc (UTC+1 fixe), sans heure. Une date sans fuseau est considérée en UTC ; vide → NaT."""
    instants = pd.to_datetime(valeurs, utc=True, errors="raise", format="ISO8601")
    return instants.dt.tz_convert(FUSEAU_MAROC).dt.tz_localize(None).dt.normalize()


def _verifier_colonnes(table: str, donnees: pd.DataFrame) -> None:
    manquantes = [c for c in COLONNES_M1[table] if c not in donnees.columns]
    if not manquantes:
        return
    message = f"{FICHIERS[table]} : colonnes manquantes ({', '.join(manquantes)})"
    ressemble = [autre for autre, attendues in COLONNES_M1.items()
                 if autre != table and set(attendues) <= set(donnees.columns)]
    if ressemble:
        message += f" ; ce fichier contient en fait les données de {FICHIERS[ressemble[0]]} (fichier mal nommé ?)"
    raise ErreurFormatM1(message)
