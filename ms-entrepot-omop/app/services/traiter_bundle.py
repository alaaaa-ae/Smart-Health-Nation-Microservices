"""
Pipeline complet d'ingestion d'un Bundle DPI (étape 5B) + JOURNAL D'INGESTION.

``traiter_bundle`` enchaîne les briques déjà écrites (lecture tolérante, routage
par ressource, conversion en lignes OMOP, écriture idempotente) et tient le
journal ``admin.journal_ingestion`` / ``admin.anomalies``.

La route HTTP et le consommateur Kafka utilisent le même pipeline.
La connexion, ``concept_fn`` et l'horloge sont injectés.

Sécurité :
  - l'INS n'est ni journalisé ni présent dans un message : il ne sert QU'À
    ``pseudonymiser`` ;
  - ``erreur`` ne contient que des motifs fixes ou des noms de classe (jamais ``str(e)``) ;
  - ``id_ressource_fhir`` / ``etablissement_id`` ne sont écrits que s'ils ont la
    forme d'un identifiant (sinon ``'invalide'``) : aucun texte libre.

Atomicité : ``traiter_bundle`` exige une connexion en autocommit sans transaction
ouverte. Il valide les données, le journal de succès et ses anomalies ensemble.
Après rollback, le journal d'échec est tenté dans une transaction indépendante.

Mapping HTTP (étape 5C — la route branche ``traiter_bundle``) :
  - ``accepte`` / ``sans_region`` -> ``code_http`` 200 ;
  - ``rejete`` -> ``code_http`` 400 (illisible) ou 422 (inutilisable) ;
  - ``ErreurTraitement`` / ``ErreurJournal`` -> HTTP 500 ;
  - ``ValueError`` (source inconnue, connexion hors contrat) -> HTTP 500
    (erreur de programmation).
"""

from __future__ import annotations

import logging
import re
from dataclasses import dataclass
from datetime import datetime, timezone

import psycopg
from psycopg import sql
from psycopg.pq import TransactionStatus
from psycopg.types.json import Jsonb

from app.services import vocab
from app.services.conversion_dpi import STATUTS_ENCOUNTER_CHARGES, convertir
from app.services.ecriture_omop import ErreurEcriture, RemplacementIncomplet, ecrire_conversion
from app.services.lecture_bundle import BundleIllisible, BundleInutilisable, lire_bundle
from app.services.pseudonymisation import pseudonymiser
from app.services.routage_ressources import router_ressources

logger = logging.getLogger(__name__)

# Sources autorisées (contrainte CHECK réelle : source IN ('kafka','http')).
SOURCES = ("kafka", "http")

# Statuts du journal (la colonne n'a PAS de CHECK : « accepte », « sans_region »,
# « rejete » et « erreur » sont tous acceptés par le schéma réel).
STATUT_ACCEPTE = "accepte"
STATUT_SANS_REGION = "sans_region"
STATUT_REJETE = "rejete"
STATUT_ERREUR = "erreur"

# Pseudonyme de remplacement quand aucun patient n'a pu être identifié.
PSEUDONYME_INCONNU = "inconnu"

# Messages GÉNÉRIQUES (jamais de valeur de donnée patient).
_MESSAGE_ERREUR = "Échec de l'ingestion."
_MESSAGE_JOURNAL = "Échec de l'écriture du journal d'ingestion."

# Un identifiant FHIR/établissement exploitable (aucun espace, aucun texte libre).
_RE_IDENTIFIANT = re.compile(r"^[A-Za-z0-9._:/-]{1,100}$")


class ErreurTraitement(Exception):
    """Échec du traitement ou de sa transaction PostgreSQL."""


class ErreurJournal(Exception):
    """Échec du journal de succès dans la transaction d'ingestion."""


@dataclass
class ResultatTraitement:
    """
    Résultat d'un traitement de Bundle (jamais de donnée patient).

    ``inseres`` / ``supprimes`` : ``region -> table -> nb`` (vides si aucune
    écriture n'a eu lieu). ``ecartees`` : ressources jetées par type + nombre
    d'entrées invalides. ``repr()`` ne peut pas contenir l'INS (jamais conservé).
    """

    statut: str
    code_http: int
    journal_id: int | None
    pseudonyme: str
    regions: tuple[str, ...]
    inseres: dict[str, dict[str, int]]
    supprimes: dict[str, dict[str, int]]
    ecartees: dict
    nb_anomalies: int


def _horloge_utc() -> datetime:
    return datetime.now(timezone.utc)


