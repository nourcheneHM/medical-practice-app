package com.cabinet.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.cabinet.common.security.AuthenticatedUser;
import com.cabinet.common.security.Role;
import com.cabinet.support.IntegrationTest;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * Append-only audit log: the application role can insert and read but not change or remove entries; the owner
 * is stopped by the triggers (deliberate owner/superuser bypass is a documented limit, not tested).
 */
class AuditLogIT extends IntegrationTest {

    @Autowired
    private AuditService audit;

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    private static void assertDenied(Statement st, String sql) {
        assertThatThrownBy(() -> st.execute(sql)).as(sql)
                .isInstanceOfSatisfying(SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo("42501"));
    }

    @Test
    void auditServiceRecordsActorActionAndTarget() {
        UUID actor = UUID.randomUUID();
        UUID target = UUID.randomUUID();
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                new AuthenticatedUser(actor, Role.DOCTOR), null, List.of()));

        audit.record(AuditAction.READ, "CONSULTATION", target);

        Map<String, Object> row = jdbc.queryForMap(
                "select actor_id, actor_role, action, target_type, occurred_at from audit_log where target_id = ?",
                target);
        assertThat(row.get("actor_id")).isEqualTo(actor);
        assertThat(row.get("actor_role")).isEqualTo("DOCTOR");
        assertThat(row.get("action")).isEqualTo("READ");
        assertThat(row.get("target_type")).isEqualTo("CONSULTATION");
        assertThat(row.get("occurred_at")).isNotNull();
    }

    @Test
    void applicationRoleCanInsertAndReadButNotModify() throws SQLException {
        try (Connection c = connectAs(APP); Statement st = c.createStatement()) {
            st.execute("insert into audit_log (action, target_type) values ('READ', 'PROBE')");
            assertThat(st.executeQuery("select count(*) from audit_log").next()).isTrue();
            assertDenied(st, "update audit_log set action = 'X'");
            assertDenied(st, "delete from audit_log");
            assertDenied(st, "truncate audit_log");
            assertDenied(st, "alter table audit_log disable trigger all");
            assertDenied(st, "drop trigger audit_log_no_update on audit_log");
        }
    }

    @Test
    void ownerIsBlockedByTheTriggers() throws SQLException {
        try (Connection app = connectAs(APP); Statement st = app.createStatement()) {
            st.execute("insert into audit_log (action, target_type) values ('READ', 'PROBE')");
        }
        try (Connection owner = connectAs(OWNER); Statement st = owner.createStatement()) {
            for (String sql : new String[] {"update audit_log set action = 'X'", "delete from audit_log",
                    "truncate audit_log"}) {
                assertThatThrownBy(() -> st.execute(sql)).as(sql)
                        .isInstanceOf(SQLException.class)
                        .hasMessageContaining("append-only");
            }
        }
    }
}
