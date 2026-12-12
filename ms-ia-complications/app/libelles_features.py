"""Métadonnées et présentation des variables construites par M2.

Les valeurs viennent de la ligne M2 avant imputation. Les unités d'analyses
sont les unités de référence du catalogue, car la provenance de l'unité
d'une mesure individuelle ne figure pas dans la ligne agrégée.
"""

from __future__ import annotations

from collections.abc import Iterable
from dataclasses import dataclass
from math import isfinite, isnan
from numbers import Integral, Real
from typing import Literal

from pandas import NA

from app.explicabilite import OrigineValeur, ValeurClinique
from app.features import catalogue
from app.features.fenetre import FENETRE_JOURS
from app.features.medicaments import JOURS_ACTIF, JOURS_AN
from app.features.valeurs_manquantes import PREFIXE_INDICATEUR

Categorie = Literal["demographie", "analyses", "medicaments", "comorbidites", "visites"]
TypeValeur = Literal["numerique", "binaire", "decompte", "duree", "ratio", "indicateur_disponibilite"]

_REFERENCE = "À la date de référence"
_HISTORIQUE = "Tout l’historique disponible avant la date de référence"
_OBSERVATION = f"{FENETRE_JOURS} jours avant la date de référence (fenêtre par défaut)"
_RECENTE = f"{JOURS_ACTIF} jours avant la date de référence, dans la fenêtre d’observation"
_ANNUELLE = f"{JOURS_AN} jours avant la date de référence, dans la fenêtre d’observation"
_MESURES = "Après filtrage M2, les valeurs d’une même journée sont moyennées."
_MEDICAMENTS = "Les expositions identifiées comme des délivrances sont écartées et les types inconnus sont inclus."


@dataclass(frozen=True)
class MetadonneesFeature:
    feature: str
    libelle: str
    categorie: Categorie
    type_valeur: TypeValeur
    signification: str
    fenetre: str
    transformation: str
    unite: str | None = None
    modalites: tuple[str, str] | None = None  # Présentation de 0, puis de 1.


class FeatureInconnue(KeyError):
    """Nom absent des variables documentées par M2."""


_STATISTIQUES_ANALYSES = {
    "derniere": ("Dernière valeur journalière retenue", "Valeur du jour de mesure retenu le plus récent."),
    "moyenne": ("Moyenne des valeurs journalières retenues", "Moyenne des valeurs des jours distincts."),
    "min": ("Minimum des valeurs journalières retenues", "Minimum parmi les moyennes journalières."),
    "max": ("Maximum des valeurs journalières retenues", "Maximum parmi les moyennes journalières."),
    "pente_an": ("Tendance annuelle des valeurs retenues",
                 "Pente de la régression linéaire sur les valeurs journalières, avec au moins deux jours distincts."),
    "nb": ("Nombre de jours avec mesure retenue", "Nombre de jours distincts ayant une mesure retenue."),
    "jours_depuis": ("Délai depuis le dernier jour avec mesure retenue",
                     "Jours entre le dernier jour de mesure retenu et la date de référence."),
}


def _analyses() -> Iterable[MetadonneesFeature]:
    for analyse in catalogue.ANALYSES:
        for suffixe, (libelle, signification) in _STATISTIQUES_ANALYSES.items():
            type_valeur: TypeValeur = "numerique"
            unite = analyse.unite
            if suffixe in {"nb", "jours_depuis"}:
                type_valeur = "decompte" if suffixe == "nb" else "duree"
                unite = "jours"
            elif suffixe == "pente_an":
                unite = "points de % par an" if analyse.unite == "%" else f"{analyse.unite} par an"
            yield MetadonneesFeature(
                f"{analyse.nom}_{suffixe}", f"{analyse.libelle} · {libelle}",
                "analyses", type_valeur, signification, _OBSERVATION, _MESURES, unite,
            )


