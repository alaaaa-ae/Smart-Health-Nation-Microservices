"""
Configuration de ms-entrepot-omop (G3 — Health Data Hub).

Les valeurs viennent du .env de la racine du dépôt, injecté par le
docker-compose.yml racine (DATABASE_URL y est alimenté par DATA_HUB_DATABASE_URL).

Chaque valeur est lue au moment de l'appel, jamais à l'import :
les tests modifient l'environnement avec monkeypatch.setenv.
"""

from __future__ import annotations

import os
from pathlib import Path

# Racine du service (dossier ms-entrepot-omop/)
SERVICE_DIR = Path(__file__).resolve().parent.parent

# Schémas régionaux OMOP (liste blanche, cf. db/omop_schema.sql)
REGIONS: tuple[str, ...] = ("region_fes", "region_rabat", "region_tanger")

_INS_SYSTEM_DEFAUT = "urn:ma:ins"
_ETABLISSEMENTS_CSV_DEFAUT = SERVICE_DIR / "data" / "etablissements.csv"
_IDENTITY_ISSUER_DEFAUT = "http://localhost:8001"
_JWK_SET_URI_DEFAUT = "http://localhost:8001/oauth2/jwks"
_JWT_AUDIENCE_DEFAUT = "platform-api"
_ROLES_CLAIM_DEFAUT = "roles"
_INGEST_SCOPE_DEFAUT = "entrepot.ingest"
_OPPOSITION_SCOPE_DEFAUT = "entrepot.opposition"
# Rôle(s) autorisé(s) pour la supervision ; liste séparée par des virgules possible.
# Valeur réellement émise dans le claim "roles" par ms-identite-ins : SUPER_ADMIN.
_ROLE_SUPERVISION_DEFAUT = "SUPER_ADMIN"

# Kafka — consommateur d'ingestion (étape 6). Le topic d'entrée reçoit des
# Bundles FHIR R4 publiés par le DPI ; le topic DLQ ne conserve que des
# métadonnées techniques non sensibles (ni INS, ni pseudonyme, ni donnée médicale).
_KAFKA_BOOTSTRAP_SERVERS_DEFAUT = "kafka:9092"
_KAFKA_TOPIC_INGEST_DEFAUT = "g4.dossier.research-consented"
_KAFKA_TOPIC_DLQ_DEFAUT = "g4.dossier.research-consented.dlq"
_KAFKA_GROUP_ID_DEFAUT = "ms-entrepot-omop-ingest"
_KAFKA_MAX_MESSAGE_BYTES_DEFAUT = 1048576
_KAFKA_RETRY_MAX_DEFAUT = 3
_KAFKA_DLQ_FLUSH_S_DEFAUT = 10.0
_KAFKA_AUTO_OFFSET_RESET_DEFAUT = "earliest"


def get_eureka_enabled() -> bool:
    return os.environ.get("EUREKA_ENABLED", "false").strip().lower() == "true"


def get_eureka_url() -> str:
    return os.environ.get("EUREKA_CLIENT_SERVICE_URL_DEFAULTZONE", "").strip()


def get_eureka_instance_ip() -> str:
    return os.environ.get("EUREKA_INSTANCE_IP_ADDRESS", "").strip()


def get_database_url() -> str:
    url = os.environ.get("DATABASE_URL")
    if not url:
        raise RuntimeError("La variable d'environnement DATABASE_URL est absente ou vide.")
    return url


def get_pseudonym_key() -> str:
    cle = os.environ.get("PSEUDONYM_KEY")
    if not cle:
        raise ValueError("La variable d'environnement PSEUDONYM_KEY est absente ou vide.")
    return cle


def get_ins_system() -> str:
    """System FHIR qui porte l'INS dans Patient.identifier (contrat ms-identite-ins)."""
    return os.environ.get("INS_FHIR_SYSTEM") or _INS_SYSTEM_DEFAUT


def get_etablissements_csv() -> Path:
    """Référentiel établissement → région."""
    chemin = os.environ.get("ETABLISSEMENTS_CSV")
    return Path(chemin) if chemin else _ETABLISSEMENTS_CSV_DEFAUT


def get_identity_issuer() -> str:
    """Émetteur (iss) attendu dans les jetons JWT (ms-identite-ins)."""
    return os.environ.get("IDENTITY_ISSUER") or _IDENTITY_ISSUER_DEFAUT


def get_jwk_set_uri() -> str:
    """URL du JWKS de ms-identite-ins pour vérifier la signature RS256."""
    return os.environ.get("IDENTITY_JWK_SET_URI") or _JWK_SET_URI_DEFAUT


def get_jwt_audience() -> str:
    """Audience (aud) attendue dans les jetons JWT."""
    return os.environ.get("JWT_AUDIENCE") or _JWT_AUDIENCE_DEFAUT


def get_roles_claim() -> str:
    """Nom du claim portant la liste des rôles dans les jetons utilisateurs."""
    return os.environ.get("ROLES_CLAIM") or _ROLES_CLAIM_DEFAUT


def get_ingest_scope() -> str:
    """Scope requis pour appeler POST /ingest/fhir (client_credentials)."""
    return os.environ.get("INGEST_SCOPE") or _INGEST_SCOPE_DEFAUT


