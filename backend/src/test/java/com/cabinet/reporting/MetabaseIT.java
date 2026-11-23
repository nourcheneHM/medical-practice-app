package com.cabinet.reporting;

import static org.assertj.core.api.Assertions.assertThat;

import com.cabinet.common.security.Role;
import com.cabinet.patient.domain.Patient;
import com.cabinet.reporting.check.MetabaseApi;
import com.cabinet.reporting.check.MetabaseApi.Response;
import com.cabinet.reporting.check.MetabaseConfigCheck;
import com.cabinet.reporting.check.MetabaseConfigCheck.Report;
import com.cabinet.reporting.check.Provisioning;
import com.cabinet.support.ReportingTestSupport;
import com.cabinet.user.domain.UserAccount;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
import org.testcontainers.Testcontainers;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Approved plan §11.3 (D16: runs only with {@code mvn -B verify -Pmetabase-it}). A real Metabase (the pinned
 * open-source version) over the PostgreSQL test container, configured through its API like a real instance, with two
 * doctors and two secretaries provisioned by the real scripts. Verifies the configuration check (C1–C10, and C6 as each
 * person), own figures only, "Create queries: No", saved-SQL rules, caching and revocation end to end.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class MetabaseIT extends ReportingTestSupport {

    private static final String IMAGE = "metabase/metabase:" + MetabaseConfigCheck.METABASE_VERSION;
    private static final String PG_HOST = "host.testcontainers.internal";
    private static final String ADMIN_SQL = """
            SELECT o.month, d.display_name, o.booked, o.completed, o.no_show, o.cancelled, o.no_show_rate
              FROM reporting.appointment_outcomes_monthly o JOIN reporting.doctors d USING (doctor_id) ORDER BY o.month, 2;""";

    private GenericContainer<?> metabase;
    private String url;
    private MetabaseApi admin;
    private MetabaseApi check;
    private long adminDb;
    private long adminDashboard;
    private long adminCard;

    /** One person: application account, reporting role, Metabase account, group, connection, collection, card. */
    private static final class Person {
        final String label;
        final UserAccount account;
        final Provisioned role;
        final String password = "Mb-" + UUID.randomUUID().toString().substring(0, 12) + "-9a";
        final List<Object> expectedRow;
        long userId;
        long groupId;
        long dbId;
        long collectionId;
        long cardId;
        long dashboardId;
        long dashcardId;
        MetabaseApi session;

        Person(String label, UserAccount account, Provisioned role, List<Object> expectedRow) {
            this.label = label;
            this.account = account;
            this.role = role;
            this.expectedRow = expectedRow;
        }

        boolean doctor() {
            return role.role().startsWith("mb_doc_");
        }

        String sql() {
            return doctor()
                    ? "SELECT month, booked, completed FROM reporting_doctor.my_appointment_outcomes_monthly ORDER BY month"
                    : "SELECT month, bookings_created FROM reporting_secretary.my_booking_activity_monthly ORDER BY month";
        }
    }

    private final Map<String, Person> people = new LinkedHashMap<>();

    // ------------------------------------------------------------------ set-up

    @BeforeAll
    void startAndConfigureMetabase() throws Exception {
        URI pg = URI.create(jdbcUrl().substring("jdbc:".length()));
        Testcontainers.exposeHostPorts(pg.getPort());
        metabase = new GenericContainer<>(DockerImageName.parse(IMAGE))
                .withEnv("MB_LOAD_SAMPLE_CONTENT", "false")
                .withEnv("MB_ANON_TRACKING_ENABLED", "false")
                .withEnv("MB_CHECK_FOR_UPDATES", "false")
                .withEnv("MB_REPORT_TIMEZONE", "Africa/Tunis")
                .withExposedPorts(3000)
                .waitingFor(Wait.forHttp("/api/health").forStatusCode(200).withStartupTimeout(Duration.ofMinutes(6)));
        metabase.start();
        url = "http://" + metabase.getHost() + ":" + metabase.getMappedPort(3000);

        // Fixtures with distinct figures per person (fresh accounts: nobody else's activity is attributed to them).
        UserAccount drA = doctor();
        UserAccount drB = doctor();
        UserAccount s1 = activeUser(Role.SECRETARY);
        UserAccount s2 = activeUser(Role.SECRETARY);
        UserAccount other = doctor();
        Patient patient = patientProfile();
        for (int i = 0; i < 3; i++) {
            appointment(drA, patient, Instant.parse("2025-02-03T08:00:00Z").plus(Duration.ofDays(i)), "TERMINE");
        }
        appointment(drB, patient, Instant.parse("2025-02-03T10:00:00Z"), "TERMINE");
        appointment(drB, patient, Instant.parse("2025-02-04T10:00:00Z"), "ABSENT");
        Instant booked = Instant.parse("2025-03-10T09:00:00Z");
        for (int i = 0; i < 7; i++) {
            appointment(other, patient, Instant.parse("2025-04-01T07:00:00Z").plus(Duration.ofHours(i)), 30,
                    "CONFIRME", (i < 2 ? s1 : s2).getId(), booked);
        }
        people.put("A", new Person("A", drA, provisionKept(drA), List.of(3, 3)));
        people.put("B", new Person("B", drB, provisionKept(drB), List.of(2, 1)));
        people.put("S1", new Person("S1", s1, provisionKept(s1), List.of(2)));
        people.put("S2", new Person("S2", s2, provisionKept(s2), List.of(5)));

        // Metabase set-up, as on a real instance (docs/reporting.md).
        UserAccount appAdmin = activeUser(Role.ADMIN);
        String adminPassword = "Mb-" + UUID.randomUUID().toString().substring(0, 12) + "-9a";
        MetabaseApi anonymous = MetabaseApi.anonymous(url);
        String token = anonymous.read("/api/session/properties").path("setup-token").asString();
        assertThat(anonymous.post("/api/setup", json("""
                {"token": "%s", "user": {"email": "%s", "password": "%s", "first_name": "Admin", "last_name": "Cabinet"},
                 "prefs": {"site_name": "Cabinet", "allow_tracking": false}}
                """, token, appAdmin.getEmail(), adminPassword)).ok()).isTrue();
        admin = MetabaseApi.asPerson(url, appAdmin.getEmail(), adminPassword);
        for (String setting : List.of("enable-public-sharing", "ai-features-enabled%3F", "metabot-enabled%3F")) {
            ok(admin.put("/api/setting/" + setting, json("{\"value\": false}")));
        }
        setCache("nocache");

        adminDb = connection("Cabinet – admin", "metabase_ro", passwordOf(METABASE), "reporting", pg);
        long adminCollection = ok(admin.post("/api/collection", json("{\"name\": \"Admin\"}"))).path("id").asLong();
        // The first approved ADMIN question (reporting.md §3.4): a join on doctor_id, which C10 must accept.
        adminCard = card("Rendez-vous par médecin", adminDb, adminCollection, ADMIN_SQL);
        adminDashboard = dashboard("ADMIN – Cabinet", adminCollection, adminCard)[0];

        for (Person p : people.values()) {
            p.dbId = connection(p.label + " – personal", p.role.role(), p.role.password(),
                    p.doctor() ? "reporting_doctor" : "reporting_secretary", pg);
            p.userId = ok(admin.post("/api/user", json("""
                    {"email": "%s", "password": "%s", "first_name": "Prénom", "last_name": "%s"}
                    """, p.account.getEmail(), p.password, p.label))).path("id").asLong();
            p.groupId = ok(admin.post("/api/permissions/group", json("{\"name\": \"%s\"}", "Personal " + p.label)))
                    .path("id").asLong();
            ok(admin.post("/api/permissions/membership", json("{\"group_id\": %d, \"user_id\": %d}", p.groupId,
                    p.userId)));
            p.collectionId = ok(admin.post("/api/collection", json("{\"name\": \"%s\"}", "Personal " + p.label)))
                    .path("id").asLong();
            p.cardId = card("Mon activité", p.dbId, p.collectionId, p.sql());
            long[] d = dashboard((p.doctor() ? "DOCTOR" : "SECRETARY") + " – Mon activité", p.collectionId, p.cardId);
            p.dashboardId = d[0];
            p.dashcardId = d[1];
        }
        lockDownPermissions();

        String key = ok(admin.post("/api/api-key", json("{\"name\": \"configuration-check\", \"group_id\": 2}")))
                .path("unmasked_key").asString();
        check = MetabaseApi.withApiKey(url, key);
        for (Person p : people.values()) {
            p.session = MetabaseApi.asPerson(url, p.account.getEmail(), p.password);
        }
    }

    @AfterAll
    void stopMetabase() {
        for (Person p : people.values()) {
            runReportingScript("remove-metabase-user.sh", p.role.role());
        }
        if (metabase != null) {
            metabase.stop();
        }
    }

    // ------------------------------------------------------------------ tests

    @Test
    @Order(1)
    void theCheckPassesAndEachPersonSeesOnlyTheirOwnFigures() {
        Report report = runCheck();
        assertThat(report.passed()).as(report.toString()).isTrue();
        MetabaseConfigCheck c = checker();
        c.run();
        for (Person p : people.values()) {
            Report as = c.checkAs(p.session, p.account.getEmail());
            assertThat(as.passed()).as(as.toString()).isTrue();

            JsonNode rows = completed(p.session.post(dashcardQuery(p), json("{}")));
            assertThat(rows).hasSize(1);
            List<Object> figures = new ArrayList<>();
            for (int i = 1; i < rows.get(0).size(); i++) {
                figures.add(rows.get(0).get(i).asInt());
            }
            assertThat(figures).as(p.label).isEqualTo(p.expectedRow);
            assertThat(completed(p.session.post("/api/card/" + p.cardId + "/query", json("{}")))).isEqualTo(rows);

            assertThat(p.session.get("/api/dashboard/" + adminDashboard).ok()).isFalse();
            assertThat(p.session.post("/api/card/" + adminCard + "/query", json("{}")).ok()).isFalse();
            for (Person other : people.values()) {
                if (other != p) {
                    assertThat(p.session.get("/api/collection/" + other.collectionId).ok()).isFalse();
                    assertThat(p.session.get("/api/dashboard/" + other.dashboardId).ok()).isFalse();
                    assertThat(p.session.get("/api/card/" + other.cardId).ok()).isFalse();
                    assertThat(p.session.post("/api/card/" + other.cardId + "/query", json("{}")).ok()).isFalse();
                }
            }
        }
    }

    @Test
    @Order(2)
    void createQueriesNoAllowsRunningSavedQuestionsOnly() {
        for (Person p : people.values()) {
            List<Long> dbs = new ArrayList<>();
            dbs.add(adminDb);
            people.values().forEach(x -> dbs.add(x.dbId));
            for (long db : dbs) {
                assertThat(p.session.post("/api/card", json("""
                        {"name": "x", "display": "table", "visualization_settings": {}, "collection_id": %d,
                         "dataset_query": {"type": "native", "database": %d, "native": {"query": "SELECT 1"}}}
                        """, p.collectionId, db)).ok()).as(p.label + " saves native on " + db).isFalse();
                assertThat(p.session.post("/api/card", json("""
                        {"name": "x", "display": "table", "visualization_settings": {}, "collection_id": %d,
                         "dataset_query": {"type": "query", "database": %d, "query": {"source-table": 1}}}
                        """, p.collectionId, db)).ok()).as(p.label + " saves query-builder on " + db).isFalse();
                assertThat(p.session.post("/api/dataset", json("""
                        {"type": "native", "database": %d, "native": {"query": "SELECT 1"}}""", db)).ok())
                        .as(p.label + " ad hoc native on " + db).isFalse();
                assertThat(p.session.post("/api/dataset", json("""
                        {"type": "query", "database": %d, "query": {"source-table": 1}}""", db)).ok())
                        .as(p.label + " ad hoc query-builder on " + db).isFalse();
            }
            assertThat(p.session.put("/api/card/" + p.cardId, json("""
                    {"dataset_query": {"type": "native", "database": %d, "native": {"query": "SELECT 2"}}}
                    """, p.dbId)).ok()).as(p.label + " edits own SQL").isFalse();
            JsonNode listed = p.session.read("/api/database").path("data");
            for (JsonNode db : listed) {
                assertThat(db.path("id").asLong()).as(p.label + " lists a connection").isEqualTo(p.dbId);
            }
            assertThat(p.session.get("/api/database/" + adminDb + "/metadata").ok()).isFalse();
            // Their saved question still runs.
            assertThat(completed(p.session.post("/api/card/" + p.cardId + "/query", json("{}")))).isNotEmpty();
        }
    }

    @Test
    @Order(3)
    void theCheckFailsOnEachDeliberateMisconfiguration() {
        Person a = people.get("A");
        Person b = people.get("B");
        Person s1 = people.get("S1");

        // A second user in a personal group.
        ok(admin.post("/api/permissions/membership", json("{\"group_id\": %d, \"user_id\": %d}", a.groupId, s1.userId)));
        assertThat(runCheck().failures("C1")).isNotEmpty();
        removeMembership(a.groupId, s1.userId);

        // A doctor's dashboard card on the other doctor's connection.
        long foreign = card("Intrus", b.dbId, a.collectionId, b.sql());
        assertThat(runCheck().failures("C3")).isNotEmpty();
        ok(admin.put("/api/card/" + foreign, json("{\"archived\": true}")));

        // All Users given view access to a personal collection.
        setCollectionAccess(1, a.collectionId, "read");
        assertThat(runCheck().failures("C4")).isNotEmpty();
        setCollectionAccess(1, a.collectionId, "none");

        // A doctor made Metabase admin.
        ok(admin.post("/api/permissions/membership", json("{\"group_id\": 2, \"user_id\": %d}", a.userId)));
        assertThat(runCheck().failures("C7")).isNotEmpty();
        removeMembership(2, a.userId);

        // The cache default changed.
        setCache("ttl");
        assertThat(runCheck().failures("C9")).isNotEmpty();
        setCache("nocache");

        Report back = runCheck();
        assertThat(back.passed()).as(back.toString()).isTrue();
    }

    @Test
    @Order(4)
    void theSavedSqlRuleFailsOnEachForbiddenReference() {
        Person a = people.get("A");
        List<String> bad = List.of(
                "SELECT count(*) FROM reporting.doctors",
                "SELECT month FROM reporting_secretary.my_booking_activity_monthly",
                "SELECT month FROM reporting_doctor.my_appointments_daily JOIN reporting_private.metabase_scope ON true",
                "SELECT month FROM reporting_doctor.my_appointments_daily, public.users",
                "SELECT month FROM reporting_doctor.my_appointments_daily WHERE '" + UUID.randomUUID() + "' IS NOT NULL",
                "SELECT month FROM reporting_doctor.my_appointments_daily WHERE 'someone@example.org' IS NOT NULL");
        for (String sql : bad) {
            setSql(a, sql);
            assertThat(runCheck().failures("C10")).as(sql).isNotEmpty();
        }
        setSql(a, a.sql());
        assertThat(runCheck().passed()).isTrue();

        // An ADMIN card may read only reporting.: a scoped schema, the private schema or an identifier literal fails.
        for (String sql : List.of("SELECT month FROM reporting_doctor.my_appointments_daily",
                "SELECT count(*) FROM reporting.doctors JOIN reporting_private.metabase_scope ON true",
                "SELECT count(*) FROM reporting.doctors WHERE doctor_id = '" + UUID.randomUUID() + "'")) {
            setAdminSql(sql);
            assertThat(runCheck().failures("C10")).as(sql).isNotEmpty();
        }
        setAdminSql(ADMIN_SQL);
        assertThat(runCheck().passed()).as("the approved ADMIN SQL with its doctor_id join passes").isTrue();
    }

    @Test
    @Order(5)
    void aRoleChangeEmptiesTheDashboardAtTheNextRun() {
        Person s2 = people.get("S2");
        assertThat(completed(s2.session.post(dashcardQuery(s2), json("{}")))).hasSize(1);
        jdbc.update("UPDATE users SET role = 'DOCTOR' WHERE id = ?", s2.account.getId());
        try {
            assertThat(completed(s2.session.post(dashcardQuery(s2), json("{}")))).isEmpty(); // nothing cached
        } finally {
            jdbc.update("UPDATE users SET role = 'SECRETARY' WHERE id = ?", s2.account.getId());
        }
        assertThat(completed(s2.session.post(dashcardQuery(s2), json("{}")))).hasSize(1);
    }

    @Test
    @Order(6)
    void revocationCutsTheDashboardWithoutAffectingAnyoneElse() {
        Person a = people.get("A");
        assertThat(completed(a.session.post(dashcardQuery(a), json("{}")))).hasSize(1);

        // §9.6 step 1: database.
        ScriptResult r = runReportingScript("remove-metabase-user.sh", a.role.role());
        assertThat(r.exitCode()).as(r.stderr()).isZero();
        assertThat(failedOrEmpty(a.session.post(dashcardQuery(a), json("{}")))).as("no data, nothing cached").isTrue();
        // Step 2: collection access removed.
        removeMembership(a.groupId, a.userId);
        setCollectionAccess(a.groupId, a.collectionId, "none");
        assertThat(a.session.get("/api/collection/" + a.collectionId).ok()).isFalse();
        // Step 3: cache invalidation is a paid feature in the open-source edition (docs/reporting.md); nothing is
        // cached anyway (C9), which the query above confirmed.
        assertThat(admin.post("/api/cache/invalidate?database=" + a.dbId, json("{}")).status()).isEqualTo(402);
        // Step 4: account deactivated.
        ok(admin.delete("/api/user/" + a.userId));
        assertThat(a.session.get("/api/dashboard/" + a.dashboardId).ok()).isFalse();

        // Everyone else is unaffected.
        for (Person p : people.values()) {
            if (p != a) {
                assertThat(completed(p.session.post(dashcardQuery(p), json("{}")))).as(p.label).hasSize(1);
            }
        }
        assertThat(completed(admin.post("/api/card/" + adminCard + "/query", json("{}")))).isNotEmpty();

        // Until step 5 the check flags the leftover connection; after it, the configuration passes again.
        assertThat(runCheck().failures("C2")).isNotEmpty();
        ok(admin.delete("/api/database/" + a.dbId));
        ok(admin.put("/api/collection/" + a.collectionId, json("{\"archived\": true}")));
        ok(admin.delete("/api/permissions/group/" + a.groupId));
        Report after = runCheck();
        assertThat(after.passed()).as(after.toString()).isTrue();
    }

    // ------------------------------------------------------------------ helpers

    private MetabaseConfigCheck checker() {
        Provisioning p = Provisioning.parse(runReportingScript("list-metabase-users.sh", "--csv").stdout(),
                runReportingScript("list-metabase-users.sh", "--staff").stdout());
        return new MetabaseConfigCheck(check, p);
    }

    private Report runCheck() {
        return checker().run();
    }

    private static JsonNode json(String template, Object... args) {
        return MetabaseApi.json().readTree(args.length == 0 ? template : template.formatted(args));
    }

    private static JsonNode ok(Response r) {
        assertThat(r.ok()).as("HTTP " + r.status() + " " + r.body()).isTrue();
        return r.body();
    }

    /** Rows of a completed query (fails otherwise). */
    private static JsonNode completed(Response r) {
        assertThat(r.ok()).as("HTTP " + r.status()).isTrue();
        assertThat(r.body().path("status").asString("")).as(r.body().toString()).isEqualTo("completed");
        return r.body().path("data").path("rows");
    }

    private static boolean failedOrEmpty(Response r) {
        return !r.ok() || !"completed".equals(r.body().path("status").asString(""))
                || r.body().path("data").path("rows").isEmpty();
    }

    private String dashcardQuery(Person p) {
        return "/api/dashboard/" + p.dashboardId + "/dashcard/" + p.dashcardId + "/card/" + p.cardId + "/query";
    }

    private long connection(String name, String user, String password, String schema, URI pg) {
        return ok(admin.post("/api/database", json("""
                {"engine": "postgres", "name": "%s", "details": {"host": "%s", "port": %d, "dbname": "%s",
                 "user": "%s", "password": "%s", "schema-filters-type": "inclusion", "schema-filters-patterns": "%s",
                 "ssl": false}}
                """, name, PG_HOST, pg.getPort(), DB, user, password, schema))).path("id").asLong();
    }

    private long card(String name, long db, long collection, String sql) {
        ObjectNode body = MetabaseApi.json().createObjectNode().put("name", name).put("display", "table")
                .put("collection_id", collection);
        body.putObject("visualization_settings");
        ObjectNode q = body.putObject("dataset_query").put("type", "native").put("database", db);
        q.putObject("native").put("query", sql);
        return ok(admin.post("/api/card", body)).path("id").asLong();
    }

    private void setSql(Person p, String sql) {
        ObjectNode body = MetabaseApi.json().createObjectNode();
        ObjectNode q = body.putObject("dataset_query").put("type", "native").put("database", p.dbId);
        q.putObject("native").put("query", sql);
        ok(admin.put("/api/card/" + p.cardId, body));
    }

    private void setAdminSql(String sql) {
        ObjectNode body = MetabaseApi.json().createObjectNode();
        ObjectNode q = body.putObject("dataset_query").put("type", "native").put("database", adminDb);
        q.putObject("native").put("query", sql);
        ok(admin.put("/api/card/" + adminCard, body));
    }

    /** A dashboard holding one card: {dashboard id, dashcard id}. */
    private long[] dashboard(String name, long collection, long cardId) {
        long id = ok(admin.post("/api/dashboard", json("{\"name\": \"%s\", \"collection_id\": %d}", name, collection)))
                .path("id").asLong();
        JsonNode d = ok(admin.put("/api/dashboard/" + id, json("""
                {"dashcards": [{"id": -1, "card_id": %d, "row": 0, "col": 0, "size_x": 12, "size_y": 6}]}
                """, cardId)));
        return new long[] {id, d.path("dashcards").get(0).path("id").asLong()};
    }

    private void setCache(String type) {
        String strategy = "nocache".equals(type) ? "{\"type\": \"nocache\"}"
                : "{\"type\": \"ttl\", \"multiplier\": 10, \"min_duration_ms\": 1000}";
        ok(admin.put("/api/cache", json("{\"model\": \"root\", \"model_id\": 0, \"strategy\": " + strategy + "}")));
    }

    /** All Users: "Create queries: No" everywhere and no collection; each personal group: view of its collection. */
    private void lockDownPermissions() {
        ObjectNode graph = (ObjectNode) admin.read("/api/permissions/graph");
        ObjectNode groups = (ObjectNode) graph.path("groups");
        List<Long> dbs = new ArrayList<>();
        dbs.add(adminDb);
        people.values().forEach(p -> dbs.add(p.dbId));
        List<Long> restricted = new ArrayList<>();
        restricted.add(1L);
        people.values().forEach(p -> restricted.add(p.groupId));
        for (long g : restricted) {
            ObjectNode perms = groups.putObject(String.valueOf(g));
            for (long db : dbs) {
                perms.putObject(String.valueOf(db)).put("view-data", "unrestricted").put("create-queries", "no");
            }
        }
        ok(admin.put("/api/permissions/graph", graph));

        ObjectNode cgraph = (ObjectNode) admin.read("/api/collection/graph");
        ObjectNode cgroups = (ObjectNode) cgraph.path("groups");
        ObjectNode allUsers = cgroups.putObject("1");
        allUsers.put("root", "none");
        people.values().forEach(p -> allUsers.put(String.valueOf(p.collectionId), "none"));
        for (JsonNode c : admin.read("/api/collection")) {
            if (c.path("id").isNumber()) {
                allUsers.put(String.valueOf(c.path("id").asLong()), "none");
            }
        }
        for (Person p : people.values()) {
            cgroups.putObject(String.valueOf(p.groupId)).put(String.valueOf(p.collectionId), "read").put("root", "none");
        }
        ok(admin.put("/api/collection/graph", cgraph));
    }

    private void setCollectionAccess(long group, long collection, String level) {
        ObjectNode cgraph = (ObjectNode) admin.read("/api/collection/graph");
        ObjectNode g = cgraph.path("groups").has(String.valueOf(group))
                ? (ObjectNode) cgraph.path("groups").path(String.valueOf(group))
                : ((ObjectNode) cgraph.path("groups")).putObject(String.valueOf(group));
        g.put(String.valueOf(collection), level);
        ok(admin.put("/api/collection/graph", cgraph));
    }

    private void removeMembership(long group, long user) {
        JsonNode all = admin.read("/api/permissions/membership");
        for (JsonNode m : all.path(String.valueOf(user))) {
            if (m.path("group_id").asLong() == group) {
                ok(admin.delete("/api/permissions/membership/" + m.path("membership_id").asLong()));
            }
        }
    }
}
