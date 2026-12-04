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
    notification_provider_mode: str = "simulated"

    ai_provider: str = "local-fallback"
    groq_api_key: str | None = None
    groq_model: str = "openai/gpt-oss-120b"
    groq_timeout_seconds: float = 20.0

    embedding_provider: str = "hashing"
    embedding_model: str = "intfloat/multilingual-e5-small"
    knowledge_manifest: str = "docs/rag/knowledge-manifest.json"
    rag_top_k: int = 5
    rag_min_score: float = 0.15

    database_url: str | None = None

    model_config = SettingsConfigDict(
        env_file=".env", env_file_encoding="utf-8", extra="ignore"
    )

    @property
    def allowed_origins(self) -> list[str]:
        return [origin.strip() for origin in self.cors_allowed_origins.split(",") if origin.strip()]


@lru_cache
def get_settings() -> Settings:
    return Settings()
