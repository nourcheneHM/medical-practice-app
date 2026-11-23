package com.cabinet.reporting;

import static org.assertj.core.api.Assertions.assertThat;

import com.cabinet.common.security.Role;
import com.cabinet.patient.domain.Patient;
import com.cabinet.support.ReportingTestSupport;
import com.cabinet.user.domain.UserAccount;
import java.sql.Connection;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Approved plan §11.1: each personal reporting role, provisioned by the real script, reads only its own scoped views,
 * and those views return only that person's rows, whatever the query. The shared roles read only what §7.3 grants.
 */
class ReportingIsolationIT extends ReportingTestSupport {

    private static final List<String> DOCTOR_VIEWS = List.of("my_appointments_daily", "my_appointment_outcomes_monthly",
            "my_booking_lead_time_monthly", "my_workload_weekly", "my_clinical_activity_monthly");
    private static final List<String> SECRETARY_VIEWS = List.of("my_booking_activity_monthly",
            "my_billing_activity_monthly", "notifications_monthly");
    private static final List<String> ADMIN_VIEWS = List.of("doctors", "appointments_daily",
            "appointment_outcomes_monthly", "booking_lead_time_monthly", "doctor_workload_weekly", "reschedules_monthly",
            "patients_monthly", "patient_age_bands", "notifications_monthly", "medical_activity_monthly",
            "invoicing_monthly", "payments_monthly", "receivables_aging", "online_payments_monthly");

    private static final Instant MARCH = Instant.parse("2025-03-10T09:00:00Z");

    /** Dr A: 3 completed and 1 no-show in March 2025; Dr B: 2 completed and 2 cancelled. */
    private record TwoDoctors(Provisioned a, Provisioned b) {
    }

    private TwoDoctors twoDoctors() {
        UserAccount drA = doctor();
        UserAccount drB = doctor();
        Patient patient = patientProfile();
        for (int i = 0; i < 3; i++) {
            appointment(drA, patient, MARCH.plusSeconds(3600L * 24 * i), "TERMINE");
        }
        appointment(drA, patient, MARCH.plusSeconds(3600L * 24 * 3), "ABSENT");
        Patient other = patientProfile();
        for (int i = 0; i < 2; i++) {
            appointment(drB, other, MARCH.plusSeconds(3600L * 24 * i + 7200), "TERMINE");
            appointment(drB, other, MARCH.plusSeconds(3600L * 24 * (i + 5)), "ANNULE");
        }
        return new TwoDoctors(provision(drA), provision(drB));
    }

    @Test
    void eachDoctorSeesExactlyTheirOwnFiguresWhateverTheQuery() throws Exception {
        TwoDoctors d = twoDoctors();
        try (Connection a = open(d.a()); Connection b = open(d.b())) {
            String outcomes = "SELECT booked, completed, no_show, cancelled FROM reporting_doctor"
                    + ".my_appointment_outcomes_monthly WHERE month = DATE '2025-03-01'";
            assertThat(rows(a, outcomes)).containsExactly(
                    Map.of("booked", 4L, "completed", 3L, "no_show", 1L, "cancelled", 0L));
            assertThat(rows(b, outcomes)).containsExactly(
                    Map.of("booked", 4L, "completed", 2L, "no_show", 0L, "cancelled", 2L));

            // Everything the role can reach adds up to its own activity only: filters, joins, aggregates, OR-ed
            // conditions and sub-queries cannot widen the view.
            assertThat(scalar(a, "SELECT coalesce(sum(appointments), 0) FROM reporting_doctor.my_appointments_daily"))
                    .isEqualTo(4);
            assertThat(scalar(a, "SELECT count(*) FROM reporting_doctor.my_appointments_daily WHERE true OR false"))
                    .isEqualTo(scalar(a, "SELECT count(*) FROM reporting_doctor.my_appointments_daily"));
            assertThat(scalar(a, "SELECT count(*) FROM reporting_doctor.my_appointments_daily x "
                    + "CROSS JOIN reporting_doctor.my_appointments_daily y")).isEqualTo(16); // 4 rows x 4 rows
            assertThat(scalar(a, "SELECT count(*) FROM reporting_doctor.my_appointments_daily "
                    + "WHERE status = 'ANNULE'")).isZero(); // Dr B's cancellations never appear
            assertThat(scalar(a, "SELECT count(*) FROM (SELECT * FROM reporting_doctor.my_appointments_daily "
                    + "UNION ALL SELECT * FROM reporting_doctor.my_appointments_daily) u")).isEqualTo(8);
        }
    }

    @Test
    void theSameViewReturnsDifferentRowsForDifferentRoles() throws Exception {
        TwoDoctors d = twoDoctors();
        try (Connection a = open(d.a()); Connection b = open(d.b())) {
            String sql = "SELECT day, status, appointments FROM reporting_doctor.my_appointments_daily ORDER BY 1, 2";
            assertThat(rows(a, sql)).isNotEmpty().isNotEqualTo(rows(b, sql));
            assertThat(scalar(a, "SELECT count(*) FROM reporting_doctor.my_appointments_daily WHERE status = 'ABSENT'"))
                    .isEqualTo(1);
            assertThat(scalar(b, "SELECT count(*) FROM reporting_doctor.my_appointments_daily WHERE status = 'ABSENT'"))
                    .isZero();
        }
    }

