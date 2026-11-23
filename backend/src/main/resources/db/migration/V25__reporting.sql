-- Phase 7: reporting views for Metabase and the admin CSV export (approved plan §5, §6, §7; docs/reporting.md).
--
--   reporting            ADMIN: practice-wide aggregates. Read by metabase_ro (admin connection) and cabinet_app (export).
--   reporting_doctor     DOCTOR: the querying doctor's own statistics only. Read by reporting_doctor members.
--   reporting_secretary  SECRETARY: the querying secretary's own activity only. Read by reporting_secretary members.
--   reporting_private    the scope mapping and the shared base aggregates. Nobody but cabinet_owner can read it.
--
-- Every view is an aggregate, owned by cabinet_owner and run with its rights, so no reporting role has any privilege on
-- a base table. Scoped views keep the rows of the person mapped to current_user (the role running the query, also on a
-- connection that is already open) and are security barriers, so no condition written by the caller is evaluated
-- before that filter. Periods use an explicit AT TIME ZONE 'Africa/Tunis'. Amounts are integer millimes (or USD cents)
-- with an exact display column (millimes / 1000 as NUMERIC(14,3)). Rates are rounded to 4 decimals.
--
-- The group roles reporting_doctor and reporting_secretary need a superuser: they are created by
-- docker/postgres/init/02-reporting-roles.sh (or the same SQL run once by hand, docs/reporting.md).

-- The reporting schemas are database-wide: they are created by the migration of the default schema "public" only. A
-- Flyway run on another schema of the same database (the upgrade test MigrationIT) leaves them untouched.
DO $migration$
BEGIN
    IF current_schema() IS DISTINCT FROM 'public' THEN
        RAISE NOTICE 'V25: reporting schemas are created only by the migration of schema public; nothing to do in %',
            current_schema();
        RETURN;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'reporting_doctor')
       OR NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'reporting_secretary') THEN
        RAISE EXCEPTION 'roles reporting_doctor and reporting_secretary are missing: run the SQL of '
            'docker/postgres/init/02-reporting-roles.sh once as the Postgres superuser (docs/reporting.md), then restart';
    END IF;

    EXECUTE $ddl$

CREATE SCHEMA reporting;
CREATE SCHEMA reporting_doctor;
CREATE SCHEMA reporting_secretary;
CREATE SCHEMA reporting_private;
REVOKE ALL ON SCHEMA reporting, reporting_doctor, reporting_secretary, reporting_private FROM PUBLIC;

-- ===================================================================================================== scope mapping

-- One row per personal reporting role, written only by the superuser scripts (add/remove-metabase-user.sh).
CREATE TABLE reporting_private.metabase_scope (
    pg_role     NAME         PRIMARY KEY,
    user_id     UUID         NOT NULL REFERENCES users (id),
    kind        VARCHAR(10)  NOT NULL,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT metabase_scope_user_uq UNIQUE (user_id),
    CONSTRAINT metabase_scope_kind_check CHECK (kind IN ('DOCTOR', 'SECRETARY')),
    CONSTRAINT metabase_scope_role_check CHECK (
        (kind = 'DOCTOR' AND pg_role ~ '^mb_doc_[0-9a-f]{8}$')
        OR (kind = 'SECRETARY' AND pg_role ~ '^mb_sec_[0-9a-f]{8}$'))
);
REVOKE ALL ON reporting_private.metabase_scope FROM PUBLIC;

-- The mappings still in force: the account is enabled and still has the role of the mapping.
CREATE VIEW reporting_private.active_scope AS
SELECT s.pg_role, s.user_id, s.kind
  FROM reporting_private.metabase_scope s
  JOIN users u ON u.id = s.user_id
 WHERE u.enabled AND u.role = s.kind;

-- ===================================================================================================== base aggregates
-- Shared by the ADMIN views (with doctor_id) and the scoped views (filtered, without it). Not readable by any reporting
-- role.

CREATE VIEW reporting_private.appointments_daily AS
SELECT (a.start_at AT TIME ZONE 'Africa/Tunis')::date AS day,
       a.doctor_id,
       a.status,
       count(*) AS appointments
  FROM appointment a
 GROUP BY 1, 2, 3;

