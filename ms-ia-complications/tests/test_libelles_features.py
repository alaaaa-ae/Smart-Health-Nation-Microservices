import json
from collections import Counter
from pathlib import Path

import pandas as pd
import pytest

from app.explicabilite import ContexteExplication, Explication, FacteurExplicatif, OrigineValeur
from app.features import analyses, comorbidites, demographie, medicaments
from app.features.cible_simulee import FACTEURS
from app.libelles_features import FeatureInconnue, decrire_feature, presenter_valeur, verifier_couverture


MODELE = Path(__file__).resolve().parents[1] / "modele"


def test_couverture_de_m2_et_du_modele_sauvegarde():
    metadonnees = json.loads((MODELE / "model_v1_cible_simulee.json").read_text(encoding="utf-8"))
    prep = json.loads((MODELE / "preparateur_cible_simulee.json").read_text(encoding="utf-8"))
    brutes = (
        *demographie.COLONNES, *analyses.colonnes_analyses(), *medicaments.colonnes_medicaments(),
        *comorbidites.colonnes_comorbidites(),
    )
    retenues = tuple(metadonnees["colonnes_modele"])
    assert brutes == tuple(metadonnees["colonnes_entree"])
    assert retenues == tuple(prep["colonnes"])
    assert len(brutes) == 170
    assert len(retenues) == 148
    assert set(brutes) - set(retenues) == set(prep["retirees"])
    assert len(prep["retirees"]) == 22
    assert prep["indicateurs"] == []

    for colonnes, sans_unite in [(brutes, 31), (retenues, 26), (prep["retirees"], 5)]:
        bilan = verifier_couverture(colonnes)
        assert bilan.couvertes == tuple(colonnes)
        assert bilan.inconnues == ()
        assert len(bilan.sans_unite) == sans_unite
        assert all(
            decrire_feature(nom).type_valeur in {"binaire", "decompte", "ratio"}
            for nom in bilan.sans_unite
        )

    assert Counter(decrire_feature(nom).categorie for nom in retenues) == {
        "demographie": 2, "analyses": 105, "medicaments": 30, "comorbidites": 11,
    }
    facteurs_simulation = {facteur.colonne for facteur in FACTEURS}
    assert facteurs_simulation <= set(retenues)
    assert len(facteurs_simulation) == 6
    assert metadonnees["cible"] == ContexteExplication("model_v1").cible == "cible_simulee"
    assert "antidiabetiques_pdc" in prep["retirees"]
    assert all(nom not in retenues for nom in analyses.COLONNES_VISITES)


@pytest.mark.parametrize(
    ("nom", "unite", "type_valeur", "expression"),
    [
        ("hba1c_derniere", "%", "numerique", "Dernière valeur journalière retenue"),
        ("hba1c_moyenne", "%", "numerique", "Moyenne des valeurs journalières retenues"),
        ("hba1c_pente_an", "points de % par an", "numerique", "Tendance annuelle"),
        ("dfg_derniere", "mL/min/{1.73_m2}", "numerique", "Débit de filtration"),
        ("dfg_pente_an", "mL/min/{1.73_m2} par an", "numerique", "Tendance annuelle"),
        ("microalbuminurie_derniere", "mg/g", "numerique", "Microalbuminurie"),
        ("pas_max", "mm[Hg]", "numerique", "Maximum des valeurs journalières"),
        ("hba1c_nb", "jours", "decompte", "Nombre de jours"),
        ("hba1c_jours_depuis", "jours", "duree", "Délai"),
    ],
)
def test_libelles_et_unites_des_analyses(nom, unite, type_valeur, expression):
    info = decrire_feature(nom)
    assert info.feature == nom
    assert expression in info.libelle
    assert info.unite == unite
    assert info.type_valeur == type_valeur
    assert f"{medicaments.FENETRE_JOURS} jours" in info.fenetre
    assert "même journée" in info.transformation


def test_age_et_anciennete_decrivent_des_calculs_sur_l_historique():
    age = decrire_feature("age")
    anciennete = decrire_feature("diabete_anciennete_ans")
    assert age.unite == anciennete.unite == "ans"
    assert "estimé" in age.libelle
    assert "milieu de tranche" in age.transformation
    assert "documenté" in anciennete.libelle
    assert "Tout l’historique" in anciennete.fenetre
    assert "365,25" in anciennete.transformation


@pytest.mark.parametrize(
    ("nom", "texte_zero", "texte_un"),
    [
        ("sexe_homme", "Femme", "Homme"),
        ("atcd_hypertension", "Antécédent non identifié dans les données disponibles",
         "Antécédent documenté dans les données disponibles"),
        ("med_metformine_actif", "Traitement non identifié dans les données disponibles",
         "Traitement identifié dans les données disponibles"),
        ("manquant_hba1c_derniere", "Valeur brute disponible", "Valeur brute manquante"),
    ],
)
def test_modalites_binaires_a_sens_distinct(nom, texte_zero, texte_un):
    zero = presenter_valeur(nom, 0.0)
    un = presenter_valeur(nom, 1.0)
    assert (zero.texte, un.texte) == (texte_zero, texte_un)
    assert (zero.valeur_clinique, un.valeur_clinique) == (0, 1)
    assert zero.unite_clinique is None
    assert un.origine_valeur is OrigineValeur.DISPONIBLE


def test_indicateur_manquant_decrit_le_statut_avant_imputation():
    info = decrire_feature("manquant_age")
    assert info.categorie == decrire_feature("age").categorie
    assert info.type_valeur == "indicateur_disponibilite"
    assert "avant imputation" in info.libelle
    assert info.unite is None
    assert presenter_valeur("manquant_age", 1).valeur_clinique == 1
    assert presenter_valeur("manquant_age", None).valeur_clinique is None


