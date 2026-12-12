"""
Lecture tolérante d'un Bundle FHIR R4 « dossier patient » publié par le DPI.

Fonctions PURES : aucune écriture en base, aucun appel réseau, aucun log.
Un Bundle de type ``collection`` = dossier COMPLET d'un patient consentant,
republié à chaque changement ; un patient peut avoir des consultations dans
plusieurs régions.

Ce module ne fait QUE lire et filtrer le payload (liste blanche de champs).
Le routage par région est dans ``routage_ressources.py`` (module distinct) et
la pseudonymisation reste à une étape ultérieure.

Sécurité :
  - l'INS est conservé uniquement en mémoire dans ``BundleLu.ins`` (exclu de
    ``repr()``) et n'est jamais journalisé ;
  - aucune donnée nominative (nom, adresse, téléphone, texte libre) n'est
    conservée : les noms, adresses, participants et blocs de texte sont jetés ;
  - les messages d'exception sont génériques (jamais un extrait du payload).
"""

from __future__ import annotations

import re
from dataclasses import dataclass, field

_SYSTEM_INS = "urn:ma:ins"
_SYSTEM_ETABLISSEMENT = "urn:ma:etablissement"

# Un nom de type de ressource FHIR ne contient que des lettres (ex. « MedicationRequest »).
_RE_TYPE = re.compile(r"^[A-Za-z]{1,40}$")


class BundleIllisible(Exception):
    """Le payload n'est pas un Bundle FHIR exploitable (futur HTTP 400)."""

    def __init__(self) -> None:
        super().__init__(
            "Payload refusé : ce n'est pas un Bundle FHIR de type collection exploitable."
        )


class BundleInutilisable(Exception):
    """Bundle lisible mais inexploitable : patient ou INS absent/incohérent (futur HTTP 422)."""

    def __init__(self) -> None:
        super().__init__(
            "Dossier inutilisable : identification du patient absente ou incohérente."
        )


@dataclass
class BundleLu:
    """
    Vue filtrée d'un Bundle DPI.

    Attributs :
        ressources        : ressources utiles groupées par type (liste blanche de champs).
        ecartees          : comptage des ressources jetées, par type.
        entrees_invalides : nombre d'« entry » inexploitables (sans resource / type invalide).
        index             : id de ressource -> ressource utile (résolution des références).
        index_fullurl     : fullUrl d'entrée -> ressource utile (résolution ``urn:``).
        ins               : INS du patient, en mémoire seule, exclu de ``repr()``.
    """

    ressources: dict[str, list[dict]]
    ecartees: dict[str, int]
    entrees_invalides: int
    index: dict[str, dict]
    index_fullurl: dict[str, dict]
    ins: str = field(repr=False)

    def resoudre(self, reference):
        """Ressource visée par ``reference`` (fullUrl puis id), ou ``None``."""
        return resoudre_reference(reference, self.index, self.index_fullurl)

    def id_reference(self, reference):
        """Id de la ressource visée par ``reference``, sinon son dernier segment."""
        ressource = self.resoudre(reference)
        if isinstance(ressource, dict):
            identifiant = ressource.get("id")
            if isinstance(identifiant, str) and identifiant:
                return identifiant
        return _segment_reference(reference)


# --- Extraction en liste blanche ------------------------------------------------

def _codes(concepts) -> list:
    """Extrait les ``coding[].code`` d'un ou plusieurs CodeableConcept."""
    if isinstance(concepts, dict):
        concepts = [concepts]
    if not isinstance(concepts, list):
        return []
    codes = []
    for concept in concepts:
        if not isinstance(concept, dict):
            continue
        for coding in concept.get("coding") or []:
            if isinstance(coding, dict) and coding.get("code") is not None:
                codes.append(coding["code"])
    return codes


def _codings(concept) -> list:
    """Renvoie ``[{system, code}]`` d'un CodeableConcept (display ignoré)."""
    if not isinstance(concept, dict):
        return []
    codings = []
    for coding in concept.get("coding") or []:
        if isinstance(coding, dict):
            codings.append({"system": coding.get("system"), "code": coding.get("code")})
    return codings


def _valeur_objet(objet):
    """Renvoie ``{value, unit}`` ou ``None`` (ignore les autres sous-champs)."""
    if not isinstance(objet, dict):
        return None
    return {"value": objet.get("value"), "unit": objet.get("unit")}


def _reference(ressource: dict, cle: str):
    """Renvoie la valeur de ``ressource[cle].reference`` ou ``None``."""
    valeur = ressource.get(cle)
    if isinstance(valeur, dict):
        return valeur.get("reference")
    return None


