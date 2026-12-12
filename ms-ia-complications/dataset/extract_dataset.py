#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
Extraction du jeu de données d'entraînement du service `ms-ia-complications`.

Source
------
Base PostgreSQL `hdh_ia` (3 schémas régionaux : region_fes, region_rabat,
region_tanger), ouverte en LECTURE SEULE. La chaîne de connexion est lue
uniquement dans la variable d'environnement `IA_DATABASE_URL` : aucun secret
n'est écrit dans le code.

Sorties (par défaut dans ./output/) :
  - cohorte.csv       : person_id, region, t0, cible, gender_concept_id,
                        year_of_birth, date_diagnostic
  - measurements.csv  : mesures des patients retenus, strictement avant T0
  - conditions.csv    : diagnostics des patients retenus, strictement avant T0
  - drugs.csv         : expositions médicamenteuses, strictement avant T0

Voir README.md pour la définition de la cohorte, la commande et les limites.
"""

from __future__ import annotations

import argparse
import csv
import os
import sys
from collections import Counter
from datetime import datetime, timezone
from pathlib import Path

import psycopg

# ---------------------------------------------------------------------------
# Paramètres métier (visibles et surchargeables en ligne de commande)
# ---------------------------------------------------------------------------
T0_DEFAUT = "2021-01-01"                # date d'index / début de la fenêtre cible
DIAGNOSTIC_HORIZON_DEFAUT = "2020-01-01"  # diagnostic de diabète exigé <= cette date
HORIZON_CIBLE_DEFAUT = "2026-01-01"       # borne haute de la fenêtre cible

PREFIXE_SNOMED = "http://snomed.info/sct|"
CODE_DIABETE = PREFIXE_SNOMED + "44054006"  # diabète de type 2
CODES_COMPLICATION = [
    PREFIXE_SNOMED + code
    for code in (
        "127013003",          # néphropathie diabétique
        "90781000119102",     # rétinopathie diabétique
        "157141000119108",    # neuropathie autonome diabétique
        "1551000119108",      # neuropathie diabétique
        "368581000119106",    # pied diabétique / ulcère
        "97331000119101",     # complication vasculaire périphérique
    )
]

SCHEMAS_REGIONAUX = ("region_fes", "region_rabat", "region_tanger")

# ---------------------------------------------------------------------------
# Bornes de plausibilité (visibles et volontairement explicites dans le code).
# Une valeur manquante n'est jamais imputée : elle est simplement laissée vide.
# ---------------------------------------------------------------------------
BORNES_PLAUSIBLES = {
    # code de mesure -> (minimum, maximum) inclusifs, dans l'unité attendue
    "http://loinc.org|4548-4":  (2.0, 20.0),        # HbA1c (%)
    "http://loinc.org|2339-0":  (10.0, 1000.0),     # glucose (mg/dL)
    "http://loinc.org|2093-3":  (50.0, 500.0),      # cholestérol total (mg/dL)
    "http://loinc.org|2085-9":  (5.0, 150.0),       # HDL (mg/dL)
    "http://loinc.org|2571-8":  (10.0, 2000.0),     # triglycérides (mg/dL)
    "http://loinc.org|18262-6": (10.0, 500.0),      # LDL (mg/dL)
    "http://loinc.org|38483-4": (0.1, 30.0),        # créatinine (mg/dL)
    "http://loinc.org|6298-4":  (1.0, 10.0),        # potassium (mmol/L)
    "http://loinc.org|2947-0":  (100.0, 180.0),     # sodium (mmol/L)
    "http://loinc.org|2069-3":  (50.0, 150.0),      # chlore (mmol/L)
    "http://loinc.org|20565-8": (5.0, 60.0),        # CO2 (mmol/L)
    "http://loinc.org|6299-2":  (1.0, 200.0),       # urée (mg/dL)
    "http://loinc.org|49765-1": (4.0, 15.0),        # calcium (mg/dL)
    "http://loinc.org|33914-3": (0.0, 200.0),       # débit de filtration (mL/min)
    "http://loinc.org|29463-7": (1.0, 400.0),       # poids (kg)
    "http://loinc.org|8302-2":  (20.0, 250.0),      # taille (cm)
    "http://loinc.org|39156-5": (5.0, 100.0),       # IMC (kg/m2)
    "http://loinc.org|8867-4":  (20.0, 300.0),      # fréquence cardiaque (/min)
    "http://loinc.org|9279-1":  (1.0, 80.0),        # fréquence respiratoire (/min)
    "http://loinc.org|72514-3": (0.0, 10.0),        # score de douleur
}

# Unités attendues par code (utilisées pour signaler les incohérences d'unité).
UNITES_ATTENDUES = {
    "http://loinc.org|4548-4":  {"%"},
    "http://loinc.org|2339-0":  {"mg/dL"},
    "http://loinc.org|2093-3":  {"mg/dL"},
    "http://loinc.org|2085-9":  {"mg/dL"},
    "http://loinc.org|2571-8":  {"mg/dL"},
    "http://loinc.org|18262-6": {"mg/dL"},
    "http://loinc.org|38483-4": {"mg/dL"},
    "http://loinc.org|6298-4":  {"mmol/L"},
    "http://loinc.org|2947-0":  {"mmol/L"},
    "http://loinc.org|2069-3":  {"mmol/L"},
    "http://loinc.org|20565-8": {"mmol/L"},
    "http://loinc.org|6299-2":  {"mg/dL"},
    "http://loinc.org|49765-1": {"mg/dL"},
    "http://loinc.org|33914-3": {"mL/min/{1.73_m2}"},
    "http://loinc.org|29463-7": {"kg"},
    "http://loinc.org|8302-2":  {"cm"},
    "http://loinc.org|39156-5": {"kg/m2"},
    "http://loinc.org|8867-4":  {"/min"},
    "http://loinc.org|9279-1":  {"/min"},
    "http://loinc.org|72514-3": {"{score}"},
    "http://loinc.org|85354-9": {""},   # panneau tension : pas d'unité
}


# ---------------------------------------------------------------------------
# Règles métier pures (testables sans base de données)
# ---------------------------------------------------------------------------
def classer_cible(
    date_diagnostic: datetime | None,
    premiere_complication: datetime | None,
    visite_apres_horizon: bool,
    t0: datetime,
    horizon: datetime,
) -> str:
    """Classe un patient selon les règles de cible.

    - exclu_avant : première complication <= T0 ;
    - cible_1     : première complication strictement entre T0 et l'horizon ;
    - cible_0     : aucune complication avant l'horizon ET au moins une visite
                    à partir de l'horizon ;
    - exclu_suivi : tous les autres.
    """
    if premiere_complication is not None and premiere_complication <= t0:
        return "exclu_avant"
    if premiere_complication is not None and t0 < premiere_complication < horizon:
        return "cible_1"
    if (premiere_complication is None or premiere_complication >= horizon) and visite_apres_horizon:
        return "cible_0"
    return "exclu_suivi"


def est_strictement_avant(date_evenement: datetime | None, t0: datetime) -> bool:
    """Anti-fuite : un événement n'est conservé que s'il est strictement avant T0."""
    return date_evenement is not None and date_evenement < t0


def vider_date_fin(date_fin: datetime | None, t0: datetime) -> tuple[datetime | None, bool]:
    """Vide (met à None) toute date de fin >= T0. Retourne (valeur, a_ete_videe)."""
    if date_fin is not None and date_fin >= t0:
        return None, True
    return date_fin, False


def valeur_hors_bornes(code: str, valeur) -> bool:
    """Signale une valeur impossible selon les bornes du code. Aucune imputation.

    Seuls les codes présents dans BORNES_PLAUSIBLES sont contrôlés : les autres
    (ex. scores pouvant être négatifs comme un T-score) ne sont pas signalés.
    """
    if valeur is None:
        return False
    bornes = BORNES_PLAUSIBLES.get(code)
    if bornes is None:
        return False
    return not (bornes[0] <= valeur <= bornes[1])


def unite_inattendue(code: str, unite: str | None) -> bool:
    """Signale une unité incohérente avec le code de la mesure."""
    attendues = UNITES_ATTENDUES.get(code)
    if attendues is None:
        return False
    return (unite or "") not in attendues


def dedupliquer(lignes: list[tuple]) -> tuple[list[tuple], int]:
    """Supprime les doublons exacts en conservant l'ordre. Retourne (lignes, nb)."""
    vus: set[tuple] = set()
    resultat: list[tuple] = []
    for ligne in lignes:
        if ligne in vus:
            continue
        vus.add(ligne)
        resultat.append(ligne)
    return resultat, len(lignes) - len(resultat)


