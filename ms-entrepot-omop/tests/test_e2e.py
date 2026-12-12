"""Tests de bout en bout (E2E) de ``ms-entrepot-omop``.

Couvre la chaîne complète alignée sur l'architecture actuelle du dépôt :
  1. Bundle Synthea marocanisé -> consommateur Kafka (``g4.dossier.research-consented``)
     -> pseudonymisation HMAC-SHA256 + routage régional + insertion OMOP -> PostgreSQL.
  2. Rejet d'un message invalide -> DLQ (``g4.dossier.research-consented.dlq``)
     sans fuite de données sensibles.
  3. Route HTTP ``POST /api/v1/entrepot/ingest/fhir`` (de test) et contrôle JWT RS256
     (``401`` / ``403`` / ``200``).
  4. Endpoints de supervision : ``GET /api/v1/entrepot/stats``,
     ``GET /api/v1/entrepot/quality/reports`` et ``GET /api/v1/entrepot/supervision/hub``.
  5. Isolation des rôles PostgreSQL en lecture seule :
     - ``ms_recherche_ro`` : lit ``recherche_vues.*`` uniquement, bloqué sur ``region_*``
       et ``admin`` / ``dwh`` / ``analytics`` ;
     - ``entrepot_readonly`` : lit ``region_*`` et ``vocab``, bloqué en écriture
       et sur ``admin`` / ``dwh`` / ``analytics``.

Isolation :
  Démarre un conteneur Docker ``postgres:16`` JETABLE (port aléatoire sur
  ``127.0.0.1``) et le supprime en fin de module. Si Docker est indisponible,
  le module est ignoré via ``pytest.skip``.
"""

from __future__ import annotations

import json
import pathlib
import shutil
import subprocess
import time
import uuid
from dataclasses import dataclass
from typing import Any

import httpx
import jwt
import psycopg
import pytest
from cryptography.hazmat.primitives.asymmetric import rsa
from fastapi import FastAPI
from fastapi.testclient import TestClient

from app import kafka_consumer
from app.routers.ingest import router as ingest_router
from app.routers.quality import router as quality_router
from app.routers.supervision_hub import router as supervision_hub_router
from app.security.jwt_auth import clear_jwks_cache

RACINE = pathlib.Path(__file__).resolve().parent.parent
SQL_SCHEMA = RACINE / "db" / "omop_schema.sql"
SH_SUPERVISION = RACINE / "db" / "01_supervision_dwh.sh"
SQL_ROLES = RACINE / "db" / "02_roles_readonly.sql"
SH_RECHERCHE_VUES = RACINE / "db" / "init" / "10_recherche_vues.sh"
SQL_ANALYTICS = RACINE / "db" / "migrations" / "004_analytics.sql"

SAMPLE_FES = RACINE / "data" / "samples" / "exemple_diabete_type2_fes.json"
SAMPLE_RABAT = RACINE / "data" / "samples" / "exemple_prediabete_rabat.json"

IMAGE = "postgres:16"
USER_ADMIN = "hdh"
MDP_ADMIN = "hdh-e2e-admin"
DB_NAME = "hdh"
MDP_COLLECTE = "collecte-e2e-" + uuid.uuid4().hex[:8]
MDP_READONLY = "ro-e2e-" + uuid.uuid4().hex[:8]
MDP_RECHERCHE_RO = "rech-e2e-" + uuid.uuid4().hex[:8]
PSEUDONYM_KEY = "e2e-test-hmac-secret-key"

ISSUER = "http://localhost:8001"
AUDIENCE = "platform-api"
JWKS_URI = "http://localhost:8001/oauth2/jwks"


# ---------------------------------------------------------------------------
# Outils Docker + PostgreSQL jetable
# ---------------------------------------------------------------------------