def _nettoyer_reference(reference):
    """Retire fragment/requête et ``/`` final d'une référence, ou ``None``."""
    if not isinstance(reference, str) or not reference:
        return None
    reference = reference.split("#", 1)[0].split("?", 1)[0].rstrip("/")
    return reference or None


def _segment_reference(reference):
    """Dernier segment d'une référence (après ``/`` ou ``:``), ou ``None``."""
    reference = _nettoyer_reference(reference)
    if reference is None:
        return None
    if "/" in reference:
        return reference.rsplit("/", 1)[-1] or None
    if reference.startswith("urn:"):
        return reference.rsplit(":", 1)[-1] or None
    return reference


def resoudre_reference(reference, index, index_fullurl):
    """
    Ressource indexée visée par une référence FHIR, ou ``None``.

    - ``urn:<…>`` : correspondance EXACTE sur le ``fullUrl`` d'entrée d'abord,
      puis repli sur l'``id`` (dernier segment) ;
    - ``Type/<id>`` / URL ``…/Type/<id>`` / id nu : par ``id`` (inchangé).
    """
    reference = _nettoyer_reference(reference)
    if reference is None:
        return None
    if reference.startswith("urn:"):
        ressource = index_fullurl.get(reference)
        if ressource is not None:
            return ressource
        return index.get(reference.rsplit(":", 1)[-1] or None)
    if "/" in reference:
        return index.get(reference.rsplit("/", 1)[-1] or None)
    return index.get(reference)


def _ins_de(patient: dict):
    """Renvoie la valeur de l'INS (``system == urn:ma:ins``) ou ``None``."""
    for identifiant in patient.get("identifier") or []:
        if isinstance(identifiant, dict) and identifiant.get("system") == _SYSTEM_INS:
            valeur = identifiant.get("value")
            if isinstance(valeur, str) and valeur:
                return valeur
    return None


def _etablissement_de(organisation: dict):
    """Renvoie la valeur de l'identifiant d'établissement (``urn:ma:etablissement``)."""
    for identifiant in organisation.get("identifier") or []:
        if (isinstance(identifiant, dict)
                and identifiant.get("system") == _SYSTEM_ETABLISSEMENT):
            valeur = identifiant.get("value")
            if isinstance(valeur, str) and valeur:
                return valeur
    return None


def _garde_patient(ressource: dict) -> dict:
    return {
        "resourceType": "Patient",
        "id": ressource.get("id"),
        "gender": ressource.get("gender"),
        "birthDate": ressource.get("birthDate"),
    }


def _garde_organization(ressource: dict) -> dict:
    return {
        "resourceType": "Organization",
        "id": ressource.get("id"),
        "etablissement_id": _etablissement_de(ressource),
        "type": ressource.get("type"),
    }


def _garde_encounter(ressource: dict) -> dict:
    classe = ressource.get("class") if isinstance(ressource.get("class"), dict) else {}
    periode = ressource.get("period") if isinstance(ressource.get("period"), dict) else {}
    return {
        "resourceType": "Encounter",
        "id": ressource.get("id"),
        "status": ressource.get("status"),
        "class_code": classe.get("code"),
        "period_start": periode.get("start"),
        "period_end": periode.get("end"),
        "service_provider_ref": _reference(ressource, "serviceProvider"),
    }


def _garde_condition(ressource: dict) -> dict:
    code = ressource.get("code") if isinstance(ressource.get("code"), dict) else {}
    return {
        "resourceType": "Condition",
        "id": ressource.get("id"),
        "category_codes": _codes(ressource.get("category")),
        "clinical_status_codes": _codes(ressource.get("clinicalStatus")),
        "code_codings": _codings(code),
        "code_text": code.get("text"),
        "onset_datetime": ressource.get("onsetDateTime"),
        "encounter_ref": _reference(ressource, "encounter"),
    }


def _garde_observation(ressource: dict) -> dict:
    code = ressource.get("code") if isinstance(ressource.get("code"), dict) else {}
    return {
        "resourceType": "Observation",
        "id": ressource.get("id"),
        "category_codes": _codes(ressource.get("category")),
        "code_codings": _codings(code),
        "effective_datetime": ressource.get("effectiveDateTime"),
        "value_quantity": _valeur_objet(ressource.get("valueQuantity")),
        "value_string": ressource.get("valueString"),
        "encounter_ref": _reference(ressource, "encounter"),
    }


def _garde_procedure(ressource: dict) -> dict:
    code = ressource.get("code") if isinstance(ressource.get("code"), dict) else {}
    return {
        "resourceType": "Procedure",
        "id": ressource.get("id"),
        "code_codings": _codings(code),
        "code_text": code.get("text"),
        "performed_datetime": ressource.get("performedDateTime"),
        "encounter_ref": _reference(ressource, "encounter"),
    }


