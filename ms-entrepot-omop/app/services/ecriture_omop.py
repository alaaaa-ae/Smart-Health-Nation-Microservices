"""
Écriture IDEMPOTENTE du résultat de conversion (``ResultatConversion``) dans les
schémas OMOP régionaux (étape 5A).

La connexion est fournie par l'appelant. Le pipeline d'ingestion utilise cette
fonction pour écrire les lignes cliniques avant de journaliser le résultat.

Le DPI republie le dossier COMPLET à chaque changement : un message REMPLACE donc
le dossier du patient (suppression puis insertion) ; il ne s'ajoute jamais.

Sécurité :
  - les noms de schéma proviennent UNIQUEMENT de ``app.config.REGIONS`` (liste
    blanche) et sont toujours passés via ``psycopg.sql.Identifier`` ;
  - les noms de colonnes proviennent d'une liste FIXE définie ici (issue de
    ``db/omop_schema.sql``) : une clé inconnue dans une ligne est une erreur, il
    n'y a jamais d'insertion « au hasard » ;
  - le pseudonyme est le seul identifiant patient conservé ; l'INS n'apparaît
    jamais (il n'est même pas un paramètre) ;
  - aucun message d'erreur ni journal ne contient de valeur de donnée patient.

Atomicité : ``conn.transaction()`` couvre les écritures de toutes les régions.
Il ouvre un savepoint si l'appelant a déjà démarré une transaction. Dans ce
cas, seul l'appelant valide les écritures, et le verrou patient reste détenu
jusqu'à la fin de sa transaction.
"""

from __future__ import annotations

from dataclasses import dataclass

import psycopg
from psycopg import sql

from app.config import REGIONS


class ErreurEcriture(Exception):
    """Échec d'écriture : la transaction est annulée, le message ne contient aucune donnée."""


class RemplacementIncomplet(ErreurEcriture):
    """Un instantané incomplet ne peut pas remplacer un dossier existant."""


@dataclass
class ResultatEcriture:
    """
    Compteurs seulement (jamais de donnée patient).

    ``supprimes`` : ``region -> table -> nb`` de lignes supprimées (toutes les
    régions de ``REGIONS`` sont présentes, même à 0).
    ``inseres``   : ``region -> table -> nb`` de lignes écrites (seulement les
    régions du résultat).
    """

    supprimes: dict[str, dict[str, int]]
    inseres: dict[str, dict[str, int]]


# --- Listes FIXES (db/omop_schema.sql) -----------------------------------------
# Colonnes écrites, par table. Les colonnes NOT NULL dotées d'une valeur par
# défaut au schéma (place_of_service_concept_id, *_type_concept_id, …) ne sont
# pas listées : elles prennent leur valeur par défaut.
COLONNES: dict[str, tuple[str, ...]] = {
    "person": (
        "person_id", "person_source_value", "gender_concept_id",
        "year_of_birth", "tranche_age",
    ),
    "care_site": (
        "care_site_id", "care_site_source_value", "care_site_source_id",
    ),
    "visit_occurrence": (
        "visit_occurrence_id", "person_id", "visit_concept_id",
        "visit_start_datetime", "visit_end_datetime",
        "visit_source_value", "care_site_source_value",
    ),
    "condition_occurrence": (
        "condition_occurrence_id", "person_id", "visit_occurrence_id",
        "condition_concept_id", "condition_start_datetime",
        "condition_source_value",
    ),
    "measurement": (
        "measurement_id", "person_id", "visit_occurrence_id",
        "measurement_concept_id", "measurement_datetime", "value_as_number",
        "unit_source_value", "measurement_source_value", "value_source_value",
    ),
    "drug_exposure": (
        "drug_exposure_id", "person_id", "visit_occurrence_id",
        "drug_concept_id", "drug_exposure_start_datetime",
        "drug_exposure_end_datetime", "drug_type_concept_id",
        "drug_source_value", "quantity", "days_supply",
    ),
    "procedure_occurrence": (
        "procedure_occurrence_id", "person_id", "visit_occurrence_id",
        "procedure_concept_id", "procedure_datetime", "procedure_source_value",
    ),
}

# Ordre de suppression : les enfants de ``visit_occurrence`` AVANT
# ``visit_occurrence``, qui est supprimé AVANT ``person`` (contraintes de clé
# étrangère). ``care_site`` est PARTAGÉ entre patients : jamais supprimé.
ORDRE_SUPPRESSION: tuple[str, ...] = (
    "measurement", "drug_exposure", "procedure_occurrence",
    "condition_occurrence", "visit_occurrence", "person",
)