def traiter_bundle(payload, conn, source, concept_fn=None, horloge=None) -> ResultatTraitement:
    """
    Traite un Bundle DPI : lecture -> routage -> conversion -> écriture -> journal.

    ``payload``    : Bundle FHIR (dict déjà désérialisé).
    ``conn``       : connexion psycopg3 en autocommit, sans transaction ouverte.
    ``source``     : ``"kafka"`` ou ``"http"`` (sinon ``ValueError`` AVANT écriture).
    ``concept_fn`` : ``(code, systeme) -> int`` injectable (défaut ``vocab.concept_id``).
    ``horloge``    : callable -> ``datetime`` (défaut : maintenant UTC).

    Lève ``ErreurTraitement`` si le traitement échoue et ``ErreurJournal`` si
    l'écriture du journal de succès échoue. Le succès est renvoyé après commit.
    """
    if source not in SOURCES:
        raise ValueError("Source inconnue : attendu 'kafka' ou 'http'.")
    if not conn.autocommit:
        raise ValueError("traiter_bundle exige une connexion autocommit=True.")
    if conn.info.transaction_status != TransactionStatus.IDLE:
        raise ValueError("traiter_bundle exige une connexion sans transaction ouverte.")
    if concept_fn is None:
        concept_fn = vocab.concept_id
    if horloge is None:
        horloge = _horloge_utc

    t0 = horloge()

    # 1. Lecture tolérante (aucune donnée écrite en cas de rejet).
    try:
        bundle_lu = lire_bundle(payload)
    except BundleIllisible as exc:
        return _rejeter(conn, source, t0, horloge, code_http=400, erreur=type(exc).__name__)
    except BundleInutilisable as exc:
        return _rejeter(conn, source, t0, horloge, code_http=422, erreur=type(exc).__name__)

    # 2. Pseudonyme : l'INS ne sert QU'À cela (même fonction que ``convertir``).
    pseudonyme = pseudonymiser(bundle_lu.ins)

    # 3. Routage puis conversion (fonctions pures). Un bug ici est journalisé
    #    comme une erreur (régions vides : aucune écriture n'a eu lieu).
    try:
        routage = router_ressources(bundle_lu)
        resultat = convertir(bundle_lu, routage, concept_fn=concept_fn)
    except Exception as exc:
        _journaliser_echec(conn, source, pseudonyme, (), t0, horloge, exc)
        raise ErreurTraitement(_MESSAGE_ERREUR) from exc

    ecartees = {"entrees_invalides": bundle_lu.entrees_invalides}
    ecartees.update(bundle_lu.ecartees)
    anomalies = resultat.anomalies

    # 4. Aucune région : ni écriture ni suppression (trou de référentiel).
    if routage.aucune_region or not resultat.regions:
        journal_id = _ecrire_journal(
            conn, source=source, pseudonyme=pseudonyme, regions=(),
            lignes_par_table={}, ressources_ecartees=ecartees, statut=STATUT_SANS_REGION,
            t0=t0, horloge=horloge, erreur=None, anomalies=anomalies,
        )
        return ResultatTraitement(
            STATUT_SANS_REGION, 200, journal_id, pseudonyme, (),
            {}, {}, ecartees, len(anomalies),
        )

    # 5. Commit commun aux lignes cliniques, au journal de succès et aux anomalies.
    try:
        with conn.transaction():
            ecriture = ecrire_conversion(
                conn, resultat, pseudonyme,
                remplacement_incomplet=_dossier_incomplet(bundle_lu, routage),
            )
            try:
                journal_id = _ecrire_journal(
                    conn, source=source, pseudonyme=pseudonyme, regions=resultat.regions,
                    lignes_par_table=ecriture.inseres, ressources_ecartees=ecartees,
                    statut=STATUT_ACCEPTE, t0=t0, horloge=horloge, erreur=None, anomalies=anomalies,
                )
            except Exception as exc_journal:
                raise ErreurJournal(_MESSAGE_JOURNAL) from exc_journal
    except RemplacementIncomplet:
        return _rejeter(
            conn, source, t0, horloge, code_http=422, erreur="remplacement_incomplet",
            pseudonyme=pseudonyme, ecartees=ecartees, anomalies=anomalies,
        )
    except (ErreurEcriture, ErreurJournal, psycopg.Error) as exc:
        _journaliser_echec(conn, source, pseudonyme, resultat.regions, t0, horloge, exc)
        if isinstance(exc, ErreurJournal):
            raise
        raise ErreurTraitement(_MESSAGE_ERREUR) from exc

    return ResultatTraitement(
        STATUT_ACCEPTE, 200, journal_id, pseudonyme, resultat.regions,
        ecriture.inseres, ecriture.supprimes, ecartees, len(anomalies),
    )