# ---------------------------------------------------------------------------
# Construction du SQL (schémas figés dans le code, pas d'entrée utilisateur)
# ---------------------------------------------------------------------------
def _union_schemas(table: str, colonnes: str) -> str:
    """UNION ALL des mêmes colonnes sur les 3 schémas régionaux."""
    return "\nUNION ALL\n".join(
        f"SELECT '{schema}' AS region, {colonnes} FROM {schema}.{table}"
        for schema in SCHEMAS_REGIONAUX
    )


def _sql_evenements(table: str, colonnes: list[str]) -> str:
    """Sélection d'événements restreinte à la cohorte (paires region/person_id)."""
    entete = (
        "WITH cohort(region, person_id) AS (\n"
        "  SELECT * FROM unnest(%(regions)s::text[], %(person_ids)s::bigint[])\n"
        ")\n"
    )
    selection = ", ".join(f"t.{colonne}" for colonne in colonnes)
    blocs = [
        f"SELECT '{schema}' AS region, {selection}\n"
        f"FROM cohort c\n"
        f"JOIN {schema}.{table} t ON c.region = '{schema}' AND c.person_id = t.person_id"
        for schema in SCHEMAS_REGIONAUX
    ]
    return entete + "\nUNION ALL\n".join(blocs)


SQL_DIAGNOSTICS = f"""
WITH cond AS (
{_union_schemas('condition_occurrence', 'person_id, condition_source_value, condition_start_datetime')}
)
SELECT region, person_id, min(condition_start_datetime) AS date_diagnostic
FROM cond
WHERE condition_source_value = ANY(%(codes)s)
  AND condition_start_datetime <= %(horizon_diag)s
GROUP BY region, person_id
"""