CREATE VIEW reporting_private.appointment_outcomes_monthly AS
SELECT t.month, t.doctor_id, t.booked, t.completed, t.no_show, t.cancelled,
       round(t.no_show::numeric / nullif(t.completed + t.no_show, 0), 4) AS no_show_rate,
       round(t.cancelled::numeric / nullif(t.booked, 0), 4) AS cancellation_rate
  FROM (SELECT date_trunc('month', a.start_at AT TIME ZONE 'Africa/Tunis')::date AS month,
               a.doctor_id,
               count(*) AS booked,
               count(*) FILTER (WHERE a.status = 'TERMINE') AS completed,
               count(*) FILTER (WHERE a.status = 'ABSENT') AS no_show,
               count(*) FILTER (WHERE a.status = 'ANNULE') AS cancelled
          FROM appointment a
         GROUP BY 1, 2) t;

-- Lead time = start of the appointment minus the moment it was booked, in hours (never negative).
CREATE VIEW reporting_private.booking_lead_time_monthly AS
SELECT date_trunc('month', a.start_at AT TIME ZONE 'Africa/Tunis')::date AS month,
       a.doctor_id,
       count(*) AS appointments,
       round((percentile_cont(0.5) WITHIN GROUP (
           ORDER BY greatest(extract(epoch FROM a.start_at - a.created_at), 0) / 3600))::numeric, 2) AS median_lead_hours,
       round((percentile_cont(0.9) WITHIN GROUP (
           ORDER BY greatest(extract(epoch FROM a.start_at - a.created_at), 0) / 3600))::numeric, 2) AS p90_lead_hours
  FROM appointment a
 GROUP BY 1, 2;

-- Weekly workload per doctor (ISO weeks, Monday in Africa/Tunis). booked_minutes: appointments that are not cancelled.
-- working_minutes: the doctor's weekly working hours (local times) minus unavailability periods. The working-hours
-- template has no history, so the current template is applied to every week (docs/reporting.md, "Limits").
CREATE VIEW reporting_private.workload_weekly AS
WITH bounds AS (
    SELECT date_trunc('week', min(start_at) AT TIME ZONE 'Africa/Tunis') AS first_week,
           date_trunc('week', greatest(max(start_at), now()) AT TIME ZONE 'Africa/Tunis') AS last_week
      FROM appointment
), weeks AS (
    SELECT w::date AS week,
           (w::date::timestamp AT TIME ZONE 'Africa/Tunis') AS week_start,
           ((w::date + 7)::timestamp AT TIME ZONE 'Africa/Tunis') AS week_end
      FROM bounds, generate_series(bounds.first_week, bounds.last_week, INTERVAL '1 week') AS w
), work AS (
    SELECT h.doctor_id, w.week, w.week_start, w.week_end,
           range_agg(tstzrange(((w.week + h.day_of_week - 1) + h.start_time) AT TIME ZONE 'Africa/Tunis',
                               ((w.week + h.day_of_week - 1) + h.end_time) AT TIME ZONE 'Africa/Tunis', '[)')) AS ranges
      FROM weeks w
      CROSS JOIN doctor_working_hours h
     GROUP BY h.doctor_id, w.week, w.week_start, w.week_end
), available AS (
    SELECT k.doctor_id, k.week,
           k.ranges - coalesce((SELECT range_agg(tstzrange(u.start_at, u.end_at, '[)'))
                                  FROM doctor_unavailability u
                                 WHERE u.doctor_id = k.doctor_id
                                   AND u.start_at < k.week_end AND u.end_at > k.week_start),
                               '{}'::tstzmultirange) AS ranges
      FROM work k
), working AS (
    SELECT v.doctor_id, v.week,
           coalesce((SELECT sum(extract(epoch FROM upper(r) - lower(r))) FROM unnest(v.ranges) AS r), 0) / 60
               AS working_minutes
      FROM available v
), booked AS (
    SELECT a.doctor_id, date_trunc('week', a.start_at AT TIME ZONE 'Africa/Tunis')::date AS week,
           sum(extract(epoch FROM a.end_at - a.start_at)) / 60 AS booked_minutes
      FROM appointment a
     WHERE a.status <> 'ANNULE'
     GROUP BY 1, 2
)
SELECT coalesce(b.week, g.week) AS week,
       coalesce(b.doctor_id, g.doctor_id) AS doctor_id,
       coalesce(b.booked_minutes, 0)::bigint AS booked_minutes,
       coalesce(g.working_minutes, 0)::bigint AS working_minutes,
       round(coalesce(b.booked_minutes, 0) / nullif(g.working_minutes, 0), 4) AS utilisation_rate
  FROM booked b
  FULL JOIN working g ON g.doctor_id = b.doctor_id AND g.week = b.week
 WHERE coalesce(b.booked_minutes, 0) > 0 OR coalesce(g.working_minutes, 0) > 0;

