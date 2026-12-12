"""Campagne fictive M4 et mesure locale facultative sur V1, sans entraînement."""

from dataclasses import dataclass, replace
from datetime import date
import json
from math import fsum, isclose
import os
from statistics import mean, median
from time import perf_counter_ns, process_time_ns

import pytest

from tests.test_tree_shap_integration import (
    _cas_fictifs, artefacts, expit, np, pd, xgb,
)
from app.explicabilite import ContexteExplication, DemandeExplication, Explication
from app.features.catalogue import ANALYSES
from app.features.cible_simulee import FACTEURS, score_lineaire
from app.features.medicaments import JOURS_ACTIF, JOURS_AN
from app.libelles_features import decrire_feature, presenter_valeur
from app.tree_shap import (
    TOL_MARGE_ABS, TOL_MARGE_REL, TOL_PROBABILITE_ABS, TOL_RECOMPOSITION, expliquer_prediction,
)


AGREGATS = ("derniere", "moyenne", "min", "max")
MESURES = (*AGREGATS, "pente_an", "jours_depuis")
CIBLES_PAIRES = {
    "P-HBA1C": "hba1c_derniere", "P-DFG": "dfg_derniere",
    "P-ALBUMINE": "microalbuminurie_derniere", "P-ANCIENNETE": "diabete_anciennete_ans",
    "P-HTA": "atcd_hypertension", "P-AGE": "age",
}


def _decaler_jours(ligne, analyse, derniere):
    """Translate toutes les moyennes journalières en gardant les dates et la pente."""
    ecart = derniere - ligne[f"{analyse}_derniere"]
    for suffixe in AGREGATS:
        ligne[f"{analyse}_{suffixe}"] += ecart
    ligne[f"{analyse}_derniere"] = derniere


def _hypertension(ligne, presente):
    ligne["nb_comorbidites"] += presente - ligne["atcd_hypertension"]
    ligne["atcd_hypertension"] = presente


def _profil_medicaments(a):
    # Même classe de traitement, quatre jours de prescription et aucune délivrance documentée.
    dates = (15, 380, 450, 610)
    return {
        **a, "med_metformine_nb": len(dates),
        "med_metformine_actif": int(min(dates) <= JOURS_ACTIF),
        "antidiabetiques_jours_depuis": min(dates),
        "antidiabetiques_renouvellements_an": sum(j <= JOURS_AN for j in dates),
        "antidiabetiques_ecart_max_jours": int(max(np.diff([0, *dates]))),
        "antidiabetiques_pdc": np.nan,
    }