SQL_COMPLICATIONS = f"""
WITH cond AS (
{_union_schemas('condition_occurrence', 'person_id, condition_source_value, condition_start_datetime')}
)
SELECT region, person_id, min(condition_start_datetime) AS premiere_complication
FROM cond
WHERE condition_source_value = ANY(%(codes)s)
GROUP BY region, person_id
"""

SQL_VISITES_APRES_HORIZON = f"""
WITH vis AS (
{_union_schemas('visit_occurrence', 'person_id, visit_start_datetime')}
)
SELECT DISTINCT region, person_id
FROM vis
WHERE visit_start_datetime >= %(horizon)s
"""

SQL_PERSONNES = f"""
WITH pers AS (
{_union_schemas('person', 'person_id, gender_concept_id, year_of_birth')}
)
SELECT region, person_id, gender_concept_id, year_of_birth FROM pers
"""

SQL_MESURES = _sql_evenements(
    "measurement",
    ["person_id", "measurement_source_value", "measurement_datetime",
     "value_as_number", "unit_source_value", "value_source_value"],
)

SQL_CONDITIONS = _sql_evenements(
    "condition_occurrence",
    ["person_id", "condition_source_value", "condition_start_datetime",
     "condition_end_datetime"],
)

SQL_MEDICAMENTS = _sql_evenements(
    "drug_exposure",
    ["person_id", "drug_source_value", "drug_exposure_start_datetime",
     "drug_exposure_end_datetime", "quantity", "days_supply"],
)


# ---------------------------------------------------------------------------
# Utilitaires de formatage / écriture CSV
# ---------------------------------------------------------------------------
def _jour(valeur: str) -> datetime:
    """Convertit 'AAAA-MM-JJ' en datetime UTC (minuit)."""
    return datetime.strptime(valeur, "%Y-%m-%d").replace(tzinfo=timezone.utc)


def _texte(valeur) -> str:
    return "" if valeur is None else str(valeur)


def _horodatage(valeur: datetime | None) -> str:
    return "" if valeur is None else valeur.isoformat()


def _ecrire_csv(chemin: Path, entetes: list[str], lignes: list[tuple]) -> None:
    with chemin.open("w", newline="", encoding="utf-8") as fichier:
        writer = csv.writer(fichier)
        writer.writerow(entetes)
        writer.writerows(lignes)


