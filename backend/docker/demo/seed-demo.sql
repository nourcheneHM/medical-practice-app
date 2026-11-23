-- Phase 7: SYNTHETIC demonstration data for the reporting dashboards (docs/reporting.md, "Demo data").
-- DEVELOPMENT DATABASE ONLY. Every person is fictitious; every e-mail ends with @demo.cabinet.invalid (a reserved,
-- undeliverable domain). The demo staff accounts have no password and an unverified e-mail: nobody can log in with them.
--
-- Run as the Postgres superuser, with the explicit confirmation variable (the safety check):
--   docker compose -f docker-compose.dev.yml --env-file .env cp docker/demo/seed-demo.sql postgres:/tmp/seed-demo.sql
--   docker compose -f docker-compose.dev.yml --env-file .env exec postgres sh -c 'psql -v ON_ERROR_STOP=1 -v confirm_dev=yes -U "$POSTGRES_USER" -d "$POSTGRES_DB" -f /tmp/seed-demo.sql'
-- Remove with docker/demo/remove-demo.sql (same two commands; docs/reporting.md §7).

\if :{?confirm_dev}
\else
\echo 'Refused: this script is for the development database only. Re-run with -v confirm_dev=yes.'
\quit
\endif

BEGIN;

DO $$
DECLARE
    tz          CONSTANT TEXT := 'Africa/Tunis';
    dr          UUID[] := ARRAY[gen_random_uuid(), gen_random_uuid()];
    sec         UUID := gen_random_uuid();
    patients    UUID[] := ARRAY[]::UUID[];
    p           UUID;
    appt        UUID;
    inv         UUID;
    d           DATE;
    slot        INT;
    k           INT;
    n           INT := 0;
    st          TEXT;
    start_at    TIMESTAMPTZ;
    created     TIMESTAMPTZ;
    price       BIGINT;
    r           DOUBLE PRECISION;
