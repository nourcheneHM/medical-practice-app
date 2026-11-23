package com.cabinet.reporting.check;

import com.cabinet.reporting.check.Provisioning.Mapping;
import com.cabinet.reporting.check.Provisioning.Staff;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

/**
 * Read-only configuration check of the Metabase identity mapping (approved plan §9.7, checks C1–C10; docs/reporting.md).
 * Compares the Metabase configuration (admin API, dedicated Administrators API key) with the database provisioning
 * (list-metabase-users.sh) and reports every violation. It never changes anything.
 *
 * <p>Written for Metabase open-source {@value #METABASE_VERSION}: the Metabase API is not versioned, so the check is
 * re-validated by the Metabase integration test after every upgrade.
 *
 * <p>Command line (the key comes from the environment only, never from an argument):
 * <pre>
 *   METABASE_CHECK_API_KEY=... java -cp app.jar -Dloader.main=com.cabinet.reporting.check.MetabaseConfigCheck \
 *       org.springframework.boot.loader.launch.PropertiesLauncher \
 *       --url http://127.0.0.1:3000 --provisioning roles.csv --staff staff.csv
 * </pre>
 */
public final class MetabaseConfigCheck {

    public static final String METABASE_VERSION = "v0.65.3";
    static final int ALL_USERS = 1;
    static final int ADMINISTRATORS = 2;
    static final String API_KEY_NAME = "configuration-check";
    static final String ADMIN_DB_USER = "metabase_ro";