CREATE VIEW reporting_private.clinical_activity_monthly AS
SELECT e.month, e.doctor_id,
       count(*) FILTER (WHERE e.kind = 'CONSULTATION_FINALIZED') AS consultations_finalized,
       count(*) FILTER (WHERE e.kind = 'CONSULTATION_DRAFT') AS consultation_drafts,
       count(*) FILTER (WHERE e.kind = 'PRESCRIPTION_ISSUED') AS prescriptions_issued,
       count(*) FILTER (WHERE e.kind = 'PRESCRIPTION_CANCELLED') AS prescriptions_cancelled,
       count(*) FILTER (WHERE e.kind = 'DOCUMENT_UPLOADED') AS documents_uploaded
  FROM (SELECT date_trunc('month', c.finalized_at AT TIME ZONE 'Africa/Tunis')::date AS month, c.doctor_id,
               'CONSULTATION_FINALIZED' AS kind
          FROM consultation c WHERE c.status = 'FINALIZED'
        UNION ALL
        SELECT date_trunc('month', c.created_at AT TIME ZONE 'Africa/Tunis')::date, c.doctor_id, 'CONSULTATION_DRAFT'
          FROM consultation c WHERE c.status = 'DRAFT'
        UNION ALL
        SELECT date_trunc('month', p.issued_at AT TIME ZONE 'Africa/Tunis')::date, p.doctor_id, 'PRESCRIPTION_ISSUED'
          FROM prescription p
        UNION ALL
        SELECT date_trunc('month', p.cancelled_at AT TIME ZONE 'Africa/Tunis')::date, p.doctor_id,
               'PRESCRIPTION_CANCELLED'
          FROM prescription p WHERE p.status = 'CANCELLED'
        UNION ALL
        SELECT date_trunc('month', m.uploaded_at AT TIME ZONE 'Africa/Tunis')::date, m.uploaded_by, 'DOCUMENT_UPLOADED'
          FROM medical_document m WHERE m.uploader_role = 'DOCTOR') e
 GROUP BY 1, 2;

-- Secretary-attributable actions (actor columns of plan §5.3), per actor and month of the action.
CREATE VIEW reporting_private.actor_activity_monthly AS
SELECT e.actor_id, e.month,
       count(*) FILTER (WHERE e.kind = 'BOOKING_CREATED') AS bookings_created,
       count(*) FILTER (WHERE e.kind = 'RESCHEDULE') AS reschedules,
       count(*) FILTER (WHERE e.kind = 'CANCELLATION') AS cancellations,
       count(*) FILTER (WHERE e.kind = 'OTHER_STATUS_CHANGE') AS other_status_changes,
       count(*) FILTER (WHERE e.kind = 'INVOICE_CREATED') AS invoices_created,
       count(*) FILTER (WHERE e.kind = 'INVOICE_ISSUED') AS invoices_issued,
       count(*) FILTER (WHERE e.kind = 'INVOICE_CANCELLED') AS invoices_cancelled,
       count(*) FILTER (WHERE e.kind = 'DESK_PAYMENT') AS desk_payments_recorded
  FROM (SELECT a.created_by AS actor_id,
               date_trunc('month', a.created_at AT TIME ZONE 'Africa/Tunis')::date AS month, 'BOOKING_CREATED' AS kind
          FROM appointment a WHERE a.created_by IS NOT NULL
        UNION ALL
        SELECT c.changed_by, date_trunc('month', c.changed_at AT TIME ZONE 'Africa/Tunis')::date,
               CASE WHEN c.change_type = 'RESCHEDULED' THEN 'RESCHEDULE'
                    WHEN c.new_status = 'ANNULE' THEN 'CANCELLATION'
                    ELSE 'OTHER_STATUS_CHANGE' END
          FROM appointment_change c
         WHERE c.changed_by IS NOT NULL
           AND (c.change_type = 'RESCHEDULED'
                OR (c.change_type = 'STATUS_CHANGED' AND c.new_status IN ('ANNULE', 'TERMINE', 'ABSENT')))
        UNION ALL
        SELECT i.created_by, date_trunc('month', i.created_at AT TIME ZONE 'Africa/Tunis')::date, 'INVOICE_CREATED'
          FROM invoice i
        UNION ALL
        SELECT v.actor_id, date_trunc('month', v.occurred_at AT TIME ZONE 'Africa/Tunis')::date,
               CASE v.type WHEN 'ISSUED' THEN 'INVOICE_ISSUED' ELSE 'INVOICE_CANCELLED' END
          FROM invoice_event v WHERE v.actor_id IS NOT NULL AND v.type IN ('ISSUED', 'CANCELLED')
        UNION ALL
        SELECT p.recorded_by, date_trunc('month', p.created_at AT TIME ZONE 'Africa/Tunis')::date, 'DESK_PAYMENT'
          FROM payment p WHERE p.method <> 'STRIPE_CHECKOUT' AND p.recorded_by IS NOT NULL) e
 GROUP BY 1, 2;