def _garde_medication_request(ressource: dict) -> dict:
    med = ressource.get("medicationCodeableConcept")
    med = med if isinstance(med, dict) else {}
    dispense = ressource.get("dispenseRequest")
    dispense = dispense if isinstance(dispense, dict) else {}
    return {
        "resourceType": "MedicationRequest",
        "id": ressource.get("id"),
        "status": ressource.get("status"),
        "medication_codings": _codings(med),
        "medication_text": med.get("text"),
        "authored_on": ressource.get("authoredOn"),
        "prescribed_quantity": _valeur_objet(dispense.get("quantity")),
        "expected_supply_duration": _valeur_objet(dispense.get("expectedSupplyDuration")),
        "encounter_ref": _reference(ressource, "encounter"),
    }


def _garde_medication_dispense(ressource: dict) -> dict:
    med = ressource.get("medicationCodeableConcept")
    med = med if isinstance(med, dict) else {}
    prescriptions = []
    for autorisation in ressource.get("authorizingPrescription") or []:
        if isinstance(autorisation, dict) and autorisation.get("reference"):
            prescriptions.append(autorisation["reference"])
    performers = []
    for performer in ressource.get("performer") or []:
        if isinstance(performer, dict):
            acteur = performer.get("actor")
            if isinstance(acteur, dict) and acteur.get("reference"):
                performers.append(acteur["reference"])
    return {
        "resourceType": "MedicationDispense",
        "id": ressource.get("id"),
        "status": ressource.get("status"),
        "medication_codings": _codings(med),
        "medication_text": med.get("text"),
        "authorizing_prescription_refs": prescriptions,
        "performer_refs": performers,
        "when_handed_over": ressource.get("whenHandedOver"),
        "quantity": _valeur_objet(ressource.get("quantity")),
        "days_supply": _valeur_objet(ressource.get("daysSupply")),
    }


# Types conservés -> fonction d'extraction en liste blanche.
_GARDEURS = {
    "Patient": _garde_patient,
    "Organization": _garde_organization,
    "Encounter": _garde_encounter,
    "Condition": _garde_condition,
    "Observation": _garde_observation,
    "Procedure": _garde_procedure,
    "MedicationRequest": _garde_medication_request,
    "MedicationDispense": _garde_medication_dispense,
}


def lire_bundle(payload) -> BundleLu:
    """
    Lit un Bundle DPI et renvoie sa vue filtrée.

    Lève ``BundleIllisible`` si le payload n'est pas un Bundle avec une liste
    ``entry``, ``BundleInutilisable`` s'il manque le patient ou un INS unique.
    """
    if not isinstance(payload, dict):
        raise BundleIllisible()
    if payload.get("resourceType") != "Bundle":
        raise BundleIllisible()
    entrees = payload.get("entry")
    if not isinstance(entrees, list):
        raise BundleIllisible()

    ressources: dict[str, list[dict]] = {}
    ecartees: dict[str, int] = {}
    index: dict[str, dict] = {}
    index_fullurl: dict[str, dict] = {}
    patients_bruts: list[dict] = []
    invalides = 0

    for entree in entrees:
        if not isinstance(entree, dict):
            invalides += 1
            continue
        ressource = entree.get("resource")
        if not isinstance(ressource, dict):
            invalides += 1
            continue
        type_ressource = ressource.get("resourceType")
        if not isinstance(type_ressource, str) or not _RE_TYPE.match(type_ressource):
            invalides += 1
            continue
        gardeur = _GARDEURS.get(type_ressource)
        if gardeur is None:
            ecartees[type_ressource] = ecartees.get(type_ressource, 0) + 1
            continue
        if type_ressource == "Patient":
            patients_bruts.append(ressource)
        gardee = gardeur(ressource)
        ressources.setdefault(type_ressource, []).append(gardee)
        identifiant = gardee.get("id")
        if isinstance(identifiant, str) and identifiant:
            index[identifiant] = gardee
        source = entree.get("fullUrl")
        if isinstance(source, str) and source:
            index_fullurl[source] = gardee

    if not patients_bruts:
        raise BundleInutilisable()
    ins_trouves = {valeur for valeur in (_ins_de(p) for p in patients_bruts) if valeur}
    if not ins_trouves or len(ins_trouves) > 1:
        raise BundleInutilisable()

    return BundleLu(
        ressources=ressources,
        ecartees=ecartees,
        entrees_invalides=invalides,
        index=index,
        index_fullurl=index_fullurl,
        ins=next(iter(ins_trouves)),
    )
