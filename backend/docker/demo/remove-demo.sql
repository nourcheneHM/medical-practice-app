-- Removes the SYNTHETIC demonstration data created by seed-demo.sql (docs/reporting.md, "Demo data").
-- DEVELOPMENT DATABASE ONLY. Only rows of the demo accounts and demo patient files (e-mails @demo.cabinet.invalid) are
-- touched. Several tables are append-only (triggers); this script disables triggers for its own transaction only
-- (session_replication_role = replica, superuser), which is acceptable for synthetic development data and nothing else.
-- That also disables foreign keys, so the script ends by checking them all: one orphan and nothing is removed.
-- The encrypted files of the demo documents stay in backend/storage/documents, unused.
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

CREATE TEMP TABLE demo_users ON COMMIT DROP AS SELECT id FROM users WHERE email LIKE '%@demo.cabinet.invalid';
CREATE TEMP TABLE demo_patients ON COMMIT DROP AS
    SELECT id FROM patient WHERE email LIKE '%@demo.cabinet.invalid' OR user_id IN (SELECT id FROM demo_users);
CREATE TEMP TABLE demo_appointments ON COMMIT DROP AS
    SELECT id FROM appointment WHERE patient_id IN (SELECT id FROM demo_patients)
                                 OR doctor_id IN (SELECT id FROM demo_users);
CREATE TEMP TABLE demo_invoices ON COMMIT DROP AS
    SELECT id FROM invoice WHERE appointment_id IN (SELECT id FROM demo_appointments)
                              OR patient_id IN (SELECT id FROM demo_patients);
CREATE TEMP TABLE demo_consultations ON COMMIT DROP AS
    SELECT id FROM consultation WHERE patient_id IN (SELECT id FROM demo_patients)
                                   OR doctor_id IN (SELECT id FROM demo_users);

DELETE FROM payment_correction WHERE invoice_id IN (SELECT id FROM demo_invoices);
DELETE FROM payment WHERE invoice_id IN (SELECT id FROM demo_invoices);
DELETE FROM billing_alert WHERE invoice_id IN (SELECT id FROM demo_invoices);
DELETE FROM stripe_webhook_event WHERE invoice_id IN (SELECT id FROM demo_invoices);
DELETE FROM stripe_checkout_session WHERE invoice_id IN (SELECT id FROM demo_invoices);
DELETE FROM invoice_event WHERE invoice_id IN (SELECT id FROM demo_invoices);
DELETE FROM invoice_line WHERE invoice_id IN (SELECT id FROM demo_invoices);
DELETE FROM invoice WHERE id IN (SELECT id FROM demo_invoices);
DELETE FROM billing_item b WHERE created_by IN (SELECT id FROM demo_users)
                             AND NOT EXISTS (SELECT 1 FROM invoice_line l WHERE l.item_id = b.id);
DELETE FROM billing_export_log WHERE exported_by IN (SELECT id FROM demo_users);
DELETE FROM reporting_export_log WHERE exported_by IN (SELECT id FROM demo_users);
-- The numbers given to the demo invoices become free again.
DELETE FROM invoice_number_counter c WHERE NOT EXISTS (SELECT 1 FROM invoice WHERE number LIKE 'F-' || c.year || '-%');
UPDATE invoice_number_counter c SET last_value = (SELECT max(split_part(number, '-', 3)::int) FROM invoice WHERE number LIKE 'F-' || c.year || '-%');
DELETE FROM notification WHERE appointment_id IN (SELECT id FROM demo_appointments);
DELETE FROM prescription WHERE consultation_id IN (SELECT id FROM demo_consultations);
DELETE FROM consultation_addendum WHERE consultation_id IN (SELECT id FROM demo_consultations);
DELETE FROM consultation_revision WHERE consultation_id IN (SELECT id FROM demo_consultations);
DELETE FROM consultation WHERE id IN (SELECT id FROM demo_consultations);
DELETE FROM medical_document WHERE patient_id IN (SELECT id FROM demo_patients);
DELETE FROM medical_history_revision WHERE entry_id IN (SELECT id FROM medical_history_entry WHERE patient_id IN (SELECT id FROM demo_patients));
DELETE FROM medical_history_entry WHERE patient_id IN (SELECT id FROM demo_patients);
DELETE FROM appointment_change WHERE appointment_id IN (SELECT id FROM demo_appointments);
DELETE FROM appointment WHERE id IN (SELECT id FROM demo_appointments);
DELETE FROM doctor_working_hours WHERE doctor_id IN (SELECT id FROM demo_users);
DELETE FROM doctor_unavailability WHERE doctor_id IN (SELECT id FROM demo_users);
DELETE FROM doctor_patient_assignment WHERE doctor_id IN (SELECT id FROM demo_users)
                                        OR patient_id IN (SELECT id FROM demo_patients);
DELETE FROM consent WHERE user_id IN (SELECT id FROM demo_users) OR patient_id IN (SELECT id FROM demo_patients);
DELETE FROM patient_link_request WHERE user_id IN (SELECT id FROM demo_users);
DELETE FROM verification_token WHERE user_id IN (SELECT id FROM demo_users);
DELETE FROM audit_log WHERE actor_id IN (SELECT id FROM demo_users) OR patient_id IN (SELECT id FROM demo_patients);
DELETE FROM patient WHERE id IN (SELECT id FROM demo_patients);
DELETE FROM doctor WHERE user_id IN (SELECT id FROM demo_users);
UPDATE system_setting SET updated_by = NULL WHERE updated_by IN (SELECT id FROM demo_users);
DELETE FROM users WHERE id IN (SELECT id FROM demo_users);

DO $$
DECLARE
    fk     RECORD;
    orphan BOOLEAN;
BEGIN
    FOR fk IN SELECT c.conrelid::regclass AS child, a.attname AS col, c.confrelid::regclass AS parent, b.attname AS ref
                FROM pg_constraint c
                JOIN pg_attribute a ON a.attrelid = c.conrelid AND a.attnum = c.conkey[1]
                JOIN pg_attribute b ON b.attrelid = c.confrelid AND b.attnum = c.confkey[1]
               WHERE c.contype = 'f' LOOP
        EXECUTE format('SELECT EXISTS (SELECT 1 FROM %s x WHERE x.%I IS NOT NULL AND NOT EXISTS (SELECT 1 FROM %s y WHERE y.%I = x.%I))',
                       fk.child, fk.col, fk.parent, fk.ref, fk.col) INTO orphan;
        IF orphan THEN
            RAISE EXCEPTION 'demo rows are still used by %.%: nothing was removed', fk.child, fk.col;
        END IF;
    END LOOP;
END
$$;

COMMIT;
\echo 'Demo data removed.'