CREATE VIEW reporting_private.notifications_monthly AS
SELECT date_trunc('month', n.created_at AT TIME ZONE 'Africa/Tunis')::date AS month,
       n.type,
       n.status,
       count(*) AS notifications,
       sum(n.attempts) AS delivery_attempts
  FROM notification n
 GROUP BY 1, 2, 3;

-- ===================================================================================================== ADMIN views

-- Staff directory (D2: doctors by name in ADMIN views). Doctors are staff, not patients.
CREATE VIEW reporting.doctors AS
SELECT d.user_id AS doctor_id,
       'Dr ' || u.first_name || ' ' || u.last_name AS display_name,
       d.specialty,
       d.appointment_duration_minutes,
       (u.enabled AND u.role = 'DOCTOR') AS enabled
  FROM doctor d
  JOIN users u ON u.id = d.user_id;

CREATE VIEW reporting.appointments_daily AS
SELECT day, doctor_id, status, appointments FROM reporting_private.appointments_daily;

CREATE VIEW reporting.appointment_outcomes_monthly AS
SELECT month, doctor_id, booked, completed, no_show, cancelled, no_show_rate, cancellation_rate
  FROM reporting_private.appointment_outcomes_monthly;

CREATE VIEW reporting.booking_lead_time_monthly AS
SELECT month, doctor_id, appointments, median_lead_hours, p90_lead_hours
  FROM reporting_private.booking_lead_time_monthly;

CREATE VIEW reporting.doctor_workload_weekly AS
SELECT week, doctor_id, booked_minutes, working_minutes, utilisation_rate FROM reporting_private.workload_weekly;

-- Reschedules per month of the change, attributed to the doctor the appointment was moved to.
CREATE VIEW reporting.reschedules_monthly AS
SELECT date_trunc('month', c.changed_at AT TIME ZONE 'Africa/Tunis')::date AS month,
       c.new_doctor_id AS doctor_id,
       count(*) AS reschedules,
       count(*) FILTER (WHERE c.previous_doctor_id IS DISTINCT FROM c.new_doctor_id) AS doctor_changes
  FROM appointment_change c
 WHERE c.change_type = 'RESCHEDULED'
 GROUP BY 1, 2;

-- New patient files per month of creation; online account and active flags as they are now.
CREATE VIEW reporting.patients_monthly AS
SELECT date_trunc('month', p.created_at AT TIME ZONE 'Africa/Tunis')::date AS month,
       count(*) AS new_files,
       count(*) FILTER (WHERE p.user_id IS NOT NULL) AS with_online_account,
       count(*) FILTER (WHERE NOT p.active) AS inactive
  FROM patient p
 GROUP BY 1;

