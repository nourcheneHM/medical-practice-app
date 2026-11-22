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

    /** Phase 1 → Phase 2: existing doctors get a profile with the default duration; file numbers are generated. */
    @Test
    void phase1DatabaseUpgradesToPhase2() throws SQLException {
        flyway(MigrationVersion.fromVersion("6")).migrate();
        try (Connection c = connectAs(OWNER); Statement st = c.createStatement()) {
            st.execute("set search_path = " + SCHEMA);
            st.execute("""
                    insert into users (email, password_hash, role, email_verified, first_name, last_name) values
                      ('doc-1@test.local', 'h', 'DOCTOR', true, 'Mehdi', 'Chaabane'),
                      ('sec-1@test.local', 'h', 'SECRETARY', true, 'Sonia', 'Ayari')
                    """);
        }

        flyway(MigrationVersion.LATEST).migrate();

        try (Connection c = connectAs(OWNER); Statement st = c.createStatement()) {
            st.execute("set search_path = " + SCHEMA);
            ResultSet doctors = st.executeQuery("""
                    select u.email, d.appointment_duration_minutes from doctor d join users u on u.id = d.user_id
                    """);
            assertThat(doctors.next()).isTrue();
            assertThat(doctors.getString(1)).isEqualTo("doc-1@test.local");
            assertThat(doctors.getInt(2)).isEqualTo(30);
            assertThat(doctors.next()).as("only DOCTOR accounts get a profile").isFalse();

            st.execute("insert into patient (first_name, last_name, birth_date) values ('A', 'B', '1990-01-01')");
            st.execute("insert into patient (first_name, last_name, birth_date, file_number) "
                    + "values ('C', 'D', '1990-01-01', 'P-HACKED')");
            ResultSet numbers = st.executeQuery("select file_number from patient order by file_number");
            assertThat(numbers.next()).isTrue();
            assertThat(numbers.getString(1)).matches("P-\\d{6}");
            assertThat(numbers.next()).isTrue();
            assertThat(numbers.getString(1)).as("client-supplied numbers are replaced").matches("P-\\d{6}");

            assertThatThrownBy(() -> st.execute(
                    "insert into patient (first_name, last_name, birth_date) values ('E', 'F', null)"))
                    .isInstanceOfSatisfying(SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo("23502"));
        }
    }

    /** Phase 2 → Phase 3: existing data intact, btree_gist exclusion constraints and the guard triggers active. */
    @Test
    void phase2DatabaseUpgradesToPhase3() throws SQLException {
        flyway(MigrationVersion.fromVersion("10")).migrate();
        try (Connection c = connectAs(OWNER); Statement st = c.createStatement()) {
            st.execute("set search_path = " + SCHEMA);
            st.execute("insert into users (email, password_hash, role, email_verified, first_name, last_name) "
                    + "values ('doc-3@test.local', 'h', 'DOCTOR', true, 'Mehdi', 'Chaabane')");
            st.execute("insert into doctor (user_id) select id from users where email = 'doc-3@test.local'");
            st.execute("insert into patient (first_name, last_name, birth_date) values ('A', 'B', '1990-01-01')");
        }

        flyway(MigrationVersion.LATEST).migrate();

        try (Connection c = connectAs(OWNER); Statement st = c.createStatement()) {
            st.execute("set search_path = " + SCHEMA + ", public");
            ResultSet counts = st.executeQuery("select (select count(*) from doctor), (select count(*) from patient)");
            assertThat(counts.next()).isTrue();
            assertThat(counts.getInt(1)).isEqualTo(1);
            assertThat(counts.getInt(2)).isEqualTo(1);
            String insert = "insert into appointment (doctor_id, patient_id, start_at, end_at, status, created_at, "
                    + "updated_at) select d.user_id, p.id, '2030-01-01T09:00Z', '2030-01-01T09:30Z', 'CONFIRME', now(), "
                    + "now() from doctor d, patient p";
            st.execute(insert);
            assertThatThrownBy(() -> st.execute(insert))
                    .isInstanceOfSatisfying(SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo("23P01"));
        }
    }

    /** Phase 3 → Phase 4: existing audit rows keep a null patient id; medical tables accept only v2 ciphertext. */
    @Test
    void phase3DatabaseUpgradesToPhase4() throws SQLException {
        flyway(MigrationVersion.fromVersion("13")).migrate();
        try (Connection c = connectAs(OWNER); Statement st = c.createStatement()) {
            st.execute("set search_path = " + SCHEMA);
            st.execute("insert into users (email, password_hash, role, email_verified, first_name, last_name) "
                    + "values ('doc-4@test.local', 'h', 'DOCTOR', true, 'Mehdi', 'Chaabane')");
            st.execute("insert into patient (first_name, last_name, birth_date) values ('A', 'B', '1990-01-01')");
            st.execute("insert into audit_log (actor_id, actor_role, action, target_type, target_id) "
                    + "select id, 'DOCTOR', 'READ', 'PATIENT', gen_random_uuid() from users");
        }

        flyway(MigrationVersion.LATEST).migrate();

        try (Connection c = connectAs(OWNER); Statement st = c.createStatement()) {
            st.execute("set search_path = " + SCHEMA + ", public");
            ResultSet audit = st.executeQuery("select count(*), count(patient_id) from audit_log");
            assertThat(audit.next()).isTrue();
            assertThat(audit.getInt(1)).isEqualTo(1);
            assertThat(audit.getInt(2)).isZero();

            String insert = "insert into medical_history_entry (id, patient_id, category, content, status, "
                    + "created_by, created_at, updated_by, updated_at) select gen_random_uuid(), p.id, 'ALLERGY', "
                    + "'%s', 'ACTIVE', u.id, now(), u.id, now() from patient p, users u";
            assertThatThrownBy(() -> st.execute(insert.formatted("plain text allergy")))
                    .isInstanceOfSatisfying(SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo("23514"));
            st.execute(insert.formatted("v2:k1:AAAA"));
        }
    }

    /** Phase 4 → Phase 5: confirmed appointments more than 24 h away get a reminder; nothing else does. */
    @Test
    void phase4DatabaseUpgradesToPhase5WithRemindersForExistingAppointments() throws SQLException {
        flyway(MigrationVersion.fromVersion("18")).migrate();
        try (Connection c = connectAs(OWNER); Statement st = c.createStatement()) {
            st.execute("set search_path = " + SCHEMA + ", public");
            st.execute("insert into users (email, password_hash, role, email_verified, first_name, last_name) "
                    + "values ('doc-5@test.local', 'h', 'DOCTOR', true, 'Mehdi', 'Chaabane')");
            st.execute("insert into doctor (user_id) select id from users where email = 'doc-5@test.local'");
            st.execute("insert into patient (first_name, last_name, birth_date) values ('A', 'B', '1990-01-01')");
            String insert = "insert into appointment (doctor_id, patient_id, start_at, end_at, status, created_at, "
                    + "updated_at) select d.user_id, p.id, now() + interval '%s', now() + interval '%s' "
                    + "+ interval '30 minutes', '%s', now(), now() from doctor d, patient p";
            st.execute(insert.formatted("3 days", "3 days", "CONFIRME"));
            st.execute(insert.formatted("4 days", "4 days", "ANNULE"));
            st.execute(insert.formatted("5 hours", "5 hours", "CONFIRME"));
        }

        flyway(MigrationVersion.LATEST).migrate();

        try (Connection c = connectAs(OWNER); Statement st = c.createStatement()) {
            st.execute("set search_path = " + SCHEMA + ", public");
            ResultSet reminders = st.executeQuery("""
                    select n.type, n.status, n.scheduled_for = a.start_at - interval '24 hours',
                           n.appointment_start_at = a.start_at AND n.appointment_doctor_id = a.doctor_id
                      from notification n join appointment a on a.id = n.appointment_id
                    """);
            assertThat(reminders.next()).isTrue();
            assertThat(reminders.getString(1)).isEqualTo("APPOINTMENT_REMINDER");
            assertThat(reminders.getString(2)).isEqualTo("PENDING");
            assertThat(reminders.getBoolean(3)).isTrue();
            assertThat(reminders.getBoolean(4)).isTrue();
            assertThat(reminders.next()).as("only the confirmed appointment more than 24 h away").isFalse();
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
