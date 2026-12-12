"""
Catalogue des codes cliniques utilisés pour construire les features.

Les codes sont écrits au format des colonnes ``*_source_value`` de l'entrepôt : ``"système|code"``.
On s'appuie sur ces codes d'origine et non sur les ``*_concept_id`` OMOP, souvent à 0 (code non traduit).

Origine des codes : ceux relevés dans les données d'exemple de l'entrepôt
(``ms-entrepot-omop/data/samples``, dossiers de type Synthea) et les codes usuels du diabète de type 2.
Les listes marquées « à valider » doivent être confirmées avec M1 sur les vraies données.
"""

from __future__ import annotations

from dataclasses import dataclass

LOINC = "http://loinc.org"
SNOMED = "http://snomed.info/sct"
RXNORM = "http://www.nlm.nih.gov/research/umls/rxnorm"

# v_person.gender_concept_id
HOMME = 8507
FEMME = 8532

# v_drug.drug_type_concept_id : un médicament prescrit puis délivré donne deux lignes
PRESCRIT = 32838
DELIVRE = 32825


def code(systeme: str, valeur: str) -> str:
    """Code au format des colonnes *_source_value de l'entrepôt : ``"système|code"``."""
    return f"{systeme}|{valeur}"


def _codes(systeme: str, *valeurs: str) -> frozenset[str]:
    return frozenset(code(systeme, v) for v in valeurs)


# ---------------------------------------------------------------------------------------------------
# Analyses biologiques et constantes (mesures)
# ---------------------------------------------------------------------------------------------------

@dataclass(frozen=True)
class Analyse:
    """Une analyse suivie : ses codes LOINC, son unité attendue et ses bornes plausibles."""

    nom: str                 # préfixe des features, ex. "hba1c" -> hba1c_derniere, hba1c_moyenne…
    libelle: str             # libellé lisible pour le médecin (explicabilité, M4)
    codes: frozenset[str]
    unite: str               # unité attendue (unit_source_value)
    minimum: float           # en dehors de [minimum, maximum] : valeur aberrante, écartée
    maximum: float
    autres_unites: frozenset[str] = frozenset()  # écritures équivalentes de la même unité, acceptées

    @property
    def unites_acceptees(self) -> frozenset[str]:
        return self.autres_unites | {self.unite}


ANALYSES: tuple[Analyse, ...] = (
    # Équilibre glycémique
    Analyse("hba1c", "Hémoglobine glyquée (HbA1c)", _codes(LOINC, "4548-4"), "%", 3, 20),
    Analyse("glycemie", "Glycémie", _codes(LOINC, "2339-0", "2345-7"), "mg/dL", 20, 1000),
    # Fonction rénale (néphropathie diabétique)
    Analyse("creatinine", "Créatinine", _codes(LOINC, "38483-4", "2160-0"), "mg/dL", 0.1, 20),
    # Jeu de M1 : 476 DFG notés « mL/min » (même grandeur, unité abrégée par la source) : acceptés
    Analyse("dfg", "Débit de filtration glomérulaire (DFG)", _codes(LOINC, "33914-3"),
            "mL/min/{1.73_m2}", 1, 200, autres_unites=frozenset({"mL/min"})),
    Analyse("microalbuminurie", "Microalbuminurie / créatinine urinaire", _codes(LOINC, "14959-1"),
            "mg/g", 0, 5000),
    Analyse("uree", "Urée sanguine", _codes(LOINC, "6299-2"), "mg/dL", 1, 300),
    Analyse("potassium", "Potassium", _codes(LOINC, "6298-4"), "mmol/L", 1.5, 10),
    # Bilan lipidique (risque cardiovasculaire)
    Analyse("ldl", "Cholestérol LDL", _codes(LOINC, "18262-6"), "mg/dL", 10, 500),
    Analyse("hdl", "Cholestérol HDL", _codes(LOINC, "2085-9"), "mg/dL", 5, 200),
    Analyse("cholesterol_total", "Cholestérol total", _codes(LOINC, "2093-3"), "mg/dL", 50, 700),
    Analyse("triglycerides", "Triglycérides", _codes(LOINC, "2571-8"), "mg/dL", 10, 5000),
    # Constantes
    Analyse("pas", "Pression artérielle systolique", _codes(LOINC, "8480-6"), "mm[Hg]", 50, 300),
    Analyse("pad", "Pression artérielle diastolique", _codes(LOINC, "8462-4"), "mm[Hg]", 20, 200),
    Analyse("imc", "Indice de masse corporelle (IMC)", _codes(LOINC, "39156-5"), "kg/m2", 10, 80),
    Analyse("poids", "Poids", _codes(LOINC, "29463-7"), "kg", 2, 400),
    Analyse("frequence_cardiaque", "Fréquence cardiaque", _codes(LOINC, "8867-4"), "/min", 20, 250),
    Analyse("hemoglobine", "Hémoglobine", _codes(LOINC, "718-7"), "g/dL", 3, 25),
)

