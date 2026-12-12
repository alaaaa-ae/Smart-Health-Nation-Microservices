"""Accès PostgreSQL en lecture seule (rôle dédié ``complications_ro``).

Le service ne doit jamais écrire : la connexion utilise l'URL du rôle dédié
(``DATABASE_URL_READONLY``) et force une transaction en lecture seule. Même si le
rôle était mal configuré, PostgreSQL rejette alors toute écriture.

Les seules données lisibles sont les vues du schéma ``recherche_vues`` de
l'entrepôt OMOP (voir app/features/colonnes.py). Le script qui crée le rôle est
db/01_roles_readonly.sql.
"""

from __future__ import annotations

from collections.abc import Iterator
from contextlib import contextmanager

from app.config import get_database_url_readonly

# Vues réellement lues par le service (liste blanche, cf. colonnes.py).
VUES_AUTORISEES: tuple[str, ...] = (
    "v_person",
    "v_visit",
    "v_condition",
    "v_measurement",
    "v_drug",
    "v_procedure",
)


@contextmanager
def connexion_lecture() -> Iterator["psycopg.Connection"]:
    """Ouvre une connexion lecture seule vers l'entrepôt (rôle complications_ro)."""
    # Import paresseux : le service démarre sans accès base de données.
    import psycopg

    with psycopg.connect(get_database_url_readonly(), autocommit=False) as connection:
        # Première instruction de la transaction : interdit toute écriture.
        connection.execute("SET TRANSACTION READ ONLY")
        yield connection