# ---------------------------------------------------------------------------
# Extraction
# ---------------------------------------------------------------------------
def extraire(
    url: str,
    t0: datetime,
    horizon_diagnostic: datetime,
    horizon: datetime,
    dossier_sortie: Path,
) -> dict:
    dossier_sortie.mkdir(parents=True, exist_ok=True)
    stats: dict = {
        "classes": Counter(),
        "cohorte": {"patients": 0},
        "measurements": Counter(),
        "conditions": Counter(),
        "drugs": Counter(),
    }

    with psycopg.connect(url, autocommit=True) as conn:
        # Lecture seule pour toute la session : aucune écriture possible.
        conn.execute("SET SESSION CHARACTERISTICS AS TRANSACTION READ ONLY")

        diagnostics = {
            (r, p): d
            for r, p, d in conn.execute(
                SQL_DIAGNOSTICS, {"codes": [CODE_DIABETE], "horizon_diag": horizon_diagnostic}
            ).fetchall()
        }
        complications = {
            (r, p): d
            for r, p, d in conn.execute(
                SQL_COMPLICATIONS, {"codes": CODES_COMPLICATION}
            ).fetchall()
        }
        visites_apres = {
            (r, p)
            for r, p in conn.execute(
                SQL_VISITES_APRES_HORIZON, {"horizon": horizon}
            ).fetchall()
        }
        personnes = {
            (r, p): (g, y)
            for r, p, g, y in conn.execute(SQL_PERSONNES).fetchall()
        }

        # --- Classification de la cohorte ---
        patients_cohorte: list[tuple[str, int]] = []
        lignes_cohorte: list[tuple] = []
        t0_texte = t0.strftime("%Y-%m-%d")
        for (region, person_id), date_diagnostic in diagnostics.items():
            classe = classer_cible(
                date_diagnostic,
                complications.get((region, person_id)),
                (region, person_id) in visites_apres,
                t0,
                horizon,
            )
            stats["classes"][classe] += 1
            if classe not in ("cible_0", "cible_1"):
                continue
            patients_cohorte.append((region, person_id))
            gender_concept_id, year_of_birth = personnes.get((region, person_id), (None, None))
            lignes_cohorte.append(
                (person_id, region, t0_texte, 1 if classe == "cible_1" else 0,
                 gender_concept_id, year_of_birth, _horodatage(date_diagnostic))
            )

        lignes_cohorte.sort(key=lambda ligne: (ligne[1], ligne[0]))
        _ecrire_csv(
            dossier_sortie / "cohorte.csv",
            ["person_id", "region", "t0", "cible", "gender_concept_id",
             "year_of_birth", "date_diagnostic"],
            lignes_cohorte,
        )
        stats["cohorte"]["patients"] = len(lignes_cohorte)

        parametres = {
            "regions": [region for region, _ in patients_cohorte],
            "person_ids": [person_id for _, person_id in patients_cohorte],
        }

        # --- Mesures (anti-fuite : mesure strictement avant T0) ---
        mesures = conn.execute(SQL_MESURES, parametres).fetchall()
        stats["measurements"]["lues"] = len(mesures)
        mesures_avant: list[tuple] = []
        for region, person_id, code, date_mesure, valeur, unite, valeur_source in mesures:
            if not est_strictement_avant(date_mesure, t0):
                stats["measurements"]["supprimees_non_avant_t0"] += 1
                continue
            mesures_avant.append((person_id, region, code, date_mesure, valeur, unite, valeur_source))
        mesures_avant, doublons = dedupliquer(mesures_avant)
        stats["measurements"]["doublons_supprimes"] = doublons

        lignes_mesures: list[tuple] = []
        for person_id, region, code, date_mesure, valeur, unite, _ in mesures_avant:
            hors_bornes = valeur_hors_bornes(code, valeur)
            unite_ko = unite_inattendue(code, unite)
            if hors_bornes:
                stats["measurements"]["valeurs_hors_bornes"] += 1
            if unite_ko:
                stats["measurements"]["unites_inattendues"] += 1
            lignes_mesures.append(
                (person_id, region, code, _horodatage(date_mesure), _texte(valeur),
                 _texte(unite), 1 if hors_bornes else 0, 1 if unite_ko else 0)
            )
        lignes_mesures.sort(key=lambda ligne: (ligne[1], ligne[0], ligne[3]))
        _ecrire_csv(
            dossier_sortie / "measurements.csv",
            ["person_id", "region", "measurement_source_value", "measurement_datetime",
             "value_as_number", "unit_source_value", "valeur_hors_bornes", "unite_inattendue"],
            lignes_mesures,
        )
        stats["measurements"]["ecrites"] = len(lignes_mesures)

        # --- Diagnostics / médicaments (anti-fuite : début < T0, fin >= T0 vidée) ---
        stats["conditions"] = _extraire_avec_dates_fin(
            conn, SQL_CONDITIONS, parametres, t0, dossier_sortie,
            "conditions.csv",
            ["person_id", "region", "condition_source_value",
             "condition_start_datetime", "condition_end_datetime"],
        )
        stats["drugs"] = _extraire_avec_dates_fin(
            conn, SQL_MEDICAMENTS, parametres, t0, dossier_sortie,
            "drugs.csv",
            ["person_id", "region", "drug_source_value", "drug_exposure_start_datetime",
             "drug_exposure_end_datetime", "quantity", "days_supply"],
        )

    return stats


