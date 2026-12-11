"""
Tests de la conversion Bundle lu + routé -> lignes OMOP (étape 4B).

SANS base : ``concept_fn`` est un traducteur factice. Les comptages attendus
viennent de ``data/samples/dpi/ATTENDU.md`` (source de vérité).
"""

import json
from pathlib import Path

import pytest

from app.config import get_ins_system
from app.services.conversion_dpi import (
    DRUG_TYPE_DELIVRE,
    DRUG_TYPE_PRESCRIT,
    id_deterministe,
    convertir,
)
from app.services.lecture_bundle import lire_bundle
from app.services.routage_ressources import router_ressources, vider_caches

SAMPLES_DPI = Path(__file__).resolve().parent.parent / "data" / "samples" / "dpi"
INS_SYSTEM = get_ins_system()

# Comptages de référence : data/samples/dpi/ATTENDU.md (source de vérité).
ATTENDU = {
    "region_rabat": {
        "person": 1, "care_site": 1, "visit_occurrence": 1, "condition_occurrence": 2,
        "measurement": 2, "drug_exposure": 2, "procedure_occurrence": 1,
    },
    "region_tanger": {
        "person": 1, "care_site": 1, "visit_occurrence": 2, "condition_occurrence": 1,
        "measurement": 2, "drug_exposure": 0, "procedure_occurrence": 0,
    },
}

NOMS_INTERDITS = (
    "Alaoui", "Salma", "Bennani", "Idrissi", "Cherkaoui",
    "12 rue Exemple", "Compte rendu", "Synthèse", "Établissement non référencé",
)


def faux_concept(code, systeme):
    """Traducteur factice : quelques codes connus, 0 sinon."""
    return {
        "E11.9": 1, "44054006": 2, "8867-4": 3, "85354-9": 4, "33756-8": 5,
        "430193006": 6, "A10BA02": 7, "A10BB12": 8,
    }.get(str(code), 0)


@pytest.fixture(autouse=True)
def _cle_pseudonyme(monkeypatch):
    monkeypatch.setenv("PSEUDONYM_KEY", "cle-de-test-conversion-dpi")


@pytest.fixture(autouse=True)
def _caches_propres():
    vider_caches()
    yield
    vider_caches()


# --- Utilitaires ---------------------------------------------------------------

def _charger(nom):
    with open(SAMPLES_DPI / nom, encoding="utf-8") as flux:
        return json.load(flux)


def _convertir(payload):
    bundle_lu = lire_bundle(payload)
    routage = router_ressources(bundle_lu)
    return convertir(bundle_lu, routage, concept_fn=faux_concept)


@pytest.fixture
def resultat_complet():
    return _convertir(_charger("bundle_dpi_complet.json"))


def _lignes(resultat, region, table):
    return resultat.par_region[region][table]


def _patient(ins="INS-TEST-0001", gender="male", birth="1990-01-01", pid="p1"):
    patient = {"resourceType": "Patient", "id": pid,
               "identifier": [{"system": INS_SYSTEM, "value": ins}]}
    if gender is not None:
        patient["gender"] = gender
    if birth is not None:
        patient["birthDate"] = birth
    return patient


def _organisation(etab="CHU-RAB-01", oid="org1"):
    return {"resourceType": "Organization", "id": oid,
            "identifier": [{"system": "urn:ma:etablissement", "value": etab}]}


def _encounter(eid="e1", status="finished", code="AMB", provider="Organization/org1"):
    return {"resourceType": "Encounter", "id": eid, "status": status,
            "class": {"code": code},
            "period": {"start": "2026-01-10T09:00:00+01:00", "end": "2026-01-10T09:30:00+01:00"},
            "serviceProvider": {"reference": provider}}


def _bundle(*ressources):
    return {"resourceType": "Bundle", "type": "collection",
            "entry": [{"resource": r} for r in ressources]}


# --- Comptages et conformité à ATTENDU.md --------------------------------------

def test_compteurs_conformes_a_attendu(resultat_complet):
    for region, attendu in ATTENDU.items():
        assert resultat_complet.compteurs[region] == attendu, region
    assert set(resultat_complet.regions) == {"region_rabat", "region_tanger"}
    assert "region_fes" not in resultat_complet.par_region


