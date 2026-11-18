-- Phase 0: identity table needed by the JWT per-request account check.
-- Registration columns, verification tokens, patient/doctor tables etc. arrive in their own phases.
-- (btree_gist is NOT created here: it is created by the scheduling migration that needs it.)

CREATE TABLE users (
    id                 UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    email              VARCHAR(254) NOT NULL,
    password_hash      VARCHAR(255) NOT NULL,
    role               VARCHAR(20)  NOT NULL,
    email_verified     BOOLEAN      NOT NULL DEFAULT FALSE,
    phone              VARCHAR(30),
    phone_verified     BOOLEAN      NOT NULL DEFAULT FALSE,
    enabled            BOOLEAN      NOT NULL DEFAULT TRUE,
    failed_login_count INTEGER      NOT NULL DEFAULT 0,
    locked_until       TIMESTAMPTZ,
    created_at         TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at         TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT users_role_check CHECK (role IN ('PATIENT', 'DOCTOR', 'SECRETARY', 'ADMIN')),
    CONSTRAINT users_failed_login_count_check CHECK (failed_login_count >= 0)
);

-- Case-insensitive uniqueness. The application also stores emails trimmed and lowercased.
CREATE UNIQUE INDEX users_email_lower_uq ON users (lower(email));
