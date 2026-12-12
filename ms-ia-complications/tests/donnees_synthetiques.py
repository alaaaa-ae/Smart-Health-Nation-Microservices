"""
Données synthétiques au format attendu par le calcul des features (voir app/features/colonnes.py).

Elles reproduisent les particularités annoncées par l'équipe Entrepôt OMOP, pour que les tests les
couvrent avant l'arrivée des vraies données de M1 :
- un patient suivi dans deux régions : ses lignes « personne » et un diagnostic chronique sont recopiés ;
- un médicament prescrit (32838) puis délivré (32825) : deux lignes ;
- des valeurs manquantes (résultat non numérique, durée de traitement inconnue, quantité des prescriptions) ;
- des événements après la date de référence, qui ne doivent jamais servir aux features.
"""

from __future__ import annotations

import numpy as np
import pandas as pd

from app.features import catalogue as cat
from app.features import colonnes as col

DATE_REFERENCE = pd.Timestamp("2025-01-01")


def generer(n_patients: int = 50, graine: int = 0) -> dict[str, pd.DataFrame]:
    """Six tables (cohorte, personnes, mesures, diagnostics, medicaments, visites) reproductibles."""
    rng = np.random.default_rng(graine)
    ids = np.arange(1, n_patients + 1)
    hba1c = cat.code(cat.LOINC, "4548-4")
    creatinine = cat.code(cat.LOINC, "38483-4")
    diabete = cat.code(cat.SNOMED, "44054006")
    hypertension = cat.code(cat.SNOMED, "59621000")
    metformine = cat.code(cat.RXNORM, "860975")

    cohorte = pd.DataFrame({col.PERSON_ID: ids, col.DATE_REFERENCE: DATE_REFERENCE})

    personnes = pd.DataFrame({
        col.PERSON_ID: ids,
        col.SEXE: rng.choice([cat.HOMME, cat.FEMME], n_patients),
        col.TRANCHE_AGE: rng.choice(["40-44", "45-49", "50-54", "55-59", "60-64", "65-69"], n_patients),
    })
    # Patient 1 suivi dans une deuxième région : sa ligne personne est recopiée
    personnes = pd.concat([personnes, personnes.iloc[[0]]], ignore_index=True)

    mesures, diagnostics, medicaments, visites = [], [], [], []
    for pid in ids:
        n_visites = int(rng.integers(1, 6))
        jours = np.sort(rng.integers(1, 730, n_visites))
        for jour in jours:
            date = DATE_REFERENCE - pd.Timedelta(days=int(jour))
            visites.append({col.PERSON_ID: pid, col.VISITE_DATE: date})
            mesures.append(_mesure(pid, hba1c, date, round(float(rng.normal(7.5, 1.2)), 1), "%"))
            if rng.random() < 0.6:
                mesures.append(_mesure(pid, creatinine, date, round(float(rng.normal(1.0, 0.3)), 2), "mg/dL"))

        diagnostics.append({col.PERSON_ID: pid, col.DIAGNOSTIC_CODE: diabete,
                            col.DIAGNOSTIC_DATE: DATE_REFERENCE - pd.Timedelta(days=int(rng.integers(400, 2000)))})
        if rng.random() < 0.4:
            diagnostics.append({col.PERSON_ID: pid, col.DIAGNOSTIC_CODE: hypertension,
                                col.DIAGNOSTIC_DATE: DATE_REFERENCE - pd.Timedelta(days=300)})

        debut = DATE_REFERENCE - pd.Timedelta(days=180)
        medicaments.append(_medicament(pid, metformine, cat.PRESCRIT, debut, 90, None))
        if rng.random() < 0.7:  # délivré en pharmacie (observance)
            medicaments.append(_medicament(pid, metformine, cat.DELIVRE, debut + pd.Timedelta(days=2), 30, 60))

    # Résultat non numérique et événement postérieur à la date de référence (à ignorer)
    mesures.append(_mesure(2, hba1c, DATE_REFERENCE - pd.Timedelta(days=10), None, None))
    mesures.append(_mesure(3, hba1c, DATE_REFERENCE + pd.Timedelta(days=30), 12.0, "%"))
    # Diagnostic chronique de la deuxième région du patient 1 : recopié à l'identique
    diagnostics.append(dict(diagnostics[0]))

    return {
        "cohorte": cohorte,
        "personnes": personnes,
        "mesures": pd.DataFrame(mesures),
        "diagnostics": pd.DataFrame(diagnostics),
        "medicaments": pd.DataFrame(medicaments),
        "visites": pd.DataFrame(visites),
    }


def _mesure(pid, code, date, valeur, unite) -> dict:
    return {col.PERSON_ID: pid, col.MESURE_CODE: code, col.MESURE_DATE: date,
            col.MESURE_VALEUR: valeur, col.MESURE_UNITE: unite}


def _medicament(pid, code, type_, debut, duree, quantite) -> dict:
    return {col.PERSON_ID: pid, col.MEDICAMENT_CODE: code, col.MEDICAMENT_TYPE: type_,
            col.MEDICAMENT_DEBUT: debut, col.MEDICAMENT_FIN: debut + pd.Timedelta(days=duree),
            col.MEDICAMENT_DUREE: float(duree), col.MEDICAMENT_QUANTITE: quantite}
