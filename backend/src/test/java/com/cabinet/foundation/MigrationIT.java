package com.cabinet.foundation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.cabinet.common.validation.PersonNames;
import com.cabinet.support.PostgresContainerSupport;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Upgrading an existing Phase 0 database: V1 is applied on a separate schema, Phase 0-style rows (no names,
 * messy phones) are inserted, then the schema is migrated to the latest version as cabinet_owner.
 */
class MigrationIT extends PostgresContainerSupport {

    private static final String SCHEMA = "migration_probe";

    private Flyway flyway(MigrationVersion target) {
        return Flyway.configure()
                .dataSource(jdbcUrl(), OWNER, passwordOf(OWNER))
                .schemas(SCHEMA)
                .locations("classpath:db/migration")
                .target(target)
                .load();
    }

    @AfterEach
    void dropSchema() throws SQLException {
        try (Connection c = connectAs(OWNER); Statement st = c.createStatement()) {
            st.execute("drop schema if exists " + SCHEMA + " cascade");
        }
    }

    @Test
    void phase0RowsSurviveTheUpgradeWithPlaceholderNamesAndCleanedPhones() throws SQLException {
        flyway(MigrationVersion.fromVersion("1")).migrate();
        try (Connection c = connectAs(OWNER); Statement st = c.createStatement()) {
            st.execute("set search_path = " + SCHEMA);
            st.execute("""
                    insert into users (email, password_hash, role, phone, phone_verified, created_at) values
                      ('old-1@test.local', 'h', 'PATIENT', '+21612345678', true,  now() - interval '2 days'),
                      ('old-2@test.local', 'h', 'DOCTOR',  '+21612345678', true,  now() - interval '1 day'),
                      ('old-3@test.local', 'h', 'ADMIN',   '0612345678',   true,  now()),
                      ('old-4@test.local', 'h', 'SECRETARY', null,         false, now())
                    """);
        }

        flyway(MigrationVersion.LATEST).migrate();

        try (Connection c = connectAs(OWNER); Statement st = c.createStatement()) {
            st.execute("set search_path = " + SCHEMA);
            ResultSet names = st.executeQuery("select distinct first_name, last_name from users");
            assertThat(names.next()).isTrue();
            assertThat(names.getString(1)).isEqualTo("Prénom à renseigner");
            assertThat(names.getString(2)).isEqualTo("Nom à renseigner");
            assertThat(PersonNames.isValid(names.getString(1))).isTrue();
            assertThat(PersonNames.isValid(names.getString(2))).isTrue();
            assertThat(names.next()).isFalse();

            ResultSet nullable = st.executeQuery("""
                    select column_name, is_nullable from information_schema.columns
                     where table_schema = 'migration_probe' and table_name = 'users'
                       and column_name in ('first_name', 'last_name')
                    """);
            while (nullable.next()) {
                assertThat(nullable.getString(2)).as(nullable.getString(1)).isEqualTo("NO");
            }

            // The earliest account keeps the duplicate verified number; the non-E.164 phone is removed.
            ResultSet phones = st.executeQuery(
                    "select email, phone, phone_verified from users order by email");
            assertThat(phones.next()).isTrue();
            assertThat(phones.getBoolean(3)).as("old-1 keeps the verified number").isTrue();
            assertThat(phones.next()).isTrue();
            assertThat(phones.getString(2)).isEqualTo("+21612345678");
            assertThat(phones.getBoolean(3)).as("old-2 loses the verified status").isFalse();
            assertThat(phones.next()).isTrue();
            assertThat(phones.getString(2)).as("old-3 non-E.164 phone removed").isNull();
            assertThat(phones.getBoolean(3)).isFalse();

            ResultSet versions = st.executeQuery("select token_version, must_change_password from users");
            while (versions.next()) {
                assertThat(versions.getInt(1)).isZero();
                assertThat(versions.getBoolean(2)).isFalse();
            }

            assertThatThrownBy(() -> st.execute(
                    "insert into users (email, password_hash, role) values ('new@test.local', 'h', 'PATIENT')"))
                    .isInstanceOfSatisfying(SQLException.class,
                            e -> assertThat(e.getSQLState()).isEqualTo("23502"));   // not_null_violation
        }
    }
}
