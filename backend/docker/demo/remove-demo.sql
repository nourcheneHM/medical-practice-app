-- Phase 7: removes the SYNTHETIC demonstration data created by seed-demo.sql (docs/reporting.md, "Demo data").
-- DEVELOPMENT DATABASE ONLY. Only rows of the demo accounts and demo patient files (e-mails @demo.cabinet.invalid) are
-- touched. Several tables are append-only (triggers); this script disables triggers for its own transaction only
-- (session_replication_role = replica, superuser), which is acceptable for synthetic development data and nothing else.
--
-- Run the reporting revocation first for any demo doctor or secretary provisioned with add-metabase-user.sh, then:
--   docker compose -f docker-compose.dev.yml --env-file .env cp docker/demo/remove-demo.sql postgres:/tmp/remove-demo.sql
--   docker compose -f docker-compose.dev.yml --env-file .env exec postgres sh -c 'psql -v ON_ERROR_STOP=1 -v confirm_dev=yes -U "$POSTGRES_USER" -d "$POSTGRES_DB" -f /tmp/remove-demo.sql'

\if :{?confirm_dev}
\else
\echo 'Refused: this script is for the development database only. Re-run with -v confirm_dev=yes.'
\quit
\endif

BEGIN;

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM reporting_private.metabase_scope s JOIN users u ON u.id = s.user_id
                WHERE u.email LIKE '%@demo.cabinet.invalid') THEN
        RAISE EXCEPTION 'a demo account still has a reporting role: run remove-metabase-user.sh for it first';
    END IF;
END
$$;

SET LOCAL session_replication_role = replica;

CREATE TEMP TABLE demo_users ON COMMIT DROP AS
    SELECT id FROM users WHERE email LIKE '%@demo.cabinet.invalid' AND role IN ('DOCTOR', 'SECRETARY');
CREATE TEMP TABLE demo_patients ON COMMIT DROP AS
    SELECT id FROM patient WHERE email LIKE '%@demo.cabinet.invalid' AND last_name LIKE 'Démo %';
CREATE TEMP TABLE demo_appointments ON COMMIT DROP AS
    SELECT id FROM appointment WHERE patient_id IN (SELECT id FROM demo_patients)
                                 OR doctor_id IN (SELECT id FROM demo_users);
CREATE TEMP TABLE demo_invoices ON COMMIT DROP AS
    SELECT id FROM invoice WHERE appointment_id IN (SELECT id FROM demo_appointments)
                              OR patient_id IN (SELECT id FROM demo_patients);

DELETE FROM payment_correction WHERE invoice_id IN (SELECT id FROM demo_invoices);
DELETE FROM payment WHERE invoice_id IN (SELECT id FROM demo_invoices);
DELETE FROM stripe_checkout_session WHERE invoice_id IN (SELECT id FROM demo_invoices);
DELETE FROM billing_alert WHERE invoice_id IN (SELECT id FROM demo_invoices);
DELETE FROM invoice_event WHERE invoice_id IN (SELECT id FROM demo_invoices);
DELETE FROM invoice_line WHERE invoice_id IN (SELECT id FROM demo_invoices);
DELETE FROM invoice WHERE id IN (SELECT id FROM demo_invoices);
DELETE FROM notification WHERE appointment_id IN (SELECT id FROM demo_appointments);
DELETE FROM prescription WHERE patient_id IN (SELECT id FROM demo_patients);
DELETE FROM consultation WHERE appointment_id IN (SELECT id FROM demo_appointments)
                            OR patient_id IN (SELECT id FROM demo_patients);
DELETE FROM appointment_change WHERE appointment_id IN (SELECT id FROM demo_appointments);
DELETE FROM appointment WHERE id IN (SELECT id FROM demo_appointments);
DELETE FROM doctor_working_hours WHERE doctor_id IN (SELECT id FROM demo_users);
DELETE FROM doctor_unavailability WHERE doctor_id IN (SELECT id FROM demo_users);
DELETE FROM doctor_patient_assignment WHERE doctor_id IN (SELECT id FROM demo_users)
                                        OR patient_id IN (SELECT id FROM demo_patients);
DELETE FROM patient WHERE id IN (SELECT id FROM demo_patients);
DELETE FROM doctor WHERE user_id IN (SELECT id FROM demo_users);
DELETE FROM users WHERE id IN (SELECT id FROM demo_users);

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM users WHERE email LIKE '%@demo.cabinet.invalid')
       OR EXISTS (SELECT 1 FROM patient WHERE email LIKE '%@demo.cabinet.invalid') THEN
        RAISE EXCEPTION 'demo rows remain (referenced elsewhere?): nothing was removed';
    END IF;
END
$$;

COMMIT;
\echo 'Demo data removed.'
