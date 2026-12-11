"""
Conversion d'un dossier DPI lu (``BundleLu``) + routé (``ResultatRoutage``) vers
des LIGNES OMOP, région par région.

Fonctions PURES : aucune écriture en base, aucune connexion, aucun appel réseau,
aucun branchement dans les routes. Ce module est distinct de
``app/services/fhir_omop.py`` (conversion historique, non importée).

Sécurité :
  - l'INS n'apparaît JAMAIS dans une ligne, un log ou un message : il ne sert
    qu'à calculer le pseudonyme (et n'est donc jamais conservé ici) ;
  - aucune donnée nominative (nom, adresse, téléphone, texte libre) dans les
    lignes : les ``*_source_value`` sont au format ``système|code`` ;
  - ``concept_id = 0`` quand la traduction échoue ; le code d'origine n'est
    jamais perdu (il reste dans ``*_source_value``).

Le paramètre ``concept_fn`` est injectable (défaut ``vocab.concept_id``) pour
que les tests n'aient pas besoin d'une base.
"""

from __future__ import annotations

import hashlib
import math
import re
from dataclasses import dataclass
from datetime import date, datetime, timedelta

from app.services import vocab
from app.services.pseudonymisation import pseudonymiser

# --- drug_type_concept_id : valeurs PROVISOIRES « À CONFIRMER » ---------------
# Candidats lus en LECTURE SEULE sur la base locale pg-test (vocabulaire des
# Type Concept) :
#   32838 « EHR prescription »                    standard_concept='S', invalid_reason NULL
#   32825 « EHR dispensing record »               standard_concept='S', invalid_reason NULL
#   38000177 « Prescription written »             standard_concept vide (NON standard)
#   38000175 « Prescription dispensed in pharmacy » standard_concept vide (NON standard)
# Paire retenue car valide ET standard :
DRUG_TYPE_PRESCRIT = 32838  # À CONFIRMER (candidat standard : EHR prescription)
DRUG_TYPE_DELIVRE = 32825   # À CONFIRMER (candidat standard : EHR dispensing record)

# --- visit_concept_id (classes FHIR Encounter.class) --------------------------
VISIT_CONCEPT_PAR_CLASS = {"AMB": 9202, "IMP": 9201, "EMER": 9203}

# Statuts d'Encounter effectivement chargés.
STATUTS_ENCOUNTER_CHARGES = frozenset({"finished", "in-progress", "arrived"})

# Systèmes FHIR préférés par domaine, testés dans l'ordre.
SYSTEMES_CONDITION = ("http://snomed.info/sct", "http://hl7.org/fhir/sid/icd-10")
SYSTEMES_MESURE = ("http://loinc.org",)
SYSTEMES_MEDICAMENT = ("http://www.whocc.no/atc",
                       "http://www.nlm.nih.gov/research/umls/rxnorm")
SYSTEMES_PROCEDURE = ("http://snomed.info/sct",)

LOINC_TENSION = "85354-9"
LOINC_SYSTOLIQUE = "8480-6"
LOINC_DIASTOLIQUE = "8462-4"

# Unités de durée acceptées (jours uniquement).
UNITES_JOURS = frozenset({"j", "d", "jour", "jours", "day", "days"})

# Colonnes produites, par table.
TABLES = (
    "person",
    "care_site",
    "visit_occurrence",
    "condition_occurrence",
    "measurement",
    "drug_exposure",
    "procedure_occurrence",
)

_RE_TENSION = re.compile(r"^\s*(\d+(?:[.,]\d+)?)\s*/\s*(\d+(?:[.,]\d+)?)\s*(.*)$")


@dataclass
class ResultatConversion:
    """
    Lignes OMOP produites pour un dossier.

    Attributs :
        regions       : régions cibles (celles du routage).
        par_region    : ``region -> table -> liste de lignes`` (dicts).
        compteurs     : ``region -> table -> nombre de lignes``.
        ecartees      : ``type de ressource -> nb`` (liste blanche, repris de BundleLu).
        non_chargees  : ``motif -> nb`` (Encounter écarté ou dépendant d'un Encounter écarté).
        anomalies     : anomalies de routage héritées (jamais de donnée nominative).
    """

    regions: tuple[str, ...]
    par_region: dict[str, dict[str, list[dict]]]
    compteurs: dict[str, dict[str, int]]
    ecartees: dict[str, int]
    non_chargees: dict[str, int]
    anomalies: tuple


