-- Phase 1: identity fields, session versioning, forced password change, pending staff accounts, phone rules.
-- One transactional migration: PostgreSQL rolls everything back if any step fails.
-- Phase 0 has no endpoint creating users, so a normal database has zero rows; the steps are still safe if some exist.

-- 1. New columns (names nullable for now, see step 3).
ALTER TABLE users
    ADD COLUMN first_name           VARCHAR(100),
    ADD COLUMN last_name            VARCHAR(100),
    ADD COLUMN reg_birth_date       DATE,                          -- birth date given at patient registration
    ADD COLUMN token_version        INTEGER NOT NULL DEFAULT 0,    -- every JWT carries it in the "tv" claim
    ADD COLUMN must_change_password BOOLEAN NOT NULL DEFAULT FALSE;

-- 2. Existing rows get fixed, readable placeholders that pass the application's name rules
--    (names are never derived from e-mail addresses).
DO $$
DECLARE
    filled INTEGER;
BEGIN
    UPDATE users
       SET first_name = 'Prénom à renseigner',
           last_name  = 'Nom à renseigner'
     WHERE first_name IS NULL OR last_name IS NULL;
    GET DIAGNOSTICS filled = ROW_COUNT;
    RAISE NOTICE 'V2: % existing user row(s) received placeholder names', filled;
END
$$;

-- 3. Names are mandatory from now on (no default: nothing can be inserted without names).
ALTER TABLE users
    ALTER COLUMN first_name SET NOT NULL,
    ALTER COLUMN last_name  SET NOT NULL,
    ADD CONSTRAINT users_first_name_check CHECK (char_length(btrim(first_name)) BETWEEN 1 AND 100),
    ADD CONSTRAINT users_last_name_check  CHECK (char_length(btrim(last_name))  BETWEEN 1 AND 100),
    ADD CONSTRAINT users_token_version_check CHECK (token_version >= 0);

-- 4. Pending staff accounts (created by an admin, password not set yet) have a NULL hash.
--    Allowed ONLY for non-patients that have not completed setup (email not yet verified):
--    patients always register with a password, and a verified account can never lose its password.
ALTER TABLE users
    ALTER COLUMN password_hash DROP NOT NULL,
    ADD CONSTRAINT users_password_hash_check
        CHECK (password_hash IS NOT NULL OR (role <> 'PATIENT' AND email_verified = FALSE));

-- 5. Defensive cleanup before the phone constraints (affects zero rows on a normal Phase 0 database).
UPDATE users
   SET phone = NULL, phone_verified = FALSE
 WHERE phone IS NOT NULL AND phone !~ '^\+[1-9][0-9]{0,14}$';

UPDATE users SET phone_verified = FALSE WHERE phone IS NULL AND phone_verified;

-- Duplicate verified numbers: only the earliest account keeps the verified status.
UPDATE users u
   SET phone_verified = FALSE
  FROM users o
 WHERE u.phone_verified AND o.phone_verified
   AND u.phone = o.phone
   AND (o.created_at, o.id) < (u.created_at, u.id);

-- 6. Phone rules: E.164 syntax, "verified" requires a number, a verified number belongs to one account.
ALTER TABLE users
    ADD CONSTRAINT users_phone_e164_check     CHECK (phone IS NULL OR phone ~ '^\+[1-9][0-9]{0,14}$'),
    ADD CONSTRAINT users_phone_verified_check CHECK (NOT phone_verified OR phone IS NOT NULL);

CREATE UNIQUE INDEX users_verified_phone_uq ON users (phone) WHERE phone_verified;

-- Admin listing: newest first, filtered by role.
CREATE INDEX users_role_created_idx ON users (role, created_at DESC);