def test_ecartees_et_anomalies(resultat_complet):
    assert resultat_complet.ecartees == {
        "AllergyIntolerance": 1, "Composition": 1,
        "DocumentReference": 1, "DiagnosticReport": 1,
    }
    # Organization HOP-INCONNU-99 + Encounter cons-045
    assert len(resultat_complet.anomalies) == 2


# --- measurement ---------------------------------------------------------------

def test_tension_deux_lignes_systolique_diastolique(resultat_complet):
    lignes = _lignes(resultat_complet, "region_rabat", "measurement")
    par_source = {ligne["measurement_source_value"]: ligne for ligne in lignes}
    assert "http://loinc.org|8480-6" in par_source
    assert "http://loinc.org|8462-4" in par_source
    systolique = par_source["http://loinc.org|8480-6"]
    diastolique = par_source["http://loinc.org|8462-4"]
    assert systolique["value_as_number"] == 140
    assert diastolique["value_as_number"] == 90
    assert systolique["unit_source_value"] == "mmHg"
    assert systolique["measurement_id"] != diastolique["measurement_id"]
    assert systolique["value_source_value"] == diastolique["value_source_value"] == "140/90 mmHg"


def test_value_string_non_numerique_une_ligne(resultat_complet):
    lignes = _lignes(resultat_complet, "region_tanger", "measurement")
    libres = [ligne for ligne in lignes
              if ligne["measurement_source_value"] == "http://loinc.org|33756-8"]
    assert len(libres) == 1
    assert libres[0]["value_as_number"] is None
    assert libres[0]["value_source_value"] == "Note de suivi sans donnée nominative"


def test_tension_format_non_reconnu_une_ligne():
    observation = {
        "resourceType": "Observation", "id": "obs-tension",
        "code": {"coding": [{"system": "http://loinc.org", "code": "85354-9"}]},
        "encounter": {"reference": "Encounter/e1"},
        "effectiveDateTime": "2026-01-10T09:20:00+01:00",
        "valueString": "tension mal formée",
    }
    resultat = _convertir(_bundle(_patient(), _organisation(), _encounter(), observation))
    lignes = _lignes(resultat, "region_rabat", "measurement")
    assert len(lignes) == 1
    assert lignes[0]["value_as_number"] is None
    assert lignes[0]["value_source_value"] == "tension mal formée"
    assert lignes[0]["measurement_source_value"] == "http://loinc.org|85354-9"


@pytest.mark.parametrize(
    ("champs", "texte", "nombre", "unite"),
    [
        ({"valueString": "<5"}, "<5", None, None),
        ({"valueString": ">10"}, ">10", None, None),
        ({"valueString": "  Positif  "}, "  Positif  ", None, None),
        ({"valueString": "é" * 1024}, "é" * 1024, None, None),
        ({"valueQuantity": {"value": 7.2, "unit": "%"}}, None, 7.2, "%"),
        ({}, None, None, None),
        ({"valueString": ""}, None, None, None),
        ({"valueString": " \t "}, None, None, None),
        ({"valueString": {"text": "Positif"}}, None, None, None),
        ({"valueString": "ab\x00c"}, None, None, None),
        ({"valueString": "\ud800"}, None, None, None),
    ],
    ids=["inferieur", "superieur", "libre", "texte_long", "quantitatif", "absent",
         "vide", "blanc", "non_chaine", "nul_postgresql", "unicode_invalide"],
)
def test_valeur_mesure_et_liens(champs, texte, nombre, unite):
    observation = {
        "resourceType": "Observation", "id": "obs-valeur",
        "code": {"coding": [{"system": "http://loinc.org", "code": "4548-4"}]},
        "encounter": {"reference": "Encounter/e1"},
        "effectiveDateTime": "2026-01-10T09:20:00+01:00",
        **champs,
    }
    resultat = _convertir(_bundle(_patient(), _organisation(), _encounter(), observation))
    region = resultat.par_region["region_rabat"]
    mesure, = region["measurement"]
    assert mesure["value_source_value"] == texte
    assert mesure["value_as_number"] == nombre
    assert mesure["unit_source_value"] == unite
    assert mesure["measurement_source_value"] == "http://loinc.org|4548-4"
    assert mesure["person_id"] == region["person"][0]["person_id"]
    assert mesure["visit_occurrence_id"] == region["visit_occurrence"][0]["visit_occurrence_id"]
    assert mesure["measurement_datetime"] == observation["effectiveDateTime"]