def _docker(*args: str, stdin: str | bytes | None = None, check: bool = True) -> subprocess.CompletedProcess:
    donnees = stdin.encode("utf-8") if isinstance(stdin, str) else stdin
    kwargs: dict[str, Any] = {"capture_output": True, "check": False}
    if donnees is not None:
        kwargs["input"] = donnees
    else:
        kwargs["stdin"] = subprocess.DEVNULL
    r = subprocess.run(["docker", *args], **kwargs)
    sortie = (r.stdout or b"").decode("utf-8", "replace")
    erreur = (r.stderr or b"").decode("utf-8", "replace")
    if check and r.returncode != 0:
        raise RuntimeError(
            f"Commande docker échouée ({r.returncode}) : {' '.join(args)}\n{erreur}"
        )
    return subprocess.CompletedProcess(r.args, r.returncode, sortie, erreur)


def _exec_conteneur(conteneur: str, args: list[str], *, stdin: str | None = None, env: dict[str, str] | None = None):
    cmd = ["exec", "-i"]
    for k, v in (env or {}).items():
        cmd += ["-e", f"{k}={v}"]
    cmd += [conteneur, *args]
    return _docker(*cmd, stdin=stdin)


def _attendre_postgres(conteneur: str, delai_s: float = 30.0) -> None:
    """Attend que PostgreSQL accepte de vraies connexions TCP (après l'init interne de l'image)."""
    fin = time.monotonic() + delai_s
    while time.monotonic() < fin:
        r = _docker(
            "exec", conteneur,
            "psql", "-h", "127.0.0.1", "-U", USER_ADMIN, "-d", DB_NAME, "-c", "SELECT 1",
            check=False,
        )
        if r.returncode == 0:
            return
        time.sleep(0.4)
    raise RuntimeError("PostgreSQL E2E n'a pas démarré dans le délai imparti.")


@pytest.fixture(scope="module")
def pg_e2e():
    """Démarre un conteneur PostgreSQL 16 jetable initialisé avec les scripts du dépôt."""
    if shutil.which("docker") is None:
        pytest.skip("Docker absent : tests E2E ignorés.")
    try:
        _docker("info")
    except RuntimeError as exc:
        pytest.skip(f"Daemon Docker indisponible : {exc}")

    nom = "hdh-e2e-test-" + uuid.uuid4().hex[:8]
    _docker(
        "run", "-d", "--name", nom,
        "-p", "127.0.0.1::5432",
        "-e", f"POSTGRES_USER={USER_ADMIN}",
        "-e", f"POSTGRES_PASSWORD={MDP_ADMIN}",
        "-e", f"POSTGRES_DB={DB_NAME}",
        IMAGE,
    )
    try:
        _attendre_postgres(nom)

        # Port hôte attribué dynamiquement
        port_out = _docker("port", nom, "5432/tcp").stdout.strip().splitlines()[0]
        host_port = port_out.rsplit(":", 1)[-1]

        # Rejouer la séquence exacte d'initialisation de docker-compose.yml
        _exec_conteneur(
            nom,
            ["psql", "-v", "ON_ERROR_STOP=1", "-U", USER_ADMIN, "-d", DB_NAME, "-f", "-"],
            stdin=SQL_SCHEMA.read_text(encoding="utf-8"),
        )
        _exec_conteneur(
            nom,
            ["sh"],
            stdin=SH_SUPERVISION.read_text(encoding="utf-8"),
            env={"POSTGRES_USER": USER_ADMIN, "POSTGRES_DB": DB_NAME, "COLLECTE_HDH_PASSWORD": MDP_COLLECTE},
        )
        _exec_conteneur(
            nom,
            ["psql", "-v", "ON_ERROR_STOP=1", "-U", USER_ADMIN, "-d", DB_NAME, "-f", "-"],
            stdin=SQL_ROLES.read_text(encoding="utf-8"),
            env={"PGOPTIONS": f"-c app.readonly_password={MDP_READONLY}"},
        )
        _exec_conteneur(
            nom,
            ["sh"],
            stdin=SH_RECHERCHE_VUES.read_text(encoding="utf-8"),
            env={"POSTGRES_USER": USER_ADMIN, "POSTGRES_DB": DB_NAME, "RECHERCHE_RO_PASSWORD": MDP_RECHERCHE_RO},
        )
        _exec_conteneur(
            nom,
            ["psql", "-v", "ON_ERROR_STOP=1", "-U", USER_ADMIN, "-d", DB_NAME, "-f", "-"],
            stdin=SQL_ANALYTICS.read_text(encoding="utf-8"),
        )

        yield {
            "host": "127.0.0.1",
            "port": host_port,
            "admin_url": f"postgresql://{USER_ADMIN}:{MDP_ADMIN}@127.0.0.1:{host_port}/{DB_NAME}",
            "recherche_ro_url": f"postgresql://ms_recherche_ro:{MDP_RECHERCHE_RO}@127.0.0.1:{host_port}/{DB_NAME}",
            "readonly_url": f"postgresql://entrepot_readonly:{MDP_READONLY}@127.0.0.1:{host_port}/{DB_NAME}",
        }
    finally:
        _docker("rm", "-f", nom, check=False)


