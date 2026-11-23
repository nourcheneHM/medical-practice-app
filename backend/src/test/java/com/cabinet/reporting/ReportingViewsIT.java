package com.cabinet.reporting;

import static org.assertj.core.api.Assertions.assertThat;

import com.cabinet.common.security.Role;
import com.cabinet.patient.domain.Patient;
import com.cabinet.support.ReportingTestSupport;
import com.cabinet.user.domain.UserAccount;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * Approved plan §11.4: no identifiers, exact money on hand-computed fixtures, secretary actor attribution, Africa/Tunis
 * periods independent of the session time zone, k = 5 suppression. Practice-wide views are checked in an isolated
 * snapshot (a rolled-back superuser transaction holding only the fixtures).
 */
class ReportingViewsIT extends ReportingTestSupport {

    private static final List<String> FINANCE_TABLES = List.of("payment_correction", "payment",
            "stripe_checkout_session", "invoice_event", "invoice_line", "invoice");

    // ------------------------------------------------------------------ identifiers

    /** Column names that would identify a patient, an account or carry free text. */
    private static final Pattern FORBIDDEN = Pattern.compile(
            "patient_id|user_id|actor_id|.*email.*|.*phone.*|.*address.*|.*birth.*|.*file_number.*|first_name|last_name"
                    + "|number|reason|notes?|content|title|.*filename.*|diagnosis|summary|ip|id");

    @Test
    void noViewExposesAPatientIdentifierAndScopedViewsExposeNoIdAtAll() throws Exception {
        try (Connection su = superuser()) {
            List<Map<String, Object>> columns = rows(su, """
                    SELECT c.table_schema AS s, c.table_name AS t, c.column_name AS col, c.data_type AS type
                      FROM information_schema.columns c
                      JOIN information_schema.views v ON v.table_schema = c.table_schema AND v.table_name = c.table_name
                     WHERE c.table_schema IN ('reporting', 'reporting_doctor', 'reporting_secretary')
                    """);
            assertThat(columns).hasSizeGreaterThan(80);
            for (Map<String, Object> c : columns) {
                String where = c.get("s") + "." + c.get("t") + "." + c.get("col");
                String col = (String) c.get("col");
                assertThat(FORBIDDEN.matcher(col).matches()).as(where).isFalse();
                if ("reporting".equals(c.get("s"))) {
                    if ("uuid".equals(c.get("type"))) {
                        assertThat(col).as(where).isEqualTo("doctor_id");
                    }
                    if (col.contains("name")) {
                        assertThat(where).isEqualTo("reporting.doctors.display_name");
                    }
                } else {
                    assertThat(col).as(where).doesNotEndWith("_id").doesNotContain("name");
                    assertThat(c.get("type")).as(where).isNotEqualTo("uuid");
                }
            }
        }
    }

    // ------------------------------------------------------------------ time zone

    @Test
    void monthsAndDaysAreAfricaTunisWhateverTheSessionTimeZone() throws Exception {
        UserAccount dr = doctor();
        Patient patient = patientProfile();
        appointment(dr, patient, Instant.parse("2025-01-31T22:30:00Z"), "TERMINE"); // 23:30 on 31 Jan in Tunis
        appointment(dr, patient, Instant.parse("2025-01-31T23:30:00Z"), "TERMINE"); // 00:30 on 1 Feb in Tunis
        Provisioned p = provision(dr);
        try (Connection mb = connectAs(METABASE); Connection own = open(p)) {
            for (String zone : List.of("UTC", "Pacific/Kiritimati", "America/Los_Angeles", "Africa/Tunis")) {
                exec(mb, "SET TIME ZONE '" + zone + "'");
                exec(own, "SET TIME ZONE '" + zone + "'");
                assertThat(rows(mb, "SELECT month::text AS m, booked FROM reporting.appointment_outcomes_monthly "
                        + "WHERE doctor_id = '" + dr.getId() + "' ORDER BY month"))
                        .as(zone).containsExactly(Map.of("m", "2025-01-01", "booked", 1L),
                                Map.of("m", "2025-02-01", "booked", 1L));
                assertThat(rows(own, "SELECT day::text AS d, appointments FROM reporting_doctor.my_appointments_daily "
                        + "ORDER BY day"))
                        .as(zone).containsExactly(Map.of("d", "2025-01-31", "appointments", 1L),
                                Map.of("d", "2025-02-01", "appointments", 1L));
            }
        }
    }

    // ------------------------------------------------------------------ doctor statistics