BEGIN
    IF EXISTS (SELECT 1 FROM users WHERE email LIKE '%@demo.cabinet.invalid') THEN
        RAISE EXCEPTION 'demo data is already present: run remove-demo.sql first';
    END IF;
    PERFORM setseed(0.42);

    -- Staff (no password, e-mail unverified: cannot log in).
    INSERT INTO users (id, email, password_hash, role, email_verified, enabled, first_name, last_name)
    VALUES (dr[1], 'dr.amine.demo@demo.cabinet.invalid', NULL, 'DOCTOR', false, true, 'Amine', 'Démo'),
           (dr[2], 'dr.salma.demo@demo.cabinet.invalid', NULL, 'DOCTOR', false, true, 'Salma', 'Démo'),
           (sec,   'sonia.demo@demo.cabinet.invalid',    NULL, 'SECRETARY', false, true, 'Sonia', 'Démo');
    INSERT INTO doctor (user_id, specialty, appointment_duration_minutes)
    VALUES (dr[1], 'Médecine générale', 30), (dr[2], 'Pédiatrie', 30);
    FOR k IN 1..2 LOOP
        INSERT INTO doctor_working_hours (doctor_id, day_of_week, start_time, end_time)
        SELECT dr[k], dow, t.s, t.e FROM generate_series(1, 5) dow,
               (VALUES (TIME '08:00', TIME '12:00'), (TIME '14:00', TIME '18:00')) t(s, e);
    END LOOP;

    -- 30 fictitious patient files with ages spread over the bands.
    FOR k IN 1..30 LOOP
        INSERT INTO patient (first_name, last_name, birth_date, email, created_at, created_by)
        VALUES ('Patient', 'Démo ' || k,
                (now() AT TIME ZONE tz)::date - make_interval(years => 2 + (k * 37) % 85, days => (k * 53) % 365),
                'patient' || k || '@demo.cabinet.invalid', now() - make_interval(days => (k * 11) % 180), sec)
        RETURNING id INTO p;
        patients := patients || p;
    END LOOP;

    -- Appointments on weekdays over the last 120 days and the next 10, 4 slots a day per doctor.
    FOR d IN SELECT g::date FROM generate_series((now() AT TIME ZONE tz)::date - 120,
                                                  (now() AT TIME ZONE tz)::date + 10, INTERVAL '1 day') g LOOP
        CONTINUE WHEN extract(isodow FROM d) > 5;
        FOR k IN 1..2 LOOP
            FOR slot IN 0..3 LOOP
                n := n + 1;
                r := random();
                start_at := (d + make_time(8 + slot + (k - 1) * 6, 0, 0)) AT TIME ZONE tz;
                created := start_at - make_interval(hours => 2 + (n * 7) % 400);
                IF start_at > now() THEN
                    st := 'CONFIRME';
                ELSIF r < 0.72 THEN st := 'TERMINE';
                ELSIF r < 0.84 THEN st := 'ANNULE';
                ELSIF r < 0.92 THEN st := 'ABSENT';
                ELSE CONTINUE;  -- free slot
                END IF;
                p := patients[1 + (n * 7 + k) % 30];
                appt := gen_random_uuid();
                INSERT INTO appointment (id, doctor_id, patient_id, start_at, end_at, status, created_by, created_at,
                                         updated_by, updated_at)
                VALUES (appt, dr[k], p, start_at, start_at + INTERVAL '30 minutes', st, sec, created, sec,
                        least(now(), start_at));
                INSERT INTO appointment_change (appointment_id, change_type, changed_by, changed_at, new_doctor_id,
                                                new_start_at, new_end_at, new_status)
                VALUES (appt, 'CREATED', sec, created, dr[k], start_at, start_at + INTERVAL '30 minutes', 'CONFIRME');
                IF st <> 'CONFIRME' THEN
                    INSERT INTO appointment_change (appointment_id, change_type, changed_by, changed_at,
                        previous_doctor_id, previous_start_at, previous_end_at, previous_status, new_doctor_id,
                        new_start_at, new_end_at, new_status)
                    VALUES (appt, 'STATUS_CHANGED', CASE WHEN st = 'TERMINE' THEN dr[k] ELSE sec END,
                            CASE WHEN st = 'ANNULE' THEN created + INTERVAL '1 hour' ELSE start_at + INTERVAL '30 minutes' END,
                            dr[k], start_at, start_at + INTERVAL '30 minutes', 'CONFIRME', dr[k], start_at,
                            start_at + INTERVAL '30 minutes', st);
                END IF;

                IF st = 'TERMINE' THEN
                    -- Consultation (no clinical text: counts only), then usually an invoice.
                    INSERT INTO consultation (id, patient_id, doctor_id, appointment_id, consulted_at, status,
                                              finalized_at, created_at, updated_at)
                    VALUES (gen_random_uuid(), p, dr[k], appt, start_at, 'FINALIZED', start_at + INTERVAL '25 minutes',
                            start_at, start_at + INTERVAL '25 minutes');
                    CONTINUE WHEN random() < 0.15;
                    price := CASE k WHEN 1 THEN 50000 ELSE 60000 END + (n % 3) * 10000;
                    inv := gen_random_uuid();
                    INSERT INTO invoice (id, patient_id, appointment_id, doctor_id, service_date, currency, status,
                                         total, created_at, created_by, updated_at, updated_by)
                    VALUES (inv, p, appt, dr[k], (start_at AT TIME ZONE tz)::date, 'TND', 'DRAFT', price,
                            start_at + INTERVAL '40 minutes', sec, start_at + INTERVAL '40 minutes', sec);
                    INSERT INTO invoice_line (id, invoice_id, position, label, quantity, unit_price, line_total)
                    VALUES (gen_random_uuid(), inv, 1, 'Consultation (démo)', 1, price, price);
                    UPDATE invoice
                       SET status = 'ISSUED', number = 'DEMO-' || lpad(n::text, 6, '0'),
                           issued_at = start_at + INTERVAL '45 minutes', patient_name = 'Patient Démo',
                           patient_file_number = (SELECT file_number FROM patient WHERE id = p),
                           doctor_name = CASE k WHEN 1 THEN 'Dr Amine Démo' ELSE 'Dr Salma Démo' END,
                           updated_at = start_at + INTERVAL '45 minutes'
                     WHERE id = inv;
                    INSERT INTO invoice_event (invoice_id, type, actor_id, occurred_at)
                    VALUES (inv, 'CREATED', sec, start_at + INTERVAL '40 minutes'),
                           (inv, 'ISSUED', sec, start_at + INTERVAL '45 minutes');
                    IF random() < 0.75 THEN
                        INSERT INTO payment (id, invoice_id, method, amount, currency, paid_at, balance_after,
                                             recorded_by, client_request_id, created_at)
                        VALUES (gen_random_uuid(), inv, CASE WHEN random() < 0.7 THEN 'CASH' ELSE 'CARD_TERMINAL' END,
                                price, 'TND', start_at + INTERVAL '50 minutes', 0, sec, gen_random_uuid(),
                                start_at + INTERVAL '50 minutes');
                        UPDATE invoice SET status = 'PAID', paid_total = price,
                                           updated_at = start_at + INTERVAL '50 minutes'
                         WHERE id = inv;
                        INSERT INTO invoice_event (invoice_id, type, actor_id, occurred_at)
                        VALUES (inv, 'PAYMENT_RECORDED', sec, start_at + INTERVAL '50 minutes'),
                               (inv, 'PAID', sec, start_at + INTERVAL '50 minutes');
                    END IF;
                END IF;
            END LOOP;
        END LOOP;
    END LOOP;
    RAISE NOTICE 'demo data created: 2 doctors, 1 secretary, 30 patient files, % appointment slots considered', n;
END
$$;

COMMIT;
