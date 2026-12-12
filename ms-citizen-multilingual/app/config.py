from functools import lru_cache

from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    app_name: str = "ms-citizen-multilingual"
    app_version: str = "0.2.0"
    environment: str = "local"
    server_host: str = "0.0.0.0"
    server_port: int = 8005
    log_level: str = "INFO"
    cors_allowed_origins: str = "http://localhost:3000,http://localhost:5173"
    pharmacy_sentinel_base_url: str | None = None
    pharmacy_sentinel_request_path: str = "/api/v1/sentinel/pharmacy-integration-requests"
    pharmacy_sentinel_api_token: str | None = None
    pharmacy_sentinel_timeout_seconds: float = 10.0
    notification_provider_mode: str = "simulated"
    # One-time code for the account-free unsubscribe journey.
    unsubscribe_code_ttl_seconds: int = 600
    unsubscribe_code_max_attempts: int = 5

    ai_provider: str = "local-fallback"
    groq_api_key: str | None = None
    groq_model: str = "openai/gpt-oss-120b"
    groq_timeout_seconds: float = 20.0

    embedding_provider: str = "hashing"
    embedding_model: str = "intfloat/multilingual-e5-small"
    knowledge_manifest: str = "docs/rag/knowledge-manifest.json"
    rag_top_k: int = 10
    # Hashing scores run much lower than a trained model on the same pairs;
    # the service picks the threshold that matches the embedder actually used.
    rag_min_score: float = 0.15
    rag_min_score_fastembed: float = 0.7
    # Hybrid retrieval fuses the vector ranking and the lexical one (PostgreSQL
    # tsvector, BM25 in memory) with reciprocal rank fusion. Ranking is
    # scale-free, so the same k works for hashing and E5.
    rag_hybrid_enabled: bool = True
    rag_rrf_k: int = 60
    # Equal weight: with section-sized chunks the lexical ranking no longer
    # benefits from a handicap. At 0.5 the subscription questions lost a
    # near-tie to an alerts chunk that also mentions subscribing; at 1.0 both
    # rank first, and measured hit@1 rises from 28 to 30 of 31.
    rag_lexical_weight: float = 1.0

    database_url: str | None = None

    # Netflix Eureka (service-registry). Off by default: a standalone uvicorn
    # run needs no registry. When on, the gateway route lb://ms-citizen-multilingual
    # resolves once the instance is UP.
    eureka_enabled: bool = False
    eureka_url: str = "http://localhost:8761/eureka/"
    # Advertised to the registry: it must be resolvable, with server_port, by the
    # gateway (the compose service name inside Docker, the host IP across hosts).
    eureka_instance_hostname: str | None = None
    eureka_instance_prefer_ip_address: bool = False
    eureka_heartbeat_seconds: float = 30.0

    model_config = SettingsConfigDict(
        env_file=".env", env_file_encoding="utf-8", extra="ignore"
    )

    @property
    def allowed_origins(self) -> list[str]:
        return [origin.strip() for origin in self.cors_allowed_origins.split(",") if origin.strip()]


@lru_cache
def get_settings() -> Settings:
    return Settings()