_CLASSES_MEDICAMENTS = {
    "metformine": "Metformine",
    "insuline": "Insuline",
    "agoniste_glp1": "Agonistes du GLP-1",
    "inhibiteur_sglt2": "Inhibiteurs du SGLT2",
    "iec": "Inhibiteurs de l’enzyme de conversion (IEC)",
    "ara2": "Antagonistes des récepteurs de l’angiotensine II (ARA2)",
    "diuretique_thiazidique": "Diurétiques thiazidiques",
    "inhibiteur_calcique": "Inhibiteurs calciques",
    "betabloquant": "Bêtabloquants",
    "statine": "Statines",
    "antiagregant": "Antiagrégants plaquettaires",
    "anticoagulant": "Anticoagulants",
    "nitre": "Dérivés nitrés",
    "ains": "Anti-inflammatoires non stéroïdiens (AINS)",
    "opioide": "Opioïdes",
}


def _medicaments_par_classe() -> Iterable[MetadonneesFeature]:
    for classe in catalogue.CLASSES_MEDICAMENTS:
        libelle = _CLASSES_MEDICAMENTS[classe]
        yield MetadonneesFeature(
            f"med_{classe}_actif", f"{libelle} · Traitement récent identifié dans les données",
            "medicaments", "binaire",
            "Au moins une exposition retenue dont le code correspond à cette classe.",
            _RECENTE, _MEDICAMENTS, modalites=(
                "Traitement non identifié dans les données disponibles",
                "Traitement identifié dans les données disponibles",
            ),
        )
        yield MetadonneesFeature(
            f"med_{classe}_nb", f"{libelle} · Nombre de jours avec exposition retenue",
            "medicaments", "decompte",
            "Jours distincts avec une exposition dont le code correspond à cette classe.",
            _OBSERVATION, _MEDICAMENTS + " Une association peut contribuer à plusieurs classes.", "jours",
        )


_COMORBIDITES = {
    "diabete_type2": "Diabète de type 2",
    "prediabete": "Prédiabète",
    "hyperglycemie": "Hyperglycémie",
    "hypertension": "Hypertension artérielle",
    "hyperlipidemie": "Hyperlipidémie",
    "hypertriglyceridemie": "Hypertriglycéridémie",
    "syndrome_metabolique": "Syndrome métabolique",
    "obesite": "Obésité",
    "anemie": "Anémie",
    "maladie_coronarienne": "Maladie coronarienne",
}


def _antecedents() -> Iterable[MetadonneesFeature]:
    for nom in catalogue.COMORBIDITES:
        yield MetadonneesFeature(
            f"atcd_{nom}", f"{_COMORBIDITES[nom]} · Antécédent documenté",
            "comorbidites", "binaire", "Un diagnostic correspondant figure dans l’historique disponible.",
            _HISTORIQUE, "Présence d’au moins un code diagnostique du catalogue M2.", modalites=(
                "Antécédent non identifié dans les données disponibles",
                "Antécédent documenté dans les données disponibles",
            ),
        )


def _medicament(
    nom: str, libelle: str, type_valeur: TypeValeur, signification: str,
    fenetre: str, unite: str | None = None,
) -> MetadonneesFeature:
    return MetadonneesFeature(
        nom, libelle, "medicaments", type_valeur, signification, fenetre, _MEDICAMENTS, unite,
    )


