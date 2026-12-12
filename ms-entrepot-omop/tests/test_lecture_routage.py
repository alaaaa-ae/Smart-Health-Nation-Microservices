"""
Tests de la lecture tolérante du Bundle DPI et du routage par ressource (étape 4A).

Pur : AUCUNE base de données, aucun réseau. S'appuie sur les bundles fictifs de
``data/samples/dpi/`` et sur leurs règles d'acceptation (``ATTENDU.md``).

Contraintes vérifiées :
  - aucune donnée nominative (nom, adresse, participant, texte libre) n'est conservée ;
  - les messages d'exception sont génériques ;
  - l'INS n'apparaît ni dans ``repr(BundleLu)`` ni dans un message d'exception.
"""

from __future__ import annotations

import dataclasses
import json
from pathlib import Path

import pytest

from app.services import lecture_bundle as lb
from app.services import routage_ressources as rr

DOSSIER = Path(__file__).resolve().parent.parent / "data" / "samples" / "dpi"

# Valeurs qui ne doivent JAMAIS ressortir de la lecture (noms, adresses, textes libres).
INTERDITS = [
    "Alaoui",
    "Salma",
    "Bennani",
    "Youssef",
    "Idrissi",
    "Nadia",
    "Cherkaoui",
    "Omar",
    "12 rue Exemple",
    "Dr. Bennani",
    "Dr. Idrissi",
    "Dr. Cherkaoui",
    "CHU Ibn Sina Rabat",
    "Hôpital Mohammed V Tanger",
    "Établissement non référencé",
    "Compte rendu de consultation",
    "Synthèse",
    "Diabetes mellitus type 2",
    "Medication reconciliation",
    "Metformin",
    "Glimepiride",
    "Heart rate",
    "1 comprimé matin et soir",
]


# --- Utilitaires ---------------------------------------------------------------

def _charge(nom: str) -> dict:
    with open(DOSSIER / nom, encoding="utf-8") as flux:
        return json.load(flux)


def _bundle(ressources: list) -> dict:
    return {
        "resourceType": "Bundle",
        "type": "collection",
        "entry": [{"resource": ressource} for ressource in ressources],
    }


def _patient(pid="p1", ins="INS-1", gender="female") -> dict:
    patient = {"resourceType": "Patient", "id": pid, "birthDate": "1980-01-01"}
    if ins is not None:
        patient["identifier"] = [{"system": "urn:ma:ins", "value": ins}]
    if gender is not None:
        patient["gender"] = gender
    return patient


def _org(etab: str, oid=None) -> dict:
    return {
        "resourceType": "Organization",
        "id": oid or etab,
        "identifier": [{"system": "urn:ma:etablissement", "value": etab}],
    }


def _parcourir(objet, morceaux: list) -> None:
    """Collecte récursivement toutes les chaînes d'une structure de données."""
    if dataclasses.is_dataclass(objet) and not isinstance(objet, type):
        for champ in dataclasses.fields(objet):
            _parcourir(getattr(objet, champ.name), morceaux)
    elif isinstance(objet, dict):
        for cle, valeur in objet.items():
            morceaux.append(str(cle))
            _parcourir(valeur, morceaux)
    elif isinstance(objet, (list, tuple, set)):
        for element in objet:
            _parcourir(element, morceaux)
    elif isinstance(objet, str):
        morceaux.append(objet)
    elif objet is not None:
        morceaux.append(str(objet))


# --- Fixtures ------------------------------------------------------------------

@pytest.fixture(autouse=True)
def _vider_caches():
    """Les caches de lecture des CSV ne doivent pas dépendre de l'ordre des tests."""
    rr.vider_caches()
    yield
    rr.vider_caches()


@pytest.fixture()
def bundle_complet() -> lb.BundleLu:
    return lb.lire_bundle(_charge("bundle_dpi_complet.json"))


@pytest.fixture()
def routage_complet(bundle_complet) -> rr.ResultatRoutage:
    return rr.router_ressources(bundle_complet)


# --- Lecture : cas d'erreur ----------------------------------------------------

