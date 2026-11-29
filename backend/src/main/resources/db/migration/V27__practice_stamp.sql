-- OBS-30: practice stamp (image) printed on issued invoices and payment receipts (obs-30-approved-plan.md §4).
-- One active stamp at a time (D10); earlier versions are retired, never deleted, because issued documents keep
-- pointing at the version they printed (D1). Documents created before this migration keep stamp_id NULL (D2).

CREATE TABLE practice_stamp (
    id           UUID         PRIMARY KEY,
    content      BYTEA        NOT NULL,              -- the re-encoded PNG (metadata removed), never the uploaded bytes
    media_type   VARCHAR(20)  NOT NULL DEFAULT 'image/png',
    sha256       CHAR(64)     NOT NULL,
    width_px     INT          NOT NULL,
    height_px    INT          NOT NULL,
    size_bytes   INT          NOT NULL,
    uploaded_at  TIMESTAMPTZ  NOT NULL,
    uploaded_by  UUID         NOT NULL REFERENCES users (id),
    retired_at   TIMESTAMPTZ,
    retired_by   UUID         REFERENCES users (id),
    CONSTRAINT practice_stamp_media_type CHECK (media_type = 'image/png'),
    CONSTRAINT practice_stamp_sha256 CHECK (sha256 ~ '^[0-9a-f]{64}$'),
    CONSTRAINT practice_stamp_width CHECK (width_px BETWEEN 50 AND 2000),
    CONSTRAINT practice_stamp_height CHECK (height_px BETWEEN 50 AND 2000),
    CONSTRAINT practice_stamp_area CHECK (width_px::bigint * height_px <= 4000000),
    CONSTRAINT practice_stamp_size CHECK (size_bytes BETWEEN 1 AND 524288 AND size_bytes = octet_length(content)),
    CONSTRAINT practice_stamp_retired_pair CHECK ((retired_at IS NULL) = (retired_by IS NULL)),
    CONSTRAINT practice_stamp_retired_after CHECK (retired_at IS NULL OR retired_at >= uploaded_at)
);

-- Safeguard 1: at most one active stamp, enforced by the database (a concurrent second upload fails on this index).
CREATE UNIQUE INDEX practice_stamp_one_active ON practice_stamp ((true)) WHERE retired_at IS NULL;

-- Content and upload data never change; the only allowed change is retiring once (retired_* from NULL to a value).
CREATE FUNCTION practice_stamp_guard() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    IF NEW.id <> OLD.id OR NEW.content <> OLD.content OR NEW.media_type <> OLD.media_type OR NEW.sha256 <> OLD.sha256
       OR NEW.width_px <> OLD.width_px OR NEW.height_px <> OLD.height_px OR NEW.size_bytes <> OLD.size_bytes
       OR NEW.uploaded_at <> OLD.uploaded_at OR NEW.uploaded_by <> OLD.uploaded_by THEN
        RAISE EXCEPTION 'a practice stamp cannot be changed, only retired'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'practice_stamp_locked';
    END IF;
    IF OLD.retired_at IS NOT NULL AND (NEW.retired_at IS DISTINCT FROM OLD.retired_at
                                       OR NEW.retired_by IS DISTINCT FROM OLD.retired_by) THEN
        RAISE EXCEPTION 'a practice stamp is retired once and cannot be reactivated'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'practice_stamp_locked';
    END IF;
    RETURN NEW;
END
$$;

CREATE TRIGGER practice_stamp_guard BEFORE UPDATE ON practice_stamp FOR EACH ROW EXECUTE FUNCTION practice_stamp_guard();
CREATE TRIGGER practice_stamp_no_delete BEFORE DELETE ON practice_stamp
    FOR EACH ROW EXECUTE FUNCTION billing_append_only();
CREATE TRIGGER practice_stamp_no_truncate BEFORE TRUNCATE ON practice_stamp
    FOR EACH STATEMENT EXECUTE FUNCTION billing_append_only();

