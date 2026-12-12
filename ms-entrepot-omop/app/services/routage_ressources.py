"""
Routage d'un dossier DPI (``BundleLu``) vers les régions OMOP.

Fonctions PURES : aucune écriture en base, aucun appel réseau, aucun log.
Ce module est distinct de ``app/services/routage.py`` (qui reste utilisé par la
route actuelle et n'est pas modifié) : il fournit le routage PAR RESSOURCE.

Résolution d'un établissement vers une région :
  a) correspondance exacte dans ``data/etablissements.csv`` ;
  b) sinon code ville extrait de l'identifiant ``{TYPE}-{VILLE}-{NUM}`` puis
     ``data/codes_ville.csv`` ;
  c) sinon ``None``.
Un identifiant inconnu ou mal formé ne lève JAMAIS d'exception.

Chemins configurables :
  - ``ETABLISSEMENTS_CSV`` (déjà utilisée par le service) pour le référentiel ;
  - ``CODES_VILLE_CSV`` (nouvelle variable) pour la table de correspondance
    code ville -> région (PROVISOIRE, à comparer avec la liste réelle du DPI).
"""

from __future__ import annotations

import csv
import os
from dataclasses import dataclass
from functools import lru_cache
from pathlib import Path

_SERVICE_DIR = Path(__file__).resolve().parent.parent.parent
_ETABLISSEMENTS_DEFAUT = _SERVICE_DIR / "data" / "etablissements.csv"
_CODES_VILLE_DEFAUT = _SERVICE_DIR / "data" / "codes_ville.csv"


@dataclass(frozen=True)
class Anomalie:
    """Ressource non routable (jamais de donnée nominative dans les champs)."""

    type_ressource: str | None
    id_fhir: str | None
    etablissement_id: str | None
    motif: str


@dataclass
class ResultatRoutage:
    """Résultat du routage d'un dossier : régions cibles et anomalies."""

    regions: tuple[str, ...]
    par_ressource: dict[tuple[str, str | None], tuple[str, ...]]
    anomalies: tuple[Anomalie, ...]
    aucune_region: bool


# --- Lecture des référentiels (mise en cache) ----------------------------------

def _lire_csv(chemin: str, cle: str) -> dict[str, str]:
    """Lit un CSV ``<cle>,...,region`` ; ignore les lignes '#', tolère les doublons."""
    correspondance: dict[str, str] = {}
    fichier = Path(chemin)
    if not fichier.is_file():
        return correspondance
    try:
        with open(fichier, "r", encoding="utf-8-sig", newline="") as flux:
            lignes = (ligne for ligne in flux if not ligne.lstrip().startswith("#"))
            for ligne in csv.DictReader(lignes):
                code = (ligne.get(cle) or "").strip()
                region = (ligne.get("region") or "").strip()
                if code and code not in correspondance:  # premier gagnant
                    correspondance[code] = region
    except OSError:
        return correspondance
    return correspondance


@lru_cache(maxsize=16)
def _etablissements(chemin: str) -> dict[str, str]:
    return _lire_csv(chemin, "etablissement_id")


@lru_cache(maxsize=16)
def _villes(chemin: str) -> dict[str, str]:
    return _lire_csv(chemin, "code_ville")


def vider_caches() -> None:
    """Vide les caches de lecture des référentiels (utilisé par les tests)."""
    _etablissements.cache_clear()
    _villes.cache_clear()


def _chemin_etablissements(csv_etab) -> str:
    if csv_etab is not None:
        return str(csv_etab)
    return str(os.environ.get("ETABLISSEMENTS_CSV") or _ETABLISSEMENTS_DEFAUT)


def _chemin_villes(csv_villes) -> str:
    if csv_villes is not None:
        return str(csv_villes)
    return str(os.environ.get("CODES_VILLE_CSV") or _CODES_VILLE_DEFAUT)


def _extraire_code_ville(etab_id: str):
    """Extrait ``VILLE`` d'un identifiant ``{TYPE}-{VILLE}-{NUM}`` ou ``None``."""
    morceaux = etab_id.split("-")
    if len(morceaux) != 3:
        return None
    ville = morceaux[1].strip().upper()
    return ville or None


def region_etablissement(etab_id, csv_etab=None, csv_villes=None):
    """Région d'un identifiant d'établissement, ou ``None`` (jamais d'exception)."""
    if not isinstance(etab_id, str):
        return None
    etab_id = etab_id.strip()
    if not etab_id:
        return None
    region = _etablissements(_chemin_etablissements(csv_etab)).get(etab_id)
    if region:
        return region
    ville = _extraire_code_ville(etab_id)
    if ville is None:
        return None
    return _villes(_chemin_villes(csv_villes)).get(ville) or None


# --- Routage -------------------------------------------------------------------

def _id_de_reference(reference):
    """
    Renvoie l'identifiant d'une référence FHIR, ou ``None``.

    Accepte la forme relative ``Type/id``, l'URL absolue ``…/Type/id`` et la
    forme absolue ``urn:uuid:<id>`` (utilisée comme ``fullUrl`` dans un Bundle).
    """
    if not isinstance(reference, str) or not reference:
        return None
    reference = reference.split("#", 1)[0].split("?", 1)[0].rstrip("/")
    if not reference:
        return None
    if "/" in reference:
        return reference.rsplit("/", 1)[-1] or None
    if reference.startswith("urn:"):
        return reference.rsplit(":", 1)[-1] or None
    return reference