# Ordre d'insertion : les parents AVANT les enfants.
ORDRE_INSERTION: tuple[str, ...] = (
    "care_site", "person", "visit_occurrence", "condition_occurrence",
    "measurement", "drug_exposure", "procedure_occurrence",
)

# Colonnes jamais écrasées lors de l'upsert ``care_site`` (clé du conflit).
_CARE_SITE_CLE = "care_site_id"


def ecrire_conversion(conn, resultat, pseudonyme, *, remplacement_incomplet=False) -> ResultatEcriture:
    """
    Écrit (ou remplace) le dossier d'un patient dans les schémas régionaux.

    ``conn``       : connexion psycopg3 fournie par l'appelant (autocommit ou non).
    ``resultat``   : ``ResultatConversion`` (lignes par région et par table).
    ``pseudonyme`` : pseudonyme du patient (identifie le dossier à remplacer).
    ``remplacement_incomplet`` : autorise une première écriture seulement.

    Lève ``ErreurEcriture`` sans avoir rien laissé derrière (transaction annulée)
    en cas d'incohérence d'entrée ou d'échec en base.
    """
    if not isinstance(pseudonyme, str) or not pseudonyme:
        raise ErreurEcriture("Pseudonyme absent : écriture refusée.")

    regions = tuple(resultat.regions)
    _verifier_regions(regions)

    if not regions:
        # Aucune région résolue : trou de référentiel, pas une disparition du
        # patient. La base est laissée intacte (ni écriture ni suppression).
        return ResultatEcriture(supprimes=_compteurs_nuls(), inseres={})

    person_id = _verifier_entree(resultat, pseudonyme, regions)

    try:
        with conn.transaction():
            _verrouiller_patient(conn, person_id)
            if remplacement_incomplet and _dossier_existe(conn, pseudonyme):
                raise RemplacementIncomplet("Dossier existant conservé : instantané incomplet.")
            supprimes = _supprimer(conn, pseudonyme)
            inseres = _inserer(conn, resultat, regions)
    except ErreurEcriture:
        raise
    except psycopg.Error as exc:  # message générique : jamais de valeur de donnée
        raise ErreurEcriture(
            "Échec de l'écriture OMOP : transaction annulée, aucune donnée modifiée."
        ) from exc

    return ResultatEcriture(supprimes=supprimes, inseres=inseres)


# --- Garde-fous (avant toute opération en base) --------------------------------

def _verifier_regions(regions) -> None:
    """Refuse tout nom de schéma hors de la liste blanche ``REGIONS``."""
    for region in regions:
        if region not in REGIONS:
            raise ErreurEcriture("Région hors liste blanche : écriture refusée.")


def _verifier_entree(resultat, pseudonyme, regions):
    """
    Vérifie l'entrée et renvoie le ``person_id`` unique attendu.

    Contrôles (aucune donnée patient dans les messages) :
      - toutes les lignes ``person`` portent le pseudonyme fourni ;
      - un seul ``person_id`` distinct, et tous les enfants le référencent ;
      - les tables et colonnes appartiennent aux listes fixes.
    """
    sources: set = set()
    identifiants: set = set()
    for region in regions:
        tables = resultat.par_region.get(region, {})
        for table in tables:
            if table not in COLONNES:
                raise ErreurEcriture("Table inconnue dans le résultat : écriture refusée.")
        for ligne in tables.get("person", []):
            sources.add(ligne.get("person_source_value"))
            identifiants.add(ligne.get("person_id"))

    if sources != {pseudonyme}:
        raise ErreurEcriture(
            "Le pseudonyme des lignes « person » ne correspond pas : écriture refusée."
        )
    if len(identifiants) != 1 or None in identifiants:
        raise ErreurEcriture("Identifiant de personne incohérent : écriture refusée.")
    person_id = identifiants.pop()

    for region in regions:
        for table, lignes in resultat.par_region.get(region, {}).items():
            autorisees = set(COLONNES[table])
            for ligne in lignes:
                if set(ligne) - autorisees:
                    raise ErreurEcriture("Colonne inconnue dans une ligne : écriture refusée.")
                if table not in ("person", "care_site") and ligne.get("person_id") != person_id:
                    raise ErreurEcriture(
                        "Ligne rattachée à une autre personne : écriture refusée."
                    )
    return person_id


