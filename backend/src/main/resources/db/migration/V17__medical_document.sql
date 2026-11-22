-- Phase 4: medical documents. The file itself is stored encrypted (v2, bound to the document id) outside the database,
-- under a random storage key; title and original file name are encrypted. Withdrawn documents are kept.
CREATE TABLE medical_document (
    id                 UUID          PRIMARY KEY,
    patient_id         UUID          NOT NULL REFERENCES patient (id),
    uploaded_by        UUID          NOT NULL REFERENCES users (id),
    uploader_role      VARCHAR(10)   NOT NULL,
    uploaded_at        TIMESTAMPTZ   NOT NULL,
    category           VARCHAR(20)   NOT NULL,
    title              TEXT          NOT NULL,
    original_filename  TEXT          NOT NULL,
    content_type       VARCHAR(50)   NOT NULL,
    size_bytes         BIGINT        NOT NULL,
    sha256             VARCHAR(64)   NOT NULL,
    storage_key        VARCHAR(64)   NOT NULL,
    status             VARCHAR(10)   NOT NULL,
    withdrawn_by       UUID          REFERENCES users (id),
    withdrawn_at       TIMESTAMPTZ,
    version            BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT md_uploader_role_check CHECK (uploader_role IN ('DOCTOR', 'PATIENT')),
    CONSTRAINT md_category_check CHECK (category IN ('LAB_RESULT', 'IMAGING', 'REPORT', 'PRESCRIPTION_SCAN', 'OTHER')),
    CONSTRAINT md_content_type_check CHECK (content_type IN ('application/pdf', 'image/jpeg', 'image/png')),
    CONSTRAINT md_size_check CHECK (size_bytes > 0 AND size_bytes <= 10485760),
    CONSTRAINT md_sha256_check CHECK (sha256 ~ '^[0-9a-f]{64}$'),
    CONSTRAINT md_status_check CHECK (status IN ('AVAILABLE', 'WITHDRAWN')),
    CONSTRAINT md_withdrawn_check CHECK ((status = 'WITHDRAWN') = (withdrawn_at IS NOT NULL)
                                         AND (withdrawn_at IS NULL) = (withdrawn_by IS NULL)),
    CONSTRAINT md_encrypted_check CHECK (title LIKE 'v2:%' AND original_filename LIKE 'v2:%'),
    CONSTRAINT md_storage_key_uq UNIQUE (storage_key)
);
CREATE INDEX md_patient_idx ON medical_document (patient_id, uploaded_at DESC);

REVOKE DELETE, TRUNCATE ON medical_document FROM cabinet_app;