# --- condition -----------------------------------------------------------------

def test_condition_chronique_dans_les_deux_regions(resultat_complet):
    rabat = _lignes(resultat_complet, "region_rabat", "condition_occurrence")
    tanger = _lignes(resultat_complet, "region_tanger", "condition_occurrence")
    chroniques = [ligne for ligne in rabat
                  if ligne["condition_source_value"] == "http://hl7.org/fhir/sid/icd-10|E11.9"]
    assert len(chroniques) == 1
    assert chroniques[0]["visit_occurrence_id"] is None
    assert any(ligne["condition_source_value"] == "http://hl7.org/fhir/sid/icd-10|E11.9"
               for ligne in tanger)


def test_diagnostic_de_visite_date_de_l_encounter(resultat_complet):
    rabat = _lignes(resultat_complet, "region_rabat", "condition_occurrence")
    diagnostics = [ligne for ligne in rabat
                   if ligne["condition_source_value"] == "http://snomed.info/sct|44054006"]
    assert len(diagnostics) == 1
    assert diagnostics[0]["condition_start_datetime"] == "2026-01-10T09:00:00+01:00"
    assert diagnostics[0]["visit_occurrence_id"] is not None


# --- drug_exposure -------------------------------------------------------------

def test_dispensation_medicament_propre_quantity_et_fin(resultat_complet):
    lignes = _lignes(resultat_complet, "region_rabat", "drug_exposure")
    prescrits = [ligne for ligne in lignes if ligne["drug_type_concept_id"] == DRUG_TYPE_PRESCRIT]
    delivres = [ligne for ligne in lignes if ligne["drug_type_concept_id"] == DRUG_TYPE_DELIVRE]
    assert len(prescrits) == 1
    assert len(delivres) == 1

    prescrit, delivre = prescrits[0], delivres[0]
    assert delivre["drug_source_value"] == "http://www.whocc.no/atc|A10BB12"
    assert delivre["quantity"] == 90
    assert prescrit["quantity"] is None  # la prescription de cette fixture ne porte pas de quantité
    assert delivre["drug_exposure_start_datetime"] == "2026-01-10T11:00:00+01:00"
    assert delivre["drug_exposure_end_datetime"].startswith("2026-02-09")  # +30 jours
    assert prescrit["drug_exposure_end_datetime"].startswith("2026-02-09")
    assert delivre["visit_occurrence_id"] is None  # dispensation hors consultation