    @Test
    void doctorStatisticsMatchHandComputedFigures() throws Exception {
        UserAccount dr = doctor();
        Patient patient = patientProfile();
        // Monday 10 March 2025, working 08:00-12:00 (240 min), unavailable 09:00-10:00 -> 180 working minutes.
        jdbc.update("INSERT INTO doctor_working_hours (doctor_id, day_of_week, start_time, end_time) "
                + "VALUES (?, 1, '08:00', '12:00')", dr.getId());
        jdbc.update("INSERT INTO doctor_unavailability (doctor_id, start_at, end_at) VALUES (?, ?, ?)", dr.getId(),
                Timestamp.from(Instant.parse("2025-03-10T08:00:00Z")),
                Timestamp.from(Instant.parse("2025-03-10T09:00:00Z")));
        appointment(dr, patient, Instant.parse("2025-03-10T09:00:00Z"), "TERMINE"); // 10:00 Tunis, booked 2 days before
        appointment(dr, patient, Instant.parse("2025-03-10T09:30:00Z"), "TERMINE");
        appointment(dr, patient, Instant.parse("2025-03-11T09:30:00Z"), "ANNULE"); // not booked time

        UUID c1 = consultation(dr, patient, "FINALIZED", Instant.parse("2025-03-10T10:00:00Z"));
        consultation(dr, patient, "FINALIZED", Instant.parse("2025-03-10T10:30:00Z"));
        consultation(dr, patient, "DRAFT", Instant.parse("2025-03-12T10:00:00Z"));
        prescription(c1, dr, patient, Instant.parse("2025-03-10T10:05:00Z"), false);
        prescription(c1, dr, patient, Instant.parse("2025-03-10T10:06:00Z"), true);

        Provisioned p = provision(dr);
        try (Connection own = open(p)) {
            assertThat(rows(own, "SELECT booked_minutes, working_minutes, utilisation_rate "
                    + "FROM reporting_doctor.my_workload_weekly WHERE week = DATE '2025-03-10'"))
                    .containsExactly(Map.of("booked_minutes", 60L, "working_minutes", 180L,
                            "utilisation_rate", new BigDecimal("0.3333")));
            assertThat(rows(own, "SELECT booked, completed, no_show, cancelled, no_show_rate, cancellation_rate "
                    + "FROM reporting_doctor.my_appointment_outcomes_monthly WHERE month = DATE '2025-03-01'"))
                    .containsExactly(Map.of("booked", 3L, "completed", 2L, "no_show", 0L, "cancelled", 1L,
                            "no_show_rate", new BigDecimal("0.0000"), "cancellation_rate", new BigDecimal("0.3333")));
            assertThat(rows(own, "SELECT appointments, median_lead_hours, p90_lead_hours "
                    + "FROM reporting_doctor.my_booking_lead_time_monthly WHERE month = DATE '2025-03-01'"))
                    .containsExactly(Map.of("appointments", 3L, "median_lead_hours", new BigDecimal("48.00"),
                            "p90_lead_hours", new BigDecimal("48.00")));
            assertThat(rows(own, "SELECT consultations_finalized, consultation_drafts, prescriptions_issued, "
                    + "prescriptions_cancelled FROM reporting_doctor.my_clinical_activity_monthly "
                    + "WHERE month = DATE '2025-03-01'"))
                    .containsExactly(Map.of("consultations_finalized", 2L, "consultation_drafts", 1L,
                            "prescriptions_issued", 2L, "prescriptions_cancelled", 1L));
        }
    }