def id_deterministe(*parties) -> int:
    """
    Entier positif sur 63 bits dérivé d'un SHA-256 des parties fournies.

    Mêmes entrées -> même identifiant, toujours (idempotence et stabilité entre
    régions). RISQUE DE COLLISION : 63 bits (≈ 9,2·10¹⁸ valeurs) ; par le
    paradoxe des anniversaires, une collision reste très improbable à l'échelle
    d'un entrepôt, mais n'est pas mathématiquement nulle. On n'utilise que le
    premier mot de 64 bits du condensat, ramené à 63 bits pour rester dans un
    BIGINT signé positif.
    """
    brut = "|".join("" if partie is None else str(partie) for partie in parties)
    condensat = hashlib.sha256(brut.encode("utf-8")).digest()
    return int.from_bytes(condensat[:8], "big") & ((1 << 63) - 1)


def _source_value(coding) -> str:
    """``système|code`` d'un coding (jamais de texte libre)."""
    systeme = coding.get("system") or ""
    return f"{systeme}|{coding.get('code')}"


def _coder(codings, systemes, concept_fn):
    """
    Choisit un coding et le traduit : ``(concept_id, source_value)``.

    Parcourt les systèmes préférés dans l'ordre : le premier coding qui donne un
    ``concept_id`` non nul est retenu ; sinon on garde le premier coding
    disponible. ``source_value`` = ``système|code`` du coding RETENU. Aucun
    coding -> ``(0, "")``.
    """
    if not codings:
        return 0, ""
    cibles = [vocab.normaliser_systeme(s) for s in systemes]
    ordonnes: list[dict] = []
    for cible in cibles:
        for coding in codings:
            if (cible is not None
                    and vocab.normaliser_systeme(coding.get("system")) == cible
                    and coding.get("code") is not None
                    and coding not in ordonnes):
                ordonnes.append(coding)
    for coding in codings:
        if coding.get("code") is not None and coding not in ordonnes:
            ordonnes.append(coding)
    for coding in ordonnes:
        identifiant = concept_fn(coding.get("code"), coding.get("system"))
        if identifiant:
            return identifiant, _source_value(coding)
    return 0, _source_value(ordonnes[0])


def _etablissement_de_reference(reference, bundle_lu):
    """Identifiant d'établissement derrière une référence d'Organization."""
    organisation = bundle_lu.resoudre(reference)
    if (isinstance(organisation, dict)
            and organisation.get("resourceType") == "Organization"):
        return organisation.get("etablissement_id") or bundle_lu.id_reference(reference)
    return bundle_lu.id_reference(reference)


def _concept_visit(classe):
    """``visit_concept_id`` d'une classe d'Encounter (0 si inconnue)."""
    if not isinstance(classe, str):
        return 0
    return VISIT_CONCEPT_PAR_CLASS.get(classe, 0)


