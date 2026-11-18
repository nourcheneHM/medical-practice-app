-- Phase 2: doctor profile, one per DOCTOR account. Kept if the role later changes (appointment history),
-- but only accounts that currently have the DOCTOR role and are enabled are listed.
CREATE TABLE doctor (
    user_id                       UUID          PRIMARY KEY REFERENCES users (id),
    specialty                     VARCHAR(100),
    appointment_duration_minutes  INTEGER       NOT NULL DEFAULT 30,
    updated_at                    TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_by                    UUID          REFERENCES users (id),
    CONSTRAINT doctor_duration_check CHECK (appointment_duration_minutes BETWEEN 10 AND 120
                                            AND appointment_duration_minutes % 5 = 0),
    CONSTRAINT doctor_specialty_check CHECK (specialty IS NULL OR char_length(btrim(specialty)) BETWEEN 1 AND 100)
);

-- Doctors that already exist get a profile with the default duration.
INSERT INTO doctor (user_id) SELECT id FROM users WHERE role = 'DOCTOR';

REVOKE DELETE, TRUNCATE ON doctor FROM cabinet_app;
