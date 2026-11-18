-- Phase 2: administrative patient profiles (no medical content: antecedents and allergies arrive in Phase 4).
-- A profile exists with or without an online account (user_id). No sex/gender column (data minimisation).

CREATE SEQUENCE patient_file_number_seq START WITH 1 INCREMENT BY 1 NO CYCLE;

CREATE TABLE patient (
    id            UUID          PRIMARY KEY DEFAULT gen_random_uuid(),
    file_number   VARCHAR(20)   NOT NULL,            -- set by the trigger below, e.g. P-000123
    user_id       UUID          REFERENCES users (id),
    first_name    VARCHAR(100)  NOT NULL,
    last_name     VARCHAR(100)  NOT NULL,
    birth_date    DATE          NOT NULL,
    phone         VARCHAR(30),
    email         VARCHAR(254),
    address_line  VARCHAR(200),
    city          VARCHAR(100),
    postal_code   VARCHAR(20),
    active        BOOLEAN       NOT NULL DEFAULT TRUE,
    created_at    TIMESTAMPTZ   NOT NULL DEFAULT now(),
    created_by    UUID          REFERENCES users (id),
    updated_at    TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_by    UUID          REFERENCES users (id),
    CONSTRAINT patient_file_number_uq    UNIQUE (file_number),
    CONSTRAINT patient_user_id_uq        UNIQUE (user_id),
    CONSTRAINT patient_first_name_check  CHECK (char_length(btrim(first_name)) BETWEEN 1 AND 100),
    CONSTRAINT patient_last_name_check   CHECK (char_length(btrim(last_name))  BETWEEN 1 AND 100),
    CONSTRAINT patient_birth_date_check  CHECK (birth_date >= DATE '1900-01-01'),
    CONSTRAINT patient_phone_e164_check  CHECK (phone IS NULL OR phone ~ '^\+[1-9][0-9]{0,14}$'),
    CONSTRAINT patient_email_check       CHECK (email IS NULL OR (email = lower(btrim(email)) AND email LIKE '%_@_%'))
);

-- File numbers: generated from the sequence, never reused (sequences never go back) and never edited.
CREATE FUNCTION patient_file_number() RETURNS trigger
    LANGUAGE plpgsql AS
$$
DECLARE
    n BIGINT;
BEGIN
    IF TG_OP = 'INSERT' THEN
        n := nextval('patient_file_number_seq');
        NEW.file_number := 'P-' || CASE WHEN n < 1000000 THEN lpad(n::text, 6, '0') ELSE n::text END;
    ELSIF NEW.file_number IS DISTINCT FROM OLD.file_number THEN
        RAISE EXCEPTION 'patient.file_number cannot be changed' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END
$$;

CREATE TRIGGER patient_file_number_ins BEFORE INSERT ON patient
    FOR EACH ROW EXECUTE FUNCTION patient_file_number();
CREATE TRIGGER patient_file_number_upd BEFORE UPDATE OF file_number ON patient
    FOR EACH ROW EXECUTE FUNCTION patient_file_number();

-- Search and matching.
CREATE INDEX patient_last_first_idx ON patient (lower(last_name), lower(first_name));
CREATE INDEX patient_birth_date_idx ON patient (birth_date);
CREATE INDEX patient_email_idx      ON patient (email);
CREATE INDEX patient_phone_idx      ON patient (phone);

-- Profiles are archived, never deleted (retention: docs/data-retention.md).
REVOKE DELETE, TRUNCATE ON patient FROM cabinet_app;
