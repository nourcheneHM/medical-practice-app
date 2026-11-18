-- Phase 3: append-only appointment history, and the database guard between appointments and unavailability.

CREATE TABLE appointment_change (
    id                  UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    appointment_id      UUID         NOT NULL REFERENCES appointment (id),
    change_type         VARCHAR(20)  NOT NULL,
    changed_by          UUID         REFERENCES users (id),
    changed_at          TIMESTAMPTZ  NOT NULL,
    previous_doctor_id  UUID,
    previous_start_at   TIMESTAMPTZ,
    previous_end_at     TIMESTAMPTZ,
    previous_status     VARCHAR(20),
    new_doctor_id       UUID         NOT NULL,
    new_start_at        TIMESTAMPTZ  NOT NULL,
    new_end_at          TIMESTAMPTZ  NOT NULL,
    new_status          VARCHAR(20)  NOT NULL,
    CONSTRAINT appointment_change_type_check CHECK (change_type IN ('CREATED', 'RESCHEDULED', 'STATUS_CHANGED')),
    CONSTRAINT appointment_change_previous_check CHECK (
        (change_type = 'CREATED') = (previous_status IS NULL))
);
CREATE INDEX appointment_change_appointment_idx ON appointment_change (appointment_id, changed_at);

-- History is append-only for the application: the previous scheduling information is never overwritten.
REVOKE UPDATE, DELETE, TRUNCATE ON appointment_change FROM cabinet_app;

-- Availability guard. Both sides lock the doctor's row: bookings take a SHARE lock (they do not block each other),
-- saving an unavailability takes an UPDATE lock. The locks conflict, and each check runs after the lock is obtained
-- with a fresh snapshot (READ COMMITTED), so a booking and an unavailability of the same doctor are serialised:
-- whichever commits first wins and the other is refused, in either order.

CREATE FUNCTION appointment_availability_guard() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    IF NEW.status IN ('PLANIFIE', 'CONFIRME') THEN
        PERFORM 1 FROM doctor WHERE user_id = NEW.doctor_id FOR SHARE;
        IF EXISTS (SELECT 1 FROM doctor_unavailability u
                    WHERE u.doctor_id = NEW.doctor_id
                      AND tstzrange(u.start_at, u.end_at, '[)') && tstzrange(NEW.start_at, NEW.end_at, '[)')) THEN
            RAISE EXCEPTION 'The appointment overlaps an unavailability of the doctor'
                USING ERRCODE = 'check_violation', CONSTRAINT = 'appointment_doctor_unavailable';
        END IF;
    END IF;
    RETURN NEW;
END
$$;

CREATE TRIGGER appointment_availability_guard
    BEFORE INSERT OR UPDATE OF doctor_id, start_at, end_at ON appointment
    FOR EACH ROW EXECUTE FUNCTION appointment_availability_guard();

CREATE FUNCTION unavailability_appointment_guard() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    PERFORM 1 FROM doctor WHERE user_id = NEW.doctor_id FOR UPDATE;
    IF EXISTS (SELECT 1 FROM appointment a
                WHERE a.doctor_id = NEW.doctor_id
                  AND a.status IN ('PLANIFIE', 'CONFIRME')
                  AND tstzrange(a.start_at, a.end_at, '[)') && tstzrange(NEW.start_at, NEW.end_at, '[)')) THEN
        RAISE EXCEPTION 'Appointments overlap the requested unavailability'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'unavailability_appointment_conflict';
    END IF;
    RETURN NEW;
END
$$;

CREATE TRIGGER unavailability_appointment_guard
    BEFORE INSERT OR UPDATE ON doctor_unavailability
    FOR EACH ROW EXECUTE FUNCTION unavailability_appointment_guard();