def test_payload_non_bundle_est_illisible():
    for payload in (None, [], "texte", {"resourceType": "Observation"},
                    {"resourceType": "Bundle", "entry": "pas une liste"}):
        with pytest.raises(lb.BundleIllisible):
            lb.lire_bundle(payload)


def test_bundle_sans_patient_est_inutilisable():
    with pytest.raises(lb.BundleInutilisable):
        lb.lire_bundle(_charge("bundle_sans_patient.json"))


def test_bundle_sans_ins_est_inutilisable():
    with pytest.raises(lb.BundleInutilisable):
        lb.lire_bundle(_bundle([_patient(ins=None)]))


def test_deux_patients_ins_differents_inutilisable():
    with pytest.raises(lb.BundleInutilisable):
        lb.lire_bundle(_bundle([_patient("p1", "INS-1"), _patient("p2", "INS-2")]))


def test_deux_patients_meme_ins_acceptes():
    lu = lb.lire_bundle(_bundle([_patient("p1", "INS-1"), _patient("p2", "INS-1")]))
    assert lu.ins == "INS-1"


# --- Lecture : filtrage et comptage --------------------------------------------

def test_types_ecartes_du_bundle_complet(bundle_complet):
    assert bundle_complet.ecartees == {
        "AllergyIntolerance": 1,
        "Composition": 1,
        "DocumentReference": 1,
        "DiagnosticReport": 1,
    }
    assert bundle_complet.entrees_invalides == 0


def test_entree_sans_resource_comptee_invalide():
    payload = {
        "resourceType": "Bundle",
        "entry": [{"resource": _patient()}, {"fullUrl": "x"}, {"resource": "pas un objet"}],
    }
    lu = lb.lire_bundle(payload)
    assert lu.entrees_invalides == 2


def test_resource_type_invalide_est_une_entree_invalide():
    lu = lb.lire_bundle(_bundle([_patient(), {"resourceType": "bad type!"}]))
    assert lu.entrees_invalides == 1
    assert "bad type!" not in lu.ecartees


def test_type_inconnu_valide_est_ecarte():
    lu = lb.lire_bundle(_bundle([_patient(), {"resourceType": "Practitioner", "id": "pr-1"}]))
    assert lu.ecartees == {"Practitioner": 1}
    assert lu.entrees_invalides == 0


def test_gender_absent_accepte():
    lu = lb.lire_bundle(_bundle([_patient(gender=None)]))
    assert lu.ins == "INS-1"


# --- Confidentialité -----------------------------------------------------------

def test_repr_bundle_lu_sans_ins(bundle_complet):
    assert bundle_complet.ins == "INS-0000000001"
    assert "INS-0000000001" not in repr(bundle_complet)


def test_messages_exceptions_sans_donnees():
    for nom, exception in (("bundle_illisible.json", lb.BundleIllisible),
                           ("bundle_sans_patient.json", lb.BundleInutilisable)):
        with pytest.raises(exception) as info:
            lb.lire_bundle(_charge(nom))
        message = str(info.value)
        assert message
        assert "INS-0000000002" not in message
        assert "INS-0000000001" not in message
        assert "CHU Ibn Sina Rabat" not in message


def test_aucune_donnee_nominative(bundle_complet, routage_complet):
    morceaux: list = []
    _parcourir(bundle_complet, morceaux)
    _parcourir(routage_complet, morceaux)
    contenu = "\n".join(morceaux)
    for valeur in INTERDITS:
        assert valeur not in contenu, f"donnée nominative conservée : {valeur!r}"


# --- Routage -------------------------------------------------------------------

def test_regions_du_dossier(routage_complet):
    assert routage_complet.regions == ("region_rabat", "region_tanger")
    assert routage_complet.aucune_region is False


def test_condition_chronique_dans_les_deux_regions(routage_complet):
    assert routage_complet.par_ressource[("Condition", "cond-pat001-01")] == (
        "region_rabat", "region_tanger")


