-- SYNTHETIC demonstration data: a practice with six months of activity. DEVELOPMENT DATABASE ONLY.
-- Every person is fictitious; every e-mail ends with @demo.cabinet.invalid (a reserved, undeliverable domain). Every demo
-- account can log in: the passwords are public (root README, "Demo accounts"), so never run this on a real database.
--
-- Run with ".\start.ps1 -Seed": demo-data.mjs first writes the people and the encrypted medical texts into temporary
-- tables, then includes this file (by hand: docs/reporting.md, "Demo data"). Remove with remove-demo.sql.

\if :{?confirm_dev}
\else
\echo 'Refused: this script is for the development database only. Re-run with -v confirm_dev=yes.'
\quit
\endif

BEGIN;

DO $$
DECLARE
    tz         CONSTANT TEXT := 'Africa/Tunis';
    today      CONSTANT DATE := (now() AT TIME ZONE tz)::date;
    admin      UUID := gen_random_uuid();
    dr         UUID[] := ARRAY[gen_random_uuid(), gen_random_uuid(), gen_random_uuid(), gen_random_uuid()];
    dr_name    TEXT[] := ARRAY['Amine Ben Youssef', 'Salma Haddad', 'Karim Mansour', 'Leila Trabelsi'];
    sec        UUID[] := ARRAY[gen_random_uuid(), gen_random_uuid()];
    items      UUID[];
    -- Share of the half-hours booked, by start hour (index 1 = 08:00): mornings from 9 to 11 and 15:00 are the busiest.
    load       NUMERIC[] := ARRAY[0.35, 0.85, 0.95, 0.60, 0, 0, 0.40, 0.80, 0.65, 0.30];
    main_days  INT[] := ARRAY[-150, -96, -61, -40, -26, -12, 4, 17];
    main_dr    INT[] := ARRAY[1, 1, 3, 1, 4, 1, 1, 3];
    panel      UUID[];
    main       UUID;
    p          UUID;
    rec        RECORD;
    v          RECORD;
    d          DATE;
    k          INT;
    half       INT;
    turn       INT[] := ARRAY[0, 0, 0, 0];
    seen       INT[] := ARRAY[0, 0, 0, 0];
    main_seen  INT := 0;
    start_at   TIMESTAMPTZ;
    created    TIMESTAMPTZ;
    st         TEXT;
    r          DOUBLE PRECISION;
    ramp       DOUBLE PRECISION;
    appt       UUID;