def get_opposition_scope() -> str:
    """Scope requis pour les opérations d'opposition."""
    return os.environ.get("OPPOSITION_SCOPE") or _OPPOSITION_SCOPE_DEFAUT


def get_role_supervision() -> list[str]:
    """Rôles acceptés pour les routes de supervision (/quality/reports, /stats).

    ROLE_SUPERVISION accepte une liste séparée par des virgules : n'importe
    lequel de ces rôles ouvre les routes de supervision.
    """
    brut = os.environ.get("ROLE_SUPERVISION") or _ROLE_SUPERVISION_DEFAUT
    return [item.strip() for item in brut.split(",") if item.strip()]


def get_sources_stats() -> dict[str, str]:
    """Parse SOURCES_STATS (nom=URL séparés par des virgules)."""
    brut = os.environ.get("SOURCES_STATS", "").strip()
    if not brut:
        return {}
    sources: dict[str, str] = {}
    for item in brut.split(","):
        item = item.strip()
        if not item:
            continue
        if "=" not in item:
            raise ValueError(f"Entrée SOURCES_STATS invalide (attendu nom=URL) : {item}")
        nom, url = item.split("=", 1)
        nom, url = nom.strip(), url.strip()
        if not nom or not url:
            raise ValueError(f"Entrée SOURCES_STATS invalide (nom ou URL vide) : {item}")
        sources[nom] = url
    return sources


def get_collecte_database_url() -> str:
    """URL PostgreSQL pour le rôle collecte_hdh."""
    url = os.environ.get("COLLECTE_DATABASE_URL")
    if not url:
        raise RuntimeError("La variable d'environnement COLLECTE_DATABASE_URL est absente ou vide.")
    return url


def get_hub_token_url() -> str:
    url = os.environ.get("HUB_TOKEN_URL")
    if not url:
        raise RuntimeError("La variable d'environnement HUB_TOKEN_URL est absente ou vide.")
    return url


def get_hub_client_id() -> str:
    cid = os.environ.get("HUB_CLIENT_ID")
    if not cid:
        raise RuntimeError("La variable d'environnement HUB_CLIENT_ID est absente ou vide.")
    return cid


def get_hub_client_secret() -> str:
    secret = os.environ.get("HUB_CLIENT_SECRET")
    if not secret:
        raise RuntimeError("La variable d'environnement HUB_CLIENT_SECRET est absente ou vide.")
    return secret


def get_stats_scope() -> str:
    return os.environ.get("STATS_SCOPE") or "stats.read"


def get_collecte_timeout_connexion_s() -> float:
    return float(os.environ.get("COLLECTE_TIMEOUT_CONNEXION_S") or 5)


def get_collecte_timeout_lecture_s() -> float:
    return float(os.environ.get("COLLECTE_TIMEOUT_LECTURE_S") or 10)


def get_collecte_taille_max_octets() -> int:
    return int(os.environ.get("COLLECTE_TAILLE_MAX_OCTETS") or 1048576)


def get_collecte_intervalle_min() -> int:
    return int(os.environ.get("COLLECTE_INTERVALLE_MIN") or 60)


def get_kafka_bootstrap_servers() -> str:
    """Liste d'amorçage du broker Kafka (host:port[,host:port])."""
    return os.environ.get("KAFKA_BOOTSTRAP_SERVERS") or _KAFKA_BOOTSTRAP_SERVERS_DEFAUT


def get_kafka_topic_ingest() -> str:
    """Topic d'entrée des Bundles FHIR R4 publiés par le DPI."""
    return os.environ.get("KAFKA_TOPIC_INGEST") or _KAFKA_TOPIC_INGEST_DEFAUT


def get_kafka_topic_dlq() -> str:
    """Topic DLQ (métadonnées techniques non sensibles uniquement)."""
    return os.environ.get("KAFKA_TOPIC_DLQ") or _KAFKA_TOPIC_DLQ_DEFAUT


def get_kafka_group_id() -> str:
    """Groupe de consommateurs Kafka (porte la persistance des offsets)."""
    return os.environ.get("KAFKA_GROUP_ID") or _KAFKA_GROUP_ID_DEFAUT


def get_kafka_max_message_bytes() -> int:
    """Taille maximale acceptée d'un message avant envoi en DLQ."""
    return int(os.environ.get("KAFKA_MAX_MESSAGE_BYTES") or _KAFKA_MAX_MESSAGE_BYTES_DEFAUT)


def get_kafka_retry_max() -> int:
    """Nombre maximal de tentatives pour une erreur temporaire."""
    return int(os.environ.get("KAFKA_RETRY_MAX") or _KAFKA_RETRY_MAX_DEFAUT)


def get_kafka_dlq_flush_s() -> float:
    """Délai maximal d'attente de confirmation d'écriture dans la DLQ (secondes)."""
    return float(os.environ.get("KAFKA_DLQ_FLUSH_S") or _KAFKA_DLQ_FLUSH_S_DEFAUT)


def get_kafka_auto_offset_reset() -> str:
    """Politique de positionnement initial (earliest | latest)."""
    return os.environ.get("KAFKA_AUTO_OFFSET_RESET") or _KAFKA_AUTO_OFFSET_RESET_DEFAUT
