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

-- One row describing which embedder produced the stored vectors. Two models do
-- not share a vector space, so a provider change must rebuild the whole index
-- (the service does it at startup and logs the switch).
CREATE TABLE IF NOT EXISTS knowledge_index_meta (
    id         boolean PRIMARY KEY DEFAULT true CHECK (id),
    provider   text NOT NULL,
    model      text NOT NULL,
    dimension  integer NOT NULL,
    built_at   timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS subscriptions (
    id                   uuid PRIMARY KEY,
    language             varchar(16) NOT NULL,
    province_code        varchar(32) NOT NULL,
    channel              varchar(16) NOT NULL,
    destination          varchar(255) NOT NULL,
    status               varchar(32) NOT NULL,
    consent_recorded_at  timestamptz NOT NULL,
    created_at           timestamptz NOT NULL DEFAULT now(),
    owner                varchar(64)
);

-- Existing databases created before the owner column: add it without a reset.
ALTER TABLE subscriptions ADD COLUMN IF NOT EXISTS owner varchar(64);

CREATE INDEX IF NOT EXISTS subscriptions_province_idx
    ON subscriptions (province_code, language);

CREATE INDEX IF NOT EXISTS subscriptions_owner_idx
    ON subscriptions (owner);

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

-- Idempotence: replaying one validated alert for one subscription must not
-- create a second event.
CREATE UNIQUE INDEX IF NOT EXISTS notification_events_dedup_idx
    ON notification_events (subscription_id, alert_id)
    WHERE subscription_id IS NOT NULL AND alert_id IS NOT NULL;

CREATE TABLE IF NOT EXISTS pharmacy_integration_requests (
    id                    uuid PRIMARY KEY,
    external_request_id   uuid NOT NULL UNIQUE,
    payload               jsonb NOT NULL,
    status                varchar(48) NOT NULL,
    sentinel_request_id   varchar(128),
    error                 text,
    created_at            timestamptz NOT NULL DEFAULT now(),
    updated_at            timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS pharmacy_integration_requests_status_idx
    ON pharmacy_integration_requests (status, created_at);

-- Every subscription is ACTIVE as soon as consent is recorded: every channel is
-- simulated, so there is no contact verification to wait for. Promote rows
-- created before this rule; consent is traceable on every row. The store also
-- replays this update at startup for databases created earlier.
UPDATE subscriptions SET status = 'ACTIVE'
WHERE status = 'PENDING_VERIFICATION'
  AND consent_recorded_at IS NOT NULL;