ANALYSE_PAR_CODE: dict[str, Analyse] = {c: a for a in ANALYSES for c in a.codes}


# ---------------------------------------------------------------------------------------------------
# Diagnostics : comorbidités (features) et complications (cible : jamais en feature)
# ---------------------------------------------------------------------------------------------------

# Antécédents utiles au risque de complication. Codes SNOMED usuels des dossiers Synthea, présents dans le jeu
# de M1 (nombre de patients entre parenthèses). Libellés vérifiés sur tx.fhir.org (SNOMED CT International,
# version 20260701).
COMORBIDITES: dict[str, frozenset[str]] = {
    "diabete_type2": _codes(SNOMED, "44054006"),                     # (373) cohorte entière
    # 15777000 est inactif dans SNOMED (remplacé par 714628002) mais Synthea l'utilise encore : on le garde.
    "prediabete": _codes(SNOMED, "714628002", "15777000"),           # (271)
    "hyperglycemie": _codes(SNOMED, "80394007"),                     # (173)
    "hypertension": _codes(SNOMED, "59621000", "38341003"),          # (206)
    "hyperlipidemie": _codes(SNOMED, "55822004"),                    # (60)
    "hypertriglyceridemie": _codes(SNOMED, "302870006"),             # (367)
    "syndrome_metabolique": _codes(SNOMED, "237602007"),             # (357)
    "obesite": _codes(SNOMED, "162864005", "408512008"),             # (269)
    "anemie": _codes(SNOMED, "271737000"),                           # (302)
    # Cardiopathie ischémique, infarctus (aigu ou antécédent), pontage coronarien
    "maladie_coronarienne": _codes(SNOMED, "414545008", "22298006", "401303003", "399211009", "399261000"),
}

# Cible définie par M1 : mêmes codes que CODES_COMPLICATION de dataset/extract_dataset.py (un test vérifie
# qu'ils restent identiques). Les noms des clés sont ceux de M1 ; le libellé SNOMED officiel (vérifié sur
# tx.fhir.org) est en commentaire et diffère pour 5 codes sur 6. La cible binaire n'en dépend pas, mais ces
# noms seront montrés au médecin (M4) : à corriger avec M1.
# Ces codes ne doivent JAMAIS servir de feature : ce serait donner la réponse au modèle.
COMPLICATIONS: dict[str, frozenset[str]] = {
    "nephropathie": _codes(SNOMED, "127013003"),               # Disorder of kidney due to diabetes mellitus
    "retinopathie": _codes(SNOMED, "90781000119102"),          # Microalbuminuria due to type 2 diabetes mellitus
    "neuropathie_autonome": _codes(SNOMED, "157141000119108"),  # Proteinuria due to type 2 diabetes mellitus
    "neuropathie": _codes(SNOMED, "1551000119108"),            # Nonproliferative retinopathy due to T2DM
    "pied_diabetique": _codes(SNOMED, "368581000119106"),      # Neuropathy due to type 2 diabetes mellitus
    "complication_vasculaire": _codes(SNOMED, "97331000119101"),  # Macular edema and retinopathy due to T2DM
}

