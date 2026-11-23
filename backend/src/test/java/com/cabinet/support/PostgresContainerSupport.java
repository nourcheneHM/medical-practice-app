package com.cabinet.support;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

/**
 * One PostgreSQL 18.6 container shared by every integration test (started once per JVM, removed by Ryuk).
 * It runs the project's real {@code docker/postgres/init/01-roles.sh}, so the tests exercise the same
 * cabinet_owner / cabinet_app / metabase_ro separation as development and deployment.
 * Uses the core {@link GenericContainer} only (no Postgres module, no JUnit extension).
 */
@ActiveProfiles("test")
public abstract class PostgresContainerSupport {

    public static final String DB = "cabinet";
    public static final String OWNER = "cabinet_owner";
    public static final String APP = "cabinet_app";
    public static final String METABASE = "metabase_ro";

    // Test-only passwords for a throw-away container.
    private static final String SUPERUSER_PASSWORD = "test-superuser-pw";
    private static final String OWNER_PASSWORD = "test-owner-pw";
    private static final String APP_PASSWORD = "test-app-pw";
    private static final String METABASE_PASSWORD = "test-metabase-pw";

    @SuppressWarnings("resource")
    private static final GenericContainer<?> POSTGRES = new GenericContainer<>(DockerImageName.parse("postgres:18.6"))
            .withEnv("POSTGRES_DB", DB)
            .withEnv("POSTGRES_USER", "postgres")
            .withEnv("POSTGRES_PASSWORD", SUPERUSER_PASSWORD)
            .withEnv("CABINET_OWNER_PASSWORD", OWNER_PASSWORD)
            .withEnv("CABINET_APP_PASSWORD", APP_PASSWORD)
            .withEnv("METABASE_RO_PASSWORD", METABASE_PASSWORD)
            .withCopyFileToContainer(
                    MountableFile.forHostPath("docker/postgres/init/01-roles.sh", 0755),
                    "/docker-entrypoint-initdb.d/01-roles.sh")
            // Phase 7: the reporting group roles, and the real provisioning / revocation scripts.
            .withCopyFileToContainer(
                    MountableFile.forHostPath("docker/postgres/init/02-reporting-roles.sh", 0755),
                    "/docker-entrypoint-initdb.d/02-reporting-roles.sh")
            .withCopyFileToContainer(
                    MountableFile.forHostPath("docker/postgres/reporting", 0755), "/reporting")
            .withExposedPorts(5432)
            // The entrypoint starts a temporary server for init scripts, then the real one: wait for the 2nd.
            .waitingFor(Wait.forLogMessage(".*database system is ready to accept connections.*\\s", 2));

    static {
        POSTGRES.start();
    }

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", PostgresContainerSupport::jdbcUrl);
        registry.add("spring.datasource.username", () -> APP);
        registry.add("spring.datasource.password", () -> APP_PASSWORD);
        registry.add("spring.flyway.url", PostgresContainerSupport::jdbcUrl);
        registry.add("spring.flyway.user", () -> OWNER);
        registry.add("spring.flyway.password", () -> OWNER_PASSWORD);
    }

    protected static String jdbcUrl() {
        return "jdbc:postgresql://" + POSTGRES.getHost() + ":" + POSTGRES.getMappedPort(5432) + "/" + DB;
    }

    protected static String passwordOf(String role) {
        return switch (role) {
            case OWNER -> OWNER_PASSWORD;
            case APP -> APP_PASSWORD;
            case METABASE -> METABASE_PASSWORD;
            default -> throw new IllegalArgumentException("Unknown role " + role);
        };
    }

    /** Opens a plain JDBC connection as one of the project roles (for privilege tests). */
    protected static Connection connectAs(String role) throws SQLException {
        return DriverManager.getConnection(jdbcUrl(), role, passwordOf(role));
    }

    // ------------------------------------------------------------------ Phase 7 (additive)

    /** A connection with explicit credentials (the personal reporting roles get generated passwords). */
    protected static Connection connect(String role, String password) throws SQLException {
        return DriverManager.getConnection(jdbcUrl(), role, password);
    }

    /** A superuser connection, for the test set-up of the reporting tests only. */
    protected static Connection superuser() throws SQLException {
        return DriverManager.getConnection(jdbcUrl(), "postgres", SUPERUSER_PASSWORD);
    }

    /** Output of a script run inside the database container. */
    public record ScriptResult(int exitCode, String stdout, String stderr) {
    }

    /**
     * Runs one of the {@code docker/postgres/reporting} scripts inside the container, as the Postgres superuser,
     * exactly as an operator would ({@code docker compose exec postgres bash /reporting/<script> <argument>}).
     */
    protected static ScriptResult runReportingScript(String script, String argument) {
        try {
            var result = POSTGRES.execInContainer("bash", "/reporting/" + script, argument);
            return new ScriptResult(result.getExitCode(), result.getStdout(), result.getStderr());
        } catch (Exception e) {
            throw new IllegalStateException("could not run " + script, e);
        }
    }
}