    private UUID consultation(UserAccount dr, Patient patient, String status, Instant at) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO consultation (id, patient_id, doctor_id, consulted_at, status, finalized_at, "
                        + "created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)", id, patient.getId(), dr.getId(),
                Timestamp.from(at), status, "FINALIZED".equals(status) ? Timestamp.from(at) : null, Timestamp.from(at),
                Timestamp.from(at));
        return id;
    }

    private void prescription(UUID consultation, UserAccount dr, Patient patient, Instant at, boolean cancelled) {
        jdbc.update("INSERT INTO prescription (id, consultation_id, patient_id, doctor_id, issued_at, content, status, "
                        + "cancelled_by, cancelled_at) VALUES (?, ?, ?, ?, ?, 'v2:k1:fixture', ?, ?, ?)",
                UUID.randomUUID(), consultation, patient.getId(), dr.getId(), Timestamp.from(at),
                cancelled ? "CANCELLED" : "ACTIVE", cancelled ? dr.getId() : null,
                cancelled ? Timestamp.from(at.plusSeconds(60)) : null);
    }

    // ------------------------------------------------------------------ money

    @Test
    void invoicingIsExactPerDoctorAndExcludesCancelledInvoices() throws Exception {
        Billed paidInPart = issued("120.500");
        pay(paidInPart.invoiceId(), "CASH", "20.250");
        Billed cancelled = issued("80.000");
        cancel(cancelled.invoiceId());
        UUID doctorA = doctorOf(paidInPart.invoiceId());
        UUID doctorB = doctorOf(cancelled.invoiceId());

        String sql = "SELECT invoices_issued, invoices_cancelled, invoiced_millimes, invoiced_tnd, paid_millimes, "
                + "paid_tnd, outstanding_millimes, outstanding_tnd, cancelled_millimes, cancelled_tnd "
                + "FROM reporting.invoicing_monthly WHERE doctor_id = '%s'";
        try (Connection mb = connectAs(METABASE)) {
            assertThat(rows(mb, sql.formatted(doctorA))).containsExactly(Map.of("invoices_issued", 1L,
                    "invoices_cancelled", 0L, "invoiced_millimes", 120500L, "invoiced_tnd", new BigDecimal("120.500"),
                    "paid_millimes", 20250L, "paid_tnd", new BigDecimal("20.250"), "outstanding_millimes", 100250L,
                    "outstanding_tnd", new BigDecimal("100.250"), "cancelled_millimes", 0L,
                    "cancelled_tnd", new BigDecimal("0.000")));
            assertThat(rows(mb, sql.formatted(doctorB))).containsExactly(Map.of("invoices_issued", 1L,
                    "invoices_cancelled", 1L, "invoiced_millimes", 0L, "invoiced_tnd", new BigDecimal("0.000"),
                    "paid_millimes", 0L, "paid_tnd", new BigDecimal("0.000"), "outstanding_millimes", 0L,
                    "outstanding_tnd", new BigDecimal("0.000"), "cancelled_millimes", 80000L,
                    "cancelled_tnd", new BigDecimal("80.000")));
        }
    }

    private UUID doctorOf(UUID invoiceId) {
        return jdbc.queryForObject("SELECT doctor_id FROM invoice WHERE id = ?", UUID.class, invoiceId);
    }

    @Test
    void paymentsReceivablesAndOnlinePaymentsAreExact() throws Exception {
        inIsolatedSnapshot(FINANCE_TABLES, c -> {
            UUID inv1 = invoice(c, "ISSUED", 100_000, 30_000, "10 days");
            UUID inv2 = invoice(c, "ISSUED", 50_000, 0, "45 days");
            invoice(c, "ISSUED", 12_345, 0, "200 days");
            invoice(c, "CANCELLED", 99_999, 0, "100 days");
            UUID inv5 = invoice(c, "PAID", 20_000, 20_000, "5 days");

            String june = "2025-06-15 10:00:00+01";
            deskPayment(c, inv1, "CASH", 30_000, june);
            UUID corrected = deskPayment(c, inv2, "CASH", 5_000, june);
            exec(c, "INSERT INTO payment_correction (id, payment_id, invoice_id, reason, corrected_by, corrected_at) "
                    + "VALUES (gen_random_uuid(), '" + corrected + "', '" + inv2 + "', 'Erreur', gen_random_uuid(), "
                    + "now())");
            deskPayment(c, inv5, "CHEQUE", 20_000, june);
            UUID attempt = checkoutAttempt(c, inv5, "COMPLETED", "2025-06-15 09:00:00+01");
            checkoutAttempt(c, inv1, "EXPIRED", "2025-06-20 09:00:00+01");
            exec(c, "INSERT INTO payment (id, invoice_id, method, amount, currency, paid_at, balance_after, "
                    + "provider_amount, provider_currency, conversion_rule, stripe_session_id, "
                    + "stripe_payment_intent_id, checkout_attempt_id, created_at) VALUES (gen_random_uuid(), '" + inv5
                    + "', 'STRIPE_CHECKOUT', 20000, 'TND', '" + june + "', 0, 2000, 'USD', 'NOMINAL_1_TO_1', "
                    + "'cs_test_fixture', 'pi_test_fixture', '" + attempt + "', now())");

            assertThat(rows(c, "SELECT method, payments, collected_millimes, collected_tnd, corrected_payments, "
                    + "corrected_millimes FROM reporting.payments_monthly WHERE month = DATE '2025-06-01' "
                    + "ORDER BY method")).containsExactly(
                    Map.of("method", "CASH", "payments", 1L, "collected_millimes", 30000L,
                            "collected_tnd", new BigDecimal("30.000"), "corrected_payments", 1L,
                            "corrected_millimes", 5000L),
                    Map.of("method", "CHEQUE", "payments", 1L, "collected_millimes", 20000L,
                            "collected_tnd", new BigDecimal("20.000"), "corrected_payments", 0L,
                            "corrected_millimes", 0L),
                    Map.of("method", "STRIPE_CHECKOUT", "payments", 1L, "collected_millimes", 20000L,
                            "collected_tnd", new BigDecimal("20.000"), "corrected_payments", 0L,
                            "corrected_millimes", 0L));

            assertThat(rows(c, "SELECT bucket, invoices, outstanding_millimes, outstanding_tnd "
                    + "FROM reporting.receivables_aging ORDER BY bucket_order")).containsExactly(
                    Map.of("bucket", "0-30", "invoices", 1L, "outstanding_millimes", 70000L,
                            "outstanding_tnd", new BigDecimal("70.000")),
                    Map.of("bucket", "31-60", "invoices", 1L, "outstanding_millimes", 50000L,
                            "outstanding_tnd", new BigDecimal("50.000")),
                    Map.of("bucket", "61-90", "invoices", 0L, "outstanding_millimes", 0L,
                            "outstanding_tnd", new BigDecimal("0.000")),
                    Map.of("bucket", "91+", "invoices", 1L, "outstanding_millimes", 12345L,
                            "outstanding_tnd", new BigDecimal("12.345")));

            assertThat(rows(c, "SELECT payments, amount_millimes, amount_tnd, provider_amount_cents, "
                    + "provider_amount_usd, checkout_attempts, attempts_completed, attempts_expired "
                    + "FROM reporting.online_payments_monthly WHERE month = DATE '2025-06-01'")).containsExactly(
                    Map.of("payments", 1L, "amount_millimes", 20000L, "amount_tnd", new BigDecimal("20.000"),
                            "provider_amount_cents", 2000L, "provider_amount_usd", new BigDecimal("20.00"),
                            "checkout_attempts", 2L, "attempts_completed", 1L, "attempts_expired", 1L));
        });
    }

    private static int invoiceCounter = 0;

    private static UUID invoice(Connection c, String status, long total, long paid, String issuedAgo)
            throws Exception {
        UUID id = UUID.randomUUID();
        boolean cancelled = "CANCELLED".equals(status);
        exec(c, """
                INSERT INTO invoice (id, patient_id, appointment_id, doctor_id, service_date, currency, status, number,
                    issued_at, total, paid_total, cancelled_at, cancelled_by, cancel_reason, patient_name,
                    patient_file_number, doctor_name, created_at, created_by, updated_at)
                VALUES ('%s', gen_random_uuid(), gen_random_uuid(), gen_random_uuid(), current_date, 'TND', '%s',
                    'R7-%05d', now() - INTERVAL '%s', %d, %d, %s, %s, %s, 'Fixture', 'P-000000', 'Dr Fixture', now(),
                    gen_random_uuid(), now())
                """.formatted(id, status, ++invoiceCounter, issuedAgo, total, paid,
                cancelled ? "now()" : "NULL", cancelled ? "gen_random_uuid()" : "NULL",
                cancelled ? "'Erreur'" : "NULL"));
        return id;
    }

    private static UUID deskPayment(Connection c, UUID invoice, String method, long amount, String paidAt)
            throws Exception {
        UUID id = UUID.randomUUID();
        exec(c, "INSERT INTO payment (id, invoice_id, method, amount, currency, paid_at, balance_after, recorded_by, "
                + "client_request_id, created_at) VALUES ('" + id + "', '" + invoice + "', '" + method + "', " + amount
                + ", 'TND', '" + paidAt + "', 0, gen_random_uuid(), gen_random_uuid(), now())");
        return id;
    }

    private static UUID checkoutAttempt(Connection c, UUID invoice, String status, String createdAt) throws Exception {
        UUID id = UUID.randomUUID();
        boolean completed = "COMPLETED".equals(status);
        exec(c, """
                INSERT INTO stripe_checkout_session (id, invoice_id, status, expected_amount, expected_provider_amount,
                    conversion_rule, created_at, send_deadline, expires_at, stripe_idempotency_key, sends_started,
                    sends_answered, all_answers_rejected, stripe_session_id, credited, closed_by, updated_at)
                VALUES ('%1$s', '%2$s', '%3$s', 20000, 2000, 'NOMINAL_1_TO_1', TIMESTAMPTZ '%4$s',
                    TIMESTAMPTZ '%4$s' + INTERVAL '5 minutes', TIMESTAMPTZ '%4$s' + INTERVAL '40 minutes', '%1$s', 1, 1,
                    false, %5$s, %6$s, '%7$s', now())
                """.formatted(id, invoice, status, createdAt, completed ? "'cs_test_" + id + "'" : "NULL",
                completed, completed ? "WEBHOOK" : "STRIPE_EXPIRE"));
        return id;
    }

    // ------------------------------------------------------------------ secretary attribution

    @Test
    void secretaryBillingActivityIsAttributedToTheActor() throws Exception {
        UserAccount s1 = activeUser(Role.SECRETARY);
        UserAccount s2 = activeUser(Role.SECRETARY);

        secretary = bearer(s1);
        Billed first = issued("50.000");
        pay(first.invoiceId(), "CASH", "10.000");
        cancel(issued("30.000").invoiceId());
        secretary = bearer(s2);
        issued("40.000");

        Provisioned p1 = provision(s1);
        Provisioned p2 = provision(s2);
        String sql = "SELECT coalesce(sum(invoices_created), 0) AS created, coalesce(sum(invoices_issued), 0) AS issued, "
                + "coalesce(sum(invoices_cancelled), 0) AS cancelled, "
                + "coalesce(sum(desk_payments_recorded), 0) AS desk FROM reporting_secretary.my_billing_activity_monthly";
        try (Connection c1 = open(p1); Connection c2 = open(p2)) {
            assertThat(rows(c1, sql)).containsExactly(Map.of("created", new BigDecimal("2"),
                    "issued", new BigDecimal("2"), "cancelled", new BigDecimal("1"), "desk", new BigDecimal("1")));
            assertThat(rows(c2, sql)).containsExactly(Map.of("created", new BigDecimal("1"),
                    "issued", new BigDecimal("1"), "cancelled", new BigDecimal("0"), "desk", new BigDecimal("0")));
        }
    }

    // ------------------------------------------------------------------ suppression

    @Test
    void ageBandsBelowFiveAreSuppressedWithAComplementaryBand() throws Exception {
        inIsolatedSnapshot(List.of("patient"), c -> {
            // 0-17: 5, 18-29: 6, 30-44: 7, 45-59: 8, 60-74: 9, 75+: 3
            patients(c, 10, 5);
            patients(c, 20, 6);
            patients(c, 35, 7);
            patients(c, 50, 8);
            patients(c, 65, 9);
            patients(c, 80, 3);
            assertThat(rows(c, "SELECT age_band, patients, suppressed FROM reporting.patient_age_bands "
                    + "ORDER BY band_order")).containsExactly(
                    band("0-17", null, true), // smallest other band: hidden so 75+ cannot be derived from the total
                    band("18-29", 6L, false),
                    band("30-44", 7L, false),
                    band("45-59", 8L, false),
                    band("60-74", 9L, false),
                    band("75+", null, true));
        });
        inIsolatedSnapshot(List.of("patient"), c -> {
            patients(c, 35, 12);
            patients(c, 50, 4);
            patients(c, 65, 1);
            assertThat(rows(c, "SELECT age_band, patients, suppressed FROM reporting.patient_age_bands "
                    + "ORDER BY band_order")).containsExactly(
                    band("0-17", null, true),
                    band("18-29", null, true),
                    band("30-44", 12L, false),
                    band("45-59", null, true),
                    band("60-74", null, true),
                    band("75+", null, true));
        });
    }

    private static Map<String, Object> band(String band, Long patients, boolean suppressed) {
        Map<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("age_band", band);
        m.put("patients", patients);
        m.put("suppressed", suppressed);
        return m;
    }

    private static int fileCounter = 0;

    private static void patients(Connection c, int age, int count) throws Exception {
        for (int i = 0; i < count; i++) {
            exec(c, "INSERT INTO patient (file_number, first_name, last_name, birth_date) VALUES ('Z-%06d', 'F', 'F', "
                    .formatted(++fileCounter)
                    + "((now() AT TIME ZONE 'Africa/Tunis')::date - make_interval(years => " + age
                    + ", months => 1))::date)");
        }
    }
}