# --- Transaction ---------------------------------------------------------------

def _verrouiller_patient(conn, person_id) -> None:
    """
    Sérialise deux messages du MÊME patient.

    Le verrou est pris sur un entier dérivé du ``person_id`` (déjà un condensat
    déterministe de 63 bits) et libéré automatiquement à la fin de la
    transaction (``pg_advisory_xact_lock``).
    """
    conn.execute("SELECT pg_advisory_xact_lock(%s)", (person_id,))


def _compteurs_nuls() -> dict[str, dict[str, int]]:
    return {region: {table: 0 for table in ORDRE_SUPPRESSION} for region in REGIONS}


def _dossier_existe(conn, pseudonyme) -> bool:
    return any(
        conn.execute(
            sql.SQL("SELECT 1 FROM {}.person WHERE person_source_value = %s LIMIT 1")
            .format(sql.Identifier(region)),
            (pseudonyme,),
        ).fetchone() is not None
        for region in REGIONS
    )


def _supprimer(conn, pseudonyme) -> dict[str, dict[str, int]]:
    """Supprime le dossier du patient dans CHAQUE région de ``REGIONS``."""
    compteurs: dict[str, dict[str, int]] = {}
    for region in REGIONS:
        compteurs[region] = {table: 0 for table in ORDRE_SUPPRESSION}
        identifiants = [
            ligne[0]
            for ligne in conn.execute(
                sql.SQL("SELECT person_id FROM {}.person WHERE person_source_value = %s")
                .format(sql.Identifier(region)),
                (pseudonyme,),
            ).fetchall()
        ]
        if not identifiants:
            continue
        for table in ORDRE_SUPPRESSION:
            curseur = conn.execute(
                sql.SQL("DELETE FROM {}.{} WHERE person_id = ANY(%s)")
                .format(sql.Identifier(region), sql.Identifier(table)),
                (identifiants,),
            )
            compteurs[region][table] = max(curseur.rowcount, 0)
    return compteurs


def _inserer(conn, resultat, regions) -> dict[str, dict[str, int]]:
    """
    Insère table par table (parents avant enfants) ; ``care_site`` d'abord.

    À chaque table, les régions sont traitées par ordre alphabétique et, pour
    ``care_site``, les lignes sont triées par ``care_site_id`` : deux messages
    concurrents touchent les lignes partagées dans le même ordre (anti-deadlock).
    """
    compteurs = {region: {table: 0 for table in ORDRE_INSERTION} for region in regions}
    for table in ORDRE_INSERTION:
        for region in sorted(regions):
            lignes = list(resultat.par_region.get(region, {}).get(table, []))
            if table == "care_site":
                lignes.sort(key=lambda ligne: ligne.get(_CARE_SITE_CLE))
            _executer(conn, region, table, lignes)
            compteurs[region][table] = len(lignes)
    return compteurs


def _executer(conn, region, table, lignes) -> None:
    if not lignes:
        return
    colonnes = COLONNES[table]
    requete = _requete_insert(region, table, colonnes)
    valeurs = [tuple(ligne.get(colonne) for colonne in colonnes) for ligne in lignes]
    conn.cursor().executemany(requete, valeurs)


def _requete_insert(region, table, colonnes):
    identifiant = sql.Identifier
    liste = sql.SQL(", ").join(identifiant(colonne) for colonne in colonnes)
    places = sql.SQL(", ").join(sql.Placeholder() for _ in colonnes)
    requete = sql.SQL("INSERT INTO {}.{} ({}) VALUES ({})").format(
        identifiant(region), identifiant(table), liste, places,
    )
    if table == "care_site":
        # Upsert : une valeur EXCLUDED absente (NULL) n'écrase JAMAIS l'existante.
        mises_a_jour = sql.SQL(", ").join(
            sql.SQL("{c} = COALESCE(EXCLUDED.{c}, {t}.{c})").format(
                c=identifiant(colonne), t=identifiant(table),
            )
            for colonne in colonnes if colonne != _CARE_SITE_CLE
        )
        requete = requete + sql.SQL(" ON CONFLICT ({pk}) DO UPDATE SET {maj}").format(
            pk=identifiant(_CARE_SITE_CLE), maj=mises_a_jour,
        )
    return requete