# ---------------------------------------------------------------------------
# Doublures Kafka & JWT RS256
# ---------------------------------------------------------------------------

class _FauxMessageKafka:
    def __init__(self, *, value: bytes | None, key: bytes | None = None,
                 topic: str = "g4.dossier.research-consented", partition: int = 0, offset: int = 0) -> None:
        self._value = value
        self._key = key
        self._topic = topic
        self._partition = partition
        self._offset = offset

    def error(self):
        return None

    def value(self):
        return self._value

    def key(self):
        return self._key

    def topic(self):
        return self._topic

    def partition(self):
        return self._partition

    def offset(self):
        return self._offset

    def headers(self):
        return None

    def timestamp(self):
        return (1, int(time.time() * 1000))


@dataclass
class _FauxTopicPartition:
    """Équivalent minimal de ``confluent_kafka.TopicPartition`` (attributs, pas méthodes)."""
    topic: str
    partition: int
    offset: int
    error: Any = None


class _FauxConsumerKafka:
    """Doublure fidèle à ``confluent_kafka.Consumer.commit``.

    - Accepte ``message=``, ``offsets=``, un argument positionnel ou aucun argument.
    - En mode synchrone (``asynchronous=False``), renvoie une LISTE de TopicPartition
      (comme la vraie librairie), jamais ``None``.
    - Enregistre UN élément par appel dans ``self.commits``.
    """

    def __init__(self) -> None:
        self.commits: list[list[_FauxTopicPartition]] = []
        self.offsets_stockes: list[_FauxTopicPartition] = []

    @staticmethod
    def _depuis_message(message) -> list[_FauxTopicPartition]:
        # La vraie librairie valide l'offset SUIVANT (offset + 1)
        return [_FauxTopicPartition(message.topic(), message.partition(), message.offset() + 1)]

    @staticmethod
    def _depuis_offsets(offsets) -> list[_FauxTopicPartition]:
        return [
            _FauxTopicPartition(tp.topic, tp.partition, tp.offset, getattr(tp, "error", None))
            for tp in offsets
        ]

    def commit(self, *args, message=None, offsets=None, asynchronous: bool = True, **kwargs):
        if args:
            premier = args[0]
            if isinstance(premier, (list, tuple)):
                offsets = premier
            else:
                message = premier

        if offsets is not None:
            valides = self._depuis_offsets(offsets)
        elif message is not None:
            valides = self._depuis_message(message)
        else:
            valides = list(self.offsets_stockes)
            self.offsets_stockes = []

        self.commits.append(valides)
        return None if asynchronous else valides

    def store_offsets(self, message=None, offsets=None):
        if offsets is not None:
            self.offsets_stockes.extend(self._depuis_offsets(offsets))
        elif message is not None:
            self.offsets_stockes.extend(self._depuis_message(message))


class _FauxProducerKafka:
    def __init__(self) -> None:
        self.messages: list[dict[str, Any]] = []

    def produce(self, topic: str, *args, key=None, value: bytes | None = None,
                callback=None, on_delivery=None, **kwargs):
        if args and value is None:
            value = args[0]
        self.messages.append({"topic": topic, "key": key, "value": value})
        cb = callback or on_delivery
        if cb is not None:
            cb(None, _FauxMessageKafka(value=value, topic=topic))

    def poll(self, timeout: float = 0.0) -> int:
        return 0

    def flush(self, timeout: float = 10.0) -> int:
        return 0


