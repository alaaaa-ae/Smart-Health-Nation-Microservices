"""PostgreSQL + pgvector stores.

Only used when ``DATABASE_URL`` is set; otherwise the service uses the
in-memory stores. The schema lives in ``db/init.sql``.
"""

from contextlib import contextmanager
from datetime import UTC, datetime
import json
import logging
from urllib.parse import unquote, urlparse
from uuid import uuid4

from ..ai.rag import DocumentInfo, IndexedDocument, RetrievedChunk
from ..config import Settings
from .records import (
    NotificationEventRecord,
    PharmacyIntegrationRequestRecord,
    SubscriptionRecord,
)

logger = logging.getLogger(__name__)

try:
    import pg8000.dbapi as pg
except ImportError:  # pragma: no cover - dependency is declared
    pg = None

SUBSCRIPTION_STATUS = "PENDING_VERIFICATION"
ACTIVE_STATUS = "ACTIVE"

# Only reviewed languages have a stemming dictionary; darija and tamazight are
# written in several spellings, so the simple parser is safer than stemming.
_TEXT_SEARCH_CONFIG = {"fr": "french", "ar": "arabic"}


def _connect(settings: Settings):
    if pg is None:
        raise RuntimeError("pg8000 is not installed")
    if not settings.database_url:
        raise RuntimeError("DATABASE_URL is not configured")
    url = urlparse(settings.database_url)
    return pg.connect(
        user=unquote(url.username or ""),
        password=unquote(url.password or ""),
        host=url.hostname or "localhost",
        port=url.port or 5432,
        database=(url.path or "/").lstrip("/"),
    )


@contextmanager
def _connection(settings: Settings):
    connection = _connect(settings)
    try:
        yield connection
    finally:
        connection.close()


def _vector_literal(embedding: list[float]) -> str:
    return "[" + ",".join(f"{value:.7f}" for value in embedding) + "]"


