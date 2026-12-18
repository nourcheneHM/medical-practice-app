package com.cabinet.reporting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.cabinet.patient.domain.Patient;
import com.cabinet.support.ReportingTestSupport;
import com.cabinet.user.domain.UserAccount;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/**
 * Approved plan §11.2: remove-metabase-user.sh revokes at once, also for a connection that is already open; the
 * mapping is deleted and committed before any session is terminated; the membership and every dependency are gone
 * before DROP ROLE; the script is safe to run twice.
 */
class ReportingRevocationIT extends ReportingTestSupport {

    private static final String QUERY = "SELECT count(*) FROM reporting_doctor.my_appointments_daily";
    private static final String ADMIN_SHUTDOWN = "57P01";

    private Provisioned doctorWithActivity() {
        UserAccount dr = doctor();
        Patient patient = patientProfile();
        appointment(dr, patient, Instant.parse("2025-05-05T08:00:00Z"), "TERMINE");
        appointment(dr, patient, Instant.parse("2025-05-06T08:00:00Z"), "ABSENT");
        return provision(dr);
    }

    @Test
    void anAlreadyOpenConnectionIsTerminatedAndTheRoleIsGone() throws Exception {
        Provisioned p = doctorWithActivity();
        Connection open = open(p);
        assertThat(scalar(open, QUERY)).isEqualTo(2);
        long oid;
        try (Connection su = superuser()) {
            oid = scalar(su, "SELECT oid FROM pg_roles WHERE rolname = '" + p.role() + "'");
        }

        ScriptResult r = runReportingScript("remove-metabase-user.sh", p.account().getEmail());
        assertThat(r.exitCode()).as(r.stderr()).isZero();
        assertThat(r.stdout()).contains("sessions terminated:  1", "role dropped at");

        assertThatThrownBy(() -> scalar(open, QUERY)).isInstanceOfSatisfying(SQLException.class,
                e -> assertThat(e.getSQLState()).isIn(ADMIN_SHUTDOWN, "08003", "08006"));
        assertThatThrownBy(() -> connect(p.role(), p.password()).close()).isInstanceOf(SQLException.class);
        try (Connection su = superuser()) {
            assertThat(scalar(su, "SELECT count(*) FROM pg_stat_activity WHERE usename = '" + p.role() + "'")).isZero();
            assertThat(scalar(su, "SELECT count(*) FROM pg_roles WHERE rolname = '" + p.role() + "'")).isZero();
            assertThat(scalar(su, "SELECT count(*) FROM reporting_private.metabase_scope WHERE pg_role = '"
                    + p.role() + "'")).isZero();
            assertThat(scalar(su, "SELECT count(*) FROM pg_auth_members WHERE member = " + oid + " OR grantor = "
                    + oid + " OR roleid = " + oid)).isZero();
            assertThat(scalar(su, "SELECT count(*) FROM pg_shdepend WHERE refclassid = 'pg_authid'::regclass "
                    + "AND refobjid = " + oid)).isZero();
        }
    }

    @Test
    void withOnlyTheMappingRemovedAnOpenSessionAlreadyGetsNoRows() throws Exception {
        Provisioned p = doctorWithActivity();
        Connection open = open(p);
        assertThat(scalar(open, QUERY)).isEqualTo(2);
        try (Connection su = superuser()) {
            exec(su, "DELETE FROM reporting_private.metabase_scope WHERE pg_role = '" + p.role() + "'");
        }
        assertThat(scalar(open, QUERY)).isZero();
    }

    /**
     * An observer polls, in one statement, whether the mapping row exists and whether the role still has a session.
     * The mapping must disappear while the session is still there, and a sample with the mapping present but the
     * session gone must never be seen. The open session's own termination comes after the mapping commit.
     */
    @Test
    void theMappingIsCommittedBeforeAnySessionIsTerminated() throws Exception {
        Provisioned p = doctorWithActivity();
        Connection open = open(p);
        assertThat(scalar(open, QUERY)).isEqualTo(2);

        AtomicBoolean stop = new AtomicBoolean();
        AtomicReference<Long> mappingGoneAt = new AtomicReference<>();
        AtomicBoolean sessionAliveWhenMappingGone = new AtomicBoolean();
        AtomicBoolean mappingSeenWithoutSession = new AtomicBoolean();
        CompletableFuture<Void> observer = CompletableFuture.runAsync(() -> {
            try (Connection owner = connectAs(OWNER); PreparedStatement ps = owner.prepareStatement(
                    "SELECT (SELECT count(*) FROM reporting_private.metabase_scope WHERE pg_role = ?), "
                            + "(SELECT count(*) FROM pg_stat_activity WHERE usename = ?)")) {
                ps.setString(1, p.role());
                ps.setString(2, p.role());
                while (!stop.get()) {
                    try (ResultSet rs = ps.executeQuery()) {
                        rs.next();
                        long mapped = rs.getLong(1);
                        long sessions = rs.getLong(2);
                        if (mapped > 0 && sessions == 0) {
                            mappingSeenWithoutSession.set(true);
                        }
                        if (mapped == 0 && mappingGoneAt.get() == null) {
                            mappingGoneAt.set(System.nanoTime());
                            sessionAliveWhenMappingGone.set(sessions > 0);
                        }
                    }
                }
            } catch (SQLException e) {
                throw new IllegalStateException(e);
            }
        }, Thread::startVirtualThread);   // own thread: on 2 CPUs the shared async pool has one, and this loop holds it

        // The open session waits in a long statement: it ends when the backend is terminated.
        AtomicReference<Long> terminatedAt = new AtomicReference<>();
        CompletableFuture<Void> session = CompletableFuture.runAsync(() -> {
            try {
                exec(open, "SELECT pg_sleep(60)");
            } catch (SQLException e) {
                terminatedAt.set(System.nanoTime());
            }
        }, Thread::startVirtualThread);

        ScriptResult r;
        try {
            // Wait for pg_sleep to be running: a fixed pause can end before it starts, and the script then misses it.
            try (Connection su = superuser()) {
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
                while (scalar(su, "SELECT count(*) FROM pg_stat_activity WHERE usename = '" + p.role()
                        + "' AND state = 'active' AND query LIKE 'SELECT pg_sleep%'") == 0) {
                    assertThat(System.nanoTime()).as("the session started its long statement").isLessThan(deadline);
                    Thread.sleep(50);
                }
            }
            r = runReportingScript("remove-metabase-user.sh", p.role());
            session.get(30, TimeUnit.SECONDS);
        } finally {
            stop.set(true);   // a failure must not leave the observer polling the database for the rest of the run
        }
        observer.get(30, TimeUnit.SECONDS);

        assertThat(r.exitCode()).as(r.stderr()).isZero();
        assertThat(mappingGoneAt.get()).as("the observer saw the mapping disappear").isNotNull();
        assertThat(sessionAliveWhenMappingGone.get()).as("session still open when the mapping was gone").isTrue();
        assertThat(mappingSeenWithoutSession.get()).as("a session terminated while the mapping existed").isFalse();
        assertThat(terminatedAt.get()).isNotNull().isGreaterThan(mappingGoneAt.get());
        assertThat(r.stdout().indexOf("2. mapping removed and committed"))
                .isLessThan(r.stdout().indexOf("3. sessions terminated"));
    }