    private static final Pattern PERSONAL_ROLE = Pattern.compile("^mb_(doc|sec)_[0-9a-f]{8}$");
    private static final Pattern UUID_LITERAL =
            Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}", Pattern.CASE_INSENSITIVE);
    private static final Pattern EMAIL_LITERAL = Pattern.compile("[a-z0-9._%+-]+@[a-z0-9.-]+", Pattern.CASE_INSENSITIVE);
    private static final Pattern FILE_OR_INVOICE_NUMBER = Pattern.compile("\\b[PF]-\\d", Pattern.CASE_INSENSITIVE);
    private static final Pattern ID_COLUMNS = Pattern.compile("\\b(doctor_id|user_id|patient_id|actor_id)\\b");
    private static final Pattern SESSION_FUNCTIONS = Pattern.compile("\\b(current_user|session_user|current_role)\\b");
    private static final Pattern CATALOGUES = Pattern.compile("\\bpg_|\\binformation_schema\\b|\\bpublic\\s*\\.");
    private static final Pattern ADMIN_SCHEMA = Pattern.compile("\\breporting\\s*\\.");
    private static final Pattern DOCTOR_SCHEMA = Pattern.compile("\\breporting_doctor\\s*\\.");
    private static final Pattern SECRETARY_SCHEMA = Pattern.compile("\\breporting_secretary\\s*\\.");
    private static final Pattern PRIVATE_SCHEMA = Pattern.compile("\\breporting_private\\b");
    /** Effective settings that must all be false (GET /api/session/properties). */
    static final List<String> MUST_BE_FALSE = List.of("enable-public-sharing", "enable-embedding",
            "enable-embedding-static", "enable-embedding-sdk", "enable-embedding-interactive", "enable-embedding-simple",
            "enable-embedding-modular", "persisted-models-enabled", "ai-features-enabled?", "metabot-enabled?");

    /** One check result. */
    public record Finding(String check, boolean passed, String detail) {
        @Override
        public String toString() {
            return check + (passed ? " PASS " : " FAIL ") + detail;
        }
    }

    /** All findings; {@link #passed()} when none failed. */
    public record Report(List<Finding> findings) {
        public boolean passed() {
            return findings.stream().allMatch(Finding::passed);
        }

        public List<Finding> failures(String check) {
            return findings.stream().filter(f -> !f.passed() && f.check().equals(check)).toList();
        }

        @Override
        public String toString() {
            StringBuilder sb = new StringBuilder();
            findings.forEach(f -> sb.append(f).append('\n'));
            sb.append(passed() ? "RESULT: PASS" : "RESULT: FAIL");
            return sb.toString();
        }
    }

    // ------------------------------------------------------------------ model read from Metabase

    record Person(long id, String email, boolean active, boolean superuser, Set<Long> groups) {
    }

    record Group(long id, String name, String magic) {
        boolean personal() {
            return magic == null;
        }
    }

    record Connection(long id, String name, String user, String schemaFilterType, String schemaFilter,
                      boolean sample) {
    }

    record Card(long id, String name, Long collectionId, long databaseId, boolean nativeQuery, String sql) {
    }

    record Dashboard(long id, String name, Long collectionId, List<Long> cardIds) {
    }

    record Collection(long id, String name, Long personalOwner) {
    }

    private final MetabaseApi api;
    private final Provisioning provisioning;
    private final List<Finding> findings = new ArrayList<>();

    private List<Person> people;
    private Map<Long, Group> groups;
    private Map<Long, Connection> connections;
    private Map<Long, Card> cards;
    private List<Dashboard> dashboards;
    private Map<Long, Collection> collections;
    private JsonNode dataGraph;
    private JsonNode collectionGraph;
    private Map<String, Mapping> mappingByRole;
    private Map<String, Staff> staffByEmail;

    public MetabaseConfigCheck(MetabaseApi api, Provisioning provisioning) {
        this.api = api;
        this.provisioning = provisioning;
    }

    // ------------------------------------------------------------------ entry points

    public static void main(String[] args) throws IOException {
        Map<String, String> opts = new HashMap<>();
        for (int i = 0; i + 1 < args.length; i += 2) {
            opts.put(args[i], args[i + 1]);
        }
        String url = opts.get("--url");
        if (url == null || !opts.containsKey("--provisioning") || !opts.containsKey("--staff")) {
            System.err.println("usage: --url <metabase> --provisioning <list --csv output> --staff <list --staff output>"
                    + " (API key in METABASE_CHECK_API_KEY)");
            System.exit(2);
        }
        Provisioning p = Provisioning.parse(
                Files.readString(Path.of(opts.get("--provisioning")), StandardCharsets.UTF_8),
                Files.readString(Path.of(opts.get("--staff")), StandardCharsets.UTF_8));
        Report report;
        try {
            report = new MetabaseConfigCheck(MetabaseApi.withApiKey(url, System.getenv("METABASE_CHECK_API_KEY")), p)
                    .run();
        } catch (RuntimeException e) {
            System.err.println("check could not run: " + e.getMessage());
            System.exit(3);
            return;
        }
        System.out.println(report);
        System.exit(report.passed() ? 0 : 1);
    }

    /** Runs C1–C5 and C7–C10 with the admin API key. C6 needs each person's credentials: {@link #checkAs}. */
    public Report run() {
        load();
        Map<Long, Long> collectionOfGroup = c4CollectionPermissions();
        Map<Long, Long> connectionOfGroup = c1c2c3Mapping(collectionOfGroup);
        c5DataPermissions();
        c7Administrators();
        c8Accounts();
        c9Settings();
        c10SavedSql(collectionOfGroup, connectionOfGroup);
        return new Report(List.copyOf(findings));
    }

    /**
     * C6, as one person with their own session: they see only their own collection, and every other personal
     * collection, dashboard and card, and every query on another connection, is refused. Run after {@link #run()}.
     */
    public Report checkAs(MetabaseApi asPerson, String email) {
        List<Finding> out = new ArrayList<>();
        Person person = people.stream().filter(p -> p.email().equals(email.toLowerCase(Locale.ROOT))).findFirst()
                .orElse(null);
        if (person == null) {
            out.add(new Finding("C6", false, email + ": no Metabase account"));
            return new Report(out);
        }
        Set<Long> ownCollections = new HashSet<>();
        for (Collection c : collections.values()) {
            if (Objects.equals(c.personalOwner(), person.id())) {
                ownCollections.add(c.id());
            }
            for (long g : person.groups()) {
                if (groups.containsKey(g) && groups.get(g).personal() && level(collectionGraph, g, c.id()) != null) {
                    ownCollections.add(c.id());
                }
            }
        }
        List<String> violations = new ArrayList<>();
        for (JsonNode c : asPerson.read("/api/collection")) {
            JsonNode id = c.path("id");
            if (id.isNumber() && !ownCollections.contains(id.asLong())) {
                violations.add("lists collection " + id.asLong());
            }
        }
        for (Collection c : collections.values()) {
            if (!ownCollections.contains(c.id()) && asPerson.get("/api/collection/" + c.id()).ok()) {
                violations.add("opens collection " + c.id());
            }
        }
        for (Dashboard d : dashboards) {
            if (!ownCollections.contains(d.collectionId()) && asPerson.get("/api/dashboard/" + d.id()).ok()) {
                violations.add("opens dashboard " + d.id());
            }
        }
        Set<Long> ownConnections = new HashSet<>();
        for (Card card : cards.values()) {
            if (ownCollections.contains(card.collectionId())) {
                ownConnections.add(card.databaseId());
                continue;
            }
            if (asPerson.get("/api/card/" + card.id()).ok()) {
                violations.add("opens card " + card.id());
            }
            if (asPerson.post("/api/card/" + card.id() + "/query", MetabaseApi.json().createObjectNode()).ok()) {
                violations.add("runs card " + card.id());
            }
        }
        for (Connection db : connections.values()) {
            var q = MetabaseApi.json().createObjectNode().put("database", db.id()).put("type", "native");
            q.putObject("native").put("query", "SELECT 1");
            if (asPerson.post("/api/dataset", q).ok()) {
                violations.add("runs an ad hoc query on connection " + db.id());
            }
            if (!ownConnections.contains(db.id()) && asPerson.get("/api/database/" + db.id() + "/metadata").ok()) {
                violations.add("reads the metadata of connection " + db.id());
            }
        }
        for (JsonNode db : asPerson.read("/api/database").path("data")) {
            if (!ownConnections.contains(db.path("id").asLong())) {
                violations.add("lists connection " + db.path("id").asLong());
            }
        }
        out.add(violations.isEmpty() ? new Finding("C6", true, email + ": only their own collection and connection")
                : new Finding("C6", false, email + ": " + String.join("; ", violations)));
        return new Report(out);
    }

    // ------------------------------------------------------------------ loading

    private void load() {
        mappingByRole = new HashMap<>();
        provisioning.mappings().forEach(m -> mappingByRole.put(m.pgRole(), m));
        staffByEmail = new HashMap<>();
        provisioning.staff().forEach(s -> staffByEmail.put(s.email(), s));

        people = new ArrayList<>();
        for (JsonNode u : api.read("/api/user?status=all").path("data")) {
            Set<Long> g = new HashSet<>();
            u.path("group_ids").forEach(x -> g.add(x.asLong()));
            people.add(new Person(u.path("id").asLong(), u.path("email").asString("").toLowerCase(Locale.ROOT),
                    u.path("is_active").asBoolean(false), u.path("is_superuser").asBoolean(false), g));
        }
        groups = new LinkedHashMap<>();
        for (JsonNode g : api.read("/api/permissions/group")) {
            JsonNode magic = g.path("magic_group_type");
            groups.put(g.path("id").asLong(), new Group(g.path("id").asLong(), g.path("name").asString(""),
                    magic.isString() ? magic.asString() : null));
        }
        connections = new LinkedHashMap<>();
        for (JsonNode d : api.read("/api/database").path("data")) {
            JsonNode details = d.path("details");
            connections.put(d.path("id").asLong(), new Connection(d.path("id").asLong(), d.path("name").asString(""),
                    details.path("user").asString(""), details.path("schema-filters-type").asString(""),
                    details.path("schema-filters-patterns").asString(""), d.path("is_sample").asBoolean(false)));
        }
        collections = new LinkedHashMap<>();
        for (JsonNode c : api.read("/api/collection")) {
            if (c.path("id").isNumber() && !c.path("archived").asBoolean(false)) {
                JsonNode owner = c.path("personal_owner_id");
                collections.put(c.path("id").asLong(), new Collection(c.path("id").asLong(), c.path("name").asString(""),
                        owner.isNumber() ? owner.asLong() : null));
            }
        }
        cards = new LinkedHashMap<>();
        for (JsonNode c : api.read("/api/card?f=all")) {
            if (c.path("archived").asBoolean(false)) {
                continue;
            }
            JsonNode q = c.path("dataset_query");
            String sql = nativeSql(q);
            JsonNode coll = c.path("collection_id");
            cards.put(c.path("id").asLong(), new Card(c.path("id").asLong(), c.path("name").asString(""),
                    coll.isNumber() ? coll.asLong() : null, c.path("database_id").asLong(-1), sql != null,
                    sql == null ? "" : sql));
        }
        dashboards = new ArrayList<>();
        List<String> places = new ArrayList<>();
        places.add("root");
        collections.keySet().forEach(id -> places.add(String.valueOf(id)));
        for (String place : places) {
            for (JsonNode item : api.read("/api/collection/" + place + "/items?models=dashboard").path("data")) {
                JsonNode d = api.read("/api/dashboard/" + item.path("id").asLong());
                List<Long> ids = new ArrayList<>();
                for (JsonNode dc : d.path("dashcards")) {
                    if (dc.path("card_id").isNumber()) {
                        ids.add(dc.path("card_id").asLong());
                    }
                }
                JsonNode coll = d.path("collection_id");
                dashboards.add(new Dashboard(d.path("id").asLong(), d.path("name").asString(""),
                        coll.isNumber() ? coll.asLong() : null, ids));
            }
        }
        dataGraph = api.read("/api/permissions/graph").path("groups");
        collectionGraph = api.read("/api/collection/graph").path("groups");
    }

    /** The SQL of a native question, in the legacy or the stage-based query format; null for a query-builder card. */
    static String nativeSql(JsonNode q) {
        if ("native".equals(q.path("type").asString("")) && q.path("native").path("query").isString()) {
            return q.path("native").path("query").asString();
        }
        StringBuilder sql = new StringBuilder();
        boolean nativeStage = false;
        for (JsonNode stage : q.path("stages")) {
            if ("mbql.stage/native".equals(stage.path("lib/type").asString(""))) {
                nativeStage = true;
                sql.append(stage.path("native").asString("")).append('\n');
            }
        }
        return nativeStage ? sql.toString() : null;
    }

    // ------------------------------------------------------------------ C4

    /** C4: collection permissions. Returns, per personal group, its one readable collection. */
    private Map<Long, Long> c4CollectionPermissions() {
        List<String> v = new ArrayList<>();
        Map<Long, Long> collectionOfGroup = new HashMap<>();
        Map<Long, Long> groupOfCollection = new HashMap<>();
        JsonNode allUsers = collectionGraph.path(String.valueOf(ALL_USERS));
        for (var e : allUsers.properties()) {
            if (!"none".equals(e.getValue().asString(""))) {
                v.add("All Users has '" + e.getValue().asString("") + "' on collection " + e.getKey());
            }
        }
        for (Group g : groups.values()) {
            if (!g.personal()) {
                continue;
            }
            JsonNode perms = collectionGraph.path(String.valueOf(g.id()));
            for (var e : perms.properties()) {
                String level = e.getValue().asString("");
                if ("none".equals(level)) {
                    continue;
                }
                if ("root".equals(e.getKey())) {
                    v.add("group '" + g.name() + "' has '" + level + "' on the root collection");
                    continue;
                }
                long cid = Long.parseLong(e.getKey());
                if (!"read".equals(level)) {
                    v.add("group '" + g.name() + "' has '" + level + "' on collection " + cid + " (view only)");
                }
                if (collectionOfGroup.containsKey(g.id())) {
                    v.add("group '" + g.name() + "' can read more than one collection");
                }
                collectionOfGroup.put(g.id(), cid);
                Long other = groupOfCollection.put(cid, g.id());
                if (other != null) {
                    v.add("collection " + cid + " is readable by two personal groups (" + other + ", " + g.id() + ")");
                }
            }
            if (!collectionOfGroup.containsKey(g.id())) {
                v.add("group '" + g.name() + "' has no collection");
            }
        }
        report("C4", v, "All Users has no collection access; each personal collection is readable by one group only");
        return collectionOfGroup;
    }

    // ------------------------------------------------------------------ C1, C2, C3

    /** C1–C3: one member per personal group, the matching connection, every card on that connection. */
    private Map<Long, Long> c1c2c3Mapping(Map<Long, Long> collectionOfGroup) {
        List<String> c1 = new ArrayList<>();
        List<String> c2 = new ArrayList<>();
        List<String> c3 = new ArrayList<>();
        Map<Long, Long> connectionOfGroup = new HashMap<>();

        // C2: every connection is the admin one or a personal one mapped to a valid role, with the right schema.
        Map<String, Long> connectionOfRole = new HashMap<>();
        for (Connection db : connections.values()) {
            if (db.sample()) {
                c2.add("sample database '" + db.name() + "' present");
            } else if (ADMIN_DB_USER.equals(db.user())) {
                if (!"inclusion".equals(db.schemaFilterType()) || !"reporting".equals(db.schemaFilter().strip())) {
                    c2.add("admin connection " + db.id() + " is not limited to schema reporting");
                }
            } else if (PERSONAL_ROLE.matcher(db.user()).matches()) {
                Mapping m = mappingByRole.get(db.user());
                if (m == null || !m.mappingOk()) {
                    c2.add("connection " + db.id() + " uses " + db.user() + ", which has no valid mapping");
                } else if (!"inclusion".equals(db.schemaFilterType()) || !m.schema().equals(db.schemaFilter().strip())) {
                    c2.add("connection " + db.id() + " (" + m.kind() + ") is not limited to schema " + m.schema());
                }
                if (connectionOfRole.put(db.user(), db.id()) != null) {
                    c2.add("role " + db.user() + " has two connections");
                }
            } else {
                c2.add("connection " + db.id() + " uses an unexpected database user");
            }
        }

        Map<Long, Long> personalGroupOfPerson = new HashMap<>();
        for (Group g : groups.values()) {
            if (!g.personal()) {
                continue;
            }
            List<Person> members = people.stream().filter(p -> p.groups().contains(g.id())).toList();
            if (members.size() != 1) {
                c1.add("group '" + g.name() + "' has " + members.size() + " members (exactly one expected)");
            }
            for (Person p : members) {
                Long previous = personalGroupOfPerson.put(p.id(), g.id());
                if (previous != null) {
                    c1.add(p.email() + " is in two personal groups");
                }
            }
            Long collection = collectionOfGroup.get(g.id());
            Set<Long> used = new HashSet<>();
            if (collection != null) {
                cardsOf(collection).forEach(c -> used.add(c.databaseId()));
            }
            if (used.size() != 1) {
                c3.add("collection of group '" + g.name() + "' uses " + used.size() + " connections (exactly one)");
                continue;
            }
            long dbId = used.iterator().next();
            connectionOfGroup.put(g.id(), dbId);
            Connection db = connections.get(dbId);
            Mapping m = db == null ? null : mappingByRole.get(db.user());
            if (m == null) {
                c3.add("collection of group '" + g.name() + "' uses connection " + dbId
                        + ", which is not a personal connection");
                continue;
            }
            if (members.size() == 1 && !members.getFirst().email().equals(m.email())) {
                c1.add("group '" + g.name() + "': member is not the person mapped to " + m.pgRole());
            }
        }
        // C3: every card of a personal collection, and of every dashboard in it, is on that person's connection;
        // other collections (admin) use the admin connection only; nobody else's personal collection holds content.
        for (Collection c : collections.values()) {
            Long group = collectionOfGroup.entrySet().stream().filter(e -> e.getValue() == c.id())
                    .map(Map.Entry::getKey).findFirst().orElse(null);
            if (group != null) {
                Long expected = connectionOfGroup.get(group);
                for (Card card : cardsOf(c.id())) {
                    if (expected != null && card.databaseId() != expected) {
                        c3.add("card " + card.id() + " in personal collection " + c.id() + " uses connection "
                                + card.databaseId());
                    }
                }
            } else if (c.personalOwner() != null && !isAdmin(c.personalOwner())) {
                if (!cardsOf(c.id()).isEmpty()) {
                    c3.add("user collection " + c.id() + " of a non-admin holds questions or dashboards");
                }
            } else {
                for (Card card : cardsOf(c.id())) {
                    if (!isAdminConnection(card.databaseId())) {
                        c3.add("card " + card.id() + " in admin collection " + c.id() + " uses a personal connection");
                    }
                }
            }
        }
        for (Card card : cards.values()) {
            if (card.collectionId() == null && !isAdminConnection(card.databaseId())) {
                c3.add("card " + card.id() + " in the root collection uses a personal connection");
            }
        }
        for (Dashboard d : dashboards) {
            if (d.collectionId() == null) {
                for (long id : d.cardIds()) {
                    Card card = cards.get(id);
                    if (card != null && !isAdminConnection(card.databaseId())) {
                        c3.add("dashboard " + d.id() + " in the root collection shows a personal card " + id);
                    }
                }
            }
        }
        report("C1", c1, "each personal group has exactly one member, the person mapped to its connection");
        report("C2", c2, "every connection is the admin one or a mapped personal role of the right kind");
        report("C3", c3, "every card of every personal dashboard uses that person's connection");
        return connectionOfGroup;
    }

    /** The cards of a collection: saved in it, or shown by a dashboard saved in it. */
    private List<Card> cardsOf(long collectionId) {
        Map<Long, Card> out = new LinkedHashMap<>();
        cards.values().stream().filter(c -> Objects.equals(c.collectionId(), collectionId))
                .forEach(c -> out.put(c.id(), c));
        for (Dashboard d : dashboards) {
            if (Objects.equals(d.collectionId(), collectionId)) {
                for (long id : d.cardIds()) {
                    Card c = cards.get(id);
                    if (c != null) {
                        out.put(id, c);
                    }
                }
            }
        }
        return List.copyOf(out.values());
    }

    private boolean isAdminConnection(long dbId) {
        Connection db = connections.get(dbId);
        return db != null && ADMIN_DB_USER.equals(db.user());
    }

    private boolean isAdmin(long personId) {
        return people.stream().anyMatch(p -> p.id() == personId && p.superuser());
    }

    // ------------------------------------------------------------------ C5

    private void c5DataPermissions() {
        List<String> v = new ArrayList<>();
        for (Group g : groups.values()) {
            if (g.id() == ADMINISTRATORS) {
                continue;
            }
            if (!g.personal() && g.id() != ALL_USERS) {
                if (people.stream().anyMatch(p -> p.groups().contains(g.id()))) {
                    v.add("system group '" + g.name() + "' has members");
                }
                continue;
            }
            JsonNode perms = dataGraph.path(String.valueOf(g.id()));
            for (Connection db : connections.values()) {
                JsonNode p = perms.path(String.valueOf(db.id()));
                String create = p.path("create-queries").asString("no");
                if (!"no".equals(create)) {
                    v.add("group '" + g.name() + "' has 'Create queries: " + create + "' on connection " + db.id());
                }
                for (String key : List.of("data-model", "details", "transforms")) {
                    JsonNode extra = p.path(key);
                    if (!extra.isMissingNode() && !"no".equals(extra.asString("")) && !"none".equals(extra.asString(""))
                            && !"none".equals(extra.path("schemas").asString(""))) {
                        v.add("group '" + g.name() + "' has '" + key + "' rights on connection " + db.id());
                    }
                }
            }
        }
        report("C5", v, "All Users and the personal groups have 'Create queries: No' on every connection");
    }

    // ------------------------------------------------------------------ C7, C8

    private void c7Administrators() {
        List<String> v = new ArrayList<>();
        for (Person p : people) {
            if (!p.active() || !(p.superuser() || p.groups().contains((long) ADMINISTRATORS))) {
                continue;
            }
            Staff s = staffByEmail.get(p.email());
            if (s == null || !"ADMIN".equals(s.role()) || !s.enabled()) {
                v.add(p.email() + " is a Metabase administrator but not an enabled application ADMIN");
            }
        }
        for (JsonNode key : api.read("/api/api-key")) {
            if (!API_KEY_NAME.equals(key.path("name").asString(""))) {
                v.add("unexpected API key '" + key.path("name").asString("") + "'");
            }
        }
        report("C7", v, "Administrators are application ADMINs only; only the '" + API_KEY_NAME + "' API key exists");
    }

    private void c8Accounts() {
        List<String> v = new ArrayList<>();
        Map<String, Mapping> mappingByEmail = new HashMap<>();
        provisioning.mappings().forEach(m -> mappingByEmail.put(m.email(), m));
        for (Person p : people) {
            boolean inPersonalGroup = p.groups().stream().anyMatch(g -> groups.containsKey(g) && groups.get(g).personal());
            if (!p.active()) {
                if (inPersonalGroup) {
                    v.add("deactivated account " + p.email() + " is still in a personal group");
                }
                continue;
            }
            Staff s = staffByEmail.get(p.email());
            if (s == null || !s.enabled()) {
                v.add(p.email() + " is not an enabled ADMIN, DOCTOR or SECRETARY account");
                continue;
            }
            if (!p.superuser()) {
                Mapping m = mappingByEmail.get(p.email());
                if (m == null || !m.mappingOk()) {
                    v.add(p.email() + " has no valid reporting mapping");
                }
                if (!inPersonalGroup) {
                    v.add(p.email() + " is in no personal group");
                }
            }
        }
        report("C8", v, "every active account is an enabled staff member; every non-admin has a mapping");
    }

    // ------------------------------------------------------------------ C9

    private void c9Settings() {
        List<String> v = new ArrayList<>();
        JsonNode props = api.read("/api/session/properties");
        for (String key : MUST_BE_FALSE) {
            JsonNode value = props.path(key);
            if (!value.isMissingNode() && !(value.isBoolean() && !value.asBoolean())) {
                v.add(key + " is " + value);
            }
        }
        JsonNode cache = api.read("/api/cache?model=root").path("data");
        boolean noCache = false;
        for (JsonNode policy : cache) {
            if ("root".equals(policy.path("model").asString("")) && "nocache".equals(
                    policy.path("strategy").path("type").asString(""))) {
                noCache = true;
            } else {
                v.add("cache policy " + policy.path("model").asString("") + " is "
                        + policy.path("strategy").path("type").asString(""));
            }
        }
        if (!noCache) {
            v.add("the default cache policy is not \"Don't cache results\"");
        }
        report("C9", v, "no caching, public sharing, embedding, model persistence or AI features");
    }

    // ------------------------------------------------------------------ C10

    private void c10SavedSql(Map<Long, Long> collectionOfGroup, Map<Long, Long> connectionOfGroup) {
        List<String> v = new ArrayList<>();
        Set<String> names = new HashSet<>();
        for (Staff s : provisioning.staff()) {
            for (String n : List.of(s.firstName(), s.lastName())) {
                if (n != null && n.strip().length() >= 3) {
                    names.add(n.strip().toLowerCase(Locale.ROOT));
                }
            }
        }
        Set<Long> checked = new HashSet<>();
        for (var e : collectionOfGroup.entrySet()) {
            Long dbId = connectionOfGroup.get(e.getKey());
            Connection db = dbId == null ? null : connections.get(dbId);
            Mapping m = db == null ? null : mappingByRole.get(db.user());
            for (Card card : cardsOf(e.getValue())) {
                checked.add(card.id());
                if (!card.nativeQuery()) {
                    v.add("card " + card.id() + " in a personal collection is not a reviewed SQL question");
                    continue;
                }
                String sql = card.sql().toLowerCase(Locale.ROOT);
                String own = m == null ? null : m.schema();
                Pattern ownSchema = "reporting_doctor".equals(own) ? DOCTOR_SCHEMA : SECRETARY_SCHEMA;
                Pattern otherSchema = "reporting_doctor".equals(own) ? SECRETARY_SCHEMA : DOCTOR_SCHEMA;
                if (own == null || !ownSchema.matcher(sql).find()) {
                    v.add("card " + card.id() + " does not read its own scoped schema");
                }
                if (ADMIN_SCHEMA.matcher(sql).find() || otherSchema.matcher(sql).find()) {
                    v.add("card " + card.id() + " references another reporting schema");
                }
                commonSqlRules(card, sql, names, v);
                if (ID_COLUMNS.matcher(sql).find() || SESSION_FUNCTIONS.matcher(sql).find()) {
                    v.add("card " + card.id() + " contains an id column or a session function");
                }
            }
        }
        for (Card card : cards.values()) {
            if (checked.contains(card.id()) || !isAdminConnection(card.databaseId()) || !card.nativeQuery()) {
                continue;
            }
            String sql = card.sql().toLowerCase(Locale.ROOT);
            if (DOCTOR_SCHEMA.matcher(sql).find() || SECRETARY_SCHEMA.matcher(sql).find()) {
                v.add("admin card " + card.id() + " references a scoped schema");
            }
            // Plan §9.7 C10: ADMIN cards may reference only reporting.; the ADMIN views expose doctor_id by design
            // (joins on reporting.doctors), so the id-column rule applies to personal cards only.
            commonSqlRules(card, sql, names, v);
        }
        report("C10", v, "saved SQL reads only its own schema and holds no identifier");
    }

    /** Rules for every card: no private schema, catalogue or public table, no identifier literal, no staff name. */
    private static void commonSqlRules(Card card, String sql, Set<String> names, List<String> v) {
        if (PRIVATE_SCHEMA.matcher(sql).find() || CATALOGUES.matcher(sql).find()) {
            v.add("card " + card.id() + " references reporting_private, public or a system catalogue");
        }
        if (UUID_LITERAL.matcher(sql).find() || EMAIL_LITERAL.matcher(sql).find()
                || FILE_OR_INVOICE_NUMBER.matcher(sql).find()) {
            v.add("card " + card.id() + " contains an identifier literal (UUID, e-mail, file or invoice number)");
        }
        for (String n : names) {
            if (Pattern.compile("\\b" + Pattern.quote(n) + "\\b").matcher(sql).find()) {
                v.add("card " + card.id() + " contains a person's name");
                break;
            }
        }
    }

    // ------------------------------------------------------------------ helpers

    private static String level(JsonNode graph, long group, long collection) {
        String l = graph.path(String.valueOf(group)).path(String.valueOf(collection)).asString("none");
        return "none".equals(l) ? null : l;
    }

    private void report(String check, List<String> violations, String passMessage) {
        if (violations.isEmpty()) {
            findings.add(new Finding(check, true, passMessage));
        } else {
            violations.forEach(x -> findings.add(new Finding(check, false, x)));
        }
    }
}
