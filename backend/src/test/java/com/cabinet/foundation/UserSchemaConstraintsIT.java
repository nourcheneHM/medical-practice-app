package com.cabinet.foundation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.cabinet.support.PostgresContainerSupport;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * The database itself enforces the Phase 1 user rules, whatever the application does (checked as cabinet_app).
 * 23514 = check_violation, 23505 = unique_violation.
 */
@SpringBootTest
class UserSchemaConstraintsIT extends PostgresContainerSupport {

    private static String email() {
        return "sql-" + UUID.randomUUID() + "@test.local";
    }

    private static String insert(String role, String hash, boolean emailVerified, String phone, boolean phoneVerified,
                                 String firstName, String lastName) {
        return "insert into users (email, password_hash, role, email_verified, phone, phone_verified, first_name, "
                + "last_name) values ('" + email() + "', " + (hash == null ? "null" : "'" + hash + "'") + ", '" + role
                + "', " + emailVerified + ", " + (phone == null ? "null" : "'" + phone + "'") + ", " + phoneVerified
                + ", '" + firstName + "', '" + lastName + "')";
    }

    private static void assertViolates(Statement st, String sql, String sqlState) {
        assertThatThrownBy(() -> st.execute(sql)).as(sql)
                .isInstanceOfSatisfying(SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo(sqlState));
    }

    @Test
    void nullPasswordOnlyForPendingStaff() throws SQLException {
        try (Connection c = connectAs(APP); Statement st = c.createStatement()) {
            st.execute(insert("DOCTOR", null, false, null, false, "Pending", "Staff"));          // allowed
            assertViolates(st, insert("PATIENT", null, false, null, false, "No", "Password"), "23514");
            assertViolates(st, insert("DOCTOR", null, true, null, false, "Verified", "Staff"), "23514");

            String verified = email();
            st.execute("insert into users (email, password_hash, role, email_verified, first_name, last_name) "
                    + "values ('" + verified + "', 'h', 'SECRETARY', true, 'A', 'B')");
            assertViolates(st, "update users set password_hash = null where email = '" + verified + "'", "23514");
        }
    }

    @Test
    void phoneRules() throws SQLException {
        String number = "+2169" + String.format("%07d", (int) (Math.random() * 10_000_000));
        try (Connection c = connectAs(APP); Statement st = c.createStatement()) {
            assertViolates(st, insert("PATIENT", "h", false, "0612345678", false, "A", "B"), "23514");
            assertViolates(st, insert("PATIENT", "h", false, "+216 12345678", false, "A", "B"), "23514");
            assertViolates(st, insert("PATIENT", "h", false, null, true, "A", "B"), "23514");

            st.execute(insert("PATIENT", "h", false, number, true, "A", "B"));
            st.execute(insert("PATIENT", "h", false, number, false, "A", "B"));   // unverified duplicate: allowed
            assertViolates(st, insert("PATIENT", "h", false, number, true, "A", "B"), "23505");
        }
    }

    @Test
    void namesCannotBeEmpty() throws SQLException {
        try (Connection c = connectAs(APP); Statement st = c.createStatement()) {
            assertViolates(st, insert("PATIENT", "h", false, null, false, "", "B"), "23514");
            assertViolates(st, insert("PATIENT", "h", false, null, false, "A", "   "), "23514");
        }
    }

    @Test
    void consentHistoryCannotBeRewrittenByTheApplication() throws SQLException {
        try (Connection c = connectAs(APP); Statement st = c.createStatement()) {
            assertViolates(st, "update consent set policy_version = '9.9'", "42501");
            assertViolates(st, "delete from consent", "42501");
        }
    }
}