def _extraire_avec_dates_fin(conn, requete, parametres, t0, dossier_sortie, nom_fichier, entetes) -> Counter:
    """Tables avec date de début et de fin : conditions et médicaments."""
    lignes_brutes = conn.execute(requete, parametres).fetchall()
    compteur: Counter = Counter()
    compteur["lues"] = len(lignes_brutes)
    retenues: list[tuple] = []
    for region, person_id, code, debut, fin, *reste in lignes_brutes:
        if not est_strictement_avant(debut, t0):
            compteur["supprimees_non_avant_t0"] += 1
            continue
        fin, videe = vider_date_fin(fin, t0)
        if videe:
            compteur["dates_fin_videes"] += 1
        if fin is not None and fin < debut:
            compteur["dates_incoherentes_supprimees"] += 1
            continue
        retenues.append((person_id, region, code, debut, fin, *reste))
    retenues, doublons = dedupliquer(retenues)
    compteur["doublons_supprimes"] = doublons

    lignes_ecrites = [
        (person_id, region, code, _horodatage(debut), _horodatage(fin),
         *[_texte(valeur) for valeur in reste])
        for person_id, region, code, debut, fin, *reste in retenues
    ]
    lignes_ecrites.sort(key=lambda ligne: (ligne[1], ligne[0], ligne[3], ligne[2]))
    _ecrire_csv(dossier_sortie / nom_fichier, entetes, lignes_ecrites)
    compteur["ecrites"] = len(lignes_ecrites)
    return compteur


# ---------------------------------------------------------------------------
# Entrée en ligne de commande
# ---------------------------------------------------------------------------
def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Extraction du jeu de données ms-ia-complications.")
    parser.add_argument("--t0", default=T0_DEFAUT, help=f"Date d'index T0 (défaut {T0_DEFAUT}).")
    parser.add_argument("--diagnostic-horizon", default=DIAGNOSTIC_HORIZON_DEFAUT,
                        help=f"Diagnostic de diabète exigé <= cette date (défaut {DIAGNOSTIC_HORIZON_DEFAUT}).")
    parser.add_argument("--horizon", default=HORIZON_CIBLE_DEFAUT,
                        help=f"Borne haute de la fenêtre cible (défaut {HORIZON_CIBLE_DEFAUT}).")
    parser.add_argument("--output-dir", default="output",
                        help="Dossier de sortie des CSV (défaut ./output).")
    args = parser.parse_args(argv)

    url = os.environ.get("IA_DATABASE_URL")
    if not url:
        print("ERREUR : la variable d'environnement IA_DATABASE_URL est absente.", file=sys.stderr)
        return 2

    t0 = _jour(args.t0)
    horizon_diagnostic = _jour(args.diagnostic_horizon)
    horizon = _jour(args.horizon)
    dossier_sortie = Path(args.output_dir)

    stats = extraire(url, t0, horizon_diagnostic, horizon, dossier_sortie)
    _afficher_resume(stats, dossier_sortie)
    return 0


def _afficher_resume(stats: dict, dossier_sortie: Path) -> None:
    classes = stats["classes"]
    print(f"Cohorte retenue : {stats['cohorte']['patients']} patients -> {dossier_sortie / 'cohorte.csv'}")
    print("  Patients par classe :")
    for classe in ("cible_1", "cible_0", "exclu_avant", "exclu_suivi"):
        print(f"    {classe:12s} : {classes.get(classe, 0)}")
    print("Total diagnostics eligibles : "
          f"{sum(classes.values())}")
    for table, nom in (("measurements", "measurements.csv"),
                       ("conditions", "conditions.csv"),
                       ("drugs", "drugs.csv")):
        compteur = stats[table]
        print(f"  {nom:16s} : {compteur.get('ecrites', 0)} lignes ecrites "
              f"(lues={compteur.get('lues', 0)}, "
              f"non_avant_T0={compteur.get('supprimees_non_avant_t0', 0)}, "
              f"dates_fin_videes={compteur.get('dates_fin_videes', 0)}, "
              f"dates_incoherentes={compteur.get('dates_incoherentes_supprimees', 0)}, "
              f"doublons={compteur.get('doublons_supprimes', 0)})")
    mesures = stats["measurements"]
    print(f"    signalements measurements : hors_bornes={mesures.get('valeurs_hors_bornes', 0)}, "
          f"unites_inattendues={mesures.get('unites_inattendues', 0)}")


if __name__ == "__main__":
    raise SystemExit(main())