    @Test
    void aDoctorRoleIsRefusedEverythingElse() throws Exception {
        TwoDoctors d = twoDoctors();
        List<String> publicTables;
        try (Connection su = superuser()) {
            publicTables = rows(su, "SELECT table_name FROM information_schema.tables WHERE table_schema = 'public'")
                    .stream().map(r -> (String) r.get("table_name")).toList();
        }
        assertThat(publicTables).contains("users", "patient", "appointment", "consultation", "invoice", "audit_log");
        try (Connection a = open(d.a())) {
            for (String v : ADMIN_VIEWS) {
                assertDenied(a, "SELECT * FROM reporting." + v);
            }
            for (String v : SECRETARY_VIEWS) {
                assertDenied(a, "SELECT * FROM reporting_secretary." + v);
            }
            assertDenied(a, "SELECT * FROM reporting_private.metabase_scope");
            assertDenied(a, "SELECT * FROM reporting_private.active_scope");
            assertDenied(a, "SELECT * FROM reporting_private.appointments_daily");
            for (String t : publicTables) {
                assertDenied(a, "SELECT * FROM public." + t);
            }
            // No write, no DDL, no temporary objects.
            assertFails(a, "INSERT INTO reporting_doctor.my_appointments_daily VALUES (DATE '2025-01-01', 'X', 1)");
            assertFails(a, "DELETE FROM reporting_doctor.my_appointments_daily");
            assertDenied(a, "CREATE TABLE reporting_doctor.probe (i int)");
            assertDenied(a, "CREATE VIEW reporting_doctor.probe AS SELECT 1");
            assertDenied(a, "CREATE TABLE public.probe (i int)");
            assertDenied(a, "CREATE TEMP TABLE probe (i int)");
            // No switching to another reporting role, nor to the group roles.
            assertDenied(a, "SET ROLE " + d.b().role());
            assertDenied(a, "SET ROLE reporting_doctor");
            assertDenied(a, "SET ROLE reporting_secretary");
            assertDenied(a, "SET ROLE metabase_ro");
            for (String v : DOCTOR_VIEWS) {
                rows(a, "SELECT * FROM reporting_doctor." + v); // its own views remain readable
            }
        }
    }

    @Test
    void eachSecretarySeesOnlyTheirOwnActions() throws Exception {
        UserAccount s1 = activeUser(Role.SECRETARY);
        UserAccount s2 = activeUser(Role.SECRETARY);
        UserAccount dr = doctor();
        Patient patient = patientProfile();
        Instant created = Instant.parse("2025-04-15T10:00:00Z");
        for (int i = 0; i < 3; i++) {
            appointment(dr, patient, MARCH.plusSeconds(3600L * (i + 1)), 30, "CONFIRME", s1.getId(), created);
        }
        java.util.UUID booked = appointment(dr, patient, MARCH.plusSeconds(3600L * 10), 30, "ANNULE", s2.getId(),
                created);
        change(booked, dr, "STATUS_CHANGED", "CONFIRME", "ANNULE", s2.getId(), created.plusSeconds(60));

        Provisioned p1 = provision(s1);
        Provisioned p2 = provision(s2);
        String sql = "SELECT bookings_created, reschedules, cancellations, other_status_changes "
                + "FROM reporting_secretary.my_booking_activity_monthly WHERE month = DATE '2025-04-01'";
        try (Connection c1 = open(p1); Connection c2 = open(p2)) {
            assertThat(rows(c1, sql)).containsExactly(Map.of("bookings_created", 3L, "reschedules", 0L,
                    "cancellations", 0L, "other_status_changes", 0L));
            assertThat(rows(c2, sql)).containsExactly(Map.of("bookings_created", 1L, "reschedules", 0L,
                    "cancellations", 1L, "other_status_changes", 0L));
            for (String v : DOCTOR_VIEWS) {
                assertDenied(c1, "SELECT * FROM reporting_doctor." + v);
            }
            for (String v : ADMIN_VIEWS) {
                assertDenied(c1, "SELECT * FROM reporting." + v);
            }
            assertDenied(c1, "SELECT * FROM public.appointment");
            assertDenied(c1, "SET ROLE " + p2.role());
            // Practice-wide notification counts are readable by a mapped secretary.
            rows(c1, "SELECT * FROM reporting_secretary.notifications_monthly");
        }
    }