class PgKnowledgeStore:
    def __init__(self, settings: Settings) -> None:
        self._settings = settings

    def count(self) -> int:
        with _connection(self._settings) as connection:
            cursor = connection.cursor()
            cursor.execute("SELECT count(*) FROM knowledge_documents")
            return int(cursor.fetchone()[0])

    def search(
        self,
        query_embedding: list[float],
        k: int,
        min_score: float,
        language: str | None = None,
    ) -> list[RetrievedChunk]:
        literal = _vector_literal(query_embedding)
        sql = """
            SELECT c.document_id, d.title, c.chunk_index, c.content,
                   1 - (c.embedding <=> %s::vector) AS score
            FROM knowledge_chunks c
            JOIN knowledge_documents d ON d.id = c.document_id
        """
        params: tuple = (literal,)
        if language is not None:
            sql += " WHERE d.language = %s"
            params += (language,)
        sql += " ORDER BY c.embedding <=> %s::vector LIMIT %s"
        params += (literal, k)
        with _connection(self._settings) as connection:
            cursor = connection.cursor()
            cursor.execute(sql, params)
            rows = cursor.fetchall()

        results: list[RetrievedChunk] = []
        for document_id, title, chunk_index, content, score in rows:
            score = float(score)
            if score < min_score:
                continue
            results.append(
                RetrievedChunk(
                    document_id=str(document_id),
                    title=str(title),
                    chunk_index=int(chunk_index),
                    content=str(content),
                    score=score,
                )
            )
        return results

    def lexical_search(
        self,
        queries: tuple[str, ...],
        language: str | None,
        k: int,
    ) -> list[RetrievedChunk]:
        queries = tuple(query for query in queries if query.strip())
        if not queries:
            return []
        config = _TEXT_SEARCH_CONFIG.get(language or "", "simple")
        # plainto_tsquery joins the terms with AND, so a natural question with
        # one word absent from a passage matches nothing ("à quoi sert la page
        # pharmacies ?" found zero chunks). Convert the lexemes to an OR query:
        # a passage matching more question terms still ranks higher, but one
        # missing filler word no longer hides the whole ranking.
        params: list[str] = [config, config, " ".join(queries), config]
        sql = """
            WITH parsed AS (
                SELECT to_tsquery(
                           %s::regconfig,
                           array_to_string(
                               tsvector_to_array(to_tsvector(%s::regconfig, %s)),
                               ' | '
                           )
                       ) AS question,
                       %s::regconfig AS config
            )
            SELECT c.document_id, d.title, c.chunk_index, c.content,
                   ts_rank_cd(
                       to_tsvector(parsed.config, d.title || ' ' || c.content),
                       parsed.question
                   ) AS rank
            FROM knowledge_chunks c
            JOIN knowledge_documents d ON d.id = c.document_id
            CROSS JOIN parsed
            WHERE to_tsvector(parsed.config, d.title || ' ' || c.content)
                  @@ parsed.question
        """
        if language is not None:
            sql += " AND d.language = %s"
            params.append(language)
        sql += " ORDER BY rank DESC LIMIT %s"
        params.append(str(k))
        with _connection(self._settings) as connection:
            cursor = connection.cursor()
            cursor.execute(sql, params)
            rows = cursor.fetchall()
        return [
            RetrievedChunk(
                document_id=str(document_id),
                title=str(title),
                chunk_index=int(chunk_index),
                content=str(content),
                score=float(rank),
            )
            for document_id, title, chunk_index, content, rank in rows
        ]

    def documents(self) -> list[DocumentInfo]:
        sql = """
            SELECT d.id, d.title, d.language, d.version, d.status,
                   (SELECT count(*) FROM knowledge_chunks c WHERE c.document_id = d.id)
            FROM knowledge_documents d
            ORDER BY d.id
        """
        with _connection(self._settings) as connection:
            cursor = connection.cursor()
            cursor.execute(sql)
            rows = cursor.fetchall()
        return [
            DocumentInfo(
                document_id=str(row[0]),
                title=str(row[1]),
                language=str(row[2]),
                version=str(row[3]),
                status=str(row[4]),
                chunk_count=int(row[5]),
            )
            for row in rows
        ]

    def ensure_seeded(
        self,
        documents: list[IndexedDocument],
        provider: str,
        model: str,
        dimension: int,
    ) -> None:
        if not documents:
            return
        with _connection(self._settings) as connection:
            previous = self._ensure_meta_table(connection)
            current = (provider, model, dimension)
            if previous and previous != current:
                logger.warning(
                    "knowledge index rebuilt: %s/%s (%d dims) replaced by %s/%s (%d dims)",
                    *previous,
                    *current,
                )
            else:
                logger.info(
                    "knowledge index: %s/%s (%d dims), %d documents",
                    provider,
                    model,
                    dimension,
                    len(documents),
                )
            self._replace_all(connection, documents, provider, model, dimension)
            # A document removed from the manifest must stop answering, so drop
            # rows the current manifest no longer lists (chunks cascade).
            cursor = connection.cursor()
            cursor.execute(
                "DELETE FROM knowledge_documents WHERE NOT (id = ANY(%s))",
                ([document.document_id for document in documents],),
            )
            connection.commit()

    @staticmethod
    def _ensure_meta_table(connection) -> tuple[str, str, int] | None:
        """Create the single-row index descriptor and return the previous one.

        Vectors from two different models are not comparable. The descriptor
        records which model produced the stored rows so a provider switch is
        logged as a rebuild instead of being invisible.
        """
        cursor = connection.cursor()
        cursor.execute(
            """
            CREATE TABLE IF NOT EXISTS knowledge_index_meta (
                id         boolean PRIMARY KEY DEFAULT true CHECK (id),
                provider   text NOT NULL,
                model      text NOT NULL,
                dimension  integer NOT NULL,
                built_at   timestamptz NOT NULL DEFAULT now()
            )
            """
        )
        cursor.execute(
            "SELECT provider, model, dimension FROM knowledge_index_meta WHERE id"
        )
        row = cursor.fetchone()
        return (str(row[0]), str(row[1]), int(row[2])) if row else None

    def _replace_all(
        self,
        connection,
        documents: list[IndexedDocument],
        provider: str,
        model: str,
        dimension: int,
    ) -> None:
        cursor = connection.cursor()
        document_sql = """
            INSERT INTO knowledge_documents
                (id, title, language, version, status, checksum, source_path, indexed_at)
            VALUES (%s, %s, %s, %s, %s, %s, %s, now())
            ON CONFLICT (id) DO UPDATE SET
                title = EXCLUDED.title,
                language = EXCLUDED.language,
                version = EXCLUDED.version,
                status = EXCLUDED.status,
                checksum = EXCLUDED.checksum,
                source_path = EXCLUDED.source_path,
                indexed_at = now()
        """
        chunk_sql = """
            INSERT INTO knowledge_chunks (document_id, chunk_index, content, embedding)
            VALUES (%s, %s, %s, %s::vector)
            ON CONFLICT (document_id, chunk_index) DO UPDATE SET
                content = EXCLUDED.content,
                embedding = EXCLUDED.embedding
        """
        for document in documents:
            cursor.execute(
                document_sql,
                (
                    document.document_id,
                    document.title,
                    document.language,
                    document.version,
                    document.status,
                    document.checksum,
                    document.source_path,
                ),
            )
            cursor.execute(
                "DELETE FROM knowledge_chunks WHERE document_id = %s",
                (document.document_id,),
            )
            for chunk in document.chunks:
                cursor.execute(
                    chunk_sql,
                    (
                        chunk.document_id,
                        chunk.chunk_index,
                        chunk.content,
                        _vector_literal(chunk.embedding),
                    ),
                )
        cursor.execute(
            """
            INSERT INTO knowledge_index_meta (id, provider, model, dimension, built_at)
            VALUES (true, %s, %s, %s, now())
            ON CONFLICT (id) DO UPDATE SET
                provider = EXCLUDED.provider,
                model = EXCLUDED.model,
                dimension = EXCLUDED.dimension,
                built_at = now()
            """,
            (provider, model, dimension),
        )
        connection.commit()