BEGIN
    IF EXISTS (SELECT 1 FROM users WHERE email LIKE '%@demo.cabinet.invalid') THEN
        RAISE EXCEPTION 'demo data is already present: run remove-demo.sql first';
    END IF;
    PERFORM setseed(0.42);

    -- ------------------------------------------------------------ staff, price list, practice details
    INSERT INTO users (id, email, password_hash, role, email_verified, enabled, first_name, last_name, created_at)
    VALUES (admin, 'admin@demo.cabinet.invalid', '$argon2id$v=19$m=19456,t=2,p=1$4knBWoL18tOxLM6DLs0x+g$ak0TIXABpgMEyh5hJ0H+V1VzBBAKeA0Dr1CvsBBRWtM', 'ADMIN', true, true, 'Hichem', 'Baccar', now() - INTERVAL '400 days'),
           (sec[1], 'secretary@demo.cabinet.invalid', '$argon2id$v=19$m=19456,t=2,p=1$pNbKk/dGnctWkgO7hycqNA$61RVr8TEKoWVnZ31YvDrhDlbfBCOZiEsLYv6/AxoVZc', 'SECRETARY', true, true, 'Sonia', 'Gharsalli', now() - INTERVAL '390 days'),
           (sec[2], 'ines.bouslama@demo.cabinet.invalid', '$argon2id$v=19$m=19456,t=2,p=1$pNbKk/dGnctWkgO7hycqNA$61RVr8TEKoWVnZ31YvDrhDlbfBCOZiEsLYv6/AxoVZc', 'SECRETARY', true, true, 'Ines', 'Bouslama', now() - INTERVAL '200 days');
    INSERT INTO users (id, email, password_hash, role, email_verified, enabled, first_name, last_name, created_at)
    SELECT dr[x.k], x.email, '$argon2id$v=19$m=19456,t=2,p=1$jIyYHXrYmclJRDyDsNdukA$RWNf02RAcLjNbgJt4wrWbUr3j/Ve/mlgc432up9x+vY',
           'DOCTOR', true, true, x.first_name, x.last_name, now() - INTERVAL '395 days'
      FROM (VALUES (1, 'doctor@demo.cabinet.invalid', 'Amine', 'Ben Youssef'), (2, 'salma.haddad@demo.cabinet.invalid', 'Salma', 'Haddad'),
                   (3, 'karim.mansour@demo.cabinet.invalid', 'Karim', 'Mansour'), (4, 'leila.trabelsi@demo.cabinet.invalid', 'Leila', 'Trabelsi')) x(k, email, first_name, last_name);
    INSERT INTO doctor (user_id, specialty, appointment_duration_minutes)
    VALUES (dr[1], 'Médecine générale', 30), (dr[2], 'Pédiatrie', 30), (dr[3], 'Cardiologie', 30), (dr[4], 'Gynécologie', 30);
    INSERT INTO doctor_working_hours (doctor_id, day_of_week, start_time, end_time)
    SELECT x, dow, t.s, t.e FROM unnest(dr) x, generate_series(1, 5) dow,
           (VALUES (TIME '08:00', TIME '12:00'), (TIME '14:00', TIME '18:00')) t(s, e);
    INSERT INTO doctor_unavailability (doctor_id, start_at, end_at, created_by)
    VALUES (dr[2], (today + 8)::timestamp AT TIME ZONE tz, (today + 11)::timestamp AT TIME ZONE tz, sec[1]);

    WITH added AS (
        INSERT INTO billing_item (id, label, unit_price, created_at, created_by, updated_at, updated_by)
        SELECT gen_random_uuid(), x.label, x.price, now() - INTERVAL '390 days', admin, now() - INTERVAL '390 days', admin
          FROM (VALUES ('Consultation de médecine générale', 50000), ('Consultation de pédiatrie', 60000),
                       ('Consultation de cardiologie', 80000), ('Consultation de gynécologie', 70000),
                       ('Certificat médical', 15000), ('Vaccination', 35000), ('Électrocardiogramme', 40000),
                       ('Échographie', 90000)) x(label, price)
        RETURNING id, label)
    SELECT array_agg(id ORDER BY array_position(ARRAY['Consultation de médecine générale', 'Consultation de pédiatrie',
           'Consultation de cardiologie', 'Consultation de gynécologie', 'Certificat médical', 'Vaccination',
           'Électrocardiogramme', 'Échographie'], label::text)) INTO items FROM added;

    UPDATE system_setting s SET value = x.value, updated_at = now(), updated_by = admin
      FROM (VALUES ('practice_name', 'Cabinet médical CabinetCare'), ('practice_address', '24 rue du Lac Léman, Les Berges du Lac, 1053 Tunis'),
                   ('practice_phone', '+21671000000'), ('practice_tax_id', '0000000/A/M/000'),
                   ('invoice_footer', 'Merci de votre confiance.')) x(key, value)
     WHERE s.key = x.key AND s.value IS NULL;

    -- ------------------------------------------------------------ patients: one in three has an online account
    ALTER TABLE demo_patient ADD COLUMN user_id UUID, ADD COLUMN id UUID NOT NULL DEFAULT gen_random_uuid(), ADD COLUMN since TIMESTAMPTZ;
    UPDATE demo_patient SET since = now() - make_interval(days => 185 + (n * 29) % 180), user_id = CASE WHEN n = 1 OR n % 3 = 0 THEN gen_random_uuid() END;
    INSERT INTO users (id, email, password_hash, role, email_verified, enabled, first_name, last_name, phone, reg_birth_date, created_at)
    SELECT user_id, email, '$argon2id$v=19$m=19456,t=2,p=1$OYA7kVnroGYfk9eDhL9BMQ$h5Z2R4tp0zsHTgtKUKJs1EdKkEHzwfSQKefDmBrjuzg',
           'PATIENT', true, true, first_name, last_name, phone, birth_date, since FROM demo_patient WHERE user_id IS NOT NULL;
    INSERT INTO patient (id, user_id, first_name, last_name, birth_date, phone, email, address_line, city, postal_code, created_at, created_by, updated_at)
    SELECT id, user_id, first_name, last_name, birth_date, phone, email, address, city, postal_code, since, sec[1], since FROM demo_patient ORDER BY n;
    INSERT INTO consent (user_id, patient_id, type, policy_version, granted_at, recorded_by)
    SELECT user_id, CASE WHEN user_id IS NULL THEN id END, 'DATA_PROCESSING', '1.0', since, coalesce(user_id, sec[1]) FROM demo_patient;
    SELECT id INTO main FROM demo_patient WHERE n = 1;

    -- Two new accounts wait for an administrator to link them to a file.
    FOR rec IN SELECT * FROM (VALUES ('Yasmine', 'Ferjani', 'MISSING_BIRTH_DATE', NULL::date), ('Aziz', 'Mhiri', 'AMBIGUOUS_MATCH', DATE '1988-09-03')) x(first_name, last_name, reason, birth) LOOP
        p := gen_random_uuid();
        INSERT INTO users (id, email, password_hash, role, email_verified, enabled, first_name, last_name, reg_birth_date, created_at)
        VALUES (p, lower(rec.first_name || '.' || rec.last_name) || '@demo.cabinet.invalid', '$argon2id$v=19$m=19456,t=2,p=1$OYA7kVnroGYfk9eDhL9BMQ$h5Z2R4tp0zsHTgtKUKJs1EdKkEHzwfSQKefDmBrjuzg',
                'PATIENT', true, true, rec.first_name, rec.last_name, rec.birth, now() - INTERVAL '2 days');
        INSERT INTO consent (user_id, type, policy_version, granted_at, recorded_by) VALUES (p, 'DATA_PROCESSING', '1.0', now() - INTERVAL '2 days', p);
        INSERT INTO patient_link_request (user_id, reason, created_at) VALUES (p, rec.reason, now() - INTERVAL '2 days');
        IF rec.reason = 'AMBIGUOUS_MATCH' THEN
            INSERT INTO patient (first_name, last_name, birth_date, email, city, created_at, created_by)
            SELECT 'Aziz', 'Mhiri', rec.birth, 'aziz.mhiri.' || g || '@demo.cabinet.invalid', 'Tunis', now() - make_interval(days => 60 * g), sec[1] FROM generate_series(1, 2) g;
        END IF;
    END LOOP;

    -- ------------------------------------------------------------ appointments
    CREATE TEMP TABLE demo_appointment (id UUID, k INT, patient UUID, start_at TIMESTAMPTZ, created TIMESTAMPTZ, st TEXT, by_patient BOOLEAN, main_seq INT);
    -- The main patient: past visits in the order of their texts, then two to come. A weekend moves to the Monday; 11:30
    -- is kept free by the loop below.
    FOR i IN 1..array_length(main_days, 1) LOOP
        d := today + main_days[i];
        d := d + CASE extract(isodow FROM d) WHEN 6 THEN 2 WHEN 7 THEN 1 ELSE 0 END;
        start_at := (d + TIME '11:30') AT TIME ZONE tz;
        INSERT INTO demo_appointment VALUES (gen_random_uuid(), main_dr[i], main, start_at, least(start_at - INTERVAL '9 days', now() - INTERVAL '1 day'),
                                             CASE WHEN main_days[i] < 0 THEN 'TERMINE' ELSE 'CONFIRME' END, true, i);
    END LOOP;
    FOR d IN SELECT g::date FROM generate_series(today - 180, today + 21, INTERVAL '1 day') g LOOP
        CONTINUE WHEN extract(isodow FROM d) > 5;
        -- Activity grows over the months, then the coming days are less and less booked.
        ramp := CASE WHEN d > today THEN 0.95 - (d - today) * 0.035 WHEN d = today THEN 1.1 ELSE 0.40 + 0.60 * (180 - (today - d)) / 180.0 END;
        FOR half IN 0..19 LOOP
            CONTINUE WHEN half BETWEEN 7 AND 11;   -- 11:30, then lunch
            FOR k IN 1..4 LOOP
                CONTINUE WHEN k = 2 AND d BETWEEN today + 8 AND today + 10;   -- the absence above
                CONTINUE WHEN random() > load[1 + half / 2] * ramp * (ARRAY[1.15, 0.95, 0.85, 1.0, 0.9])[extract(isodow FROM d)::int] * (ARRAY[1.1, 1.0, 0.85, 0.8])[k];
                SELECT array_agg(f.id ORDER BY f.n) INTO panel FROM demo_patient f WHERE f.panel = k AND f.n > 1;
                turn[k] := turn[k] + 1;   -- the files in use grow with the months: new patients keep coming
                start_at := (d + TIME '08:00' + half * INTERVAL '30 minutes') AT TIME ZONE tz;
                created := least(start_at - make_interval(hours => 5 + floor(random() * 420)::int), now() - make_interval(mins => 5 + floor(random() * 4000)::int));
                r := random();
                st := CASE WHEN r < 0.09 THEN 'ANNULE' WHEN start_at + INTERVAL '30 minutes' > now() THEN 'CONFIRME' WHEN r < 0.15 THEN 'ABSENT' ELSE 'TERMINE' END;
                INSERT INTO demo_appointment VALUES (gen_random_uuid(), k, panel[1 + (turn[k] * 7) % ceil(array_length(panel, 1) * (0.35 + 0.65 * (180 + d - today) / 201.0))::int], start_at, created, st, random() < 0.4, NULL);
            END LOOP;
        END LOOP;
    END LOOP;

    INSERT INTO doctor_patient_assignment (doctor_id, patient_id, assigned_by, assigned_at)
    SELECT DISTINCT ON (a.k, a.patient) dr[a.k], a.patient, admin, a.created FROM demo_appointment a ORDER BY a.k, a.patient, a.created;
    -- A file is created just before its first appointment (the statistics count new patients by that date).
    UPDATE patient f SET created_at = x.first_created - INTERVAL '10 minutes'
      FROM (SELECT patient, min(demo_appointment.created) AS first_created FROM demo_appointment GROUP BY patient) x WHERE f.id = x.patient;

    FOR rec IN SELECT a.*, u.user_id FROM demo_appointment a JOIN demo_patient u ON u.id = a.patient ORDER BY a.start_at, a.k LOOP
        appt := rec.id; k := rec.k; p := rec.patient; st := rec.st; start_at := rec.start_at; created := rec.created;
        INSERT INTO appointment (id, doctor_id, patient_id, start_at, end_at, status, created_by, created_at, updated_by, updated_at)
        VALUES (appt, dr[k], p, start_at, start_at + INTERVAL '30 minutes', st, CASE WHEN rec.by_patient THEN coalesce(rec.user_id, sec[2]) ELSE sec[1] END,
                created, sec[1], greatest(created, least(now(), start_at)));
        INSERT INTO appointment_change (appointment_id, change_type, changed_by, changed_at, new_doctor_id, new_start_at, new_end_at, new_status)
        VALUES (appt, 'CREATED', CASE WHEN rec.by_patient THEN coalesce(rec.user_id, sec[2]) ELSE sec[1] END, created, dr[k], start_at, start_at + INTERVAL '30 minutes', 'CONFIRME');
        IF st <> 'CONFIRME' THEN
            INSERT INTO appointment_change (appointment_id, change_type, changed_by, changed_at, previous_doctor_id, previous_start_at, previous_end_at,
                previous_status, new_doctor_id, new_start_at, new_end_at, new_status)
            VALUES (appt, 'STATUS_CHANGED', CASE WHEN st = 'TERMINE' THEN dr[k] ELSE sec[1] END,
                    CASE WHEN st = 'ANNULE' THEN created + INTERVAL '3 minutes' ELSE start_at + INTERVAL '30 minutes' END,
                    dr[k], start_at, start_at + INTERVAL '30 minutes', 'CONFIRME', dr[k], start_at, start_at + INTERVAL '30 minutes', st);
        ELSIF random() < 0.15 AND rec.main_seq IS NULL THEN
            INSERT INTO appointment_change (appointment_id, change_type, changed_by, changed_at, previous_doctor_id, previous_start_at, previous_end_at,
                previous_status, new_doctor_id, new_start_at, new_end_at, new_status)
            VALUES (appt, 'RESCHEDULED', sec[1], created + INTERVAL '4 minutes', dr[k], start_at - INTERVAL '1 day', start_at - INTERVAL '23 hours 30 minutes',
                    'CONFIRME', dr[k], start_at, start_at + INTERVAL '30 minutes', 'CONFIRME');
        END IF;
        CONTINUE WHEN st <> 'TERMINE';

        -- Consultation and prescription: the next encrypted text of this doctor (of the main patient: their own).
        IF rec.main_seq IS NOT NULL THEN
            main_seen := main_seen + 1;
            SELECT * INTO v FROM demo_visit x WHERE x.panel = 0 AND x.seq = main_seen;
        ELSE
            seen[k] := seen[k] + 1;
            SELECT * INTO v FROM demo_visit x WHERE x.panel = k AND x.seq = seen[k];
        END IF;
        IF v.id IS NULL THEN RAISE EXCEPTION 'not enough demo visits for doctor %: write more in demo-data.mjs', k; END IF;
        -- A few recent notes are still drafts.
        IF rec.main_seq IS NULL AND start_at > now() - INTERVAL '6 days' AND random() < 0.08 THEN
            INSERT INTO consultation (id, patient_id, doctor_id, appointment_id, consulted_at, reason, notes, status, created_at, updated_at)
            VALUES (v.id, p, dr[k], appt, start_at, v.reason, v.notes, 'DRAFT', start_at, start_at + INTERVAL '20 minutes');
            CONTINUE;
        END IF;
        INSERT INTO consultation (id, patient_id, doctor_id, appointment_id, consulted_at, reason, notes, diagnosis, patient_summary, status, finalized_at, created_at, updated_at)
        VALUES (v.id, p, dr[k], appt, start_at, v.reason, v.notes, v.diagnosis, v.summary, 'FINALIZED', start_at + INTERVAL '25 minutes', start_at, start_at + INTERVAL '25 minutes');
        IF v.rx_id IS NOT NULL THEN
            INSERT INTO prescription (id, consultation_id, patient_id, doctor_id, issued_at, content, status, cancelled_by, cancelled_at)
            SELECT v.rx_id, v.id, p, dr[k], start_at + INTERVAL '24 minutes', v.rx, CASE WHEN c THEN 'CANCELLED' ELSE 'ACTIVE' END,
                   CASE WHEN c THEN dr[k] END, CASE WHEN c THEN start_at + INTERVAL '27 minutes' END
              FROM (SELECT rec.main_seq IS NULL AND random() < 0.03 AS c) x;
        END IF;
        IF start_at > now() - INTERVAL '90 days' THEN
            INSERT INTO audit_log (occurred_at, actor_id, actor_role, action, target_type, target_id, patient_id)
            SELECT start_at + x.after, dr[k], 'DOCTOR', x.action, x.target_type, x.id, p
              FROM (VALUES (INTERVAL '1 minute', 'READ', 'MEDICAL_RECORD', p), (INTERVAL '2 minutes', 'CREATE', 'CONSULTATION', v.id),
                           (INTERVAL '24 minutes', 'CREATE', 'PRESCRIPTION', v.rx_id)) x(after, action, target_type, id) WHERE x.id IS NOT NULL;
        END IF;
    END LOOP;

    -- ------------------------------------------------------------ medical history and documents
    INSERT INTO medical_history_entry (id, patient_id, category, content, status, created_by, created_at, updated_by, updated_at)
    SELECT h.id, f.id, h.category, h.content, 'ACTIVE', dr[f.panel], c.created_at + INTERVAL '1 day', dr[f.panel], c.created_at + INTERVAL '1 day'
      FROM demo_history h JOIN demo_patient f ON f.n = h.n JOIN patient c ON c.id = f.id;
    INSERT INTO medical_document (id, patient_id, uploaded_by, uploader_role, uploaded_at, category, title, original_filename, content_type, size_bytes, sha256, storage_key, status)
    SELECT x.id, f.id, CASE WHEN x.by_patient THEN f.user_id ELSE dr[f.panel] END, CASE WHEN x.by_patient THEN 'PATIENT' ELSE 'DOCTOR' END,
           now() - make_interval(days => x.days_ago), x.category, x.title, x.filename, 'application/pdf', x.size, x.sha256, x.storage_key, 'AVAILABLE'
      FROM demo_document x JOIN demo_patient f ON f.n = x.n;

    -- ------------------------------------------------------------ invoices and payments
    DECLARE
        inv        UUID;
        extra      INT;
        price      BIGINT;
        amount     BIGINT;
        issued     TIMESTAMPTZ;
        paid       TIMESTAMPTZ;
        num        INT;
        how        TEXT;
        attempt    UUID;
        online     INT := 0;
        alerts     INT := 0;
        midnight   TIMESTAMPTZ := today::timestamp AT TIME ZONE tz;
    BEGIN
        FOR rec IN SELECT a.id, a.k, a.patient, a.start_at, a.main_seq, u.user_id, f.file_number, f.first_name || ' ' || f.last_name AS name
                     FROM demo_appointment a JOIN demo_patient u ON u.id = a.patient JOIN patient f ON f.id = a.patient
                    WHERE a.st = 'TERMINE' ORDER BY a.start_at, a.k LOOP
            CONTINUE WHEN rec.main_seq IS NULL AND random() < 0.04;   -- not invoiced yet
            k := rec.k;
            inv := gen_random_uuid();
            issued := least(rec.start_at + INTERVAL '30 minutes', now());
            extra := CASE WHEN random() < 0.25 THEN (ARRAY[5, 6, 7, 8])[k] END;
            SELECT sum(unit_price) INTO price FROM billing_item WHERE id IN (items[k], items[extra]);
            INSERT INTO invoice (id, patient_id, appointment_id, doctor_id, service_date, currency, status, total, created_at, created_by, updated_at, updated_by)
            VALUES (inv, rec.patient, rec.id, dr[k], (rec.start_at AT TIME ZONE tz)::date, 'TND', 'DRAFT', price, issued - INTERVAL '2 minutes', sec[1], issued, sec[1]);
            INSERT INTO invoice_line (id, invoice_id, position, item_id, label, quantity, unit_price, line_total)
            SELECT gen_random_uuid(), inv, CASE WHEN b.id = items[k] THEN 1 ELSE 2 END, b.id, b.label, 1, b.unit_price, b.unit_price
              FROM billing_item b WHERE b.id IN (items[k], items[extra]);
            INSERT INTO invoice_event (invoice_id, type, actor_id, occurred_at) VALUES (inv, 'CREATED', sec[1], issued - INTERVAL '2 minutes');
            CONTINUE WHEN rec.main_seq IS NULL AND issued > now() - INTERVAL '3 days' AND random() < 0.1;   -- still a draft
            INSERT INTO invoice_number_counter (year, last_value) VALUES (extract(year FROM issued AT TIME ZONE tz), 1)
                ON CONFLICT (year) DO UPDATE SET last_value = invoice_number_counter.last_value + 1 RETURNING last_value INTO num;
            UPDATE invoice SET status = 'ISSUED', number = 'F-' || to_char(issued AT TIME ZONE tz, 'YYYY') || '-' || lpad(num::text, 6, '0'), issued_at = issued,
                   patient_name = rec.name, patient_file_number = rec.file_number, doctor_name = dr_name[k],
                   practice_name = (SELECT value FROM system_setting WHERE key = 'practice_name'), practice_address = (SELECT value FROM system_setting WHERE key = 'practice_address'),
                   practice_phone = (SELECT value FROM system_setting WHERE key = 'practice_phone'), practice_tax_id = (SELECT value FROM system_setting WHERE key = 'practice_tax_id'),
                   invoice_footer = (SELECT value FROM system_setting WHERE key = 'invoice_footer')
             WHERE id = inv;
            INSERT INTO invoice_event (invoice_id, type, actor_id, occurred_at) VALUES (inv, 'ISSUED', sec[1], issued);
            r := random();
            IF rec.main_seq IS NULL AND r < 0.015 THEN
                UPDATE invoice SET status = 'CANCELLED', cancelled_at = issued, cancelled_by = sec[1], cancel_reason = 'Erreur de saisie' WHERE id = inv;
                INSERT INTO invoice_event (invoice_id, type, actor_id, occurred_at) VALUES (inv, 'CANCELLED', sec[1], issued);
                CONTINUE;
            END IF;
            how := NULL;
            paid := least(issued + INTERVAL '4 minutes', now());
            amount := price;
            IF rec.main_seq = 6 THEN NULL;                          -- the last invoice of the main patient stays to be paid online
            ELSIF rec.main_seq IS NOT NULL THEN how := (ARRAY['CASH', 'CARD_TERMINAL', 'STRIPE_CHECKOUT'])[1 + rec.main_seq % 3];
            ELSIF issued BETWEEN now() - INTERVAL '9 days' AND midnight AND rec.user_id IS NOT NULL AND online < 5 THEN   -- paid online today
                how := 'STRIPE_CHECKOUT'; online := online + 1; paid := midnight + random() * (now() - midnight);
            ELSIF r < 0.12 THEN NULL;                               -- unpaid
            ELSIF r < 0.15 THEN how := 'CASH'; amount := 20000;     -- paid in part
            ELSIF r < 0.60 THEN how := 'CASH';
            ELSIF r < 0.82 THEN how := 'CARD_TERMINAL';
            ELSIF r < 0.88 OR rec.user_id IS NULL THEN how := 'CHEQUE';
            ELSE how := 'STRIPE_CHECKOUT'; paid := least(now(), issued + make_interval(hours => 1 + floor(random() * 40)::int));
            END IF;
            IF how IS NULL THEN
                IF alerts < 2 AND rec.main_seq IS NULL AND issued > now() - INTERVAL '30 days' THEN   -- one alert settled, one to settle
                    alerts := alerts + 1;
                    INSERT INTO billing_alert (id, type, invoice_id, created_at, resolved_by, resolved_at, resolution_note)
                    VALUES (gen_random_uuid(), 'LATE_PAYMENT', inv, issued + INTERVAL '2 hours', CASE WHEN alerts = 1 THEN admin END,
                            CASE WHEN alerts = 1 THEN issued + INTERVAL '5 hours' END, CASE WHEN alerts = 1 THEN 'Vérifié avec le patient : aucun débit.' END);
                    IF alerts = 2 THEN UPDATE invoice SET alert_flag = true WHERE id = inv; END IF;
                END IF;
                CONTINUE;
            END IF;
            attempt := NULL;
            IF how = 'STRIPE_CHECKOUT' THEN
                attempt := gen_random_uuid();
                INSERT INTO stripe_checkout_session (id, invoice_id, status, expected_amount, expected_provider_amount, conversion_rule, created_at, send_deadline, expires_at,
                    stripe_idempotency_key, sends_started, sends_answered, all_answers_rejected, stripe_session_id, stripe_created_at, credited, closed_by, updated_at)
                SELECT attempt, inv, 'COMPLETED', amount, amount / 10, 'NOMINAL_1_TO_1', c, c + INTERVAL '5 minutes', c + INTERVAL '40 minutes', attempt::text, 1, 1, false,
                       'cs_demo_' || attempt, c, true, 'WEBHOOK', paid FROM (SELECT paid - INTERVAL '2 minutes' AS c) x;
            END IF;
            INSERT INTO payment (id, invoice_id, method, amount, currency, paid_at, balance_after, recorded_by, client_request_id, provider_amount, provider_currency,
                conversion_rule, stripe_session_id, stripe_payment_intent_id, checkout_attempt_id, created_at)
            VALUES (gen_random_uuid(), inv, how, amount, 'TND', paid, price - amount, CASE WHEN attempt IS NULL THEN sec[1] END, CASE WHEN attempt IS NULL THEN gen_random_uuid() END,
                    CASE WHEN attempt IS NOT NULL THEN amount / 10 END, CASE WHEN attempt IS NOT NULL THEN 'USD' END, CASE WHEN attempt IS NOT NULL THEN 'NOMINAL_1_TO_1' END,
                    'cs_demo_' || attempt, 'pi_demo_' || attempt, attempt, paid);
            UPDATE invoice SET paid_total = amount, status = CASE WHEN amount = price THEN 'PAID' ELSE 'ISSUED' END, updated_at = paid WHERE id = inv;
            INSERT INTO invoice_event (invoice_id, type, actor_id, occurred_at)
            SELECT inv, x, CASE WHEN attempt IS NULL THEN sec[1] END, paid FROM unnest(ARRAY['PAYMENT_RECORDED', 'PAID']) x WHERE x <> 'PAID' OR amount = price;
        END LOOP;
    END;

    -- ------------------------------------------------------------ e-mails: confirmation, cancellation, reminder
    INSERT INTO notification (id, type, appointment_id, patient_id, appointment_doctor_id, status, scheduled_for, next_attempt_at, attempts, last_error,
                              appointment_start_at, created_at, sent_at, updated_at)
    SELECT gen_random_uuid(), x.type, a.id, a.patient, dr[a.k], s.st, x.due, x.due, CASE s.st WHEN 'PENDING' THEN 0 WHEN 'FAILED' THEN 3 ELSE 1 END,
           CASE WHEN s.st = 'FAILED' THEN 'MailSendException' END, a.start_at, least(x.due, now()), CASE WHEN s.st = 'SENT' THEN x.due + INTERVAL '20 seconds' END,
           least(now(), x.due + INTERVAL '20 seconds')
      FROM demo_appointment a
     CROSS JOIN LATERAL (VALUES ('APPOINTMENT_BOOKED', a.created, true), ('APPOINTMENT_CANCELLED', a.created + INTERVAL '3 minutes', a.st = 'ANNULE'),
                                ('APPOINTMENT_REMINDER', a.start_at - INTERVAL '24 hours', a.st <> 'ANNULE' AND a.created < a.start_at - INTERVAL '24 hours')) x(type, due, wanted)
     CROSS JOIN LATERAL (SELECT CASE WHEN x.due > now() - INTERVAL '1 minute' THEN 'PENDING' WHEN x.due > now() - INTERVAL '10 days' AND random() < 0.012 THEN 'FAILED' ELSE 'SENT' END AS st) s
     WHERE x.wanted;

    RAISE NOTICE 'demo data created: % patients, % appointments', (SELECT count(*) FROM demo_patient), (SELECT count(*) FROM demo_appointment);
END
$$;

COMMIT;