def _annee_et_tranche(birth, aujourd_hui=None):
    """
    ``(year_of_birth, tranche_age)`` depuis ``birthDate``.

    Libellés identiques à ``pseudonymisation`` ("0-4" … "85+") ; ``'inconnu'``
    si la date est absente ou invalide. Aucune exception n'est levée.
    """
    if not isinstance(birth, str) or not birth:
        return None, "inconnu"
    try:
        naissance = date.fromisoformat(birth[:10])
    except ValueError:
        return None, "inconnu"
    reference = aujourd_hui if aujourd_hui is not None else date.today()
    age = (reference.year - naissance.year
           - ((reference.month, reference.day) < (naissance.month, naissance.day)))
    if age < 0:
        return naissance.year, "inconnu"
    if age >= 85:
        return naissance.year, "85+"
    borne = (age // 5) * 5
    return naissance.year, f"{borne}-{borne + 4}"


def _duree_jours(objet):
    """Nombre de jours d'un ``{value, unit}`` (unités jours/d seulement), sinon None."""
    if not isinstance(objet, dict):
        return None
    valeur = objet.get("value")
    unite = objet.get("unit")
    if unite is not None and str(unite).strip().lower() not in UNITES_JOURS:
        return None
    if isinstance(valeur, bool) or not isinstance(valeur, (int, float)):
        return None
    return valeur


def _quantite_prescrite(objet):
    """Quantité strictement positive et finie, conformément au contrat DPI."""
    valeur = objet.get("value") if isinstance(objet, dict) else None
    if isinstance(valeur, bool) or not isinstance(valeur, (int, float)):
        return None
    if valeur <= 0 or (isinstance(valeur, float) and not math.isfinite(valeur)):
        return None
    return valeur


def _ajouter_jours(debut, jours):
    """``debut`` + ``jours`` (ISO 8601), ou None si début/durée inconnus."""
    if debut is None or jours is None:
        return None
    try:
        instant = datetime.fromisoformat(str(debut))
    except ValueError:
        return None
    return (instant + timedelta(days=jours)).isoformat()


def _code_loinc(codings):
    """Code du premier coding LOINC, ou None."""
    for coding in codings:
        if vocab.normaliser_systeme(coding.get("system")) == "LOINC":
            return coding.get("code")
    return None


def _analyser_tension(valeur):
    """``(systolique, diastolique, unité)`` d'un valueString "140/90 mmHg", sinon None."""
    if not isinstance(valeur, str):
        return None
    trouve = _RE_TENSION.match(valeur)
    if trouve is None:
        return None
    systolique = float(trouve.group(1).replace(",", "."))
    diastolique = float(trouve.group(2).replace(",", "."))
    unite = (trouve.group(3) or "").strip() or "mmHg"
    return systolique, diastolique, unite


def _texte_source_mesure(valeur):
    """Conserve à l'identique une chaîne non vide stockable en TEXT PostgreSQL."""
    if not isinstance(valeur, str) or not valeur.strip() or "\x00" in valeur:
        return None
    try:
        valeur.encode("utf-8")
    except UnicodeEncodeError:
        return None
    return valeur


def _lignes_mesure(observation, id_fhir, person_id, visit_occurrence_id, concept_fn):
    """Une ou deux lignes ``measurement`` pour une Observation."""
    codings = observation.get("code_codings") or []
    date_mesure = observation.get("effective_datetime")
    code_loinc = _code_loinc(codings)
    valeur_source = _texte_source_mesure(observation.get("value_string"))
    tension = _analyser_tension(valeur_source) if code_loinc == LOINC_TENSION else None

    if tension is not None:
        systolique, diastolique, unite = tension
        base = {
            "person_id": person_id,
            "visit_occurrence_id": visit_occurrence_id,
            "measurement_datetime": date_mesure,
            "unit_source_value": unite,
            "value_source_value": valeur_source,
        }
        return [
            {
                **base,
                "measurement_id": id_deterministe(
                    "measurement", person_id, id_fhir, "systolique"),
                "measurement_concept_id": concept_fn(LOINC_SYSTOLIQUE, "http://loinc.org"),
                "value_as_number": systolique,
                "measurement_source_value": f"http://loinc.org|{LOINC_SYSTOLIQUE}",
            },
            {
                **base,
                "measurement_id": id_deterministe(
                    "measurement", person_id, id_fhir, "diastolique"),
                "measurement_concept_id": concept_fn(LOINC_DIASTOLIQUE, "http://loinc.org"),
                "value_as_number": diastolique,
                "measurement_source_value": f"http://loinc.org|{LOINC_DIASTOLIQUE}",
            },
        ]

    concept, source = _coder(codings, SYSTEMES_MESURE, concept_fn)
    value_quantity = observation.get("value_quantity")
    valeur = value_quantity.get("value") if isinstance(value_quantity, dict) else None
    unite = value_quantity.get("unit") if isinstance(value_quantity, dict) else None
    return [
        {
            "measurement_id": id_deterministe("measurement", person_id, id_fhir),
            "person_id": person_id,
            "visit_occurrence_id": visit_occurrence_id,
            "measurement_concept_id": concept,
            "measurement_datetime": date_mesure,
            "value_as_number": valeur,
            "unit_source_value": unite,
            "measurement_source_value": source,
            "value_source_value": valeur_source,
        }
    ]


def convertir(bundle_lu, routage, concept_fn=None, aujourd_hui=None) -> ResultatConversion:
    """
    Convertit un dossier lu + routé en lignes OMOP, région par région.

    ``concept_fn(code, systeme) -> int`` est injectable (défaut ``vocab.concept_id``).
    ``aujourd_hui`` fixe la date de référence des tranches d'âge (tests).
    """
    if concept_fn is None:
        concept_fn = vocab.concept_id

    index = bundle_lu.index
    patient = (bundle_lu.ressources.get("Patient") or [{}])[0]
    pseudonyme = pseudonymiser(bundle_lu.ins)
    person_id = id_deterministe("person", pseudonyme)
    # Les ids des tables portées par le patient (visit, condition, measurement,
    # drug, procedure) incluent person_id : deux patients réutilisant le MÊME id
    # de ressource FHIR ne peuvent donc jamais entrer en collision. ``person_id``
    # ne dépend que du pseudonyme, ``care_site_id`` que de l'établissement (il est
    # partagé entre patients).

    gender = patient.get("gender")
    if gender == "male":
        sexe = 8507
    elif gender == "female":
        sexe = 8532
    else:
        sexe = 0
    year_of_birth, tranche_age = _annee_et_tranche(patient.get("birthDate"), aujourd_hui)

    regions = tuple(routage.regions)
    par_region: dict[str, dict[str, list[dict]]] = {
        region: {table: [] for table in TABLES} for region in regions
    }
    non_chargees: dict[str, int] = {}

    def incrementer(motif: str) -> None:
        non_chargees[motif] = non_chargees.get(motif, 0) + 1

    ligne_person = {
        "person_id": person_id,
        "person_source_value": pseudonyme,
        "gender_concept_id": sexe,
        "year_of_birth": year_of_birth,
        "tranche_age": tranche_age,
    }
    for region in regions:
        par_region[region]["person"].append(dict(ligne_person))

    # 1. Encounter : statuts chargés, statuts écartés (et dépendants).
    visit_id: dict[str, int] = {}
    encounters_ecartes: set[str] = set()
    for (type_ressource, id_fhir), cibles in routage.par_ressource.items():
        if type_ressource != "Encounter":
            continue
        encounter = index.get(id_fhir) or {}
        if encounter.get("status") not in STATUTS_ENCOUNTER_CHARGES:
            incrementer("encounter_non_charge")
            if id_fhir:
                encounters_ecartes.add(id_fhir)
            continue
        identifiant_visite = id_deterministe("visit_occurrence", person_id, id_fhir)
        if id_fhir:
            visit_id[id_fhir] = identifiant_visite
        for region in cibles:
            par_region[region]["visit_occurrence"].append({
                "visit_occurrence_id": identifiant_visite,
                "person_id": person_id,
                "visit_concept_id": _concept_visit(encounter.get("class_code")),
                "visit_start_datetime": encounter.get("period_start"),
                "visit_end_datetime": encounter.get("period_end"),
                "visit_source_value": id_fhir,
                "care_site_source_value": _etablissement_de_reference(
                    encounter.get("service_provider_ref"), bundle_lu),
            })

    # 2. Organization routée -> care_site.
    for (type_ressource, id_fhir), cibles in routage.par_ressource.items():
        if type_ressource != "Organization":
            continue
        organisation = index.get(id_fhir) or {}
        for region in cibles:
            par_region[region]["care_site"].append({
                "care_site_id": id_deterministe("care_site", id_fhir),
                "care_site_source_value": organisation.get("etablissement_id"),
                "care_site_source_id": id_fhir,
            })

    # 3. Condition.
    for (type_ressource, id_fhir), cibles in routage.par_ressource.items():
        if type_ressource != "Condition":
            continue
        condition = index.get(id_fhir) or {}
        id_encounter = bundle_lu.id_reference(condition.get("encounter_ref"))
        if id_encounter and id_encounter in encounters_ecartes:
            incrementer("encounter_parent_ecarte")
            continue
        concept, source = _coder(condition.get("code_codings"), SYSTEMES_CONDITION, concept_fn)
        chronique = "problem-list-item" in (condition.get("category_codes") or [])
        debut = condition.get("onset_datetime")
        if debut is None and id_encounter:
            debut = (index.get(id_encounter) or {}).get("period_start")
        identifiant_visite = None
        if not chronique and id_encounter:
            identifiant_visite = visit_id.get(id_encounter)
        for region in cibles:
            par_region[region]["condition_occurrence"].append({
                "condition_occurrence_id": id_deterministe(
                    "condition_occurrence", person_id, id_fhir),
                "person_id": person_id,
                "visit_occurrence_id": identifiant_visite,
                "condition_concept_id": concept,
                "condition_start_datetime": debut,
                "condition_source_value": source,
            })

    # 4. Observation -> measurement.
    for (type_ressource, id_fhir), cibles in routage.par_ressource.items():
        if type_ressource != "Observation":
            continue
        observation = index.get(id_fhir) or {}
        id_encounter = bundle_lu.id_reference(observation.get("encounter_ref"))
        if id_encounter and id_encounter in encounters_ecartes:
            incrementer("encounter_parent_ecarte")
            continue
        identifiant_visite = visit_id.get(id_encounter) if id_encounter else None
        lignes = _lignes_mesure(observation, id_fhir, person_id, identifiant_visite, concept_fn)
        for region in cibles:
            par_region[region]["measurement"].extend(dict(ligne) for ligne in lignes)

    # 5. Procedure -> procedure_occurrence.
    for (type_ressource, id_fhir), cibles in routage.par_ressource.items():
        if type_ressource != "Procedure":
            continue
        procedure = index.get(id_fhir) or {}
        id_encounter = bundle_lu.id_reference(procedure.get("encounter_ref"))
        if id_encounter and id_encounter in encounters_ecartes:
            incrementer("encounter_parent_ecarte")
            continue
        concept, source = _coder(procedure.get("code_codings"), SYSTEMES_PROCEDURE, concept_fn)
        identifiant_visite = visit_id.get(id_encounter) if id_encounter else None
        for region in cibles:
            par_region[region]["procedure_occurrence"].append({
                "procedure_occurrence_id": id_deterministe(
                    "procedure_occurrence", person_id, id_fhir),
                "person_id": person_id,
                "visit_occurrence_id": identifiant_visite,
                "procedure_concept_id": concept,
                "procedure_datetime": procedure.get("performed_datetime"),
                "procedure_source_value": source,
            })

    # 6. Medication -> drug_exposure (prescrit / délivré).
    for (type_ressource, id_fhir), cibles in routage.par_ressource.items():
        if type_ressource == "MedicationRequest":
            demande = index.get(id_fhir) or {}
            id_encounter = bundle_lu.id_reference(demande.get("encounter_ref"))
            if id_encounter and id_encounter in encounters_ecartes:
                incrementer("encounter_parent_ecarte")
                continue
            concept, source = _coder(
                demande.get("medication_codings"), SYSTEMES_MEDICAMENT, concept_fn)
            debut = demande.get("authored_on")
            jours = _duree_jours(demande.get("expected_supply_duration"))
            ligne = {
                "drug_exposure_id": id_deterministe("drug_exposure", person_id, id_fhir),
                "person_id": person_id,
                "visit_occurrence_id": visit_id.get(id_encounter) if id_encounter else None,
                "drug_concept_id": concept,
                "drug_exposure_start_datetime": debut,
                "drug_exposure_end_datetime": _ajouter_jours(debut, jours),
                "drug_type_concept_id": DRUG_TYPE_PRESCRIT,
                "drug_source_value": source,
                "quantity": _quantite_prescrite(demande.get("prescribed_quantity")),
                "days_supply": jours,
            }
            for region in cibles:
                par_region[region]["drug_exposure"].append(dict(ligne))

        elif type_ressource == "MedicationDispense":
            delivrance = index.get(id_fhir) or {}
            codings = delivrance.get("medication_codings") or []
            if not codings:  # repli : médicament de la prescription liée
                for reference in delivrance.get("authorizing_prescription_refs") or []:
                    demande = bundle_lu.resoudre(reference)
                    if isinstance(demande, dict) and demande.get("medication_codings"):
                        codings = demande["medication_codings"]
                        break
            concept, source = _coder(codings, SYSTEMES_MEDICAMENT, concept_fn)
            debut = delivrance.get("when_handed_over")
            jours = _duree_jours(delivrance.get("days_supply"))
            quantite = delivrance.get("quantity")
            ligne = {
                "drug_exposure_id": id_deterministe("drug_exposure", person_id, id_fhir),
                "person_id": person_id,
                "visit_occurrence_id": None,  # une dispensation n'appartient pas à la consultation
                "drug_concept_id": concept,
                "drug_exposure_start_datetime": debut,
                "drug_exposure_end_datetime": _ajouter_jours(debut, jours),
                "drug_type_concept_id": DRUG_TYPE_DELIVRE,
                "drug_source_value": source,
                "quantity": quantite.get("value") if isinstance(quantite, dict) else None,
                "days_supply": jours,
            }
            for region in cibles:
                par_region[region]["drug_exposure"].append(dict(ligne))

    compteurs = {
        region: {table: len(par_region[region][table]) for table in TABLES}
        for region in regions
    }

    return ResultatConversion(
        regions=regions,
        par_region=par_region,
        compteurs=compteurs,
        ecartees=dict(bundle_lu.ecartees),
        non_chargees=non_chargees,
        anomalies=tuple(routage.anomalies),
    )
