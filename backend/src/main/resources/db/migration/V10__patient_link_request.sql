-- Phase 2: admin queue of patient accounts that could not be linked to a profile automatically.
CREATE TABLE patient_link_request (
    id           UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id      UUID         NOT NULL REFERENCES users (id),
    reason       VARCHAR(30)  NOT NULL,
    created_at   TIMESTAMPTZ  NOT NULL,
    resolved_at  TIMESTAMPTZ,
    resolved_by  UUID         REFERENCES users (id),
    resolution   VARCHAR(20),
    patient_id   UUID         REFERENCES patient (id),
    CONSTRAINT plr_reason_check     CHECK (reason IN ('AMBIGUOUS_MATCH', 'MISSING_BIRTH_DATE')),
    CONSTRAINT plr_resolution_check CHECK (resolution IS NULL OR resolution IN ('LINKED', 'PROFILE_CREATED')),
    CONSTRAINT plr_resolved_check   CHECK ((resolved_at IS NULL) = (resolution IS NULL)
                                           AND (resolved_at IS NULL) = (resolved_by IS NULL)
                                           AND (resolved_at IS NULL) = (patient_id IS NULL))
);

-- One open request per account.
CREATE UNIQUE INDEX plr_open_uq ON patient_link_request (user_id) WHERE resolved_at IS NULL;
CREATE INDEX plr_open_created_idx ON patient_link_request (created_at) WHERE resolved_at IS NULL;

REVOKE DELETE, TRUNCATE ON patient_link_request FROM cabinet_app;

-- Phase 1 left consent.patient_id without its foreign key.
ALTER TABLE consent ADD CONSTRAINT consent_patient_fk FOREIGN KEY (patient_id) REFERENCES patient (id);
