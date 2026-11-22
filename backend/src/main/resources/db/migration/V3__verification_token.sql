-- Phase 1: single-use e-mailed links (e-mail verification, password reset, staff password setup).
-- Only the SHA-256 hash of the random token is stored, never the token itself.
CREATE TABLE verification_token (
    id          UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id     UUID         NOT NULL REFERENCES users (id),
    type        VARCHAR(20)  NOT NULL,
    token_hash  VARCHAR(64)  NOT NULL,       -- hex SHA-256
    created_at  TIMESTAMPTZ  NOT NULL,
    expires_at  TIMESTAMPTZ  NOT NULL,
    used_at     TIMESTAMPTZ,
    CONSTRAINT verification_token_type_check    CHECK (type IN ('EMAIL_VERIFY', 'PASSWORD_RESET')),
    CONSTRAINT verification_token_expiry_check  CHECK (expires_at > created_at),
    CONSTRAINT verification_token_hash_uq       UNIQUE (token_hash)
);

-- Cooldown checks and "consume all other tokens of this account".
CREATE INDEX verification_token_user_type_created_idx ON verification_token (user_id, type, created_at DESC);