class PgSubscriptionStore:
    def __init__(self, settings: Settings) -> None:
        self._settings = settings

    def create(
        self,
        language: str,
        province_code: str,
        channel: str,
        destination: str,
        owner: str | None = None,
    ) -> SubscriptionRecord:
        now = datetime.now(UTC)
        record = SubscriptionRecord(
            id=str(uuid4()),
            language=language,
            province_code=province_code,
            channel=channel,
            destination=destination,
            # The citizen consent is recorded at creation and every channel is
            # simulated, so the subscription is active at once and eligible for
            # the simulated events of its province.
            status=ACTIVE_STATUS,
            consent_recorded_at=now,
            created_at=now,
            owner=owner,
        )
        sql = """
            INSERT INTO subscriptions
                (id, language, province_code, channel, destination, status,
                 consent_recorded_at, created_at, owner)
            VALUES (%s::uuid, %s, %s, %s, %s, %s, %s, %s, %s)
        """
        with _connection(self._settings) as connection:
            cursor = connection.cursor()
            cursor.execute(
                sql,
                (
                    record.id,
                    record.language,
                    record.province_code,
                    record.channel,
                    record.destination,
                    record.status,
                    record.consent_recorded_at,
                    record.created_at,
                    record.owner,
                ),
            )
            connection.commit()
        return record

    def delete(self, subscription_id: str) -> bool:
        with _connection(self._settings) as connection:
            cursor = connection.cursor()
            cursor.execute("DELETE FROM subscriptions WHERE id = %s::uuid", (subscription_id,))
            deleted = cursor.rowcount > 0
            connection.commit()
        return deleted

    def delete_matching(self, province_code: str, channel: str, contact: str) -> int:
        """Cancel the rows matching province, channel and contact.

        Rows written before this feature kept the raw destination, so the
        comparison normalizes them in SQL exactly like the in-memory store:
        lowercased e-mails, last nine digits of phones.
        """
        if channel == "email":
            destination_filter = "lower(btrim(destination)) = %s"
        else:
            destination_filter = "right(regexp_replace(destination, '\\D', '', 'g'), 9) = %s"
        sql = (
            "DELETE FROM subscriptions WHERE province_code = %s AND channel = %s AND "
            + destination_filter
        )
        with _connection(self._settings) as connection:
            cursor = connection.cursor()
            cursor.execute(sql, (province_code, channel, contact))
            deleted = int(cursor.rowcount)
            connection.commit()
        return deleted

    def list_matching(
        self, province_code: str, language: str | None = None
    ) -> list[SubscriptionRecord]:
        sql = """
            SELECT id::text, language, province_code, channel, destination, status,
                   consent_recorded_at, created_at, owner
            FROM subscriptions
            WHERE status = %s AND province_code = %s
        """
        params: tuple = (ACTIVE_STATUS, province_code)
        if language is not None:
            sql += " AND language = %s"
            params = (ACTIVE_STATUS, province_code, language)
        with _connection(self._settings) as connection:
            cursor = connection.cursor()
            cursor.execute(sql, params)
            rows = cursor.fetchall()
        return [self._record(row) for row in rows]

    def get(self, subscription_id: str) -> SubscriptionRecord | None:
        sql = """
            SELECT id::text, language, province_code, channel, destination, status,
                   consent_recorded_at, created_at, owner
            FROM subscriptions WHERE id = %s::uuid
        """
        with _connection(self._settings) as connection:
            cursor = connection.cursor()
            cursor.execute(sql, (subscription_id,))
            row = cursor.fetchone()
        return self._record(row) if row else None

    def list_for_owner(self, owner: str | None) -> list[SubscriptionRecord]:
        if owner is None:
            return []
        sql = """
            SELECT id::text, language, province_code, channel, destination, status,
                   consent_recorded_at, created_at, owner
            FROM subscriptions WHERE owner = %s ORDER BY created_at
        """
        with _connection(self._settings) as connection:
            cursor = connection.cursor()
            cursor.execute(sql, (owner,))
            rows = cursor.fetchall()
        return [self._record(row) for row in rows]

    @staticmethod
    def _record(row) -> SubscriptionRecord:
        return SubscriptionRecord(
            id=str(row[0]),
            language=str(row[1]),
            province_code=str(row[2]),
            channel=str(row[3]),
            destination=str(row[4]),
            status=str(row[5]),
            consent_recorded_at=row[6],
            created_at=row[7],
            owner=str(row[8]) if row[8] else None,
        )

    def count(self) -> int:
        with _connection(self._settings) as connection:
            cursor = connection.cursor()
            cursor.execute("SELECT count(*) FROM subscriptions")
            return int(cursor.fetchone()[0])

    def migrate(self) -> None:
        """Promote subscriptions recorded before every channel became active
        immediately. Consent is traceable on every row (``consent_recorded_at``
        is NOT NULL), so only rows lacking it would be left untouched; there are
        none by construction."""
        with _connection(self._settings) as connection:
            cursor = connection.cursor()
            cursor.execute(
                "UPDATE subscriptions SET status = %s WHERE status = %s"
                " AND consent_recorded_at IS NOT NULL",
                (ACTIVE_STATUS, SUBSCRIPTION_STATUS),
            )
            connection.commit()