def _creer_cles_et_token_factory():
    private_key = rsa.generate_private_key(public_exponent=65537, key_size=2048)
    public_jwk = json.loads(jwt.algorithms.RSAAlgorithm.to_jwk(private_key.public_key()))
    public_jwk["kid"] = "e2e-key-1"
    public_jwk["use"] = "sig"
    public_jwk["alg"] = "RS256"
    jwks = {"keys": [public_jwk]}

    def make_token(*, roles: list[str] | None = None, scope: str | None = None) -> str:
        now = int(time.time())
        payload: dict[str, Any] = {
            "sub": "e2e-client",
            "iss": ISSUER,
            "aud": AUDIENCE,
            "iat": now,
            "nbf": now - 10,
            "exp": now + 300,
        }
        if roles is not None:
            payload["roles"] = roles
        if scope is not None:
            payload["scope"] = scope
        return jwt.encode(payload, private_key, algorithm="RS256", headers={"kid": "e2e-key-1"})

    return jwks, make_token


@pytest.fixture()
def env_e2e(pg_e2e, monkeypatch):
    """Configure l'environnement de ms-entrepot-omop vers la base E2E et un JWKS local."""
    clear_jwks_cache()
    jwks, make_token = _creer_cles_et_token_factory()

    monkeypatch.setenv("DATABASE_URL", pg_e2e["admin_url"])
    monkeypatch.setenv("PSEUDONYM_KEY", PSEUDONYM_KEY)
    monkeypatch.setenv("INS_FHIR_SYSTEM", "urn:ma:ins")
    monkeypatch.setenv("IDENTITY_ISSUER", ISSUER)
    monkeypatch.setenv("IDENTITY_JWK_SET_URI", JWKS_URI)
    monkeypatch.setenv("JWT_AUDIENCE", AUDIENCE)
    monkeypatch.setenv("ROLES_CLAIM", "roles")
    monkeypatch.setenv("ROLE_SUPERVISION", "SUPER_ADMIN")
    monkeypatch.setenv("INGEST_SCOPE", "entrepot.ingest")
    monkeypatch.setenv("KAFKA_MAX_MESSAGE_BYTES", str(5 * 1024 * 1024))

    def faux_httpx_get(url: str, timeout: float = 5.0):
        assert url == JWKS_URI
        return httpx.Response(200, json=jwks, request=httpx.Request("GET", url))

    monkeypatch.setattr("app.security.jwt_auth.httpx.get", faux_httpx_get)

    app = FastAPI(title="ms-entrepot-omop-e2e")
    app.include_router(ingest_router, prefix="/api/v1/entrepot")
    app.include_router(quality_router, prefix="/api/v1/entrepot")
    app.include_router(supervision_hub_router, prefix="/api/v1/entrepot")

    yield {
        "client": TestClient(app),
        "make_token": make_token,
        "pg": pg_e2e,
    }
    clear_jwks_cache()


# ---------------------------------------------------------------------------
# Scénarios E2E
# ---------------------------------------------------------------------------

