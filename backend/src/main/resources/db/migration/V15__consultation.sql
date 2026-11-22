-- Phase 4: consultations (drafts, explicit finalization, append-only revisions and addenda). Medical texts are v2
-- ciphertext. Clinical notes are for doctors only (enforced by the API); the database keeps everything.

CREATE TABLE consultation (
    id               UUID         PRIMARY KEY,
    patient_id       UUID         NOT NULL REFERENCES patient (id),
    doctor_id        UUID         NOT NULL REFERENCES doctor (user_id),
    appointment_id   UUID         REFERENCES appointment (id),
    consulted_at     TIMESTAMPTZ  NOT NULL,
    reason           TEXT,
    notes            TEXT,
    diagnosis        TEXT,
    patient_summary  TEXT,
    status           VARCHAR(10)  NOT NULL,
    finalized_at     TIMESTAMPTZ,
    created_at       TIMESTAMPTZ  NOT NULL,
    updated_at       TIMESTAMPTZ  NOT NULL,
    version          BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT consultation_status_check    CHECK (status IN ('DRAFT', 'FINALIZED')),
    CONSTRAINT consultation_finalized_check CHECK ((status = 'FINALIZED') = (finalized_at IS NOT NULL)),
    CONSTRAINT consultation_encrypted_check CHECK (
        (reason IS NULL OR reason LIKE 'v2:%') AND (notes IS NULL OR notes LIKE 'v2:%')
        AND (diagnosis IS NULL OR diagnosis LIKE 'v2:%') AND (patient_summary IS NULL OR patient_summary LIKE 'v2:%'))
);
CREATE INDEX consultation_patient_idx ON consultation (patient_id, consulted_at DESC);

CREATE TABLE consultation_revision (
    id               UUID         PRIMARY KEY,
    consultation_id  UUID         NOT NULL REFERENCES consultation (id),
    revision         INTEGER      NOT NULL,
    reason           TEXT,
    notes            TEXT,
    diagnosis        TEXT,
    patient_summary  TEXT,
    changed_by       UUID         NOT NULL REFERENCES users (id),
    changed_at       TIMESTAMPTZ  NOT NULL,
    CONSTRAINT cr_revision_uq UNIQUE (consultation_id, revision),
    CONSTRAINT cr_encrypted_check CHECK (
        (reason IS NULL OR reason LIKE 'v2:%') AND (notes IS NULL OR notes LIKE 'v2:%')
        AND (diagnosis IS NULL OR diagnosis LIKE 'v2:%') AND (patient_summary IS NULL OR patient_summary LIKE 'v2:%'))
);

CREATE TABLE consultation_addendum (
    id               UUID         PRIMARY KEY,
    consultation_id  UUID         NOT NULL REFERENCES consultation (id),
    author_id        UUID         NOT NULL REFERENCES users (id),
    created_at       TIMESTAMPTZ  NOT NULL,
    field            VARCHAR(20)  NOT NULL,
    content          TEXT         NOT NULL,
    CONSTRAINT ca_field_check CHECK (field IN ('REASON', 'NOTES', 'DIAGNOSIS', 'PATIENT_SUMMARY', 'GENERAL')),
    CONSTRAINT ca_content_encrypted CHECK (content LIKE 'v2:%')
);
CREATE INDEX ca_consultation_idx ON consultation_addendum (consultation_id, created_at);

-- A finalized consultation is locked: corrections are addenda. Defence in depth for the service rule.
CREATE FUNCTION consultation_finalized_lock() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    IF OLD.status = 'FINALIZED' THEN
        RAISE EXCEPTION 'A finalized consultation cannot be modified; add an addendum'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'consultation_finalized_locked';
    END IF;
    RETURN NEW;
END
$$;

CREATE TRIGGER consultation_finalized_lock BEFORE UPDATE ON consultation
    FOR EACH ROW EXECUTE FUNCTION consultation_finalized_lock();

REVOKE DELETE, TRUNCATE ON consultation FROM cabinet_app;
REVOKE UPDATE, DELETE, TRUNCATE ON consultation_revision FROM cabinet_app;
REVOKE UPDATE, DELETE, TRUNCATE ON consultation_addendum FROM cabinet_app;