def router_ressources(bundle_lu, csv_etab=None, csv_villes=None) -> ResultatRoutage:
    """
    Route chaque ressource conservée vers une ou plusieurs régions.

    Renvoie les régions cibles par ressource et la liste des anomalies.
    Ne lève jamais d'exception : une ressource non routable devient une anomalie.
    """
    ressources = bundle_lu.ressources
    anomalies: list[Anomalie] = []
    affectations: dict[tuple[str, str | None], tuple[str, ...]] = {}

    def region_du_provider(reference):
        identifiant = _id_de_reference(reference)
        if identifiant is None:
            return None
        organisation = bundle_lu.resoudre(reference)
        etablissement = identifiant
        if (isinstance(organisation, dict)
                and organisation.get("resourceType") == "Organization"):
            etablissement = organisation.get("etablissement_id") or identifiant
        return region_etablissement(etablissement, csv_etab, csv_villes)

    regions_par_encounter: dict[str, tuple[str, ...]] = {}

    # 1. Organization -> sa propre région.
    for organisation in ressources.get("Organization", []):
        identifiant = organisation.get("id")
        etablissement = organisation.get("etablissement_id")
        region = region_etablissement(etablissement, csv_etab, csv_villes)
        if region:
            affectations[("Organization", identifiant)] = (region,)
        else:
            anomalies.append(
                Anomalie("Organization", identifiant, etablissement, "établissement inconnu")
            )

    # 2. Encounter -> région de son serviceProvider.
    for encounter in ressources.get("Encounter", []):
        identifiant = encounter.get("id")
        region = region_du_provider(encounter.get("service_provider_ref"))
        if region:
            affectations[("Encounter", identifiant)] = (region,)
            if identifiant:
                regions_par_encounter[identifiant] = (region,)
        else:
            etablissement = _id_de_reference(encounter.get("service_provider_ref"))
            anomalies.append(
                Anomalie("Encounter", identifiant, etablissement,
                         "établissement de la consultation inconnu")
            )

    def regions_de_encounter(reference):
        identifiant = bundle_lu.id_reference(reference)
        if identifiant is None:
            return None
        return regions_par_encounter.get(identifiant)

    # 3. Observation / Procedure / MedicationRequest -> région de leur Encounter.
    for type_ressource in ("Observation", "Procedure", "MedicationRequest"):
        for ressource in ressources.get(type_ressource, []):
            identifiant = ressource.get("id")
            regions = regions_de_encounter(ressource.get("encounter_ref"))
            if regions:
                affectations[(type_ressource, identifiant)] = regions
            else:
                anomalies.append(
                    Anomalie(type_ressource, identifiant, None,
                             "consultation référencée introuvable ou non routée")
                )

    regions_consultations = tuple(
        sorted({r for regs in regions_par_encounter.values() for r in regs})
    )

    # 4. Condition : via son Encounter, ou toutes les consultations si chronique.
    for condition in ressources.get("Condition", []):
        identifiant = condition.get("id")
        reference = condition.get("encounter_ref")
        categories = condition.get("category_codes") or []
        if reference:
            regions = regions_de_encounter(reference)
            if regions:
                affectations[("Condition", identifiant)] = regions
            else:
                anomalies.append(
                    Anomalie("Condition", identifiant, None,
                             "consultation référencée introuvable ou non routée")
                )
        elif "problem-list-item" in categories:
            if regions_consultations:
                affectations[("Condition", identifiant)] = regions_consultations
            else:
                anomalies.append(
                    Anomalie("Condition", identifiant, None,
                             "aucune consultation pour la condition chronique")
                )
        else:
            anomalies.append(Anomalie("Condition", identifiant, None, "condition non routable"))

    # 5. MedicationDispense : région de la prescription liée, sinon du performer.
    for dispense in ressources.get("MedicationDispense", []):
        identifiant = dispense.get("id")
        regions = None
        for reference in dispense.get("authorizing_prescription_refs") or []:
            pres_id = bundle_lu.id_reference(reference)
            if pres_id and ("MedicationRequest", pres_id) in affectations:
                regions = affectations[("MedicationRequest", pres_id)]
                break
        if regions is None:
            for reference in dispense.get("performer_refs") or []:
                region = region_du_provider(reference)
                if region:
                    regions = (region,)
                    break
        if regions:
            affectations[("MedicationDispense", identifiant)] = regions
        else:
            anomalies.append(
                Anomalie("MedicationDispense", identifiant, None,
                         "ni prescription ni délivrance routables")
            )

    regions_globales = tuple(sorted({r for regs in affectations.values() for r in regs}))

    # 6. Patient -> toutes les régions où au moins une ressource a été routée.
    for patient in ressources.get("Patient", []):
        if regions_globales:
            affectations[("Patient", patient.get("id"))] = regions_globales

    aucune_region = not regions_globales
    if aucune_region:
        anomalies.append(Anomalie(None, None, None, "aucune région résolue"))

    return ResultatRoutage(
        regions=regions_globales,
        par_ressource=affectations,
        anomalies=tuple(anomalies),
        aucune_region=aucune_region,
    )
