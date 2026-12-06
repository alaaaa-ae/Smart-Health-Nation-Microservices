import logging
import re
from dataclasses import dataclass
from functools import lru_cache

from .ai.embedder import Embedder, build_embedder
from .ai.rag import KnowledgeStore, MemoryKnowledgeStore, build_index
from .ai.service import CitizenAssistant
from .config import Settings, get_settings
from .sentinel import NullSentinelAdapter, SentinelAdapter
from .storage.memory import MemoryNotificationStore, MemorySubscriptionStore
from .storage.postgres import PgKnowledgeStore, PgNotificationStore, PgSubscriptionStore
from .verification import VerificationStore

logger = logging.getLogger(__name__)


@dataclass(frozen=True)
class Container:
    settings: Settings
    embedder: Embedder
    knowledge: KnowledgeStore
    subscriptions: MemorySubscriptionStore | PgSubscriptionStore
    notifications: MemoryNotificationStore | PgNotificationStore
    assistant: CitizenAssistant
    sentinel: SentinelAdapter
    verification: VerificationStore


def _build_sentinel(settings: Settings) -> SentinelAdapter:
    if settings.pharmacy_sentinel_base_url:
        logger.warning(
            "pharmacy_sentinel_base_url is set but no Sentinel contract is implemented "
            "yet: pharmacy, medication and alert endpoints stay empty"
        )
    return NullSentinelAdapter()


def _build_stores(settings: Settings, embedder: Embedder):
    documents = build_index(settings, embedder)

    if settings.database_url:
        try:
            knowledge = PgKnowledgeStore(settings)
            knowledge.ensure_seeded(
                documents,
                embedder.provider,
                embedder.model_name,
                embedder.dimension,
            )
            subscriptions = PgSubscriptionStore(settings)
            subscriptions.migrate()
            logger.info(
                "storage: PostgreSQL (knowledge, subscriptions, notifications) at %s",
                _redacted_database_url(settings.database_url),
            )
            return (
                knowledge,
                subscriptions,
                PgNotificationStore(settings),
            )
        except Exception:
            logger.warning(
                "PostgreSQL unavailable, falling back to in-memory stores",
                exc_info=True,
            )
    else:
        logger.info("storage: in-memory (DATABASE_URL is not set)")

    return MemoryKnowledgeStore(documents), MemorySubscriptionStore(), MemoryNotificationStore()


def _redacted_database_url(url: str) -> str:
    """Host and database only: the password must never reach the logs."""
    match = re.match(r"^[^:]+://(?:[^@/]*@)?([^/]+)/([^?]+)", url)
    return f"{match.group(1)}/{match.group(2)}" if match else "configured"


@lru_cache
def get_container() -> Container:
    settings = get_settings()
    embedder = build_embedder(settings.embedding_provider, settings.embedding_model)
    knowledge, subscriptions, notifications = _build_stores(settings, embedder)
    assistant = CitizenAssistant(settings, embedder, knowledge)
    return Container(
        settings=settings,
        embedder=embedder,
        knowledge=knowledge,
        subscriptions=subscriptions,
        notifications=notifications,
        assistant=assistant,
        sentinel=_build_sentinel(settings),
        verification=VerificationStore(
            ttl_seconds=settings.unsubscribe_code_ttl_seconds,
            max_attempts=settings.unsubscribe_code_max_attempts,
        ),
    )


def reset_container() -> None:
    get_container.cache_clear()
