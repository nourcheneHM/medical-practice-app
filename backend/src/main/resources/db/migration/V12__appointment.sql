-- Phase 3: appointments. Double booking is prevented by PostgreSQL itself (AC-05): no two occupying appointments of
-- the same doctor, nor of the same patient, may overlap. A cancelled appointment (ANNULE) releases its slot.

-- btree_gist (trusted extension) lets an exclusion constraint combine "=" on a uuid with "&&" on a range.
-- Created by cabinet_owner, as planned in Phase 0. Pinned to "public" so other schemas never own it.
CREATE EXTENSION IF NOT EXISTS btree_gist SCHEMA public;

CREATE TABLE appointment (
    id          UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    doctor_id   UUID         NOT NULL REFERENCES doctor (user_id),
    patient_id  UUID         NOT NULL REFERENCES patient (id),
    start_at    TIMESTAMPTZ  NOT NULL,
    end_at      TIMESTAMPTZ  NOT NULL,
    status      VARCHAR(20)  NOT NULL,
    created_by  UUID         REFERENCES users (id),
    created_at  TIMESTAMPTZ  NOT NULL,
    updated_by  UUID         REFERENCES users (id),
    updated_at  TIMESTAMPTZ  NOT NULL,
    version     BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT appointment_time_check   CHECK (end_at > start_at),
    CONSTRAINT appointment_status_check CHECK (status IN ('PLANIFIE', 'CONFIRME', 'TERMINE', 'ANNULE', 'ABSENT')),
    CONSTRAINT appointment_doctor_no_overlap EXCLUDE USING gist
        (doctor_id WITH =, tstzrange(start_at, end_at, '[)') WITH &&)
        WHERE (status IN ('PLANIFIE', 'CONFIRME', 'TERMINE', 'ABSENT')),
    CONSTRAINT appointment_patient_no_overlap EXCLUDE USING gist
        (patient_id WITH =, tstzrange(start_at, end_at, '[)') WITH &&)
        WHERE (status IN ('PLANIFIE', 'CONFIRME', 'TERMINE', 'ABSENT'))
);

CREATE INDEX appointment_doctor_start_idx  ON appointment (doctor_id, start_at);
CREATE INDEX appointment_patient_start_idx ON appointment (patient_id, start_at);

-- Appointments are never deleted (history, retention).
REVOKE DELETE, TRUNCATE ON appointment FROM cabinet_app;
