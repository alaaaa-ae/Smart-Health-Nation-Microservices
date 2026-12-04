-- Schema for the Multilingual Citizen Layer (PostgreSQL 16 + pgvector).
-- Applied automatically by the citizen-postgres container on first start.

CREATE EXTENSION IF NOT EXISTS vector;

CREATE TABLE IF NOT EXISTS knowledge_documents (
    id           text PRIMARY KEY,
    title        text NOT NULL,
    language     varchar(16) NOT NULL DEFAULT 'fr',
    version      text NOT NULL,
    status       varchar(32) NOT NULL,
    checksum     char(64) NOT NULL,
    source_path  text NOT NULL,
    indexed_at   timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS knowledge_chunks (
    id           bigserial PRIMARY KEY,
    document_id  text NOT NULL REFERENCES knowledge_documents (id) ON DELETE CASCADE,
    chunk_index  integer NOT NULL,
    content      text NOT NULL,
    embedding    vector(384) NOT NULL,
    UNIQUE (document_id, chunk_index)
);

CREATE INDEX IF NOT EXISTS knowledge_chunks_embedding_idx
    ON knowledge_chunks USING hnsw (embedding vector_cosine_ops);

CREATE TABLE IF NOT EXISTS subscriptions (
    id                   uuid PRIMARY KEY,
    language             varchar(16) NOT NULL,
    province_code        varchar(32) NOT NULL,
    channel              varchar(16) NOT NULL,
    destination          varchar(255) NOT NULL,
    status               varchar(32) NOT NULL,
    consent_recorded_at  timestamptz NOT NULL,
    created_at           timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS subscriptions_province_idx
    ON subscriptions (province_code, language);

CREATE TABLE IF NOT EXISTS notification_events (
    id               uuid PRIMARY KEY,
    subscription_id  uuid REFERENCES subscriptions (id) ON DELETE SET NULL,
    alert_id         varchar(64),
    channel          varchar(16) NOT NULL,
    status           varchar(32) NOT NULL,
    message          text NOT NULL,
    created_at       timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS notification_events_alert_idx
    ON notification_events (alert_id);