def test_fenetres_et_signification_des_features_medicaments():
    actif = decrire_feature("med_metformine_actif")
    nb = decrire_feature("med_metformine_nb")
    codes = decrire_feature("med_nb_codes_actifs")
    renouvellements = decrire_feature("antidiabetiques_renouvellements_an")
    ecart = decrire_feature("antidiabetiques_ecart_max_jours")
    pdc = decrire_feature("antidiabetiques_pdc")
    assert "400 jours" in actif.fenetre
    assert "types inconnus sont inclus" in actif.transformation
    assert nb.unite == "jours" and "730 jours" in nb.fenetre
    assert codes.unite is None and "sans classe reconnue" in codes.signification
    assert "365 jours" in renouvellements.fenetre
    assert renouvellements.type_valeur == "decompte" and renouvellements.unite == "jours"
    assert "approximation" in renouvellements.signification
    assert "jusqu’à la date de référence" in ecart.signification
    assert pdc.type_valeur == "ratio" and pdc.unite is None
    assert "première délivrance admissible" in pdc.fenetre
    assert "délivrances typées et leur durée" in pdc.transformation
    assert "export M1 actuel laisse cette feature vide" in pdc.transformation
    assert presenter_valeur("antidiabetiques_pdc", None).valeur_clinique is None


def test_visites_optionnelles_exprimees_en_jours_distincts():
    info = decrire_feature("visites_nb")
    assert info.categorie == "visites"
    assert "facultative" in info.signification
    assert "comptent une fois" in info.transformation
    assert presenter_valeur("visites_nb", 3).texte == "3 jours"


def test_valeur_originale_et_unite_du_catalogue_conservees():
    valeur = 8.427654321
    presentation = presenter_valeur("hba1c_derniere", valeur)
    assert presentation.valeur_clinique == valeur
    assert presentation.unite_clinique == "%"
    assert presentation.texte == "8,427654321 %"
    assert presentation.origine_valeur is OrigineValeur.DISPONIBLE


def test_une_proportion_reste_dans_son_echelle_de_zero_a_un():
    presentation = presenter_valeur("antidiabetiques_pdc", 0.75)
    assert presentation.valeur_clinique == 0.75
    assert presentation.texte == "0,75"
    assert presentation.unite_clinique is None


@pytest.mark.parametrize("valeur", [None, float("nan"), pd.NA])
def test_valeur_manquante_signalisee_sans_inventer_sa_cause(valeur):
    presentation = presenter_valeur("atcd_hypertension", valeur)
    assert presentation.valeur_clinique is None
    assert presentation.texte == "Donnée manquante"
    assert presentation.origine_valeur is OrigineValeur.MANQUANTE


@pytest.mark.parametrize("origine", [OrigineValeur.IMPUTEE, OrigineValeur.MANQUANTE])
def test_l_origine_declaree_masque_la_valeur_numerique(origine):
    presentation = presenter_valeur("hba1c_derniere", 7.25, origine)
    assert presentation.origine_valeur is origine
    assert presentation.valeur_clinique is None
    assert "7" not in presentation.texte


@pytest.mark.parametrize("nom", ["prescription_quantite", "cible_simulee", "manquant_inconnue"])
def test_inconnue_sans_libelle_ni_unite_inventes(nom):
    with pytest.raises(FeatureInconnue):
        decrire_feature(nom)
    with pytest.raises(FeatureInconnue):
        presenter_valeur(nom, 10)
    bilan = verifier_couverture(["age", nom, "sexe_homme"])
    assert bilan.couvertes == ("age", "sexe_homme")
    assert bilan.sans_unite == ("sexe_homme",)
    assert bilan.inconnues == (nom,)


@pytest.mark.parametrize(
    ("nom", "valeur", "origine"),
    [
        ("atcd_hypertension", 2, None),
        ("hba1c_derniere", float("inf"), None),
        ("hba1c_derniere", "8.4", None),
        ("hba1c_derniere", None, OrigineValeur.DISPONIBLE),
        ("hba1c_derniere", 8.4, "imputee"),
        ("antidiabetiques_pdc", 1.5, None),
    ],
)
def test_valeurs_ou_origines_incoherentes_refusees(nom, valeur, origine):
    with pytest.raises(ValueError):
        presenter_valeur(nom, valeur, origine)


@pytest.mark.parametrize("origine", [OrigineValeur.DISPONIBLE, OrigineValeur.IMPUTEE])
def test_presentation_reutilisable_dans_le_contrat_m4(origine):
    nom = "hba1c_derniere"
    info = decrire_feature(nom)
    valeur = presenter_valeur(nom, 8.4, origine)
    facteur = FacteurExplicatif(
        nom, info.libelle, valeur.valeur_clinique, valeur.unite_clinique, valeur.origine_valeur, -0.2,
    )
    resultat = Explication.disponible(ContexteExplication("model_v1"), 0.0, [facteur]).vers_dict()
    donnees = json.loads(json.dumps(resultat, allow_nan=False))
    assert donnees["usage"] == "demonstration"
    assert donnees["cible"] == "cible_simulee"
    assert donnees["facteurs"][0]["valeur_clinique"] == (
        8.4 if origine is OrigineValeur.DISPONIBLE else None
    )
    assert donnees["facteurs"][0]["origine_valeur"] == origine.value
    assert donnees["facteurs"][0]["sens"] == "diminue_le_score"
