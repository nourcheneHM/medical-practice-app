package com.cabinet.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.cabinet.patient.domain.Patient;
import com.cabinet.user.domain.UserAccount;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;

/**
 * Fixtures for the Phase 7 tests: personal reporting roles provisioned with the real superuser scripts, connections as
 * those roles, direct fixture rows, and an isolated snapshot (a rolled-back superuser transaction) for the views that
 * aggregate the whole practice.
 */
public abstract class ReportingTestSupport extends BillingTestSupport {

    protected static final String INSUFFICIENT_PRIVILEGE = "42501";
    private static final Pattern ROLE_LINE = Pattern.compile("PostgreSQL role: (mb_(?:doc|sec)_[0-9a-f]{8})");
    private static final Pattern PASSWORD_LINE = Pattern.compile("Password \\(shown once[^)]*\\): ([A-Za-z0-9]{32})");

    /** A provisioned personal role, with the password the add script printed once. */
    protected record Provisioned(UserAccount account, String role, String password) {
    }

    private final List<Provisioned> provisioned = new ArrayList<>();
    private final List<Connection> opened = new ArrayList<>();

    @AfterEach
    void removeReportingRoles() {
        for (Connection c : opened) {
            try {
                c.close();
            } catch (SQLException ignored) {
                // already terminated by a revocation test
            }
        }
        opened.clear();
        for (Provisioned p : provisioned) {
            runReportingScript("remove-metabase-user.sh", p.role());
        }
        provisioned.clear();
    }

    /** Runs add-metabase-user.sh for the account and returns the role and its one-time password. */
    protected Provisioned provision(UserAccount account) {
        Provisioned p = provisionKept(account);
        provisioned.add(p);
        return p;
    }

    /** Like {@link #provision} but not removed after each test (for tests that span several ordered steps). */
    protected static Provisioned provisionKept(UserAccount account) {
        ScriptResult r = runReportingScript("add-metabase-user.sh", account.getEmail());
        assertThat(r.exitCode()).as(r.stderr()).isZero();
        Matcher role = ROLE_LINE.matcher(r.stdout());
        Matcher password = PASSWORD_LINE.matcher(r.stdout());
        assertThat(role.find()).as(r.stdout()).isTrue();
        assertThat(password.find()).as("password line").isTrue();
        return new Provisioned(account, role.group(1), password.group(1));
    }

    protected Connection open(Provisioned p) throws SQLException {
        Connection c = connect(p.role(), p.password());
        opened.add(c);
        return c;
    }

    // ------------------------------------------------------------------ queries

    /** All rows of a query, each as column -> value (column order kept). */
    protected static List<Map<String, Object>> rows(Connection c, String sql) throws SQLException {
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            List<Map<String, Object>> out = new ArrayList<>();
            int n = rs.getMetaData().getColumnCount();
            while (rs.next()) {
                Map<String, Object> row = new LinkedHashMap<>();
                for (int i = 1; i <= n; i++) {
                    row.put(rs.getMetaData().getColumnLabel(i), rs.getObject(i));
                }
                out.add(row);
            }
            return out;
        }
    }

    protected static long scalar(Connection c, String sql) throws SQLException {
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            rs.next();
            return rs.getLong(1);
        }
    }

    protected static void assertDenied(Connection c, String sql) {
        assertThatThrownBy(() -> {
            try (Statement st = c.createStatement()) {
                st.execute(sql);
            }
        }).as(sql).isInstanceOfSatisfying(SQLException.class,
                e -> assertThat(e.getSQLState()).as(sql + ": " + e.getMessage()).isEqualTo(INSUFFICIENT_PRIVILEGE));
    }

    /** Any refusal (privilege, or a view that cannot be written to). */
    protected static void assertFails(Connection c, String sql) {
        assertThatThrownBy(() -> {
            try (Statement st = c.createStatement()) {
                st.execute(sql);
            }
        }).as(sql).isInstanceOf(SQLException.class);
    }

    protected static void exec(Connection c, String sql) throws SQLException {
        try (Statement st = c.createStatement()) {
            st.execute(sql);
        }
    }

    // ------------------------------------------------------------------ fixture rows

    /** An appointment inserted directly, created by {@code createdBy} at {@code createdAt}. */
    protected UUID appointment(UserAccount doctor, Patient patient, Instant start, int minutes, String status,
                               UUID createdBy, Instant createdAt) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO appointment (id, doctor_id, patient_id, start_at, end_at, status, created_by, created_at,
                                         updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, now())
                """, id, doctor.getId(), patient.getId(), Timestamp.from(start),
                Timestamp.from(start.plus(Duration.ofMinutes(minutes))), status, createdBy, Timestamp.from(createdAt));
        return id;
    }

    protected UUID appointment(UserAccount doctor, Patient patient, Instant start, String status) {
        return appointment(doctor, patient, start, 30, status, null, start.minus(Duration.ofDays(2)));
    }

    /** A history row of an appointment change made by {@code actor}. */
    protected void change(UUID appointmentId, UserAccount doctor, String type, String previousStatus, String newStatus,
                          UUID actor, Instant at) {
        jdbc.update("""
                INSERT INTO appointment_change (appointment_id, change_type, changed_by, changed_at, previous_doctor_id,
                    previous_start_at, previous_end_at, previous_status, new_doctor_id, new_start_at, new_end_at,
                    new_status)
                SELECT id, ?, ?, ?, doctor_id, start_at, end_at, ?, doctor_id, start_at, end_at, ?
                  FROM appointment WHERE id = ?
                """, type, actor, Timestamp.from(at), previousStatus, newStatus, appointmentId);
    }

    // ------------------------------------------------------------------ isolated snapshot

    /** Work done inside the isolated snapshot, on its superuser connection. */
    @FunctionalInterface
    protected interface SnapshotWork {
        void run(Connection c) throws Exception;
    }

    /**
     * Runs {@code work} in a superuser transaction that is always rolled back. With {@code session_replication_role =
     * replica}, triggers (including foreign-key checks) are off inside it, so the practice-wide tables listed can be
     * emptied and refilled with hand-computed fixtures. CHECK constraints still apply. Nothing is ever committed.
     */
    protected static void inIsolatedSnapshot(List<String> tablesToEmpty, SnapshotWork work) throws Exception {
        try (Connection c = superuser()) {
            c.setAutoCommit(false);
            try {
                exec(c, "SET LOCAL session_replication_role = replica");
                for (String table : tablesToEmpty) {
                    exec(c, "DELETE FROM " + table);
                }
                work.run(c);
            } finally {
                c.rollback();
            }
        }
    }
}
