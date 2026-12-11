"""
Connexion PostgreSQL via psycopg3 (psycopg).

DATABASE_URL est lue à chaque ouverture de connexion (voir app/config.py).
En tests unitaires (sans DB), cette variable peut être absente ;
les fonctions d'insertion ne seront pas appelées.
"""

from __future__ import annotations

from contextlib import contextmanager
from typing import Generator

import psycopg

from app.config import get_collecte_database_url, get_database_url


@contextmanager
def get_connection() -> Generator[psycopg.Connection, None, None]:
    """Connexion en écriture : les transactions sont gérées par l'appelant."""
    conn = psycopg.connect(get_database_url())
    try:
        yield conn
    finally:
        conn.close()


@contextmanager
def get_ingest_connection() -> Generator[psycopg.Connection, None, None]:
    """
    Connexion d'ingestion : ``autocommit=True`` (contrat exigé par ``traiter_bundle``).

    Le pipeline ouvre explicitement la transaction commune aux données et au
    journal de succès. L'autocommit permet d'ouvrir une transaction indépendante
    pour le journal d'échec après rollback. La connexion est fermée dans le
    ``finally``, y compris si une exception est levée.
    """
    conn = psycopg.connect(get_database_url(), autocommit=True)
    try:
        yield conn
    finally:
        conn.close()


@contextmanager
def get_collecte_connection() -> Generator[psycopg.Connection, None, None]:
    """Connexion en écriture avec le rôle collecte_hdh."""
    conn = psycopg.connect(get_collecte_database_url())
    try:
        yield conn
    finally:
        conn.close()


def get_read_connection() -> psycopg.Connection:
    """Connexion en lecture (autocommit), utilisable avec `with` (contrôle qualité)."""
    return psycopg.connect(get_database_url(), autocommit=True)