def test_e2e_kafka_synthea_omop_stats_hub_et_dlq(env_e2e):
    """Chaîne complète : Synthea -> Kafka -> OMOP -> /stats, /quality/reports, /supervision/hub + DLQ."""
    bundle_fes = json.loads(SAMPLE_FES.read_text(encoding="utf-8"))
    patient_res = next(e["resource"] for e in bundle_fes["entry"] if e["resource"]["resourceType"] == "Patient")
    ins_brut = next(i["value"] for i in patient_res["identifier"] if i.get("system") == "urn:ma:ins")
    nom_brut = patient_res["name"][0]["family"]

    consumer = _FauxConsumerKafka()
    producer = _FauxProducerKafka()

    # 1. Ingestion Kafka d'un Bundle Synthea marocanisé (Fès)
    msg_valide = _FauxMessageKafka(
        value=json.dumps(bundle_fes).encode("utf-8"),
        key=ins_brut.encode("utf-8"),
        offset=1,
    )
    assert kafka_consumer.consommer_message(consumer, producer, msg_valide) == kafka_consumer.RESULTAT_POURSUIVRE
    assert len(consumer.commits) == 1
    assert producer.messages == []

    # 2. Rejeu du même patient -> même person_id (pas de doublon dans region_fes.person)
    msg_rejeu = _FauxMessageKafka(value=json.dumps(bundle_fes).encode("utf-8"), offset=2)
    assert kafka_consumer.consommer_message(consumer, producer, msg_rejeu) == kafka_consumer.RESULTAT_POURSUIVRE
    assert len(consumer.commits) == 2

    with psycopg.connect(env_e2e["pg"]["admin_url"]) as conn:
        with conn.cursor() as cur:
            cur.execute("SELECT person_id, person_source_value FROM region_fes.person")
            persons = cur.fetchall()
            assert len(persons) == 1
            person_id, pseudo = persons[0]
            assert pseudo.startswith("P-")
            assert ins_brut not in pseudo
            assert nom_brut not in pseudo

            cur.execute("SELECT COUNT(*) FROM region_fes.visit_occurrence WHERE person_id = %s", (person_id,))
            assert cur.fetchone()[0] >= 1
            cur.execute("SELECT COUNT(*) FROM region_fes.condition_occurrence WHERE person_id = %s", (person_id,))
            assert cur.fetchone()[0] >= 1

            # Aucune fuite de l'INS ou du nom dans le journal d'ingestion
            cur.execute("SELECT source, statut, pseudonyme, erreur FROM admin.journal_ingestion ORDER BY id")
            journaux = cur.fetchall()
            assert len(journaux) >= 2
            for src, statut, j_pseudo, err in journaux:
                assert src == "kafka"
                assert statut == "accepte"
                assert ins_brut not in (j_pseudo or "")
                assert nom_brut not in (err or "")

    # 3. Message invalide -> routé vers la DLQ sans fuite d'INS ni contenu FHIR
    msg_invalide = _FauxMessageKafka(
        value=b"{json-invalide",
        key=ins_brut.encode("utf-8"),
        offset=3,
    )
    assert kafka_consumer.consommer_message(consumer, producer, msg_invalide) == kafka_consumer.RESULTAT_POURSUIVRE
    assert len(consumer.commits) == 3
    assert len(producer.messages) == 1
    dlq_item = producer.messages[0]
    assert dlq_item["topic"] == "g4.dossier.research-consented.dlq"
    assert dlq_item["key"] is None
    assert ins_brut.encode("utf-8") not in dlq_item["value"]

    # 4. Endpoints de supervision (/stats, /quality/reports, /supervision/hub)
    client: TestClient = env_e2e["client"]
    token_admin = env_e2e["make_token"](roles=["SUPER_ADMIN"])
    headers = {"Authorization": f"Bearer {token_admin}"}

    r_stats = client.get("/api/v1/entrepot/stats", headers=headers)
    assert r_stats.status_code == 200
    stats_json = r_stats.json()
    assert stats_json["region_fes"]["person"] == 1
    assert stats_json["region_fes"]["visit_occurrence"] >= 1

    r_qual = client.get("/api/v1/entrepot/quality/reports?recalculer=true", headers=headers)
    assert r_qual.status_code == 200
    assert isinstance(r_qual.json(), list)
    assert len(r_qual.json()) > 0

    r_hub = client.get("/api/v1/entrepot/supervision/hub", headers=headers)
    assert r_hub.status_code == 200
    hub_json = r_hub.json()
    assert hub_json["source"] == "hub"
    assert isinstance(hub_json["elements"], list)