def test_condition_de_visite_en_rabat(routage_complet):
    assert routage_complet.par_ressource[("Condition", "dx-cons042-01")] == ("region_rabat",)


def test_medication_dispense_suit_sa_prescription(routage_complet):
    assert routage_complet.par_ressource[("MedicationRequest", "pres-108")] == ("region_rabat",)
    assert routage_complet.par_ressource[("MedicationDispense", "disp-pres108-01")] == (
        "region_rabat",)


def test_pharm_tet_absent_des_entrees_route_vers_tanger():
    assert rr.region_etablissement("PHARM-TET-012") == "region_tanger"


def test_encounters_par_region(routage_complet):
    assert routage_complet.par_ressource[("Encounter", "cons-042")] == ("region_rabat",)
    assert routage_complet.par_ressource[("Encounter", "cons-043")] == ("region_tanger",)
    assert routage_complet.par_ressource[("Encounter", "cons-044")] == ("region_tanger",)


def test_patient_dans_les_regions_routees(routage_complet):
    assert routage_complet.par_ressource[("Patient", "pat-001")] == (
        "region_rabat", "region_tanger")


def test_etablissement_et_encounter_inconnus_sont_des_anomalies(routage_complet):
    assert ("Organization", "HOP-INCONNU-99") not in routage_complet.par_ressource
    assert ("Encounter", "cons-045") not in routage_complet.par_ressource
    couples = {(a.type_ressource, a.id_fhir) for a in routage_complet.anomalies}
    assert ("Organization", "HOP-INCONNU-99") in couples
    assert ("Encounter", "cons-045") in couples
    assert all(a.motif for a in routage_complet.anomalies)


def test_reference_vers_ressource_absente_devient_anomalie():
    lu = lb.lire_bundle(_bundle([
        _patient(),
        _org("CHU-RAB-01"),
        {
            "resourceType": "Observation",
            "id": "obs-x",
            "status": "final",
            "code": {"coding": [{"system": "http://loinc.org", "code": "8867-4"}]},
            "encounter": {"reference": "Encounter/absent-999"},
        },
    ]))
    resultat = rr.router_ressources(lu)
    assert ("Observation", "obs-x") not in resultat.par_ressource
    assert any(a.type_ressource == "Observation" and a.id_fhir == "obs-x"
               for a in resultat.anomalies)


@pytest.mark.parametrize("absolue", [False, True], ids=["type-id", "urn-uuid"])
def test_references_resolues_dans_les_deux_formats(absolue):
    """Une même référence se résout en ``Type/id`` comme en ``urn:uuid:<id>``."""
    def ref(type_ressource, identifiant):
        return f"urn:uuid:{identifiant}" if absolue else f"{type_ressource}/{identifiant}"

    lu = lb.lire_bundle(_bundle([
        _patient(),
        {"resourceType": "Organization", "id": "org-1",
         "identifier": [{"system": "urn:ma:etablissement", "value": "CHU-RAB-01"}]},
        {"resourceType": "Encounter", "id": "enc-1", "status": "finished",
         "serviceProvider": {"reference": ref("Organization", "org-1")}},
        {"resourceType": "Observation", "id": "obs-1",
         "code": {"coding": [{"system": "http://loinc.org", "code": "8867-4"}]},
         "encounter": {"reference": ref("Encounter", "enc-1")}},
    ]))
    resultat = rr.router_ressources(lu)
    assert resultat.par_ressource[("Encounter", "enc-1")] == ("region_rabat",)
    assert resultat.par_ressource[("Observation", "obs-1")] == ("region_rabat",)
    assert not any(a.type_ressource in {"Encounter", "Observation"}
                   for a in resultat.anomalies)


