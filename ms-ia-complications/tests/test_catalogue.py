import re

import pytest

from app.features import catalogue as cat

FORMAT_CODE = re.compile(r"^https?://[^|]+\|[^|]+$")
NOM_FEATURE = re.compile(r"^[a-z][a-z0-9_]*$")


def test_code_suit_le_format_des_source_value_de_l_entrepot():
    assert cat.code(cat.LOINC, "4548-4") == "http://loinc.org|4548-4"


def test_tous_les_codes_sont_au_format_systeme_barre_code():
    codes = (list(cat.ANALYSE_PAR_CODE) + list(cat.CODES_COMPLICATION) + list(cat.CLASSES_PAR_CODE)
             + [c for codes in cat.COMORBIDITES.values() for c in codes])
    assert codes
    assert all(FORMAT_CODE.match(c) for c in codes), [c for c in codes if not FORMAT_CODE.match(c)]


def test_les_noms_servent_de_prefixes_de_features_valides_et_uniques():
    noms = ([a.nom for a in cat.ANALYSES] + list(cat.COMORBIDITES) + list(cat.COMPLICATIONS)
            + list(cat.CLASSES_MEDICAMENTS))
    assert all(NOM_FEATURE.match(n) for n in noms)
    assert len(noms) == len(set(noms))


def test_un_code_d_analyse_n_appartient_qu_a_une_seule_analyse():
    tous = [c for a in cat.ANALYSES for c in a.codes]
    assert len(tous) == len(set(tous))


def test_seules_les_associations_appartiennent_a_plusieurs_classes():
    # Associations connues : losartan + HCTZ, valsartan + HCTZ, bisoprolol + HCTZ, amlodipine + bénazépril
    associations = {cat.code(cat.RXNORM, c) for c in ("979471", "349353", "854916", "898356")}
    multiples = {c for c, classes in cat.CLASSES_PAR_CODE.items() if len(classes) > 1}
    assert multiples == associations
    assert all(len(cat.CLASSES_PAR_CODE[c]) == 2 for c in associations)


def test_aucune_complication_ne_peut_servir_de_comorbidite():
    # Une complication en feature donnerait la réponse au modèle (fuite de la cible)
    comorbidites = frozenset().union(*cat.COMORBIDITES.values())
    assert not comorbidites & cat.CODES_EXCLUS_DES_FEATURES


@pytest.mark.parametrize("analyse", cat.ANALYSES, ids=lambda a: a.nom)
def test_les_bornes_plausibles_sont_coherentes(analyse):
    assert analyse.minimum < analyse.maximum
    assert analyse.libelle and analyse.unite


def test_les_antidiabetiques_sont_des_classes_connues():
    assert cat.ANTIDIABETIQUES <= set(cat.CLASSES_MEDICAMENTS)
