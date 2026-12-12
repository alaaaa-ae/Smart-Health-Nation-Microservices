"""Les données synthétiques couvrent bien les cas annoncés par l'entrepôt (base des tests suivants)."""

from app.features import catalogue as cat
from app.features import colonnes as col
from tests.donnees_synthetiques import DATE_REFERENCE, generer


def test_les_six_tables_ont_les_colonnes_de_colonnes_py():
    tables = generer(10)
    attendues = {
        "cohorte": {col.PERSON_ID, col.DATE_REFERENCE},
        "personnes": {col.PERSON_ID, col.SEXE, col.TRANCHE_AGE},
        "mesures": {col.PERSON_ID, col.MESURE_CODE, col.MESURE_DATE, col.MESURE_VALEUR, col.MESURE_UNITE},
        "diagnostics": {col.PERSON_ID, col.DIAGNOSTIC_CODE, col.DIAGNOSTIC_DATE},
        "medicaments": {col.PERSON_ID, col.MEDICAMENT_CODE, col.MEDICAMENT_TYPE, col.MEDICAMENT_DEBUT,
                        col.MEDICAMENT_FIN, col.MEDICAMENT_DUREE, col.MEDICAMENT_QUANTITE},
        "visites": {col.PERSON_ID, col.VISITE_DATE},
    }
    assert set(tables) == set(attendues)
    for nom, colonnes in attendues.items():
        assert colonnes <= set(tables[nom].columns), nom
        assert not [c for c in tables[nom].columns if c.endswith("_datetime")], nom


def test_reproductible_avec_la_meme_graine():
    a, b = generer(20, graine=3), generer(20, graine=3)
    for nom in a:
        assert a[nom].equals(b[nom]), nom


def test_les_cas_particuliers_de_l_entrepot_sont_presents():
    tables = generer(50)
    # Patient suivi dans deux régions : ligne personne et diagnostic chronique recopiés
    assert tables["personnes"][col.PERSON_ID].duplicated().any()
    assert tables["diagnostics"].duplicated().any()
    # Prescriptions et délivrances
    assert {cat.PRESCRIT, cat.DELIVRE} <= set(tables["medicaments"][col.MEDICAMENT_TYPE])
    # Valeur non numérique et événement après la date de référence
    assert tables["mesures"][col.MESURE_VALEUR].isna().any()
    assert (tables["mesures"][col.MESURE_DATE] > DATE_REFERENCE).any()
