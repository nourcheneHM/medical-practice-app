package com.cabinet.foundation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.cabinet.support.PostgresContainerSupport;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Checks the database role model directly over JDBC. The Spring context is started so Flyway has run.
 * SQLSTATE 42501 = insufficient_privilege.
 */
@SpringBootTest
class DatabasePermissionsIT extends PostgresContainerSupport {

    private static final String INSUFFICIENT_PRIVILEGE = "42501";

    private static void assertDenied(Statement st, String sql) {
        assertThatThrownBy(() -> st.execute(sql))
                .as(sql)
                .isInstanceOfSatisfying(SQLException.class,
                        e -> assertThat(e.getSQLState()).isEqualTo(INSUFFICIENT_PRIVILEGE));
    }

    @Test
    void runtimeUserCannotCreateAlterOrDropObjects() throws SQLException {
        try (Connection c = connectAs(APP); Statement st = c.createStatement()) {
            assertDenied(st, "create table app_should_not_create (id int)");
            assertDenied(st, "alter table users add column app_should_not_add text");
            assertDenied(st, "drop table users");
        }
    }

    @Test
    void metabaseRoleCannotReadApplicationTables() throws SQLException {
        try (Connection c = connectAs(METABASE); Statement st = c.createStatement()) {
            // Schema-qualified: without USAGE on "public" an unqualified name would not even resolve (42P01).
            assertDenied(st, "select * from public.users");
            assertDenied(st, "select * from public.flyway_schema_history");
        }
    }

    /** The mechanism the audit_log migration (Phase 1) relies on: REVOKE UPDATE/DELETE from cabinet_app. */
    @Test
    void ownerCanMakeATableAppendOnlyForTheRuntimeUser() throws SQLException {
        String table = "append_only_probe";
        try (Connection owner = connectAs(OWNER); Statement ownerSt = owner.createStatement()) {
            ownerSt.execute("drop table if exists " + table);
            ownerSt.execute("create table " + table + " (id bigserial primary key, v text not null)");
            ownerSt.execute("revoke update, delete, truncate on " + table + " from " + APP);
            try (Connection app = connectAs(APP); Statement appSt = app.createStatement()) {
                assertThat(appSt.executeUpdate("insert into " + table + " (v) values ('a')")).isEqualTo(1);
                assertThat(appSt.executeQuery("select count(*) from " + table).next()).isTrue();
                assertDenied(appSt, "update " + table + " set v = 'b'");
                assertDenied(appSt, "delete from " + table);
                assertDenied(appSt, "truncate " + table);
            } finally {
                ownerSt.execute("drop table if exists " + table);
            }
        }
    }

    /** The scheduling migration (Phase 3) will create btree_gist as cabinet_owner (trusted extension). */
    @Test
    void ownerMayCreateBtreeGistForTheSchedulingMigration() throws SQLException {
        try (Connection owner = connectAs(OWNER); Statement st = owner.createStatement()) {
            owner.setAutoCommit(false);
            try {
                st.execute("create extension if not exists btree_gist");
                assertThat(st.executeQuery("select 1 from pg_extension where extname = 'btree_gist'").next()).isTrue();
            } finally {
                owner.rollback();   // leave the shared database as Flyway created it
            }
        }
    }
}
