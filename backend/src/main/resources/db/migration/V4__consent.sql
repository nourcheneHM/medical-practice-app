-- Phase 1: consent records (policy version + timestamp). History is preserved: a new decision is a new row.
-- patient_id is for consents recorded on a patient profile without an account; its FK arrives in Phase 2.
CREATE TABLE consent (
    id              UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id         UUID         REFERENCES users (id),
    patient_id      UUID,
    type            VARCHAR(40)  NOT NULL,
    policy_version  VARCHAR(20)  NOT NULL,
    granted_at      TIMESTAMPTZ  NOT NULL,
    recorded_by     UUID         REFERENCES users (id),
    CONSTRAINT consent_subject_check CHECK (user_id IS NOT NULL OR patient_id IS NOT NULL),
    CONSTRAINT consent_policy_version_check CHECK (btrim(policy_version) <> '')
);

CREATE INDEX consent_user_idx ON consent (user_id, granted_at DESC);

-- Historical consent records are never overwritten or removed by the application.
REVOKE UPDATE, DELETE, TRUNCATE ON consent FROM cabinet_app;