class PgPharmacyIntegrationStore:
    def __init__(self, settings: Settings) -> None:
        self._settings = settings

    def migrate(self) -> None:
        with _connection(self._settings) as connection:
            cursor = connection.cursor()
            cursor.execute(
                """
                CREATE TABLE IF NOT EXISTS pharmacy_integration_requests (
                    id uuid PRIMARY KEY,
                    external_request_id uuid NOT NULL UNIQUE,
                    payload jsonb NOT NULL,
                    status varchar(48) NOT NULL,
                    sentinel_request_id varchar(128),
                    error text,
                    created_at timestamptz NOT NULL DEFAULT now(),
                    updated_at timestamptz NOT NULL DEFAULT now()
                )
                """
            )
            cursor.execute(
                """
                CREATE INDEX IF NOT EXISTS pharmacy_integration_requests_status_idx
                ON pharmacy_integration_requests (status, created_at)
                """
            )
            connection.commit()

    def create(
        self,
        external_request_id: str,
        payload: dict,
        status: str,
        sentinel_request_id: str | None = None,
        error: str | None = None,
    ) -> PharmacyIntegrationRequestRecord:
        record = PharmacyIntegrationRequestRecord(
            id=str(uuid4()),
            external_request_id=external_request_id,
            payload=payload,
            status=status,
            sentinel_request_id=sentinel_request_id,
            error=error,
            created_at=datetime.now(UTC),
            updated_at=datetime.now(UTC),
        )
        sql = """
            INSERT INTO pharmacy_integration_requests
                (id, external_request_id, payload, status, sentinel_request_id, error,
                 created_at, updated_at)
            VALUES (%s::uuid, %s::uuid, %s::jsonb, %s, %s, %s, %s, %s)
            ON CONFLICT (external_request_id) DO NOTHING
        """
        with _connection(self._settings) as connection:
            cursor = connection.cursor()
            cursor.execute(
                sql,
                (
                    record.id,
                    record.external_request_id,
                    json.dumps(record.payload, ensure_ascii=False),
                    record.status,
                    record.sentinel_request_id,
                    record.error,
                    record.created_at,
                    record.updated_at,
                ),
            )
            connection.commit()
        return self.get_by_external_id(external_request_id) or record

    def get_by_external_id(self, external_request_id: str) -> PharmacyIntegrationRequestRecord | None:
        with _connection(self._settings) as connection:
            cursor = connection.cursor()
            cursor.execute(
                """
                SELECT id::text, external_request_id::text, payload, status,
                       sentinel_request_id, error, created_at, updated_at
                FROM pharmacy_integration_requests
                WHERE external_request_id = %s::uuid
                """,
                (external_request_id,),
            )
            row = cursor.fetchone()
        return self._record(row) if row else None

    def update(
        self,
        record_id: str,
        status: str,
        sentinel_request_id: str | None = None,
        error: str | None = None,
    ) -> PharmacyIntegrationRequestRecord:
        with _connection(self._settings) as connection:
            cursor = connection.cursor()
            cursor.execute(
                """
                UPDATE pharmacy_integration_requests
                SET status = %s,
                    sentinel_request_id = COALESCE(%s, sentinel_request_id),
                    error = %s,
                    updated_at = now()
                WHERE id = %s::uuid
                """,
                (status, sentinel_request_id, error, record_id),
            )
            connection.commit()
            cursor.execute(
                """
                SELECT id::text, external_request_id::text, payload, status,
                       sentinel_request_id, error, created_at, updated_at
                FROM pharmacy_integration_requests WHERE id = %s::uuid
                """,
                (record_id,),
            )
            row = cursor.fetchone()
        if not row:
            raise KeyError(record_id)
        return self._record(row)

    @staticmethod
    def _record(row) -> PharmacyIntegrationRequestRecord:
        payload = row[2] if isinstance(row[2], dict) else json.loads(str(row[2]))
        return PharmacyIntegrationRequestRecord(
            id=str(row[0]),
            external_request_id=str(row[1]),
            payload=payload,
            status=str(row[3]),
            sentinel_request_id=str(row[4]) if row[4] else None,
            error=str(row[5]) if row[5] else None,
            created_at=row[6],
            updated_at=row[7],
        )