def test_e2e_jwt_et_ingest_http(env_e2e):
    """Contrôle JWT (401/403) et route HTTP POST /ingest/fhir sur PostgreSQL réel."""
    client: TestClient = env_e2e["client"]
    bundle_rabat = json.loads(SAMPLE_RABAT.read_text(encoding="utf-8"))

    # Sans jeton -> 401
    assert client.get("/api/v1/entrepot/stats").status_code == 401
    assert client.post("/api/v1/entrepot/ingest/fhir", json=bundle_rabat).status_code == 401

    # Jeton sans rôle SUPER_ADMIN -> 403 sur /stats
    token_sans_role = env_e2e["make_token"](roles=["MEDECIN"])
    assert client.get("/api/v1/entrepot/stats", headers={"Authorization": f"Bearer {token_sans_role}"}).status_code == 403

    # Jeton sans scope entrepot.ingest -> 403 sur /ingest/fhir
    token_sans_scope = env_e2e["make_token"](scope="stats.read")
    assert client.post(
        "/api/v1/entrepot/ingest/fhir",
        json=bundle_rabat,
        headers={"Authorization": f"Bearer {token_sans_scope}"},
    ).status_code == 403

    # Jeton valide avec scope entrepot.ingest -> 200
    token_ingest = env_e2e["make_token"](scope="entrepot.ingest")
    resp = client.post(
        "/api/v1/entrepot/ingest/fhir",
        json=bundle_rabat,
        headers={"Authorization": f"Bearer {token_ingest}"},
    )
    assert resp.status_code == 200
    body = resp.json()
    assert body["statut"] == "accepte"
    assert body["regions"] == ["region_rabat"]
    assert body["inseres"]["region_rabat"]["person"] == 1


def test_e2e_isolation_roles_lecture_seule(env_e2e):
    """Vérifie ms_recherche_ro (vues uniquement) et entrepot_readonly (régions + vocab, sans écriture)."""
    # S'assurer qu'au moins un patient est présent (si ce test est lancé seul)
    token_ingest = env_e2e["make_token"](scope="entrepot.ingest")
    bundle_fes = json.loads(SAMPLE_FES.read_text(encoding="utf-8"))
    env_e2e["client"].post(
        "/api/v1/entrepot/ingest/fhir",
        json=bundle_fes,
        headers={"Authorization": f"Bearer {token_ingest}"},
    )

    # 1. ms_recherche_ro : voit recherche_vues, bloqué sur region_*, admin, dwh, analytics
    with psycopg.connect(env_e2e["pg"]["recherche_ro_url"]) as conn_rech:
        with conn_rech.cursor() as cur:
            cur.execute("SELECT region, person_id, gender_concept_id, tranche_age FROM recherche_vues.v_person")
            rows = cur.fetchall()
            assert len(rows) >= 1

            for table_interdite in (
                "region_fes.person",
                "admin.journal_ingestion",
                "dwh.fait_element",
                "analytics.v_patients_par_region",
            ):
                with pytest.raises(psycopg.errors.InsufficientPrivilege):
                    cur.execute(f"SELECT 1 FROM {table_interdite}")
                conn_rech.rollback()

    # 2. entrepot_readonly (ms-ia-complications) : lit region_* et vocab, bloqué en écriture et sur schémas protégés
    with psycopg.connect(env_e2e["pg"]["readonly_url"]) as conn_ro:
        with conn_ro.cursor() as cur:
            cur.execute("SELECT COUNT(*) FROM region_fes.person")
            assert cur.fetchone()[0] >= 1
            cur.execute("SELECT COUNT(*) FROM vocab.concept")
            assert cur.fetchone()[0] >= 0

            with pytest.raises((psycopg.errors.InsufficientPrivilege, psycopg.errors.ReadOnlySqlTransaction)):
                cur.execute(
                    "INSERT INTO region_fes.person (person_id, gender_concept_id, year_of_birth, person_source_value) "
                    "VALUES (999999, 8507, 1990, 'P-INTRUS')"
                )
            conn_ro.rollback()

            for table_protegee in (
                "admin.journal_ingestion",
                "dwh.fait_element",
                "analytics.v_patients_par_region",
            ):
                with pytest.raises(psycopg.errors.InsufficientPrivilege):
                    cur.execute(f"SELECT 1 FROM {table_protegee}")
                conn_ro.rollback()