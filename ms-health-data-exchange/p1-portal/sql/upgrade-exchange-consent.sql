-- Apply once to an existing exchange_db before deploying the consent-enabled service.
-- Existing requests receive UNSPECIFIED document scope and cannot be read until re-created.
ALTER TABLE exchange_requests
    ADD COLUMN request_mode VARCHAR(20) NOT NULL DEFAULT 'NORMAL',
    ADD COLUMN document_category VARCHAR(64) NOT NULL DEFAULT 'UNSPECIFIED',
    ADD COLUMN consent_token_hash CHAR(64) NULL,
    ADD COLUMN consent_expires_at DATETIME(3) NULL,
    ADD COLUMN consent_decided_at DATETIME(3) NULL,
    ADD COLUMN authorization_expires_at DATETIME(3) NULL,
    ADD COLUMN email_delivery_status VARCHAR(20) NOT NULL DEFAULT 'NOT_REQUIRED';

CREATE UNIQUE INDEX uq_exchange_consent_token ON exchange_requests (consent_token_hash);
CREATE INDEX idx_exchange_consent_expiry ON exchange_requests (status, consent_expires_at);
CREATE INDEX idx_exchange_authorization_expiry ON exchange_requests (status, authorization_expires_at);
