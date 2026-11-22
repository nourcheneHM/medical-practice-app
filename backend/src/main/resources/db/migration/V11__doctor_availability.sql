-- Phase 3: doctors' weekly working hours and one-off unavailability periods.
-- Working hours are LOCAL times in the practice timezone (Africa/Tunis); breaks are the gaps between intervals.

CREATE TABLE doctor_working_hours (
    id           UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    doctor_id    UUID         NOT NULL REFERENCES doctor (user_id),
    day_of_week  INTEGER      NOT NULL,                -- ISO: 1 = Monday ... 7 = Sunday
    start_time   TIME         NOT NULL,
    end_time     TIME         NOT NULL,
    updated_by   UUID         REFERENCES users (id),
    updated_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT dwh_day_check      CHECK (day_of_week BETWEEN 1 AND 7),
    CONSTRAINT dwh_interval_check CHECK (start_time < end_time)
);
CREATE INDEX dwh_doctor_day_idx ON doctor_working_hours (doctor_id, day_of_week, start_time);

-- No free-text reason (data minimisation).
CREATE TABLE doctor_unavailability (
    id          UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    doctor_id   UUID         NOT NULL REFERENCES doctor (user_id),
    start_at    TIMESTAMPTZ  NOT NULL,
    end_at      TIMESTAMPTZ  NOT NULL,
    created_by  UUID         REFERENCES users (id),
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT du_interval_check CHECK (end_at > start_at)
);
CREATE INDEX du_doctor_start_idx ON doctor_unavailability (doctor_id, start_at);
