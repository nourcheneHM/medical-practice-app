-- Phase 1: practice settings (admin-only in Phase 1). One row per known key; values start empty.
CREATE TABLE system_setting (
    key         VARCHAR(50)   PRIMARY KEY,
    value       VARCHAR(500),
    updated_at  TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_by  UUID          REFERENCES users (id),
    CONSTRAINT system_setting_key_check CHECK (key IN ('practice_name', 'practice_address', 'practice_phone'))
);

INSERT INTO system_setting (key, value) VALUES
    ('practice_name', NULL),
    ('practice_address', NULL),
    ('practice_phone', NULL);