def _dossier_incomplet(bundle_lu, routage) -> bool:
    """Détecte une perte technique parmi les ressources attendues en OMOP."""
    if bundle_lu.entrees_invalides:
        return True

    # Une organisation isolée ne représente pas un événement clinique.
    # Si elle sert à une consultation, l'échec du routage concerne aussi cette visite.
    consultations_ecartees = {
        consultation["id"]
        for consultation in bundle_lu.ressources.get("Encounter", [])
        if consultation.get("id") and consultation.get("status") not in STATUTS_ENCOUNTER_CHARGES
    }
    for type_ressource in ("Encounter", "Condition", "Observation", "Procedure",
                           "MedicationRequest", "MedicationDispense"):
        for ressource in bundle_lu.ressources.get(type_ressource, []):
            identifiant = ressource.get("id")
            if routage.par_ressource.get((type_ressource, identifiant)):
                continue
            if type_ressource == "Encounter" and ressource.get("status") not in STATUTS_ENCOUNTER_CHARGES:
                continue
            # La délivrance est indépendante du filtre sur le statut de consultation.
            consultation = bundle_lu.id_reference(ressource.get("encounter_ref"))
            if type_ressource != "MedicationDispense" and consultation in consultations_ecartees:
                continue
            return True
    return False


# --- Rejet (aucune donnée écrite) ----------------------------------------------

def _rejeter(conn, source, t0, horloge, *, code_http, erreur,
             pseudonyme=PSEUDONYME_INCONNU, ecartees=None, anomalies=()) -> ResultatTraitement:
    """Journalise un rejet sans modification des données OMOP."""
    if ecartees is None:
        ecartees = {}
    journal_id = _ecrire_journal(
        conn, source=source, pseudonyme=pseudonyme, regions=(),
        lignes_par_table={}, ressources_ecartees=ecartees, statut=STATUT_REJETE,
        t0=t0, horloge=horloge, erreur=erreur, anomalies=anomalies,
    )
    return ResultatTraitement(
        STATUT_REJETE, code_http, journal_id, pseudonyme, (), {}, {}, ecartees, len(anomalies),
    )


# --- Journal et anomalies -----------------------------------------------------

def _journaliser_echec(conn, source, pseudonyme, regions, t0, horloge, exc) -> None:
    """Tente une trace après rollback et préserve la cause de l'échec initial."""
    try:
        _ecrire_journal(
            conn, source=source, pseudonyme=pseudonyme, regions=regions,
            lignes_par_table={}, ressources_ecartees={}, statut=STATUT_ERREUR,
            t0=t0, horloge=horloge, erreur=_nom_exception(exc), anomalies=(),
        )
    except Exception as exc_journal:
        logger.warning("Échec de la journalisation de l'erreur d'ingestion (%s).",
                       type(exc_journal).__name__)


def _ecrire_journal(conn, *, source, pseudonyme, regions, lignes_par_table,
                    ressources_ecartees, statut, t0, horloge, erreur,
                    anomalies) -> int:
    """
    Écrit 1 ligne de journal + 1 ligne d'anomalie par anomalie (même transaction).

    Le bloc ouvre un savepoint dans la transaction d'ingestion, ou une transaction
    autonome pour un rejet, une absence de région ou un journal d'échec.
    """
    duree_ms = int((horloge() - t0).total_seconds() * 1000)
    with conn.transaction():
        ligne = conn.execute(
            sql.SQL(
                "INSERT INTO admin.journal_ingestion "
                "(recu_le, source, pseudonyme, regions, lignes_par_table, "
                " ressources_ecartees, statut, duree_ms, erreur) "
                "VALUES (%s, %s, %s, %s, %s, %s, %s, %s, %s) RETURNING id"
            ),
            (
                t0, source, pseudonyme, list(regions),
                Jsonb(lignes_par_table), Jsonb(ressources_ecartees),
                statut, duree_ms, erreur,
            ),
        ).fetchone()
        journal_id = ligne[0]
        for anomalie in anomalies:
            conn.execute(
                sql.SQL(
                    "INSERT INTO admin.anomalies "
                    "(journal_id, type_ressource, id_ressource_fhir, "
                    " etablissement_id, motif) VALUES (%s, %s, %s, %s, %s)"
                ),
                (
                    journal_id,
                    anomalie.type_ressource,
                    _valeur_identifiant(anomalie.id_fhir),
                    _valeur_identifiant(anomalie.etablissement_id),
                    anomalie.motif,
                ),
            )
    return journal_id


def _nom_exception(exc: BaseException) -> str:
    """Nom de la classe d'exception (sous-jacente si l'erreur est enveloppée)."""
    cause = exc.__cause__
    if isinstance(cause, BaseException):
        return type(cause).__name__
    return type(exc).__name__


def _valeur_identifiant(valeur) -> str:
    """Identifiant journalisable, sinon ``'invalide'`` (aucun texte libre)."""
    if isinstance(valeur, str) and _RE_IDENTIFIANT.match(valeur):
        return valeur
    return "invalide"