-- Age today (Africa/Tunis) of all patient files, in bands. k = 5: a band below 5 has a NULL count and suppressed = true.
-- Complementary suppression: when exactly one band is suppressed, the smallest other band is suppressed too, so that
-- the hidden count cannot be derived from the total number of files (sum of reporting.patients_monthly.new_files).
CREATE VIEW reporting.patient_age_bands AS
WITH bands (band_order, age_band, min_age, max_age) AS (
    VALUES (1, '0-17', 0, 17), (2, '18-29', 18, 29), (3, '30-44', 30, 44), (4, '45-59', 45, 59),
           (5, '60-74', 60, 74), (6, '75+', 75, 1000)
), ages AS (
    SELECT date_part('year', age((now() AT TIME ZONE 'Africa/Tunis')::date, p.birth_date))::int AS age
      FROM patient p
), counted AS (
    SELECT b.band_order, b.age_band, count(a.age) AS n
      FROM bands b
      LEFT JOIN ages a ON a.age BETWEEN b.min_age AND b.max_age
     GROUP BY b.band_order, b.age_band
), ranked AS (
    SELECT c.*, (c.n < 5) AS small,
           count(*) FILTER (WHERE c.n < 5) OVER () AS small_bands,
           row_number() OVER (PARTITION BY (c.n < 5) ORDER BY c.n, c.band_order) AS rank_in_group
      FROM counted c
)
SELECT band_order, age_band,
       CASE WHEN small OR (small_bands = 1 AND rank_in_group = 1) THEN NULL ELSE n END AS patients,
       (small OR (small_bands = 1 AND rank_in_group = 1)) AS suppressed
  FROM ranked
 ORDER BY band_order;

CREATE VIEW reporting.notifications_monthly AS
SELECT month, type, status, notifications, delivery_attempts FROM reporting_private.notifications_monthly;

CREATE VIEW reporting.medical_activity_monthly AS
SELECT month, doctor_id, consultations_finalized, consultation_drafts, prescriptions_issued, prescriptions_cancelled,
       documents_uploaded
  FROM reporting_private.clinical_activity_monthly;

-- Invoices per month of issue (drafts have no issue date and are not counted). invoiced: issued invoices that are not
-- cancelled; paid and outstanding as they are now.
CREATE VIEW reporting.invoicing_monthly AS
SELECT t.month, t.doctor_id, t.invoices_issued, t.invoices_cancelled,
       t.invoiced_millimes, (t.invoiced_millimes::numeric / 1000)::numeric(14, 3) AS invoiced_tnd,
       t.paid_millimes, (t.paid_millimes::numeric / 1000)::numeric(14, 3) AS paid_tnd,
       t.outstanding_millimes, (t.outstanding_millimes::numeric / 1000)::numeric(14, 3) AS outstanding_tnd,
       t.cancelled_millimes, (t.cancelled_millimes::numeric / 1000)::numeric(14, 3) AS cancelled_tnd
  FROM (SELECT date_trunc('month', i.issued_at AT TIME ZONE 'Africa/Tunis')::date AS month,
               i.doctor_id,
               count(*) AS invoices_issued,
               count(*) FILTER (WHERE i.status = 'CANCELLED') AS invoices_cancelled,
               coalesce(sum(i.total) FILTER (WHERE i.status <> 'CANCELLED'), 0)::bigint AS invoiced_millimes,
               coalesce(sum(i.paid_total) FILTER (WHERE i.status <> 'CANCELLED'), 0)::bigint AS paid_millimes,
               coalesce(sum(i.total - i.paid_total) FILTER (WHERE i.status = 'ISSUED'), 0)::bigint
                   AS outstanding_millimes,
               coalesce(sum(i.total) FILTER (WHERE i.status = 'CANCELLED'), 0)::bigint AS cancelled_millimes
          FROM invoice i
         WHERE i.issued_at IS NOT NULL
         GROUP BY 1, 2) t;

-- Payments per month of payment and method. collected excludes corrected (neutralised) payments, which are counted apart.
CREATE VIEW reporting.payments_monthly AS
SELECT t.month, t.method, t.payments, t.collected_millimes,
       (t.collected_millimes::numeric / 1000)::numeric(14, 3) AS collected_tnd,
       t.corrected_payments, t.corrected_millimes,
       (t.corrected_millimes::numeric / 1000)::numeric(14, 3) AS corrected_tnd
  FROM (SELECT date_trunc('month', p.paid_at AT TIME ZONE 'Africa/Tunis')::date AS month,
               p.method,
               count(*) FILTER (WHERE pc.id IS NULL) AS payments,
               coalesce(sum(p.amount) FILTER (WHERE pc.id IS NULL), 0)::bigint AS collected_millimes,
               count(pc.id) AS corrected_payments,
               coalesce(sum(p.amount) FILTER (WHERE pc.id IS NOT NULL), 0)::bigint AS corrected_millimes
          FROM payment p
          LEFT JOIN payment_correction pc ON pc.payment_id = p.id
         GROUP BY 1, 2) t;