    @Test
    void aDirectPrivilegeIsRevokedAndTheRoleStillDropped() throws Exception {
        Provisioned p = doctorWithActivity();
        try (Connection su = superuser()) {
            exec(su, "GRANT SELECT ON public.users TO " + p.role());
        }
        ScriptResult r = runReportingScript("remove-metabase-user.sh", p.role());
        assertThat(r.exitCode()).as(r.stderr()).isZero();
        try (Connection su = superuser()) {
            assertThat(scalar(su, "SELECT count(*) FROM pg_roles WHERE rolname = '" + p.role() + "'")).isZero();
            assertThat(scalar(su, "SELECT count(*) FROM information_schema.role_table_grants WHERE grantee = '"
                    + p.role() + "'")).isZero();
        }
    }

    @Test
    void anOwnedObjectStopsTheScriptBeforeDropRoleWithTheMappingGoneAndNoLogin() throws Exception {
        Provisioned p = doctorWithActivity();
        String table = "public.owned_probe_" + p.role();
        try (Connection su = superuser()) {
            exec(su, "CREATE TABLE " + table + " (i int)");
            exec(su, "ALTER TABLE " + table + " OWNER TO " + p.role());
        }
        try {
            ScriptResult r = runReportingScript("remove-metabase-user.sh", p.role());
            assertThat(r.exitCode()).isNotZero();
            assertThat(r.stderr()).contains("STOPPED at step 6", "owns objects");
            assertThat(r.stdout()).doesNotContain("7. role dropped");
            try (Connection su = superuser()) {
                assertThat(rows(su, "SELECT rolcanlogin, rolconnlimit FROM pg_roles WHERE rolname = '" + p.role() + "'"))
                        .containsExactly(java.util.Map.of("rolcanlogin", false, "rolconnlimit", 0));
                assertThat(scalar(su, "SELECT count(*) FROM reporting_private.metabase_scope WHERE pg_role = '"
                        + p.role() + "'")).isZero();
                assertThat(scalar(su, "SELECT count(*) FROM pg_auth_members m JOIN pg_roles r ON r.oid = m.member "
                        + "WHERE r.rolname = '" + p.role() + "'")).isZero();
            }
        } finally {
            try (Connection su = superuser()) {
                exec(su, "DROP TABLE " + table);
            }
        }
        // Once the dependency is resolved by hand, a re-run finishes the revocation.
        ScriptResult again = runReportingScript("remove-metabase-user.sh", p.role());
        assertThat(again.exitCode()).as(again.stderr()).isZero();
        assertThat(again.stdout()).contains("7. role dropped");
    }

    @Test
    void aRoleChangeCutsAnOpenSessionAtItsNextQuery() throws Exception {
        Provisioned p = doctorWithActivity();
        Connection open = open(p);
        assertThat(scalar(open, QUERY)).isEqualTo(2);
        jdbc.update("UPDATE users SET role = 'SECRETARY' WHERE id = ?", p.account().getId());
        assertThat(scalar(open, QUERY)).isZero();
    }

    @Test
    void unknownRolesAreRefusedAndASecondRunIsHarmless() {
        assertThat(runReportingScript("remove-metabase-user.sh", "mb_doc_00000000").exitCode()).isNotZero();
        assertThat(runReportingScript("remove-metabase-user.sh", "cabinet_app").exitCode()).isNotZero();
        assertThat(runReportingScript("remove-metabase-user.sh", "postgres").exitCode()).isNotZero();
        assertThat(runReportingScript("remove-metabase-user.sh", "nobody-" + java.util.UUID.randomUUID()
                + "@test.local").exitCode()).isNotZero();

        Provisioned p = doctorWithActivity();
        assertThat(runReportingScript("remove-metabase-user.sh", p.account().getEmail()).exitCode()).isZero();
        ScriptResult second = runReportingScript("remove-metabase-user.sh", p.account().getEmail());
        assertThat(second.exitCode()).isZero();
        assertThat(second.stdout()).contains("Nothing to remove");
        ScriptResult byRole = runReportingScript("remove-metabase-user.sh", p.role());
        assertThat(byRole.exitCode()).isZero();
        assertThat(byRole.stdout()).contains("Nothing to remove");
    }
}
