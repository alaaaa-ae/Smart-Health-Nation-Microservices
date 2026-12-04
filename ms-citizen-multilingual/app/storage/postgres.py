"""PostgreSQL + pgvector stores.

Only used when ``DATABASE_URL`` is set; otherwise the service uses the
in-memory stores. The schema lives in ``db/init.sql``.
"""

from contextlib import contextmanager
from datetime import UTC, datetime
from urllib.parse import unquote, urlparse
from uuid import uuid4

from ..ai.rag import DocumentInfo, IndexedDocument, RetrievedChunk
from ..config import Settings
from .records import NotificationEventRecord, SubscriptionRecord

try:
    import pg8000.dbapi as pg
except ImportError:  # pragma: no cover - dependency is declared
    pg = None

SUBSCRIPTION_STATUS = "PENDING_VERIFICATION"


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
        self, query_embedding: list[float], k: int, min_score: float
    ) -> list[RetrievedChunk]:
        literal = _vector_literal(query_embedding)
        sql = """
            SELECT c.document_id, d.title, c.chunk_index, c.content,
                   1 - (c.embedding <=> %s::vector) AS score
            FROM knowledge_chunks c
            JOIN knowledge_documents d ON d.id = c.document_id
            ORDER BY c.embedding <=> %s::vector
            LIMIT %s
        """
        with _connection(self._settings) as connection:
            cursor = connection.cursor()
            cursor.execute(sql, (literal, literal, k))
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

    def ensure_seeded(self, documents: list[IndexedDocument]) -> None:
        if not documents:
            return
        with _connection(self._settings) as connection:
            cursor = connection.cursor()
            cursor.execute("SELECT count(*) FROM knowledge_documents")
            if int(cursor.fetchone()[0]) > 0:
                return
            self._replace_all(connection, documents)

    def _replace_all(self, connection, documents: list[IndexedDocument]) -> None:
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
        connection.commit()


class PgSubscriptionStore:
    def __init__(self, settings: Settings) -> None:
        self._settings = settings

    def create(
        self, language: str, province_code: str, channel: str, destination: str
    ) -> SubscriptionRecord:
        now = datetime.now(UTC)
        record = SubscriptionRecord(
            id=str(uuid4()),
            language=language,
            province_code=province_code,
            channel=channel,
            destination=destination,
            status=SUBSCRIPTION_STATUS,
            consent_recorded_at=now,
            created_at=now,
        )
        sql = """
            INSERT INTO subscriptions
                (id, language, province_code, channel, destination, status,
                 consent_recorded_at, created_at)
            VALUES (%s::uuid, %s, %s, %s, %s, %s, %s, %s)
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

    def list_matching(
        self, province_code: str, language: str | None = None
    ) -> list[SubscriptionRecord]:
        sql = """
            SELECT id::text, language, province_code, channel, destination, status,
                   consent_recorded_at, created_at
            FROM subscriptions
            WHERE province_code = %s
        """
        params: tuple = (province_code,)
        if language is not None:
            sql += " AND language = %s"
            params = (province_code, language)
        with _connection(self._settings) as connection:
            cursor = connection.cursor()
            cursor.execute(sql, params)
            rows = cursor.fetchall()
        return [
            SubscriptionRecord(
                id=str(row[0]),
                language=str(row[1]),
                province_code=str(row[2]),
                channel=str(row[3]),
                destination=str(row[4]),
                status=str(row[5]),
                consent_recorded_at=row[6],
                created_at=row[7],
            )
            for row in rows
        ]

    def count(self) -> int:
        with _connection(self._settings) as connection:
            cursor = connection.cursor()
            cursor.execute("SELECT count(*) FROM subscriptions")
            return int(cursor.fetchone()[0])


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
        sql = """
            INSERT INTO notification_events
                (id, subscription_id, alert_id, channel, status, message, created_at)
            VALUES (%s::uuid, %s::uuid, %s, %s, %s, %s, %s)
        """
        with _connection(self._settings) as connection:
            cursor = connection.cursor()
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
        return [
            NotificationEventRecord(
                id=str(row[0]),
                subscription_id=str(row[1]) if row[1] else None,
                alert_id=str(row[2]) if row[2] else None,
                channel=str(row[3]),
                status=str(row[4]),
                message=str(row[5]),
                created_at=row[6],
            )
            for row in rows
        ]