-- Outstanding balance of issued, unpaid invoices today (Africa/Tunis), by days since issue. Cancelled and paid invoices
-- are not receivables. Every bucket is listed, also when empty.
CREATE VIEW reporting.receivables_aging AS
WITH buckets (bucket_order, bucket, min_days, max_days) AS (
    VALUES (1, '0-30', 0, 30), (2, '31-60', 31, 60), (3, '61-90', 61, 90), (4, '91+', 91, 1000000)
), open_invoices AS (
    SELECT greatest((now() AT TIME ZONE 'Africa/Tunis')::date - (i.issued_at AT TIME ZONE 'Africa/Tunis')::date, 0)
               AS age_days,
           i.total - i.paid_total AS outstanding
      FROM invoice i
     WHERE i.status = 'ISSUED'
)
SELECT b.bucket_order, b.bucket,
       count(o.outstanding) AS invoices,
       coalesce(sum(o.outstanding), 0)::bigint AS outstanding_millimes,
       (coalesce(sum(o.outstanding), 0)::numeric / 1000)::numeric(14, 3) AS outstanding_tnd
  FROM buckets b
  LEFT JOIN open_invoices o ON o.age_days BETWEEN b.min_days AND b.max_days
 GROUP BY b.bucket_order, b.bucket
 ORDER BY b.bucket_order;

-- Stripe Checkout (test mode) per month: credited online payments in TND millimes and the USD cents actually charged
-- (nominal 1:1 rule), and checkout attempts by outcome (month the attempt was created).
CREATE VIEW reporting.online_payments_monthly AS
WITH paid AS (
    SELECT date_trunc('month', p.paid_at AT TIME ZONE 'Africa/Tunis')::date AS month,
           count(*) AS payments,
           sum(p.amount)::bigint AS amount_millimes,
           sum(p.provider_amount)::bigint AS provider_amount_cents
      FROM payment p
     WHERE p.method = 'STRIPE_CHECKOUT'
     GROUP BY 1
), attempts AS (
    SELECT date_trunc('month', s.created_at AT TIME ZONE 'Africa/Tunis')::date AS month,
           count(*) AS checkout_attempts,
           count(*) FILTER (WHERE s.status = 'COMPLETED') AS attempts_completed,
           count(*) FILTER (WHERE s.status = 'EXPIRED') AS attempts_expired,
           count(*) FILTER (WHERE s.status = 'FAILED') AS attempts_failed,
           count(*) FILTER (WHERE s.status IN ('CREATING', 'OPEN', 'EXPIRING')) AS attempts_open
      FROM stripe_checkout_session s
     GROUP BY 1
)
SELECT coalesce(p.month, a.month) AS month,
       coalesce(p.payments, 0) AS payments,
       coalesce(p.amount_millimes, 0) AS amount_millimes,
       (coalesce(p.amount_millimes, 0)::numeric / 1000)::numeric(14, 3) AS amount_tnd,
       coalesce(p.provider_amount_cents, 0) AS provider_amount_cents,
       (coalesce(p.provider_amount_cents, 0)::numeric / 100)::numeric(14, 2) AS provider_amount_usd,
       coalesce(a.checkout_attempts, 0) AS checkout_attempts,
       coalesce(a.attempts_completed, 0) AS attempts_completed,
       coalesce(a.attempts_expired, 0) AS attempts_expired,
       coalesce(a.attempts_failed, 0) AS attempts_failed,
       coalesce(a.attempts_open, 0) AS attempts_open
  FROM paid p
  FULL JOIN attempts a ON a.month = p.month;

-- ===================================================================================================== DOCTOR views
-- Rows of the doctor mapped to current_user only; no doctor_id column, no amounts.

CREATE VIEW reporting_doctor.my_appointments_daily WITH (security_barrier) AS
SELECT b.day, b.status, b.appointments
  FROM reporting_private.appointments_daily b
  JOIN reporting_private.active_scope s
    ON s.pg_role = current_user AND s.kind = 'DOCTOR' AND s.user_id = b.doctor_id;

CREATE VIEW reporting_doctor.my_appointment_outcomes_monthly WITH (security_barrier) AS
SELECT b.month, b.booked, b.completed, b.no_show, b.cancelled, b.no_show_rate, b.cancellation_rate
  FROM reporting_private.appointment_outcomes_monthly b
  JOIN reporting_private.active_scope s
    ON s.pg_role = current_user AND s.kind = 'DOCTOR' AND s.user_id = b.doctor_id;

