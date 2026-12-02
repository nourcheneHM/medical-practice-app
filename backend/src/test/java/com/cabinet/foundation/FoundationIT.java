package com.cabinet.foundation;

import static org.assertj.core.api.Assertions.assertThat;

import com.cabinet.common.security.Role;
import com.cabinet.support.PostgresContainerSupport;
import com.cabinet.user.domain.UserAccount;
import com.cabinet.user.domain.UserAccountRepository;
import java.time.ZoneId;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/** The application starts against a real PostgreSQL with the project's role model. */
@SpringBootTest
class FoundationIT extends PostgresContainerSupport {

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private UserAccountRepository users;

    @Autowired
    private ZoneId practiceZone;

    @Test
    void flywayAppliedEveryMigrationAsOwner() {
        assertThat(jdbc.queryForList(
                "select version from flyway_schema_history where success and version is not null order by installed_rank",
                String.class)).containsExactly("1", "2", "3", "4", "5", "6", "7", "8", "9", "10", "11", "12", "13", "14", "15", "16", "17", "18", "19", "20", "21", "22", "23", "24", "25", "26", "27", "28");
        assertThat(jdbc.queryForList("select distinct installed_by from flyway_schema_history", String.class))
                .containsExactly(OWNER);
    }

    @Test
    void flywayAppliedTheBaselineMigration() {
        Map<String, Object> v1 = jdbc.queryForMap(
                "select installed_by, success from flyway_schema_history where version = '1'");

        assertThat(v1.get("success")).isEqualTo(true);
        assertThat(v1.get("installed_by")).isEqualTo(OWNER);
        assertThat(jdbc.queryForObject("select tableowner from pg_tables where tablename = 'users'", String.class))
                .isEqualTo(OWNER);
    }

    @Test
    void applicationRunsAsTheRestrictedRoleNotAsOwnerOrSuperuser() {
        assertThat(jdbc.queryForObject("select current_user", String.class)).isEqualTo(APP);
        assertThat(jdbc.queryForObject(
                "select rolsuper or rolcreaterole or rolcreatedb from pg_roles where rolname = current_user",
                Boolean.class)).isFalse();
    }

    @Test
    void userEntityMatchesTheSchemaAndNormalisesEmail() {
        // ddl-auto=validate already failed startup if the entity did not match the migrated schema.
        String local = "Alice." + UUID.randomUUID().toString().substring(0, 8);
        UserAccount saved = users.saveAndFlush(
                UserAccount.create("  " + local + "@Example.COM ", "hash", Role.PATIENT, "  Alice ", "Martin"));

        UserAccount reloaded = users.findById(saved.getId()).orElseThrow();
        assertThat(reloaded.getEmail()).isEqualTo(local.toLowerCase() + "@example.com");
        assertThat(reloaded.getFirstName()).isEqualTo("Alice");
        assertThat(reloaded.getLastName()).isEqualTo("Martin");
        assertThat(reloaded.getTokenVersion()).isZero();
        assertThat(reloaded.isMustChangePassword()).isFalse();
        assertThat(reloaded.getRole()).isEqualTo(Role.PATIENT);
        assertThat(reloaded.isEnabled()).isTrue();
        assertThat(reloaded.isEmailVerified()).isFalse();
        assertThat(reloaded.getCreatedAt()).isNotNull();
        assertThat(reloaded.getUpdatedAt()).isNotNull();
    }

    @Test
    void practiceTimezoneDefaultsToTunis() {
        assertThat(practiceZone).isEqualTo(ZoneId.of("Africa/Tunis"));
    }
}
