"""
Noms des tables et des colonnes lues par le calcul des features.

C'est le SEUL endroit qui dépend du format des données préparées par M1. Les modules de calcul
n'écrivent jamais un nom de colonne en dur : ils importent ces constantes.

Valeurs par défaut : les noms des vues ``recherche_vues`` de l'entrepôt OMOP (v_person, v_measurement,
v_condition, v_drug, v_visit), seules les colonnes ``*_date`` (jamais l'heure exacte). Si M1 livre
d'autres noms, on les adapte ici, ou dans un adaptateur qui renomme ses colonnes vers celles-ci.

Tables attendues (DataFrame pandas, format « long » : une ligne par événement) :

- cohorte     : PERSON_ID, DATE_REFERENCE (date à laquelle on prédit ; une ligne par patient)
- personnes   : PERSON_ID, SEXE, TRANCHE_AGE, ANNEE_NAISSANCE (facultative)
- mesures     : PERSON_ID, MESURE_CODE, MESURE_DATE, MESURE_VALEUR, MESURE_UNITE
- diagnostics : PERSON_ID, DIAGNOSTIC_CODE, DIAGNOSTIC_DATE
- medicaments : PERSON_ID, MEDICAMENT_CODE, MEDICAMENT_TYPE, MEDICAMENT_DEBUT, MEDICAMENT_FIN,
                MEDICAMENT_DUREE, MEDICAMENT_QUANTITE
- visites     : PERSON_ID, VISITE_DATE
"""

# Identifiant du patient. Le même dans toutes les régions de l'entrepôt : un patient suivi dans
# deux régions a ses événements dans les deux (les lignes recopiées à l'identique sont à dédoublonner).
PERSON_ID = "person_id"

# cohorte (construite par M1)
DATE_REFERENCE = "date_reference"

# personnes (v_person)
SEXE = "gender_concept_id"            # 8507 homme, 8532 femme
TRANCHE_AGE = "tranche_age"           # "0-4", "5-9", ..., "80-84", "85+"
ANNEE_NAISSANCE = "year_of_birth"     # pas exposée dans recherche_vues : facultative

# mesures (v_measurement)
MESURE_CODE = "measurement_source_value"    # "système|code", ex. "http://loinc.org|4548-4"
MESURE_DATE = "measurement_date"
MESURE_VALEUR = "value_as_number"           # NULL si le résultat n'est pas numérique
MESURE_UNITE = "unit_source_value"

# diagnostics (v_condition)
DIAGNOSTIC_CODE = "condition_source_value"  # ex. "http://snomed.info/sct|44054006"
DIAGNOSTIC_DATE = "condition_start_date"

# medicaments (v_drug)
MEDICAMENT_CODE = "drug_source_value"       # ex. "http://www.nlm.nih.gov/research/umls/rxnorm|860975"
MEDICAMENT_TYPE = "drug_type_concept_id"    # 32838 prescrit, 32825 délivré en pharmacie
MEDICAMENT_DEBUT = "drug_exposure_start_date"
MEDICAMENT_FIN = "drug_exposure_end_date"   # NULL si durée inconnue
MEDICAMENT_DUREE = "days_supply"            # jours : durée prévue (prescription) ou couverte (délivrance)
MEDICAMENT_QUANTITE = "quantity"            # renseignée pour les délivrances seulement

# visites (v_visit)
VISITE_DATE = "visit_start_date"
