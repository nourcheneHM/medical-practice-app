-- Phase 2: explicit doctor-patient assignments by an admin (one of the two grounds of doctor access; the other,
-- appointments, arrives in Phase 3). Revoking keeps the row, so the history of who could access what is preserved.
CREATE TABLE doctor_patient_assignment (
    id           UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    doctor_id    UUID         NOT NULL REFERENCES doctor (user_id),
    patient_id   UUID         NOT NULL REFERENCES patient (id),
    assigned_by  UUID         NOT NULL REFERENCES users (id),
    assigned_at  TIMESTAMPTZ  NOT NULL,
    revoked_by   UUID         REFERENCES users (id),
    revoked_at   TIMESTAMPTZ,
    CONSTRAINT dpa_revocation_check CHECK ((revoked_at IS NULL) = (revoked_by IS NULL)),
    CONSTRAINT dpa_revoked_after_check CHECK (revoked_at IS NULL OR revoked_at >= assigned_at)
);

-- At most one active assignment per doctor-patient pair.
CREATE UNIQUE INDEX dpa_active_uq ON doctor_patient_assignment (doctor_id, patient_id) WHERE revoked_at IS NULL;
CREATE INDEX dpa_patient_idx ON doctor_patient_assignment (patient_id);

REVOKE DELETE, TRUNCATE ON doctor_patient_assignment FROM cabinet_app;