CREATE VIEW reporting_doctor.my_booking_lead_time_monthly WITH (security_barrier) AS
SELECT b.month, b.appointments, b.median_lead_hours, b.p90_lead_hours
  FROM reporting_private.booking_lead_time_monthly b
  JOIN reporting_private.active_scope s
    ON s.pg_role = current_user AND s.kind = 'DOCTOR' AND s.user_id = b.doctor_id;

CREATE VIEW reporting_doctor.my_workload_weekly WITH (security_barrier) AS
SELECT b.week, b.booked_minutes, b.working_minutes, b.utilisation_rate
  FROM reporting_private.workload_weekly b
  JOIN reporting_private.active_scope s
    ON s.pg_role = current_user AND s.kind = 'DOCTOR' AND s.user_id = b.doctor_id;

CREATE VIEW reporting_doctor.my_clinical_activity_monthly WITH (security_barrier) AS
SELECT b.month, b.consultations_finalized, b.consultation_drafts, b.prescriptions_issued, b.prescriptions_cancelled
  FROM reporting_private.clinical_activity_monthly b
  JOIN reporting_private.active_scope s
    ON s.pg_role = current_user AND s.kind = 'DOCTOR' AND s.user_id = b.doctor_id;

-- ===================================================================================================== SECRETARY views
-- Own actions of the secretary mapped to current_user (counts only, D13), and practice-wide notification delivery (D12).

CREATE VIEW reporting_secretary.my_booking_activity_monthly WITH (security_barrier) AS
SELECT b.month, b.bookings_created, b.reschedules, b.cancellations, b.other_status_changes
  FROM reporting_private.actor_activity_monthly b
  JOIN reporting_private.active_scope s
    ON s.pg_role = current_user AND s.kind = 'SECRETARY' AND s.user_id = b.actor_id
 WHERE b.bookings_created + b.reschedules + b.cancellations + b.other_status_changes > 0;

CREATE VIEW reporting_secretary.my_billing_activity_monthly WITH (security_barrier) AS
SELECT b.month, b.invoices_created, b.invoices_issued, b.invoices_cancelled, b.desk_payments_recorded
  FROM reporting_private.actor_activity_monthly b
  JOIN reporting_private.active_scope s
    ON s.pg_role = current_user AND s.kind = 'SECRETARY' AND s.user_id = b.actor_id
 WHERE b.invoices_created + b.invoices_issued + b.invoices_cancelled + b.desk_payments_recorded > 0;

-- Practice-wide, but still only for a secretary role with a mapping in force (cut at once on revocation).
CREATE VIEW reporting_secretary.notifications_monthly WITH (security_barrier) AS
SELECT b.month, b.type, b.status, b.notifications, b.delivery_attempts
  FROM reporting_private.notifications_monthly b
 WHERE EXISTS (SELECT 1 FROM reporting_private.active_scope s
                WHERE s.pg_role = current_user AND s.kind = 'SECRETARY');

-- ===================================================================================================== privileges
-- Each view is granted explicitly; no default privileges are added for any reporting role.

GRANT USAGE ON SCHEMA reporting TO metabase_ro, cabinet_app;
GRANT SELECT ON reporting.doctors, reporting.appointments_daily, reporting.appointment_outcomes_monthly,
    reporting.booking_lead_time_monthly, reporting.doctor_workload_weekly, reporting.reschedules_monthly,
    reporting.patients_monthly, reporting.patient_age_bands, reporting.notifications_monthly,
    reporting.medical_activity_monthly, reporting.invoicing_monthly, reporting.payments_monthly,
    reporting.receivables_aging, reporting.online_payments_monthly
    TO metabase_ro, cabinet_app;

GRANT USAGE ON SCHEMA reporting_doctor TO reporting_doctor;
GRANT SELECT ON reporting_doctor.my_appointments_daily, reporting_doctor.my_appointment_outcomes_monthly,
    reporting_doctor.my_booking_lead_time_monthly, reporting_doctor.my_workload_weekly,
    reporting_doctor.my_clinical_activity_monthly
    TO reporting_doctor;

GRANT USAGE ON SCHEMA reporting_secretary TO reporting_secretary;
GRANT SELECT ON reporting_secretary.my_booking_activity_monthly, reporting_secretary.my_billing_activity_monthly,
    reporting_secretary.notifications_monthly
    TO reporting_secretary;

    $ddl$;
END
$migration$;