@pytest.mark.parametrize(
    ("quantite", "attendue"),
    [
        ({"value": 30, "unit": "comprimé"}, 30),
        ({"value": 12.5, "unit": "mL"}, 12.5),
        (None, None),
        ({"unit": "mL"}, None),
        ({"value": None}, None),
        ({"value": 0}, None),
        ({"value": -1}, None),
        ({"value": True}, None),
        ({"value": "30"}, None),
        ({"value": float("inf")}, None),
        ({"value": float("nan")}, None),
        (30, None),
    ],
    ids=["entier", "decimal", "absente", "incomplete", "nulle", "zero",
         "negative", "booleen", "chaine", "infini", "nan", "objet_invalide"],
)
def test_quantite_prescrite_et_substitution(quantite, attendue):
    dispense_request = {"expectedSupplyDuration": {"value": 7, "unit": "jours"}}
    if quantite is not None:
        dispense_request["quantity"] = quantite
    prescription = {
        "resourceType": "MedicationRequest", "id": "pres-1", "status": "active",
        "medicationCodeableConcept": {
            "coding": [{"system": "http://www.whocc.no/atc", "code": "A10BA02"}]},
        "authoredOn": "2026-01-10T09:00:00+01:00",
        "encounter": {"reference": "Encounter/e1"},
        "dispenseRequest": dispense_request,
    }
    delivrance = {
        "resourceType": "MedicationDispense", "id": "disp-1", "status": "completed",
        "medicationCodeableConcept": {
            "coding": [{"system": "http://www.whocc.no/atc", "code": "A10BB12"}]},
        "authorizingPrescription": [{"reference": "MedicationRequest/pres-1"}],
        "quantity": {"value": 20},
        "whenHandedOver": "2026-01-11T11:00:00+01:00",
        "daysSupply": {"value": 5, "unit": "jours"},
    }

    ressources = (_patient(), _organisation(), _encounter(), prescription)
    region = _convertir(_bundle(*ressources, delivrance)).par_region["region_rabat"]
    lignes = {ligne["drug_type_concept_id"]: ligne for ligne in region["drug_exposure"]}
    prescrit = lignes[DRUG_TYPE_PRESCRIT]
    delivre = lignes[DRUG_TYPE_DELIVRE]
    assert prescrit["quantity"] == attendue
    assert prescrit["drug_source_value"] == "http://www.whocc.no/atc|A10BA02"
    assert prescrit["days_supply"] == 7
    assert prescrit["drug_exposure_start_datetime"] == prescription["authoredOn"]
    assert prescrit["drug_exposure_end_datetime"] == "2026-01-17T09:00:00+01:00"
    assert prescrit["person_id"] == delivre["person_id"] == region["person"][0]["person_id"]
    assert prescrit["visit_occurrence_id"] == region["visit_occurrence"][0]["visit_occurrence_id"]
    assert delivre["quantity"] == 20
    assert delivre["days_supply"] == 5
    assert delivre["drug_source_value"] == "http://www.whocc.no/atc|A10BB12"
    assert delivre["visit_occurrence_id"] is None
    avant, = _convertir(_bundle(*ressources)).par_region["region_rabat"]["drug_exposure"]
    assert prescrit == avant


def test_dispensation_repli_sur_le_medicament_de_la_prescription():
    prescription = {
        "resourceType": "MedicationRequest", "id": "pres-1",
        "medicationCodeableConcept": {
            "coding": [{"system": "http://www.whocc.no/atc", "code": "A10BA02"}]},
        "authoredOn": "2026-01-10",
        "encounter": {"reference": "Encounter/e1"},
    }
    delivrance = {
        "resourceType": "MedicationDispense", "id": "disp-1", "status": "completed",
        "authorizingPrescription": [{"reference": "MedicationRequest/pres-1"}],
        "quantity": {"value": 30, "unit": "comprimé"},
        "whenHandedOver": "2026-01-10T11:00:00+01:00",
    }
    resultat = _convertir(_bundle(_patient(), _organisation(), _encounter(),
                                  prescription, delivrance))
    delivres = [ligne for ligne in _lignes(resultat, "region_rabat", "drug_exposure")
                if ligne["drug_type_concept_id"] == DRUG_TYPE_DELIVRE]
    assert len(delivres) == 1
    assert delivres[0]["drug_source_value"] == "http://www.whocc.no/atc|A10BA02"


@pytest.mark.parametrize("absolue", [False, True], ids=["type-id", "urn-uuid"])
def test_references_lient_visite_condition_et_care_site(absolue):
    """Références ``Type/id`` et ``urn:uuid:<id>`` : même visite liée, même care_site."""
    def ref(type_ressource, identifiant):
        return f"urn:uuid:{identifiant}" if absolue else f"{type_ressource}/{identifiant}"

    organisation = {"resourceType": "Organization", "id": "org-1",
                    "identifier": [{"system": "urn:ma:etablissement", "value": "CHU-RAB-01"}]}
    encounter = {"resourceType": "Encounter", "id": "enc-1", "status": "finished",
                 "class": {"code": "AMB"},
                 "period": {"start": "2026-01-10T09:00:00+01:00"},
                 "serviceProvider": {"reference": ref("Organization", "org-1")}}
    condition = {"resourceType": "Condition", "id": "cond-1",
                 "code": {"coding": [{"system": "http://snomed.info/sct", "code": "44054006"}]},
                 "encounter": {"reference": ref("Encounter", "enc-1")}}

    resultat = _convertir(_bundle(_patient(), organisation, encounter, condition))

    visites = _lignes(resultat, "region_rabat", "visit_occurrence")
    assert len(visites) == 1
    assert visites[0]["care_site_source_value"] == "CHU-RAB-01"
    conditions = _lignes(resultat, "region_rabat", "condition_occurrence")
    assert len(conditions) == 1
    assert conditions[0]["condition_source_value"] == "http://snomed.info/sct|44054006"
    assert conditions[0]["visit_occurrence_id"] == visites[0]["visit_occurrence_id"]