CODES_COMPLICATION: frozenset[str] = frozenset().union(*COMPLICATIONS.values())

# Atteintes trop proches de la cible pour servir de feature, même hors de la liste de M1
# (maladie rénale chronique, rétinopathie proliférante).
CODES_EXCLUS_DES_FEATURES: frozenset[str] = CODES_COMPLICATION | _codes(
    SNOMED, "431855005", "431856006", "433144002", "1501000119109")


# ---------------------------------------------------------------------------------------------------
# Médicaments : classes thérapeutiques
# Codes RxNorm relevés dans le jeu de M1, noms vérifiés sur RxNav (NLM). Une association (ex. losartan +
# hydrochlorothiazide) appartient à chacune de ses classes.
# ---------------------------------------------------------------------------------------------------

CLASSES_MEDICAMENTS: dict[str, frozenset[str]] = {
    # Antidiabétiques
    "metformine": _codes(RXNORM, "860975"),
    "insuline": _codes(RXNORM, "106892", "865098"),                              # Humulin 70/30, Humalog
    "agoniste_glp1": _codes(RXNORM, "897122"),                                   # liraglutide
    "inhibiteur_sglt2": _codes(RXNORM, "1373463"),                               # canagliflozine
    # Système rénine-angiotensine (protection rénale chez le diabétique)
    "iec": _codes(RXNORM, "311353", "311354", "314076", "314077", "197884",      # lisinopril
                  "312749", "314203",                                            # quinapril
                  "858813", "858817", "198188",                                  # énalapril, ramipril
                  "898356"),                                                     # amlodipine + bénazépril
    "ara2": _codes(RXNORM, "979485", "979492", "979480", "349199", "349201",     # losartan, valsartan
                   "979471", "349353"),                                          # associations avec HCTZ
    # Autres antihypertenseurs
    "diuretique_thiazidique": _codes(RXNORM, "310798", "979471", "349353", "854916"),
    "inhibiteur_calcique": _codes(RXNORM, "308136", "898356"),                   # amlodipine
    "betabloquant": _codes(RXNORM, "866427", "866436", "866412", "866514", "866924",  # métoprolol
                           "197379", "197380", "200032", "751623", "896758",          # aténolol, carvédilol…
                           "856448", "856519", "856535", "854916"),                   # propranolol, bisoprolol
    # Risque cardiovasculaire
    "statine": _codes(RXNORM, "314231", "312961", "198211",                      # simvastatine
                      "617312", "617310", "617311", "259255",                    # atorvastatine
                      "859424", "859747", "859751",                              # rosuvastatine
                      "904467", "904475", "197904"),                             # pravastatine, lovastatine
    "antiagregant": _codes(RXNORM, "243670", "2563431", "309362", "855812"),     # aspirine 81, clopidogrel, prasugrel
    "anticoagulant": _codes(RXNORM, "855332"),                                   # warfarine
    "nitre": _codes(RXNORM, "705129"),                                           # trinitrine (angor)
    # Néphrotoxiques et douleur
    "ains": _codes(RXNORM, "206905", "310965", "849574", "198014"),              # ibuprofène, naproxène
    "opioide": _codes(RXNORM, "856987", "857005", "1049221", "1049625", "1049504", "1860154", "1860491",
                      "835603", "993770", "245134", "861467"),
}

ANTIDIABETIQUES: frozenset[str] = frozenset({"metformine", "insuline", "agoniste_glp1", "inhibiteur_sglt2"})

CLASSES_PAR_CODE: dict[str, frozenset[str]] = {}
for _classe, _codes_classe in CLASSES_MEDICAMENTS.items():
    for _c in _codes_classe:
        CLASSES_PAR_CODE[_c] = CLASSES_PAR_CODE.get(_c, frozenset()) | {_classe}
del _classe, _codes_classe, _c
