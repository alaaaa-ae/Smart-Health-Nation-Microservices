-- =====================================================================
-- Simulated DGSN card login (challenge-response).
-- The private key and the PIN are not stored. public_key_spki is the card's public key.
-- A citizen row without a public key can still be checked by GET /mock-dgsn/verify.
-- =====================================================================

ALTER TABLE dgsn_citizen
    ADD COLUMN sub_dgsn VARCHAR(64) DEFAULT NULL,
    ADD COLUMN public_key_spki VARCHAR(300) DEFAULT NULL,
    ADD COLUMN lieu_naissance VARCHAR(80) DEFAULT NULL;

CREATE TABLE dgsn_auth_challenge (
    id           VARCHAR(36)  NOT NULL,
    cnie         VARCHAR(16)  NOT NULL,
    nonce        VARCHAR(64)  NOT NULL,
    payload      VARCHAR(200) NOT NULL,
    status       VARCHAR(24)  NOT NULL,             -- OPEN | AWAITING_CONSENT | CONSUMED | FAILED
    expires_at   DATETIME(6)  NOT NULL,
    created_at   DATETIME(6)  NOT NULL,
    PRIMARY KEY (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE INDEX ix_dgsn_auth_challenge_cnie ON dgsn_auth_challenge (cnie);

CREATE TABLE dgsn_auth_audit (
    id          BIGINT       NOT NULL AUTO_INCREMENT,
    cnie        VARCHAR(16)  NOT NULL,
    result      VARCHAR(32)  NOT NULL,
    acr         VARCHAR(80)  DEFAULT NULL,
    created_at  DATETIME(6)  NOT NULL,
    PRIMARY KEY (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE INDEX ix_dgsn_auth_audit_cnie ON dgsn_auth_audit (cnie);