def test_reference_urn_uuid_resolue_par_fullurl_quand_id_different():
    """
    ``fullUrl`` ≠ ``urn:uuid:<id>`` : la visite, la condition et le care_site
    restent liés via le ``fullUrl`` d'entrée (et non ``resource.id``).
    """
    organisation = {"resourceType": "Organization", "id": "org-1",
                    "identifier": [{"system": "urn:ma:etablissement", "value": "CHU-RAB-01"}]}
    encounter = {"resourceType": "Encounter", "id": "enc-1", "status": "finished",
                 "class": {"code": "AMB"},
                 "period": {"start": "2026-01-10T09:00:00+01:00"},
                 "serviceProvider": {"reference": "urn:uuid:org-fes-9"}}
    condition = {"resourceType": "Condition", "id": "cond-1",
                 "code": {"coding": [{"system": "http://snomed.info/sct", "code": "44054006"}]},
                 "encounter": {"reference": "urn:uuid:enc-xyz"}}
    payload = {"resourceType": "Bundle", "type": "collection", "entry": [
        {"fullUrl": "urn:uuid:pid-a", "resource": _patient()},
        {"fullUrl": "urn:uuid:org-fes-9", "resource": organisation},
        {"fullUrl": "urn:uuid:enc-xyz", "resource": encounter},
        {"fullUrl": "urn:uuid:cond-abc", "resource": condition},
    ]}

    resultat = _convertir(payload)

    visites = _lignes(resultat, "region_rabat", "visit_occurrence")
    assert len(visites) == 1
    assert visites[0]["care_site_source_value"] == "CHU-RAB-01"
    conditions = _lignes(resultat, "region_rabat", "condition_occurrence")
    assert len(conditions) == 1
    assert conditions[0]["condition_source_value"] == "http://snomed.info/sct|44054006"
    assert conditions[0]["visit_occurrence_id"] == visites[0]["visit_occurrence_id"]


# --- person : sexe et tranche d'âge --------------------------------------------

def test_gender_inconnu_zero_et_birthdate_absente_sans_exception():
    resultat = _convertir(_bundle(_patient(gender=None, birth=None),
                                  _organisation(), _encounter()))
    person = _lignes(resultat, "region_rabat", "person")[0]
    assert person["gender_concept_id"] == 0
    assert person["tranche_age"] == "inconnu"
    assert person["year_of_birth"] is None


def test_gender_valeur_non_reconnue_zero():
    resultat = _convertir(_bundle(_patient(gender="unknown"),
                                  _organisation(), _encounter()))
    assert _lignes(resultat, "region_rabat", "person")[0]["gender_concept_id"] == 0


# --- exclusion d'Encounter -----------------------------------------------------

def test_encounter_planifie_ecarte_avec_ses_dependants():
    observation = {
        "resourceType": "Observation", "id": "obs-1",
        "code": {"coding": [{"system": "http://loinc.org", "code": "8867-4"}]},
        "encounter": {"reference": "Encounter/e1"},
        "effectiveDateTime": "2026-01-10T10:00:00+01:00",
        "valueQuantity": {"value": 70, "unit": "/min"},
    }
    resultat = _convertir(_bundle(_patient(), _organisation(),
                                  _encounter(status="planned"), observation))
    assert resultat.compteurs["region_rabat"]["visit_occurrence"] == 0
    assert resultat.compteurs["region_rabat"]["measurement"] == 0
    assert resultat.non_chargees.get("encounter_non_charge") == 1
    assert resultat.non_chargees.get("encounter_parent_ecarte") == 1


