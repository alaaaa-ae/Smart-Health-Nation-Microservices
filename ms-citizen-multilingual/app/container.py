import logging
from dataclasses import dataclass
from functools import lru_cache

from .ai.embedder import Embedder, build_embedder
from .ai.rag import KnowledgeStore, MemoryKnowledgeStore, build_index
from .ai.service import CitizenAssistant
from .config import Settings, get_settings
from .storage.memory import MemoryNotificationStore, MemorySubscriptionStore
from .storage.postgres import PgKnowledgeStore, PgNotificationStore, PgSubscriptionStore

logger = logging.getLogger(__name__)


@dataclass(frozen=True)
class Container:
    settings: Settings
    embedder: Embedder
    knowledge: KnowledgeStore
    subscriptions: MemorySubscriptionStore | PgSubscriptionStore
    notifications: MemoryNotificationStore | PgNotificationStore
    assistant: CitizenAssistant


def _build_stores(settings: Settings, embedder: Embedder):
    documents = build_index(settings, embedder)

    if settings.database_url:
        try:
            knowledge = PgKnowledgeStore(settings)
            knowledge.ensure_seeded(documents)
            return (
                knowledge,
                PgSubscriptionStore(settings),
                PgNotificationStore(settings),
            )
        except Exception:
            logger.warning(
                "PostgreSQL unavailable, falling back to in-memory stores",
                exc_info=True,
            )

    return MemoryKnowledgeStore(documents), MemorySubscriptionStore(), MemoryNotificationStore()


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
    )


def reset_container() -> None:
    get_container.cache_clear()