def _profils():
    profils = _cas_fictifs()
    a = profils["A"]
    impute = profils["B"].copy()
    for nom in ("glycemie", "creatinine", "uree", "potassium", "hdl", "triglycerides", "hemoglobine"):
        for suffixe in MESURES:
            impute[f"{nom}_{suffixe}"] = np.nan
        impute[f"{nom}_nb"] = 0
    profils["IMPUTE-66"] = impute

    for identifiant, analyse, derniere in (
        ("P-HBA1C", "hba1c", 8.8), ("P-DFG", "dfg", 64.0),
        ("P-ALBUMINE", "microalbuminurie", 46.0),
    ):
        ligne = a.copy()
        _decaler_jours(ligne, analyse, derniere)
        profils[identifiant] = ligne
    profils["P-ANCIENNETE"] = {**a, "diabete_anciennete_ans": 16}
    profils["P-HTA"] = a.copy()
    _hypertension(profils["P-HTA"], 0)
    profils["P-AGE"] = {**a, "age": 69}
    profils["MED"] = _profil_medicaments(a)

    # Grille déterministe autour de A, sans ajustement sur les scores retournés.
    # Les permutations de niveaux font varier les facteurs ensemble.
    for i in range(29):
        ligne = {**a, "age": 39 + (7 * i % 35), "diabete_anciennete_ans": 2 + (5 * i % 21)}
        _decaler_jours(ligne, "hba1c", (5.8, 6.2, 6.6, 7.2, 8.4)[i % 5])
        _decaler_jours(ligne, "dfg", (72., 91., 105., 119., 131.)[(i // 5 + 2 * i) % 5])
        _decaler_jours(ligne, "microalbuminurie", (5., 8., 12., 24., 42.)[(i // 5 + 3 * i) % 5])
        _hypertension(ligne, (i // 3) % 2)
        profils[f"G-{i + 1:02}"] = ligne
    return profils


@dataclass(frozen=True)
class Evaluation:
    demande: DemandeExplication
    preparee: pd.DataFrame
    score: float
    classe: int
    marge: float
    complete: Explication
    top: Explication


def _options(artefacts):
    return {"iteration_range": artefacts.plage, "validate_features": True}


def _score(artefacts, preparee):
    colonne, = np.flatnonzero(artefacts.modele.classes_ == 1)
    return float(artefacts.modele.predict_proba(preparee, **_options(artefacts))[0, colonne])


def _evaluer(artefacts, nom, ligne):
    entrees = artefacts.meta["colonnes_entree"]
    assert set(ligne) == set(entrees)
    for analyse in ANALYSES:
        pref = analyse.nom
        if ligne[f"{pref}_nb"] == 0:
            assert all(np.isnan(ligne[f"{pref}_{suffixe}"]) for suffixe in MESURES)
            continue
        minimum, maximum = ligne[f"{pref}_min"], ligne[f"{pref}_max"]
        assert analyse.minimum <= minimum <= maximum <= analyse.maximum
        assert all(minimum <= ligne[f"{pref}_{suffixe}"] <= maximum for suffixe in ("derniere", "moyenne"))
    brute = pd.DataFrame([ligne], columns=entrees, dtype="float64")
    preparee = artefacts.preparateur.transform(brute)
    assert tuple(preparee.columns) == artefacts.features and np.isfinite(preparee.to_numpy()).all()
    score = _score(artefacts, preparee)
    matrice = xgb.DMatrix(preparee, missing=artefacts.modele.missing, nthread=1)
    marge = float(artefacts.booster.predict(matrice, output_margin=True, **_options(artefacts))[0])
    demande = DemandeExplication(
        modele=artefacts.modele, metadonnees_modele=artefacts.meta,
        contexte=ContexteExplication(artefacts.meta["version"], cible=artefacts.meta["cible"],
                                     date_reference=date(2021, 1, 1)),
        ligne_brute=brute.iloc[0].to_dict(), ligne_preparee=preparee.iloc[0].to_dict(),
        features=artefacts.features,
    )
    complete = expliquer_prediction(replace(demande, max_facteurs=len(artefacts.features)), probabilite_predite=score)
    top = expliquer_prediction(demande, probabilite_predite=score)
    assert complete.statut == top.statut == "disponible", (nom, complete.motif_indisponibilite)
    return Evaluation(demande, preparee, score, int(score >= artefacts.meta["seuil"]), marge, complete, top)


@pytest.fixture(scope="module")
def campagne(artefacts):
    return {nom: _evaluer(artefacts, nom, ligne) for nom, ligne in _profils().items()}


def _reconstruire(explication):
    return fsum((explication.marge_reference, explication.contribution_restante,
                 *(f.contribution for f in explication.facteurs)))


def _contributions(evaluation):
    return {f.feature: f.contribution for f in evaluation.complete.facteurs}


def _ecrire(nom, donnees):
    print(f"4C_{nom}", json.dumps(donnees, ensure_ascii=True, allow_nan=False, separators=(",", ":")))


def test_fidelite_et_presentation_sur_les_profils(artefacts, campagne):
    assert len(campagne) == 40
    ecarts = []
    impute = set()
    for nom, evaluation in campagne.items():
        complete, top = evaluation.complete, evaluation.top
        contributions = _contributions(evaluation)
        assert len(complete.facteurs) == 148 and len(top.facteurs) == 5
        assert [f.feature for f in complete.facteurs] == sorted(
            artefacts.features, key=lambda feature: (-abs(contributions[feature]), feature),
        )
        assert top.facteurs == complete.facteurs[:5]
        reconstruite = _reconstruire(complete)
        recomposee = _reconstruire(top)
        assert isclose(reconstruite, evaluation.marge, rel_tol=TOL_MARGE_REL, abs_tol=TOL_MARGE_ABS), nom
        assert isclose(float(expit(reconstruite)), evaluation.score, abs_tol=TOL_PROBABILITE_ABS, rel_tol=0), nom
        assert isclose(recomposee, reconstruite, abs_tol=TOL_RECOMPOSITION, rel_tol=TOL_RECOMPOSITION), nom
        donnees = json.loads(json.dumps(top.vers_dict(), allow_nan=False))
        assert (donnees["classe_expliquee"], donnees["usage"], donnees["echelle_contribution"]) == (
            1, "demonstration", "log_odds",
        )
        for fac in complete.facteurs:
            assert fac.libelle == decrire_feature(fac.feature).libelle
            assert fac.unite_clinique == decrire_feature(fac.feature).unite
            brute = evaluation.demande.ligne_brute[fac.feature]
            if np.isnan(brute):
                impute.add(fac.feature)
                assert fac.origine_valeur == "imputee" and fac.valeur_clinique is None
                assert evaluation.demande.ligne_preparee[fac.feature] == artefacts.preparateur.medianes_[fac.feature]
            else:
                assert fac.origine_valeur == "disponible" and fac.valeur_clinique == brute
        ecarts.append((abs(evaluation.marge - reconstruite),
                       abs(evaluation.score - float(expit(reconstruite))), abs(recomposee - reconstruite)))

    assert len(impute) == 66
    stress = campagne["IMPUTE-66"]
    assert sum(f.origine_valeur == "imputee" for f in stress.complete.facteurs) == 66
    assert len({_reconstruire(e.complete) for e in campagne.values()}) > 1
    assert _contributions(campagne["A"]) != _contributions(campagne["C"])
    _ecrire("FIDELITE", dict(profils=len(campagne), ecarts_max=tuple(map(max, zip(*ecarts))), imputations=len(impute)))


def test_seuil_et_exemples_medicaux(artefacts, campagne):
    seuil = artefacts.meta["seuil"]
    negatifs = [nom for nom, e in campagne.items() if e.classe == 0]
    positifs = [nom for nom, e in campagne.items() if e.classe == 1]
    assert positifs and negatifs
    for nom in negatifs:
        assert campagne[nom].score < seuil and campagne[nom].top.contexte.classe_expliquee == 1
    proche = min(campagne, key=lambda nom: (abs(campagne[nom].score - seuil), nom))
    _ecrire("SEUIL", dict(seuil=seuil, negatifs=len(negatifs), positifs=len(positifs), proche=proche,
                         score=campagne[proche].score, distance=abs(campagne[proche].score - seuil)))
    negatif = min(negatifs, key=lambda nom: (campagne[nom].score, nom))
    exemples = [("positif", "A"), ("impute", "B"), ("negatif", negatif)]
    assert any(f.valeur_clinique is None for f in campagne["B"].top.facteurs)
    for role, nom in exemples:
        evaluation = campagne[nom]
        facteurs = []
        for fac in evaluation.top.facteurs:
            texte = presenter_valeur(fac.feature, fac.valeur_clinique, fac.origine_valeur).texte
            facteurs.append([fac.feature, fac.libelle, fac.valeur_clinique, fac.unite_clinique,
                             fac.origine_valeur.value, fac.contribution, fac.sens, texte])
        _ecrire("EXEMPLE", dict(role=role, nom=nom, score=evaluation.score, classe=evaluation.classe,
                               seuil=seuil, classe_expliquee=evaluation.top.contexte.classe_expliquee,
                               facteurs=facteurs))
    for feature in ("atcd_hypertension", "med_metformine_actif", "antidiabetiques_renouvellements_an"):
        infos = []
        for nom in ("A", "P-HTA", "MED"):
            fac = next(f for f in campagne[nom].complete.facteurs if f.feature == feature)
            texte = presenter_valeur(feature, fac.valeur_clinique, fac.origine_valeur).texte
            infos.append((nom, fac.libelle, texte))
        _ecrire("PRESENTATION", (feature, infos))
    _ecrire("CAS_COMPLEMENTAIRES", {
        nom: {"score": campagne[nom].score, "classe": campagne[nom].classe}
        for nom in ("C", "MED", "IMPUTE-66")
    })


def test_descriptions_des_contributions_et_paires(campagne):
    valeurs = {nom: _contributions(e) for nom, e in campagne.items()}
    tops = {nom: {f.feature for f in e.top.facteurs} for nom, e in campagne.items()}
    base = campagne["A"]
    facteurs_m2 = {f.colonne: f for f in FACTEURS}
    assert set(CIBLES_PAIRES.values()) == set(facteurs_m2)
    for nom, cible in CIBLES_PAIRES.items():
        autre = campagne[nom]
        modifications = [
            feature for feature in base.demande.features
            if base.demande.ligne_brute[feature] != autre.demande.ligne_brute[feature]
        ]
        assert cible in modifications
        autres = sorted(
            ((f, valeurs[nom][f] - valeurs["A"][f]) for f in valeurs["A"] if f not in modifications),
            key=lambda item: (-abs(item[1]), item[0]),
        )
        brute = pd.DataFrame([base.demande.ligne_brute, autre.demande.ligne_brute])
        formule = score_lineaire(brute)
        _ecrire("PAIRE", {
            "nom": nom, "feature": cible, "coef": facteurs_m2[cible].poids,
            "delta_formule": float(formule.iloc[1] - formule.iloc[0]),
            "avant": base.score, "apres": autre.score, "delta": autre.score - base.score,
            "modifications": [
                (f, base.demande.ligne_brute[f], autre.demande.ligne_brute[f],
                 valeurs["A"][f], valeurs[nom][f], f in tops["A"], f in tops[nom]) for f in modifications
            ],
            "variations_autres": [item for item in autres[:3] if item[1] != 0],
            "nb_autres_modifiees": sum(ecart != 0 for _, ecart in autres),
            "delta_signe_autres": fsum(ecart for _, ecart in autres),
        })

    distribution = []
    for nom in base.demande.features:
        valeurs_feature = [c[nom] for c in valeurs.values()]
        distribution.append((nom, sum(nom in top for top in tops.values()), mean(map(abs, valeurs_feature)),
                             sum(v > 0 for v in valeurs_feature), sum(v < 0 for v in valeurs_feature)))
    assert sum(item[1] for item in distribution) == len(campagne) * 5
    _ecrire("DISTRIBUTION", sorted(distribution, key=lambda item: (-item[1], -item[2], item[0])))


def test_stabilite_et_absence_de_mutation(artefacts, campagne):
    a, c = campagne["A"], campagne["C"]
    b = campagne["B"]
    sauvegarde_prete = a.preparee.copy(deep=True)
    brute = dict(a.demande.ligne_brute)
    preparee = dict(a.demande.ligne_preparee)
    brute_b = pd.Series(dict(b.demande.ligne_brute))
    preparee_b = pd.Series(dict(b.demande.ligne_preparee))
    booster = bytes(artefacts.booster.save_raw(raw_format="ubj"))
    configuration = artefacts.booster.save_config()
    parametres = artefacts.modele.get_params()
    ecart_score = ecart_contribution = ecart_biais = ecart_reste = 0.0
    for _ in range(5):
        score = _score(artefacts, a.preparee)
        assert isclose(score, a.score, abs_tol=TOL_PROBABILITE_ABS, rel_tol=0)
        ecart_score = max(ecart_score, abs(score - a.score))
        for attendue, demande in (
            (a.top, a.demande), (a.complete, replace(a.demande, max_facteurs=len(artefacts.features))),
        ):
            resultat = expliquer_prediction(demande, probabilite_predite=score)
            assert resultat.statut == "disponible"
            assert isclose(resultat.marge_reference, attendue.marge_reference,
                           abs_tol=TOL_MARGE_ABS, rel_tol=TOL_MARGE_REL)
            assert isclose(resultat.contribution_restante, attendue.contribution_restante,
                           abs_tol=TOL_RECOMPOSITION, rel_tol=TOL_RECOMPOSITION)
            ecart_biais = max(ecart_biais, abs(resultat.marge_reference - attendue.marge_reference))
            ecart_reste = max(ecart_reste, abs(resultat.contribution_restante - attendue.contribution_restante))
            for observe, attendu in zip(resultat.facteurs, attendue.facteurs, strict=True):
                assert replace(observe, contribution=attendu.contribution) == attendu
                assert observe.sens == attendu.sens
                assert isclose(observe.contribution, attendu.contribution,
                               abs_tol=TOL_RECOMPOSITION, rel_tol=TOL_RECOMPOSITION)
                ecart_contribution = max(ecart_contribution, abs(observe.contribution - attendu.contribution))
        assert expliquer_prediction(c.demande, probabilite_predite=c.score) == c.top
        assert expliquer_prediction(b.demande, probabilite_predite=b.score) == b.top
    assert expliquer_prediction(a.demande, probabilite_predite=a.score) == a.top
    assert a.demande.ligne_brute == brute and a.demande.ligne_preparee == preparee
    pd.testing.assert_frame_equal(a.preparee, sauvegarde_prete, check_exact=True)
    pd.testing.assert_series_equal(pd.Series(dict(b.demande.ligne_brute)), brute_b, check_exact=True)
    pd.testing.assert_series_equal(pd.Series(dict(b.demande.ligne_preparee)), preparee_b, check_exact=True)
    assert bytes(artefacts.booster.save_raw(raw_format="ubj")) == booster
    assert artefacts.booster.save_config() == configuration and artefacts.modele.get_params() == parametres
    _ecrire("STABILITE", dict(repetitions=5, intercales=("C", "B"), score=ecart_score,
                            contribution=ecart_contribution, biais=ecart_biais, reste=ecart_reste))


def _chronometrer(operation):
    for _ in range(5):
        operation()
    murs, cpu = [], []
    for _ in range(50):
        debut_cpu = process_time_ns()
        debut = perf_counter_ns()
        operation()
        murs.append((perf_counter_ns() - debut) / 1e6)
        cpu.append((process_time_ns() - debut_cpu) / 1e6)
    return dict(appels=len(murs), min=min(murs), moyenne=mean(murs), mediane=median(murs),
                p95=float(np.percentile(murs, 95)), max=max(murs), cpu_moyen=mean(cpu), cpu_total=fsum(cpu))


@pytest.mark.skipif(os.getenv("M4_MESURER_4C") != "1", reason="Mesure CPU à activer avec M4_MESURER_4C=1")
def test_releve_de_latence_sans_sla(artefacts, campagne):
    a = campagne["A"]
    matrice = xgb.DMatrix(a.preparee, missing=artefacts.modele.missing, nthread=1)
    mesures = {
        "prediction": _chronometrer(lambda: _score(artefacts, a.preparee)),
        "tree_shap_natif": _chronometrer(lambda: artefacts.booster.predict(
            matrice, pred_contribs=True, approx_contribs=False, **_options(artefacts))),
        "explication": _chronometrer(lambda: expliquer_prediction(a.demande, probabilite_predite=a.score)),
        "prediction_et_explication": _chronometrer(lambda: expliquer_prediction(
            a.demande, probabilite_predite=_score(artefacts, a.preparee))),
    }
    _ecrire("LATENCE", mesures)