def test_reference_urn_uuid_resolue_par_fullurl_quand_id_different():
    """
    Un vrai DPI peut numéroter ``urn:uuid:`` sur le ``fullUrl`` d'entrée, distinct
    de ``resource.id`` : la référence se résout par ``fullUrl``, pas par ``id``.
    """
    lu = lb.lire_bundle({
        "resourceType": "Bundle",
        "type": "collection",
        "entry": [
            {"fullUrl": "urn:uuid:pid-a", "resource": _patient()},
            {"fullUrl": "urn:uuid:org-fes-9", "resource": {
                "resourceType": "Organization", "id": "org-1",
                "identifier": [{"system": "urn:ma:etablissement", "value": "CHU-RAB-01"}]}},
            {"fullUrl": "urn:uuid:enc-xyz", "resource": {
                "resourceType": "Encounter", "id": "enc-1", "status": "finished",
                "serviceProvider": {"reference": "urn:uuid:org-fes-9"}}},
            {"fullUrl": "urn:uuid:obs-abc", "resource": {
                "resourceType": "Observation", "id": "obs-1",
                "code": {"coding": [{"system": "http://loinc.org", "code": "8867-4"}]},
                "encounter": {"reference": "urn:uuid:enc-xyz"}}},
        ],
    })
    resultat = rr.router_ressources(lu)
    assert resultat.par_ressource[("Encounter", "enc-1")] == ("region_rabat",)
    assert resultat.par_ressource[("Observation", "obs-1")] == ("region_rabat",)
    assert not any(a.type_ressource in {"Encounter", "Observation"}
                   for a in resultat.anomalies)


def test_reference_type_id_non_neutralisee_par_index_fullurl():
    """L'ajout de l'index ``fullUrl`` ne change pas la résolution ``Type/<id>``."""
    lu = lb.lire_bundle({
        "resourceType": "Bundle",
        "type": "collection",
        "entry": [
            {"fullUrl": "urn:uuid:pid-a", "resource": _patient()},
            # fullUrl volontairement trompeur : la référence reste relative.
            {"fullUrl": "urn:uuid:autre-chose", "resource": {
                "resourceType": "Organization", "id": "org-1",
                "identifier": [{"system": "urn:ma:etablissement", "value": "CHU-RAB-01"}]}},
            {"fullUrl": "urn:uuid:enc-xyz", "resource": {
                "resourceType": "Encounter", "id": "enc-1", "status": "finished",
                "serviceProvider": {"reference": "Organization/org-1"}}},
        ],
    })
    resultat = rr.router_ressources(lu)
    assert resultat.par_ressource[("Encounter", "enc-1")] == ("region_rabat",)
    assert not any(a.type_ressource == "Encounter" for a in resultat.anomalies)


def test_dossier_sans_region_ne_leve_pas_d_exception():
    lu = lb.lire_bundle(_bundle([_patient(), _org("HOP-INCONNU-99")]))
    resultat = rr.router_ressources(lu)
    assert resultat.regions == ()
    assert resultat.aucune_region is True
    assert any(a.motif == "aucune région résolue" for a in resultat.anomalies)


# --- Résolution d'établissement ------------------------------------------------

def test_identifiant_mal_forme_renvoie_none():
    for mauvais in ("XYZ", "", None, "A-B", "A-B-C-D", "HOP--01"):
        assert rr.region_etablissement(mauvais) is None


def test_codes_ville_absent(tmp_path):
    absent = tmp_path / "absent.csv"
    # Un identifiant exact reste résolu (etablissements.csv)...
    assert rr.region_etablissement("CHU-RAB-01", csv_villes=absent) == "region_rabat"
    # ... mais un identifiant déduit par la ville devient None (aucune exception).
    assert rr.region_etablissement("PHARM-TET-012", csv_villes=absent) is None


def test_codes_ville_commentaires_et_doublons(tmp_path):
    fichier = tmp_path / "villes.csv"
    fichier.write_text(
        "# commentaire à ignorer\n"
        "code_ville,region\n"
        "ABC,region_fes\n"
        "ABC,region_rabat\n"
        "DEF,region_tanger\n",
        encoding="utf-8",
    )
    assert rr.region_etablissement("HOP-ABC-01", csv_villes=fichier) == "region_fes"
    assert rr.region_etablissement("HOP-DEF-01", csv_villes=fichier) == "region_tanger"
    assert rr.region_etablissement("HOP-ZZZ-01", csv_villes=fichier) is None