REVOKE DELETE, TRUNCATE ON practice_stamp FROM cabinet_app;
-- metabase_ro receives no privilege on this table (no default privileges for it): nothing to grant or revoke.

-- The stamp each final document prints: set when the invoice is issued, and when the payment row is inserted
-- (payment stays append-only, so its stamp_id can never change).
ALTER TABLE invoice ADD COLUMN stamp_id UUID REFERENCES practice_stamp (id);
ALTER TABLE payment ADD COLUMN stamp_id UUID REFERENCES practice_stamp (id);

-- A draft never carries a stamp (the stamp is chosen at issue).
ALTER TABLE invoice ADD CONSTRAINT invoice_draft_no_stamp CHECK (status <> 'DRAFT' OR stamp_id IS NULL);

-- invoice_guard (V22) with one more locked column: stamp_id cannot change once the invoice has left DRAFT.
-- Every other rule is unchanged.
CREATE OR REPLACE FUNCTION invoice_guard() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    IF OLD.number IS NOT NULL AND NEW.number IS DISTINCT FROM OLD.number
       OR OLD.issued_at IS NOT NULL AND NEW.issued_at IS DISTINCT FROM OLD.issued_at THEN
        RAISE EXCEPTION 'invoice number and issue date cannot be changed'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'invoice_content_locked';
    END IF;
    IF NEW.id <> OLD.id OR NEW.created_at <> OLD.created_at OR NEW.created_by <> OLD.created_by THEN
        RAISE EXCEPTION 'invoice identity cannot be changed'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'invoice_content_locked';
    END IF;
    IF OLD.status <> 'DRAFT' AND (
           NEW.patient_id <> OLD.patient_id OR NEW.appointment_id <> OLD.appointment_id
        OR NEW.doctor_id <> OLD.doctor_id OR NEW.service_date <> OLD.service_date
        OR NEW.currency <> OLD.currency OR NEW.total <> OLD.total
        OR NEW.number IS DISTINCT FROM OLD.number OR NEW.issued_at IS DISTINCT FROM OLD.issued_at
        OR NEW.patient_name IS DISTINCT FROM OLD.patient_name
        OR NEW.patient_file_number IS DISTINCT FROM OLD.patient_file_number
        OR NEW.doctor_name IS DISTINCT FROM OLD.doctor_name
        OR NEW.practice_name IS DISTINCT FROM OLD.practice_name
        OR NEW.practice_address IS DISTINCT FROM OLD.practice_address
        OR NEW.practice_phone IS DISTINCT FROM OLD.practice_phone
        OR NEW.practice_tax_id IS DISTINCT FROM OLD.practice_tax_id
        OR NEW.invoice_footer IS DISTINCT FROM OLD.invoice_footer
        OR NEW.stamp_id IS DISTINCT FROM OLD.stamp_id) THEN
        RAISE EXCEPTION 'issued invoice content cannot be changed'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'invoice_content_locked';
    END IF;
    IF OLD.cancelled_at IS NOT NULL AND (NEW.cancelled_at IS DISTINCT FROM OLD.cancelled_at
        OR NEW.cancelled_by IS DISTINCT FROM OLD.cancelled_by
        OR NEW.cancel_reason IS DISTINCT FROM OLD.cancel_reason) THEN
        RAISE EXCEPTION 'cancellation data cannot be changed'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'invoice_content_locked';
    END IF;
    IF NEW.status <> OLD.status AND (OLD.status, NEW.status) NOT IN (
        ('DRAFT', 'ISSUED'), ('DRAFT', 'CANCELLED'), ('ISSUED', 'PAID'), ('ISSUED', 'CANCELLED'),
        ('PAID', 'ISSUED')) THEN
        RAISE EXCEPTION 'invoice status % -> % is not allowed', OLD.status, NEW.status
            USING ERRCODE = 'check_violation', CONSTRAINT = 'invoice_status_transition';
    END IF;
    RETURN NEW;
END
$$;