_FEATURES = {
    info.feature: info for info in (
        MetadonneesFeature(
            "age", "Âge estimé à la date de référence", "demographie", "duree",
            "Âge estimé à partir des informations démographiques disponibles.", _REFERENCE,
            "Différence d’années si l’année de naissance est disponible. Sinon, milieu de tranche "
            "recalé sur l’année de référence. Les valeurs négatives sont ramenées à zéro.", "ans",
        ),
        MetadonneesFeature(
            "sexe_homme", "Sexe enregistré", "demographie", "binaire",
            "Modalité codée dans la donnée démographique.", _REFERENCE,
            f"Le code {catalogue.HOMME} donne 1 et le code {catalogue.FEMME} donne 0. "
            "Les autres codes donnent une valeur manquante.",
            modalites=("Femme", "Homme"),
        ),
        *_analyses(),
        *_medicaments_par_classe(),
        _medicament(
            "med_nb_classes_actives", "Nombre de classes médicamenteuses identifiées récemment", "decompte",
            "Classes distinctes reconnues par le catalogue. Une association peut contribuer à plusieurs classes.",
            _RECENTE,
        ),
        _medicament(
            "med_nb_codes_actifs", "Nombre de codes médicamenteux distincts récemment relevés", "decompte",
            "Nombre de codes sources distincts dans les expositions retenues, y compris les codes "
            "sans classe reconnue dans le catalogue.", _RECENTE,
        ),
        _medicament(
            "antidiabetiques_nb_classes_actives", "Nombre de classes d’antidiabétiques identifiées récemment",
            "decompte", "Classes d’antidiabétiques distinctes reconnues par le catalogue.", _RECENTE,
        ),
        _medicament(
            "antidiabetiques_jours_depuis", "Délai depuis la dernière exposition retenue à un antidiabétique",
            "duree", "Jours entre la dernière exposition retenue et la date de référence.", _OBSERVATION, "jours",
        ),
        _medicament(
            "antidiabetiques_renouvellements_an", "Nombre de jours avec exposition retenue à un antidiabétique",
            "decompte", "Jours distincts dans la période annuelle. Ce décompte décrit les enregistrements "
            "utilisés comme approximation des renouvellements.", _ANNUELLE, "jours",
        ),
        _medicament(
            "antidiabetiques_ecart_max_jours", "Plus long délai entre expositions retenues à un antidiabétique",
            "duree", "Maximum des écarts entre jours d’exposition successifs, en incluant le délai "
            "jusqu’à la date de référence après la dernière exposition.", _OBSERVATION, "jours",
        ),
        MetadonneesFeature(
            "antidiabetiques_pdc", "Proportion de jours couverts par les délivrances d’antidiabétiques",
            "medicaments", "ratio",
            "Part des jours couverts par au moins une délivrance d’antidiabétique de durée positive.",
            f"De la première délivrance admissible des {JOURS_AN} jours précédents à la date de référence",
            "Les jours des délivrances qui se chevauchent sont comptés une seule fois. "
            "Des délivrances typées et leur durée sont nécessaires. L’export M1 actuel laisse cette feature vide.",
        ),
        *_antecedents(),
        MetadonneesFeature(
            "nb_comorbidites", "Nombre de comorbidités du catalogue documentées", "comorbidites", "decompte",
            "Comorbidités distinctes identifiées dans l’historique, hors diabète de type 2.",
            _HISTORIQUE, "Somme des indicateurs d’antécédents concernés.",
        ),
        MetadonneesFeature(
            "diabete_anciennete_ans", "Ancienneté du premier diagnostic de diabète de type 2 documenté",
            "comorbidites", "duree", "Délai depuis le premier diagnostic de diabète identifié dans l’historique.",
            _HISTORIQUE, "Nombre de jours depuis le premier diagnostic retenu, divisé par 365,25.", "ans",
        ),
        MetadonneesFeature(
            "visites_nb", "Nombre de jours de consultation documentés", "visites", "decompte",
            "Jours distincts avec consultation, si la table facultative des visites est fournie.",
            _OBSERVATION, "Plusieurs consultations le même jour comptent une fois.", "jours",
        ),
        MetadonneesFeature(
            "visites_jours_depuis", "Délai depuis le dernier jour de consultation documenté",
            "visites", "duree", "Jours depuis la dernière consultation, si la table des visites est fournie.",
            _OBSERVATION, "Délai calculé à partir du jour de consultation le plus récent.", "jours",
        ),
    )
}