class PgNotificationStore:
    def __init__(self, settings: Settings) -> None:
        self._settings = settings

    def add(
        self,
        subscription_id: str | None,
        alert_id: str | None,
        channel: str,
        status: str,
        message: str,
    ) -> NotificationEventRecord:
        record = NotificationEventRecord(
            id=str(uuid4()),
            subscription_id=subscription_id,
            alert_id=alert_id,
            channel=channel,
            status=status,
            message=message,
            created_at=datetime.now(UTC),
        )
        with _connection(self._settings) as connection:
            cursor = connection.cursor()
            if subscription_id is not None and alert_id is not None:
                cursor.execute(
                    "SELECT id::text, subscription_id::text, alert_id, channel, status,"
                    " message, created_at FROM notification_events"
                    " WHERE subscription_id = %s::uuid AND alert_id = %s",
                    (subscription_id, alert_id),
                )
                existing = cursor.fetchone()
                if existing:
                    return NotificationEventRecord(
                        id=str(existing[0]),
                        subscription_id=str(existing[1]) if existing[1] else None,
                        alert_id=str(existing[2]) if existing[2] else None,
                        channel=str(existing[3]),
                        status=str(existing[4]),
                        message=str(existing[5]),
                        created_at=existing[6],
                    )
            sql = """
                INSERT INTO notification_events
                    (id, subscription_id, alert_id, channel, status, message, created_at)
                VALUES (%s::uuid, %s::uuid, %s, %s, %s, %s, %s)
            """
            cursor.execute(
                sql,
                (
                    record.id,
                    record.subscription_id,
                    record.alert_id,
                    record.channel,
                    record.status,
                    record.message,
                    record.created_at,
                ),
            )
            connection.commit()
        return record

    def list_all(self) -> list[NotificationEventRecord]:
        sql = """
            SELECT id::text, subscription_id::text, alert_id, channel, status,
                   message, created_at
            FROM notification_events
            ORDER BY created_at
        """
        with _connection(self._settings) as connection:
            cursor = connection.cursor()
            cursor.execute(sql)
            rows = cursor.fetchall()
        return [self._record(row) for row in rows]

    def list_for_subscriptions(
        self, subscription_ids: set[str]
    ) -> list[NotificationEventRecord]:
        if not subscription_ids:
            return []
        sql = """
            SELECT id::text, subscription_id::text, alert_id, channel, status,
                   message, created_at
            FROM notification_events
            WHERE subscription_id = ANY(%s::uuid[])
            ORDER BY created_at
        """
        with _connection(self._settings) as connection:
            cursor = connection.cursor()
            cursor.execute(sql, (list(subscription_ids),))
            rows = cursor.fetchall()
        return [self._record(row) for row in rows]

    @staticmethod
    def _record(row) -> NotificationEventRecord:
        return NotificationEventRecord(
            id=str(row[0]),
            subscription_id=str(row[1]) if row[1] else None,
            alert_id=str(row[2]) if row[2] else None,
            channel=str(row[3]),
            status=str(row[4]),
            message=str(row[5]),
            created_at=row[6],
        )