def test_etablissement_inconnu_anomalie_sans_ligne():
    resultat = _convertir(_bundle(_patient(), _organisation(etab="HOP-INCONNU-99"),
                                  _encounter()))
    assert any(anomalie.motif == "établissement inconnu" for anomalie in resultat.anomalies)
    assert "region_rabat" not in resultat.par_region
    assert resultat.regions == ()


# --- idempotence et identifiants -----------------------------------------------

def test_idempotence(resultat_complet):
    assert _convertir(_charger("bundle_dpi_complet.json")) == resultat_complet


def test_person_id_identique_entre_regions(resultat_complet):
    rabat = _lignes(resultat_complet, "region_rabat", "person")[0]["person_id"]
    tanger = _lignes(resultat_complet, "region_tanger", "person")[0]["person_id"]
    assert rabat == tanger


def test_person_id_differents_pour_deux_ins():
    premier = _convertir(_bundle(_patient(ins="INS-TEST-AAAA"), _organisation(), _encounter()))
    second = _convertir(_bundle(_patient(ins="INS-TEST-BBBB"), _organisation(), _encounter()))
    assert (_lignes(premier, "region_rabat", "person")[0]["person_id"]
            != _lignes(second, "region_rabat", "person")[0]["person_id"])


# Colonne d'identifiant OMOP, par table portée par le patient.
COLONNE_ID = {
    "visit_occurrence": "visit_occurrence_id",
    "condition_occurrence": "condition_occurrence_id",
    "measurement": "measurement_id",
    "drug_exposure": "drug_exposure_id",
    "procedure_occurrence": "procedure_occurrence_id",
}


def _dossier_avec_ins(ins):
    """Le dossier de référence, avec l'INS du Patient remplacé (rien d'autre)."""
    payload = _charger("bundle_dpi_complet.json")
    for entree in payload.get("entry", []):
        ressource = entree.get("resource") or {}
        if ressource.get("resourceType") == "Patient":
            for identifiant in ressource.get("identifier", []):
                if identifiant.get("system") == INS_SYSTEM:
                    identifiant["value"] = ins
    return payload


def test_aucun_id_patient_partage_entre_deux_ins_mais_meme_care_site():
    """Le MÊME dossier avec deux INS différents : aucun id commun dans les tables
    portées par le patient, mais le MÊME care_site_id (établissement partagé)."""
    premier = _convertir(_dossier_avec_ins("INS-0000000001"))
    second = _convertir(_dossier_avec_ins("INS-0000000002"))

    assert set(premier.regions) == set(second.regions)

    for table, colonne in COLONNE_ID.items():
        ids_premier = {ligne[colonne]
                       for region in premier.regions
                       for ligne in _lignes(premier, region, table)}
        ids_second = {ligne[colonne]
                      for region in second.regions
                      for ligne in _lignes(second, region, table)}
        assert ids_premier, table           # la table est bien produite (test utile)
        assert ids_premier.isdisjoint(ids_second), table

    for region in premier.regions:
        care_premier = {ligne["care_site_id"] for ligne in _lignes(premier, region, "care_site")}
        care_second = {ligne["care_site_id"] for ligne in _lignes(second, region, "care_site")}
        assert care_premier and care_premier == care_second, region


def test_id_deterministe_stable_positif_et_sur_63_bits():
    valeur = id_deterministe("measurement", "obs-1")
    assert valeur == id_deterministe("measurement", "obs-1")
    assert 0 < valeur < (1 << 63)
    assert valeur != id_deterministe("measurement", "obs-2")


# --- sécurité : aucune donnée nominative ---------------------------------------

def test_ins_jamais_present(resultat_complet):
    texte = json.dumps(resultat_complet.par_region, ensure_ascii=False, default=str)
    assert "INS-0000000001" not in texte
    assert "INS-0000000001" not in repr(resultat_complet)
    assert (resultat_complet.par_region["region_rabat"]["person"][0]["person_source_value"]
            .startswith("P-"))


def test_aucune_donnee_nominative_dans_les_lignes(resultat_complet):
    texte = json.dumps(resultat_complet.par_region, ensure_ascii=False, default=str).lower()
    for interdit in NOMS_INTERDITS:
        assert interdit.lower() not in texte, interdit