def decrire_feature(feature: str) -> MetadonneesFeature:
    """Renvoie la définition d'une feature connue ou lève FeatureInconnue."""
    if info := _FEATURES.get(feature):
        return info
    if feature.startswith(PREFIXE_INDICATEUR):
        base = _FEATURES.get(feature.removeprefix(PREFIXE_INDICATEUR))
        if base is not None:
            return MetadonneesFeature(
                feature, f"Disponibilité avant imputation · {base.libelle}",
                base.categorie, "indicateur_disponibilite", "Indique si la feature brute était manquante.",
                base.fenetre, "Le préparateur code 1 si la feature brute est manquante, sinon 0.",
                modalites=("Valeur brute disponible", "Valeur brute manquante"),
            )
    raise FeatureInconnue(feature)


@dataclass(frozen=True)
class PresentationValeur:
    valeur_clinique: ValeurClinique
    unite_clinique: str | None
    origine_valeur: OrigineValeur
    texte: str


def presenter_valeur(
    feature: str, valeur_brute: object, origine_valeur: OrigineValeur | None = None,
) -> PresentationValeur:
    """Présente la valeur M2. Une imputation déclarée masque la valeur fournie."""
    info = decrire_feature(feature)
    if origine_valeur is not None and not isinstance(origine_valeur, OrigineValeur):
        raise ValueError("Origine de la valeur inconnue.")
    if origine_valeur is OrigineValeur.IMPUTEE:
        return PresentationValeur(None, info.unite, origine_valeur, "Donnée manquante · valeur imputée")

    manquante = valeur_brute is None or valeur_brute is NA or (
        isinstance(valeur_brute, Real) and isnan(valeur_brute)
    )
    if origine_valeur is OrigineValeur.MANQUANTE or manquante:
        if origine_valeur is OrigineValeur.DISPONIBLE:
            raise ValueError("Une valeur manquante ne peut pas être déclarée disponible.")
        return PresentationValeur(None, info.unite, OrigineValeur.MANQUANTE, "Donnée manquante")

    if not isinstance(valeur_brute, Real) or not isfinite(valeur_brute):
        raise ValueError("La valeur M2 doit être numérique et finie.")
    if info.modalites is not None:
        if valeur_brute not in (0, 1):
            raise ValueError("Une variable binaire M2 doit valoir 0 ou 1.")
        # Le code binaire reste disponible dans FacteurExplicatif. Le texte en donne le sens.
        return PresentationValeur(
            int(valeur_brute), None, OrigineValeur.DISPONIBLE, info.modalites[int(valeur_brute)],
        )

    if isinstance(valeur_brute, bool):
        raise ValueError("Ce type de variable M2 exige un nombre.")
    if info.type_valeur == "ratio" and not 0 <= valeur_brute <= 1:
        raise ValueError("Une proportion de jours couverts doit être comprise entre 0 et 1.")
    valeur = int(valeur_brute) if isinstance(valeur_brute, Integral) else float(valeur_brute)
    texte = str(valeur).replace(".", ",")
    if info.unite is not None:
        texte = f"{texte} {info.unite}"
    return PresentationValeur(valeur, info.unite, OrigineValeur.DISPONIBLE, texte)


@dataclass(frozen=True)
class BilanCouverture:
    couvertes: tuple[str, ...]
    sans_unite: tuple[str, ...]
    inconnues: tuple[str, ...]


def verifier_couverture(features: Iterable[str]) -> BilanCouverture:
    """Distingue les variables décrites, sans unité applicable et inconnues."""
    couvertes, sans_unite, inconnues = [], [], []
    for feature in dict.fromkeys(features):
        try:
            info = decrire_feature(feature)
        except FeatureInconnue:
            inconnues.append(feature)
        else:
            couvertes.append(feature)
            if info.unite is None:
                sans_unite.append(feature)
    return BilanCouverture(tuple(couvertes), tuple(sans_unite), tuple(inconnues))