    @Test
    void anUnmappedRoleADisabledAccountOrAChangedRoleGetsNoRows() throws Exception {
        TwoDoctors d = twoDoctors();
        String sql = "SELECT count(*) FROM reporting_doctor.my_appointments_daily";
        try (Connection a = open(d.a()); Connection b = open(d.b())) {
            assertThat(scalar(a, sql)).isPositive();
            assertThat(scalar(b, sql)).isPositive();

            // Disabled account: no rows at the next query, on the connection already open.
            jdbc.update("UPDATE users SET enabled = false WHERE id = ?", d.a().account().getId());
            assertThat(scalar(a, sql)).isZero();
            jdbc.update("UPDATE users SET enabled = true WHERE id = ?", d.a().account().getId());
            assertThat(scalar(a, sql)).isPositive();

            // Role changed DOCTOR -> SECRETARY: no rows in either schema.
            jdbc.update("UPDATE users SET role = 'SECRETARY' WHERE id = ?", d.a().account().getId());
            assertThat(scalar(a, sql)).isZero();
            jdbc.update("UPDATE users SET role = 'DOCTOR' WHERE id = ?", d.a().account().getId());

            // Mapping removed while the role still exists: no rows.
            try (Connection su = superuser()) {
                exec(su, "DELETE FROM reporting_private.metabase_scope WHERE pg_role = '" + d.b().role() + "'");
            }
            assertThat(scalar(b, sql)).isZero();
            assertThat(scalar(a, sql)).isPositive();
        }
    }

    @Test
    void theSharedRolesReadOnlyWhatTheyAreGranted() throws Exception {
        try (Connection mb = connectAs(METABASE); Connection app = connectAs(APP); Connection owner = connectAs(OWNER)) {
            for (String v : ADMIN_VIEWS) {
                rows(mb, "SELECT * FROM reporting." + v);
                rows(app, "SELECT * FROM reporting." + v);
            }
            for (Connection c : List.of(mb, app)) {
                for (String v : DOCTOR_VIEWS) {
                    assertDenied(c, "SELECT * FROM reporting_doctor." + v);
                }
                for (String v : SECRETARY_VIEWS) {
                    assertDenied(c, "SELECT * FROM reporting_secretary." + v);
                }
                assertDenied(c, "SELECT * FROM reporting_private.metabase_scope");
                assertDenied(c, "INSERT INTO reporting_private.metabase_scope VALUES ('mb_doc_00000000', "
                        + "gen_random_uuid(), 'DOCTOR')");
                assertDenied(c, "CREATE VIEW reporting.probe AS SELECT 1");
            }
            assertDenied(mb, "SELECT * FROM public.users");
            assertDenied(mb, "SELECT * FROM public.appointment");
            // Only the owner of the scope table can read it.
            rows(owner, "SELECT * FROM reporting_private.metabase_scope");
        }
    }

    @Test
    void theAddScriptRefusesPatientsAdminsAndDisabledAccounts() {
        UserAccount patient = linkedPatient();
        UserAccount admin = activeUser(Role.ADMIN);
        UserAccount disabled = doctor();
        jdbc.update("UPDATE users SET enabled = false WHERE id = ?", disabled.getId());

        assertThat(runReportingScript("add-metabase-user.sh", patient.getEmail()).exitCode()).isNotZero();
        assertThat(runReportingScript("add-metabase-user.sh", admin.getEmail()).exitCode()).isNotZero();
        assertThat(runReportingScript("add-metabase-user.sh", disabled.getEmail()).exitCode()).isNotZero();
        assertThat(runReportingScript("add-metabase-user.sh", "nobody-" + java.util.UUID.randomUUID() + "@test.local")
                .exitCode()).isNotZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM pg_roles WHERE rolname IN (?, ?, ?)", Integer.class,
                "mb_sec_" + hex8(patient), "mb_doc_" + hex8(admin), "mb_doc_" + hex8(disabled))).isZero();

        // A second provisioning of the same person is refused.
        UserAccount dr = doctor();
        provision(dr);
        assertThat(runReportingScript("add-metabase-user.sh", dr.getEmail()).exitCode()).isNotZero();
    }

    @Test
    void personalRolesHaveNoSpecialAttributesAndOnlyTheirGroup() throws Exception {
        Provisioned p = provision(doctor());
        try (Connection su = superuser()) {
            assertThat(rows(su, "SELECT rolsuper, rolcreaterole, rolcreatedb, rolreplication, rolbypassrls, "
                    + "rolinherit, rolconnlimit FROM pg_roles WHERE rolname = '" + p.role() + "'"))
                    .containsExactly(Map.of("rolsuper", false, "rolcreaterole", false, "rolcreatedb", false,
                            "rolreplication", false, "rolbypassrls", false, "rolinherit", true, "rolconnlimit", 5));
            assertThat(rows(su, "SELECT g.rolname AS grp, m.set_option, m.admin_option FROM pg_auth_members m "
                    + "JOIN pg_roles g ON g.oid = m.roleid JOIN pg_roles r ON r.oid = m.member "
                    + "WHERE r.rolname = '" + p.role() + "'"))
                    .containsExactly(Map.of("grp", "reporting_doctor", "set_option", false, "admin_option", false));
        }
    }

    private static String hex8(UserAccount account) {
        return account.getId().toString().replace("-", "").substring(0, 8);
    }
}
