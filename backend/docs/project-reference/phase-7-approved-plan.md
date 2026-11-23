# Phase 7 plan: reporting and analytics (APPROVED)

Proposed and approved on 22 nov. 2026. This is the reference for implementation; any deviation or implementation choice
is recorded in `docs/decisions.md`.
- **Revision 2** (same day): all statistics dashboards in Metabase with role-restricted access (ADMIN, DOCTOR, SECRETARY),
  restrictions enforced in PostgreSQL by one role and one connection per person.
- **Revision 3** (same day): D1–D15 approved, subject to three amendments, now built into the plan:
  1. immediate PostgreSQL revocation (§7.1, §11.2);
  2. Metabase caching (§3.2, §9.4, §9.6);
  3. verified Metabase identity mapping, tested with two doctors and two secretaries (§9.7, §11.3).

  The changes from revision 2 are listed in §17.
- **Final** (same day): D16, D17 and the overall architecture approved, with four clarifications (§18):
  1. the mapping deletion is committed before any session is terminated (§7.1);
  2. the group membership is revoked, and dependencies are checked, before `DROP ROLE` (§7.1, §11.2);
  3. tests for "Create queries: No", and a check of the saved SQL (§9.7 C10, §11.3);
  4. the check's API key is defined: its group and how it is stored (§9.7).

Implementation starts only on your explicit authorisation.

**Sources**
- Project brief §10 Phase 7:
  - administrative statistics, financial reporting, anonymised CSV export;
  - Metabase integration, restricted database views and read-only access;
  - no direct access for Metabase to medical records or unnecessary patient identifiers;
  - synthetic or anonymised data for demonstrations.
- Project brief §5: in-app dashboard removed; AI assistant deferred.
- Project brief §7: Metabase read-only; no medical identifiers or patient data in analytics.
- Existing design:
  - `metabase_ro` has CONNECT only (`docker/postgres/init/01-roles.sh`);
  - `cabinet_owner` cannot create roles (`NOCREATEROLE`).
- Metabase documentation, read on 22 nov. 2026:
  - `permissions/data`, `permissions/row-and-column-security`, `permissions/impersonation`, `permissions/collections`;
  - `configuring-metabase/caching`, `people-and-groups/managing`, `monitor/session-management`,
    `people-and-groups/api-keys`;
  - the published API specification `api.json`.

---

## 1. Scope

**In scope**
* A `reporting` schema of **aggregate-only** views for the ADMIN dashboard.
* Two **per-user scoped** schemas, `reporting_doctor` and `reporting_secretary`, whose views return only the statistics of
  the person querying.
* PostgreSQL roles that make those restrictions hold **in the database**: one shared admin connection role
  (`metabase_ro`), and one login role per doctor and per secretary using Metabase.
* Three Metabase dashboards: ADMIN (practice-wide), DOCTOR (own activity), SECRETARY (own activity).
* Provisioning and **revocation** procedures, and an automated **Metabase configuration check**.
* The anonymised CSV export for the admin (aggregates only, audited), the Metabase development set-up, synthetic demo
  data.

**Out of scope**
* Any analytics page in the React application (D1). Patients have no Metabase access at all.
* Row-level patient exports, the AI assistant, predictions, real-time streaming.
* Metabase production deployment (Member 4).
* Any change to Phases 0–6 behaviour.

## 2. Principles

1. **Aggregates only.** No view returns one row per patient, appointment, invoice or payment.
2. **No patient identifiers, no medical content.**
   - No name, file number, e-mail, phone, address, birth date, patient or account id, and no free text.
   - Ages only as bands; medical activity only as counts.
3. **Small-count suppression.** Groups defined by a patient attribute (age band) below k = 5 are suppressed.
4. **Data-level restriction, not dashboard visibility.**
   - PostgreSQL decides what a doctor or secretary can see: their connection's role can read only their scoped views,
     and those views return only their own rows.
   - Metabase dashboards, collections and filters are a convenience on top, never the security boundary.
5. **Least privilege.**
   - Every reporting role reads only the views of its own schema. None can read a `public` table, the other schemas, or
     the scope table.
   - Views are owned by `cabinet_owner` and run with the owner's rights, so no reporting role needs a base-table
     privilege.
6. **Exact money.**
   - Millimes and cents are summed as integers.
   - The TND display column `NUMERIC(14,3)` is `millimes / 1000`, exactly.
   - Corrected payments are excluded, and cancelled invoices are excluded from receivables.
   - Rates are statistics, rounded to 4 decimals.
7. **Practice time.** Every period uses an explicit `AT TIME ZONE 'Africa/Tunis'`, independent of session time zones.
8. **No stored copies of results.**
   - Metabase result caching is disabled, so no statistics outlive the database access that produced them (§3.2).
   - Public links and embedding are disabled.
9. **One source of truth.** Metabase, the CSV export and the tests read the same views.

## 3. What Metabase can and cannot enforce (investigation)

### 3.1 Permissions (open-source edition)

| Feature | Edition | Quote |
|---|---|---|
| Row-level security ("row and column security", formerly "data sandboxing") | Pro / Enterprise only | "Row and column security is only available on Pro and Enterprise plans (both self-hosted and on Metabase Cloud)." |
| Connection impersonation (a database role per group; PostgreSQL supported) | Pro / Enterprise only | "Impersonation access is only available on Pro and Enterprise plans (both self-hosted and on Metabase Cloud)." |
| "View data" levels other than "Can view", including "Blocked" | Pro / Enterprise only | "In the free, open-source version of Metabase, the **View data** setting defaults to "Can view"." |
| "Create queries" (Query builder and native, Query builder only, Granular, No) | all editions | "Creating queries includes the ability to drill-through and filter questions, or anything that involves changing the results." |
| Collection permissions | all editions | "Collection permissions only apply to viewing and curating existing questions, models, and dashboards." |
| Group permissions combine | all editions | "Metabase gives people the most permissive access to data across all of their groups." |

### 3.2 Caching, sessions and the API (open-source edition)

| Topic | Finding |
|---|---|
| Result caching policies | Duration and Schedule policies, and the per-database, per-dashboard and per-question policies, are Pro / Enterprise only ("Question caching is only available on Pro and Enterprise plans"). The site-wide **default policy** and **"Don't cache results"** carry no Pro marker ("If you select "Don't cache results" … Metabase won't cache its results"). The documentation does not state whether caching is on by default. |
| Where cached results are kept, and for whom | In Metabase's application database. The documentation does not say that cached results are kept per user or re-checked against permissions before being served. |
| Clearing caches | Admin "Clear cache" actions, and the admin API `POST /api/cache/invalidate?database=…` (present in the published API specification). |
| Deactivating an account | "Deactivating an account will mark it as inactive and prevent the user from logging in". The documentation does not say that existing sessions end. |
| Ending existing sessions | "Session management is only available on Pro and Enterprise plans" ("Revoking a session signs that person out immediately" is that paid feature). |
| Admin API for checks | Present in the published specification: `/api/permissions/group`, `/api/permissions/membership`, `/api/permissions/graph`, `/api/collection/graph`, `/api/collection/{id}/items`, `/api/dashboard/{id}`, `/api/card/{id}`, `/api/user`, `/api/database`, `/api/cache`, `/api/setting/{key}`. API keys carry a group's permissions; "We don't version the Metabase API", so the check is pinned to the Metabase version used. |
| Model persistence | Writes result tables into the data warehouse and needs write rights on a schema. It is impossible for the reporting roles (they cannot write) and stays off. |

### 3.3 Consequences and chosen design

* In the open-source edition, Metabase cannot filter rows per user, and collection permissions do not restrict the data
  behind dashboards. A single shared connection with a "doctor" filter would **not** be secure.
* **Restriction in PostgreSQL** (unchanged from revision 2):
  - one login role and one Metabase connection per doctor and per secretary;
  - scoped views filtered on `current_user` through a private mapping table (§5.4);
  - Dr A's connection can only ever return Dr A's rows, for dashboards, filters, drill-through, the query builder and
    native SQL alike.
* **Caching cannot be scoped per person in the open-source edition**, because per-database and per-question policies
  are paid features. So the site-wide default is set to **"Don't cache results"**, and the configuration check fails if
  it is anything else (§9.4, §9.7).
  - Every dashboard view therefore runs a fresh query with the person's current database role.
  - Revoking the role, or changing the person's application role, takes effect on the next query.
  - Cache invalidation is still run as part of revocation, as a second layer (§9.6).
* **Existing Metabase sessions cannot be ended in the open-source edition.** Revocation therefore does not rely on them
  ending:
  - the database role is dropped (§7.1), so the personal connection can no longer query;
  - caching is off;
  - the account loses its group and collection access, then is deactivated (§9.6).

  What remains: numbers already displayed in an open browser tab stay on screen until the tab is closed or refreshed.
  No new data can be fetched.
* **The Metabase mapping (person → group → collection → connection) is configuration.** It is now verified
  automatically (§9.7), and tested end to end with two doctors and two secretaries (§11.3).

**Alternatives considered**
* **Metabase Pro / Enterprise.** Connection impersonation, per-database cache policies and session revocation are
  available there, with the same database design. It's a paid licence, so it's kept as a later option.
* **Shared connection plus dashboard filters or collections only.** Rejected: not secure.
* **Statistics outside Metabase.** Rejected by decision D1 (no React analytics pages).

## 4. Roles and access

| Who | PostgreSQL role (Metabase connection) | Can read | Cannot read |
|---|---|---|---|
| ADMIN (Metabase Administrators) | `metabase_ro` (connection "Cabinet – admin") | every view of `reporting` | `public`, `reporting_doctor`, `reporting_secretary`, `reporting_private` |
| Each DOCTOR | `mb_doc_<id>` (member of NOLOGIN group role `reporting_doctor`), own connection | views of `reporting_doctor`, filtered to themselves | everything else, including other doctors' rows |
| Each SECRETARY | `mb_sec_<id>` (member of `reporting_secretary`), own connection | views of `reporting_secretary`, filtered to themselves, plus practice-wide notification delivery (D12) | everything else |
| Backend (`cabinet_app`) | – | `reporting` views (CSV export only) | the scoped schemas, the scope table |
| PATIENT | no role, no Metabase account | nothing | everything |

* A scoped role whose mapping is missing, or whose application account is disabled or no longer has the matching role,
  sees **no rows**. This takes effect at the next query, even on a connection that is already open.
* Reporting roles are not members of each other and cannot `SET ROLE` to another reporting role.

## 5. Views

All views are aggregates, use Africa/Tunis periods and expose no patient identifier or free text. Amounts are
`*_millimes BIGINT` and `*_tnd NUMERIC(14,3)`.

### 5.1 ADMIN: schema `reporting`

* `doctors`: staff directory (doctor_id, display_name, specialty, appointment_duration_minutes, enabled).
* Activity: `appointments_daily`, `appointment_outcomes_monthly`, `booking_lead_time_monthly`, `doctor_workload_weekly`,
  `reschedules_monthly`.
* Patients: `patients_monthly`, `patient_age_bands` (k = 5 suppression).
* `notifications_monthly`, `medical_activity_monthly`.
* Finance: `invoicing_monthly`, `payments_monthly`, `receivables_aging`, `online_payments_monthly`.

Grains are per day, week or month, per doctor where relevant; finance is per month or per aging bucket.

### 5.2 DOCTOR: schema `reporting_doctor` (own statistics only)

Every view keeps only the rows where `doctor_id` is the user mapped to `current_user` (§5.4). No `doctor_id` column is
exposed, no other doctor appears, and there are no amounts or finance.

| View | Grain | Columns |
|---|---|---|
| `my_appointments_daily` | day × status | day, status, appointments |
| `my_appointment_outcomes_monthly` | month | month, booked, completed, no_show, cancelled, no_show_rate, cancellation_rate |
| `my_booking_lead_time_monthly` | month | month, appointments, median_lead_hours, p90_lead_hours |
| `my_workload_weekly` | ISO week | week, booked_minutes, working_minutes, utilisation_rate |
| `my_clinical_activity_monthly` | month | month, consultations_finalized, consultation_drafts, prescriptions_issued, prescriptions_cancelled |

### 5.3 SECRETARY: schema `reporting_secretary` (own activity only)

Rows are kept where the actor column is the user mapped to `current_user`. The actor columns are
`appointment.created_by`, `appointment_change.changed_by`, `invoice.created_by`, `invoice_event.actor_id` and
`payment.recorded_by`. Counts only (D13).

| View | Grain | Columns |
|---|---|---|
| `my_booking_activity_monthly` | month | month, bookings_created, reschedules, cancellations (status changes to ANNULE), other_status_changes (TERMINE, ABSENT) |
| `my_billing_activity_monthly` | month | month, invoices_created, invoices_issued, invoices_cancelled, desk_payments_recorded |
| `notifications_monthly` | month × type × status | practice-wide e-mail delivery counts, with no doctor and no patient (D12) |

### 5.4 How scoped views filter (enforced in the database)

* **The mapping table:** `reporting_private.metabase_scope (pg_role NAME PRIMARY KEY, user_id UUID NOT NULL REFERENCES
  users, kind DOCTOR | SECRETARY)`, owned by `cabinet_owner`. **No reporting role, and not `cabinet_app`, has any
  privilege on it.**
* **The filter:** each scoped view joins the table on `pg_role = current_user` and on `users` (`enabled` and
  `role = kind`).
  - Inside a view, `current_user` is the role running the query, while table access uses the view owner's rights.
  - This behaviour is verified by a test before anything relies on it (§11.1).
* **Missing mapping:** if the mapping is absent, or the account is disabled or has another role, the view returns no
  rows.

## 6. Small-count suppression

`patient_age_bands` (ADMIN only) uses k = 5: a group below that has a `NULL` count and `suppressed = true`. Scoped views
count the viewer's own activity, not people grouped by personal attributes, so they are not suppressed.

## 7. Database

### 7.1 Roles, provisioning and revocation (outside Flyway: they need a superuser)

* **New init script `docker/postgres/init/02-reporting-roles.sh`.**
  - It creates the NOLOGIN group roles `reporting_doctor` and `reporting_secretary`.
  - It runs after `01-roles.sh` on an empty data directory; `01-roles.sh` is not modified.
  - For the existing development database, the same SQL is run once by hand as the superuser.
* **New superuser script `docker/postgres/reporting/add-metabase-user.sh <email>`.**
  - It refuses unless the account is an enabled DOCTOR or SECRETARY (patients and admins are refused).
  - It creates the login role `mb_doc_<8 hex>` or `mb_sec_<8 hex>`:
    - with a generated password, shown once and never logged;
    - `NOSUPERUSER NOCREATEDB NOCREATEROLE`, with a connection limit;
    - a member of the matching group role only.
  - It inserts the mapping row and prints the role name for the Metabase connection.
* **New superuser script `docker/postgres/reporting/remove-metabase-user.sh <email | role>`: immediate revocation**
  (amendment 1 and clarifications 1–2).
  - Each step below is its own statement or transaction, committed before the next step begins.
  - Any failure stops the script with a non-zero exit and a clear message, leaving a state no worse than before: the
    mapping, once deleted, is never restored.

  The steps:
  1. **Prevent new connections:** `ALTER ROLE <role> NOLOGIN CONNECTION LIMIT 0` (committed).
  2. **Remove the scope mapping, and commit it:**
     - `BEGIN; DELETE FROM reporting_private.metabase_scope WHERE pg_role = '<role>'; COMMIT;`
     - Then, in a new statement, the script checks that no mapping row remains for the role. It stops if one does.
     - From this commit on, every scoped view returns no rows for that role, even on a session that is still open,
       because the views read the committed mapping at each query.
     - **No session is terminated before this commit has succeeded and been checked** (clarification 1).
  3. **Terminate existing sessions:** `pg_terminate_backend(pid)` for every row of `pg_stat_activity` where
     `usename = '<role>'`.
  4. **Verify that no sessions remain:** it polls `pg_stat_activity` for that role (for example for up to 10 seconds)
     and stops with an error if a session is still there.
  5. **Revoke the group membership** (clarification 2):
     - `REVOKE reporting_doctor FROM <role>` (or `reporting_secretary`);
     - then it checks that `pg_auth_members` has **no row** where the role is a member or a grantor;
     - it stops if any remains, naming the membership.
  6. **Check dependencies before dropping** (clarification 2):
     - `DROP OWNED BY <role>` removes any privilege granted directly to the role. Reporting roles own no object, so it
       only revokes.
     - Then the script checks that `pg_shdepend` has **no remaining dependency** on the role in any database (ownership,
       ACL entries, default privileges).
     - It stops with the list of dependencies if any remain, instead of attempting `DROP ROLE`.
  7. **Drop the role:** `DROP ROLE <role>`.
  8. **Final verification:**
     - the role no longer exists in `pg_roles`;
     - no row in `pg_auth_members` or `pg_shdepend` refers to it;
     - no mapping row remains;
     - no session for that name remains.

     The script prints a revocation report (role, mapping removed at time T, sessions terminated, membership revoked,
     dependencies, role dropped).
* **Changing a person's application role** (e.g. DOCTOR → SECRETARY), or disabling the account:
  - the scoped views return no rows at the next query, because the join requires `enabled` and `role = kind`;
  - the remove script is then run, followed by the add script for the new kind if needed.
* **Listing the provisioning:** `list-metabase-users.sh` lists the reporting roles, mapped users, kinds and open
  sessions. It is used by the configuration check (§9.7).

### 7.2 Flyway migrations (run by `cabinet_owner`)

| Migration | Content |
|---|---|
| **V25** `reporting` | Fails with a clear message if `reporting_doctor` or `reporting_secretary` does not exist. Creates the schemas `reporting`, `reporting_doctor`, `reporting_secretary` and `reporting_private`; the scope table; all views of §5; the grants of §7.3; and `REVOKE ALL … FROM PUBLIC` on the four schemas |
| **V26** `reporting_export_log` | Append-only log of admin CSV exports (same protections as `billing_export_log`) |

No earlier migration is modified, and no table of Phases 0–6 is altered.

### 7.3 Privileges

| Role | `reporting` | `reporting_doctor` | `reporting_secretary` | `reporting_private` | `public` |
|---|---|---|---|---|---|
| `metabase_ro` | USAGE + SELECT on views | – | – | – | – (unchanged) |
| `cabinet_app` | USAGE + SELECT on views | – | – | – | unchanged |
| `reporting_doctor` (and its members) | – | USAGE + SELECT on views | – | – | – |
| `reporting_secretary` (and its members) | – | – | USAGE + SELECT on views | – | – |
| `PUBLIC` | – | – | – | – | unchanged |

Each view is granted explicitly; no default privileges are added for any reporting role.

## 8. Anonymised CSV export (admin)

* **Endpoints:** `GET /api/v1/reporting/export?dataset=&from=&to=` and `GET /api/v1/reporting/datasets`, ADMIN only (403
  otherwise).
* **Datasets:** the `reporting` (ADMIN) views only. The scoped views can't be exported through the API.
* **Period:** at most 366 days.
* **Format:** UTF-8 with BOM, `;`, RFC 4180, formula-injection protection.
* **Audit:** `reporting_export_log` and `audit_log` (`EXPORT`, target `REPORTING_EXPORT`), written in the same
  transaction.

## 9. Metabase (open-source edition)

### 9.1 Development service

An optional `metabase` service in `docker-compose.dev.yml`:
- an open-source image at a pinned version (the configuration check is written for that version);
- bound to `127.0.0.1:3000`;
- its own H2 application database in a Docker volume.

Production belongs to Member 4.

### 9.2 Connections

* "Cabinet – admin": user `metabase_ro`, schema filter `reporting`.
* **One connection per doctor** ("Dr <name> – personal"): user `mb_doc_…`, schema filter `reporting_doctor`.
* **One connection per secretary** ("<name> – personal"): user `mb_sec_…`, schema filter `reporting_secretary`.
* Model persistence, uploads and actions stay off, and the sample database is disabled.

### 9.3 Groups and permissions

* **Administrators** (Metabase admins) are practice admins only. Doctors and secretaries are never Metabase admins.
* **All Users:**
  - "Create queries: No" on every connection;
  - no access to any collection, including the root collection.

  Since permissions are additive, belonging to it grants nothing.
* **One group per person** ("Dr <name>", "<secretary name>"), containing only that person:
  - "Create queries: No" on their own connection (D14), and nothing on any other connection;
  - "View" on their own collection only.
* Patients get no Metabase account.

### 9.4 Caching, sharing and embedding settings (amendment 2)

* **Site-wide default cache policy: "Don't cache results"** (Admin > Performance > Database caching > Default policy).
  No per-database, per-dashboard or per-question policy is used (they are paid features anyway).
* **Public sharing off** (`enable-public-sharing` false) and **embedding off** (`enable-embedding` false).
* **Model persistence off**, alerts and subscriptions off for the personal connections. Subscriptions would e-mail
  copies of results.
* The configuration check (§9.7) fails if any of these settings changes, or if a cache policy other than "Don't cache
  results" appears through `GET /api/cache`.

### 9.5 Dashboards

| Dashboard | Collection | Built on | Content |
|---|---|---|---|
| ADMIN – Practice | "Admin" (Administrators only) | "Cabinet – admin" | activity, all doctors' workload, patients (new files, age bands), notifications, medical activity counts, finance (invoiced, collected, outstanding, aging, online payments) |
| DOCTOR – My activity | one per doctor, "Dr <name>" (that doctor's group) | that doctor's connection | own appointments, outcomes, lead time, workload, consultations and prescriptions (counts) |
| SECRETARY – My activity | one per secretary (that secretary's group) | that secretary's connection | own bookings, cancellations, reschedules, invoice and desk-payment counts, practice-wide notification delivery |

The DOCTOR and SECRETARY dashboards are native SQL questions on the scoped views. They contain no doctor or user id,
because the connection already scopes them. They're recreated per person from the documented SQL.

### 9.6 Revocation procedure (staff leaves, role changes, account disabled)

Done in this order, and recorded in the revocation report:
1. **Database:** run `remove-metabase-user.sh` (§7.1). Data access ends at once, and open database sessions are
   terminated.
2. **Metabase: remove collection access.** Remove the person from their personal group. Set the personal group's
   access to its collection, and its data access to the personal connection, to none.
3. **Metabase: invalidate caches.** Call `POST /api/cache/invalidate?database=<personal connection id>`. Nothing should
   be cached (§9.4); this is a second layer.
4. **Metabase: deactivate the account.** It can no longer log in. Existing sessions can't be ended in the open-source
   edition (§3.2), but after steps 1–3 they can't fetch any data or open the collection.
5. **Metabase: remove the personal connection**, and archive the personal collection and dashboard.
6. **Run the configuration check** (§9.7). It must pass, and must report no active Metabase account without a mapping.

For a **role change**, steps 1–3 apply, then provisioning for the new role (§7.1, §9.2–§9.5) under a new group,
collection and connection. The old collection is never reused.

### 9.7 Identity-mapping verification (amendment 3)

A read-only **configuration check** reads the Metabase admin API (with an admin API key) and the provisioning list
(`list-metabase-users.sh`), and fails on any violation:

| # | Check |
|---|---|
| C1 | Each personal group has **exactly one member**, the intended person: their Metabase e-mail is the e-mail of the mapped application account. Nobody is in two personal groups. |
| C2 | Each personal **connection's database user** is the role mapped to that same person, of the right kind (DOCTOR → `reporting_doctor` schema, SECRETARY → `reporting_secretary`). |
| C3 | Every card of every dashboard in a personal collection uses **that person's connection** (`database_id`). No card from another person's connection, and none from the admin connection. |
| C4 | Collection permissions: a personal collection is readable only by its group and Administrators; **All Users** has no access to any collection, including the root. |
| C5 | Data permissions: All Users has "Create queries: No" everywhere; a personal group has access only to its own connection, with "Create queries: No". |
| C6 | **No doctor or secretary can access another person's collection or dashboard.** Checked as each person, with their own credentials: listing collections and opening every other personal dashboard and card must be refused. |
| C7 | Administrators contains only accounts that are application ADMINs; no doctor or secretary is a Metabase admin. |
| C8 | Every active Metabase account belongs to an enabled application ADMIN, DOCTOR or SECRETARY. Never a patient. Every non-admin account has a mapping. |
| C9 | Settings of §9.4: default cache policy "Don't cache results", public sharing off, embedding off. |
| C10 | **Saved SQL of every personal card** (clarification 3) passes three checks. (1) It references only its own scoped schema: `reporting_doctor.` for a doctor's cards, `reporting_secretary.` for a secretary's. (2) It never references `reporting.` (ADMIN views), the other scoped schema, `reporting_private`, `public`, a system catalogue or `pg_` function. (3) It contains no sensitive identifier: no UUID, e-mail address, file number (`P-…`) or invoice number (`F-…`), no `doctor_id`, `user_id`, `patient_id` or `current_user` literal, and no person's name taken from the application accounts. The ADMIN cards may reference only `reporting.`. |

* It is run:
  - after every provisioning or revocation;
  - monthly, as part of the review;
  - automatically in the Metabase integration test (§11.3).
* The check prints a report and never changes anything.
* **The check's API key** (D17, clarification 4):
  - **It belongs to the Metabase Administrators group.** An API key "will have the same permissions granted to that
    group", and reading the permission graphs, group memberships, every collection and every card needs administrator
    rights. No other group gives these in the open-source edition.
  - **It is dedicated:** one key named "configuration-check", used only by the check, never by a person or another
    tool.
  - **It is stored as a secret:**
    - the environment variable `METABASE_CHECK_API_KEY` on the machine that runs the check;
    - never committed, written to a file in the repository, logged, or put in a command line;
    - the check sends it only in the `X-API-Key` header, and redacts it from every error message.
  - **Rotation:** the key is rotated at least every 6 months and immediately when a practice admin leaves. It is
    deleted if the check is no longer used.
  - **Honest limit:** the check itself only reads, but an Administrators key is not read-only. The protection is that
    it is dedicated, kept secret and rotated. This is documented in `security.md`.
* **C6 needs each person's Metabase credentials.** In the integration test these are test credentials. On a real
  instance, the admin runs C6 for a person by logging in as them, or with a temporary test account in each personal
  group. It's documented in the checklist.

## 10. Synthetic demo data

Unchanged (D7):
- `backend/docker/demo/seed-demo.sql` and `remove-demo.sql`, for the development database only, with the safety check;
- instructions to provision one demo doctor and one demo secretary with the scripts of §7.1.

## 11. Tests

### 11.1 Role isolation (database; part of `mvn -B clean verify`)

The roles are provisioned by the real scripts in the test container:
* **Doctors:**
  - as Dr A's role, every `reporting_doctor` view returns exactly Dr A's figures;
  - Dr B's activity never appears, whatever the query (filters, `WHERE`, joins, aggregates over the view).
* **Refusals for Dr A's role:**
  - `reporting`, `reporting_secretary`, `reporting_private` and every `public` table are refused;
  - no write, no `CREATE`;
  - no `SET ROLE` to Dr B's role, or to a group role it isn't in.
* **Secretaries:** as a secretary's role, only their own actor counts appear. Another secretary's bookings and payments
  never appear, and `reporting_doctor` and `reporting` are refused.
* **`current_user` semantics:** the same view queried by two roles returns two different results.
* **Accounts that lose access:** an unmapped role, a disabled account, or an account whose role changed (DOCTOR →
  SECRETARY) gets no rows.
* **Shared roles:**
  - `metabase_ro` can read all `reporting` views, and is refused the scoped schemas and `public`;
  - `cabinet_app` can read `reporting` only;
  - nobody but `cabinet_owner` can read or write the scope table.
* **The add script** refuses a PATIENT, an ADMIN and a disabled account.

### 11.2 Immediate revocation (database; part of `mvn -B clean verify`; amendment 1)

* **With an already-open connection:**
  1. open a JDBC connection as Dr A's role and run a scoped query successfully;
  2. keep the connection open and run `remove-metabase-user.sh` for Dr A;
  3. the next statement on the open connection fails (the session was terminated: SQLState `57P01`);
  4. a new connection attempt as that role fails;
  5. `pg_stat_activity` shows no session for it, and `pg_roles` no longer has it;
  6. the mapping row is gone.
* **Mapping removed with the session still open:** with a session still open and only the mapping row removed (step 2
  of the procedure), scoped views on that session return **no rows**. The data is cut before termination.
* **Commit before termination** (clarification 1):
  - the test records the time of the mapping commit and the time each session was terminated, and asserts that
    termination came after the commit;
  - a second connection that only reads the scope table (as `cabinet_owner`) sees the mapping gone before the
    already-open session is terminated.
* **Membership and dependencies** (clarification 2):
  - after revocation, `pg_auth_members` and `pg_shdepend` contain nothing for the role;
  - a role given one extra direct privilege before revocation (to simulate a manual change) is still dropped, because
    `DROP OWNED BY` revokes it;
  - a role with a dependency the script cannot remove (for example an object it owns, created in the test) makes the
    script stop **before** `DROP ROLE`, report the dependency, and leave the mapping deleted and the role unable to log
    in.
* **Role change:** after changing the application account from DOCTOR to SECRETARY, an already-open session of the
  doctor role gets no rows at its next query.
* **Robustness:**
  - the script exits non-zero, with a clear message, for an unknown role;
  - it is safe to run twice: the second run reports nothing to revoke and exits zero.

### 11.3 Metabase identity mapping and caching (integration test with a real Metabase; amendments 2 and 3)

* **Set-up:**
  - a Metabase container (the pinned open-source version) with the PostgreSQL test container;
  - **two doctors and two secretaries** provisioned with the scripts;
  - each one configured through the Metabase API like a real instance: personal connection, group, collection and
    dashboard, plus the ADMIN dashboard;
  - fixture data with distinct figures per person.
* **Identity mapping:** the configuration check (§9.7, C1–C10) passes on this set-up. It must fail on each of these
  deliberate misconfigurations (one at a time):
  - a second user added to a personal group;
  - a doctor's dashboard card pointing at the other doctor's connection;
  - All Users given view access to a personal collection;
  - a doctor made Metabase admin;
  - the cache default changed.
* **As each of the four people, with their own credentials:**
  - their dashboard's cards return exactly their own figures;
  - opening another person's collection, dashboard or card is refused;
  - running another person's card, and native or query-builder queries on another person's connection, are refused;
  - the ADMIN dashboard and the admin connection are refused.
* **"Create queries: No"** (clarification 3), as each of the four people:
  - **Allowed:** they can open their own dashboard, view each saved question and execute it (the dashboard card query
    and the saved question's query both succeed and return their own figures).
  - **Refused on their own connection:**
    - saving a new native SQL question (`POST /api/card` with a native query);
    - saving a new query-builder question;
    - running an ad hoc native or query-builder query (`POST /api/dataset`);
    - editing the SQL of their own saved question.
  - **Refused on another person's connection and on the admin connection:** the same operations.
  - **Not visible:** listing connections shows no other person's connection, and the admin connection's metadata is
    not shown.
* **Saved SQL** (clarification 3): check C10 passes on the reference dashboards. It must fail when, one at a time, a
  personal card's SQL is changed to reference `reporting.`, the other scoped schema, `reporting_private`, `public`, or to
  contain a UUID or an e-mail literal.
* **Caching and revocation:**
  1. as Dr A, run the dashboard;
  2. revoke Dr A (§9.6 steps 1–4);
  3. Dr A's dashboard cards now fail: the connection's role no longer exists, and there are no cached results;
  4. Dr A's open Metabase session can no longer open the collection;
  5. Dr B, the secretaries and the admin are unaffected.
* **Role change:** change a secretary's application role; their dashboard then returns no rows at the next run (no
  cached figures).
* **When it runs:** this test needs the Metabase image (large, slow to start), so it runs in a separate Maven profile
  (`-Pmetabase-it`), not in the default `mvn -B clean verify` (D16). It is run before Phase 7 is committed and after any
  Metabase upgrade.

### 11.4 Other tests (unchanged)

* **No identifiers:** a column-name test over every view of the three schemas; the scoped views also expose no
  `doctor_id` or user id.
* **Correctness** on hand-computed fixtures: exact money, corrected payments, cancelled invoices, aging buckets, USD cents,
  secretary actor attribution.
* **Time zone:** month boundaries in Africa/Tunis, with the same results under other session time zones.
* **Suppression:** k = 5.
* **CSV export:** ADMIN only; `reporting` datasets only; period limit, formula safety, export log and audit row.
* **Regression:** the Phase 0–6 suites.

## 12. Documentation

* `reporting.md`:
  - views catalogue (three schemas), how scoping works;
  - provisioning, **revocation** and listing scripts;
  - Metabase connections, groups, collections, caching and sharing settings;
  - the three dashboards (with their SQL);
  - the revocation procedure (§9.6);
  - the configuration check and how to run it, and the checklist with the monthly review.
* `api-phase7.md` (the export endpoints).
* `security.md`:
  - reporting roles and scoping;
  - the open-source limitations (no row-level security, no session revocation, caching is site-wide only), and how the
    design handles each;
  - the residual risk of an already-displayed browser tab.
* `external-services.md` (Metabase dev, admin API key), `decisions.md`, README.

## 13. What changes outside new files (Phases 0–6 unchanged)

* No change to application code, endpoints, permissions, tables or earlier migrations of Phases 0–6.
* **New files only:**
  - V25–V26 and the `reporting` module (export);
  - `02-reporting-roles.sh` and the add, remove and list scripts;
  - the configuration check, and the Metabase integration test with its profile;
  - demo scripts, docs, the optional Metabase dev service.
* **Two additive test-infrastructure changes (D15):**
  - `FoundationIT`'s expected migration list gets V25 and V26;
  - `PostgresContainerSupport` also copies `02-reporting-roles.sh` into the container, and gives the new tests a
    superuser connection to run the scripts.

## 14. Decisions

| # | Decision |
|---|---|
| D1–D7, D9 | Approved (revision 1): in-app dashboard removed; doctors by name in ADMIN views; k = 5 on age bands; medical activity as counts; export of aggregates only; Metabase dev service; demo data by SQL script; no per-city statistics. |
| D8 | Approved (revision 2): ADMIN, DOCTOR and SECRETARY each have their own dashboard; patients never. |
| D10–D15 | Approved (revision 3), with amendments 1–3: per-person PostgreSQL role and connection with scoped views; superuser provisioning scripts; practice-wide notification counts for secretaries; secretary billing as counts only; dashboards view-only for doctors and secretaries; the two additive test-support changes. |
| D16 | **Approved:** the Metabase integration test (§11.3) runs in a separate Maven profile (`-Pmetabase-it`), required before the Phase 7 commit and after Metabase upgrades, not in every `mvn -B clean verify`. |
| D17 | **Approved:** the configuration check uses a dedicated API key of the Metabase Administrators group, stored as a secret (`METABASE_CHECK_API_KEY`), never committed or logged, rotated (§9.7). |

## 15. Safeguards and how each is checked

| Safeguard | Enforced by | Checked by |
|---|---|---|
| Metabase admin connection reads `reporting` views only | `metabase_ro` grants (§7.3) | §11.1 |
| A doctor never sees another doctor's statistics (filters, questions, views) | per-person role and connection; scoped views on `current_user`; no other schema | §11.1, §11.3 (two doctors) |
| A secretary sees only permitted statistics | per-person role; actor-filtered views | §11.1, §11.3 (two secretaries) |
| Data-level restriction, not dashboard visibility | PostgreSQL privileges and view filters; Metabase only maps people to connections | §11.1; mapping verified by §9.7 and §11.3 |
| Immediate revocation | remove script: NOLOGIN; mapping deleted **and committed** before any termination; sessions terminated and verified; membership revoked; dependencies checked; role dropped (§7.1) | §11.2 (already-open connection, commit-before-termination, membership and dependencies) |
| Doctors and secretaries only view and run their saved questions | "Create queries: No" on their own connection, nothing elsewhere (§9.3) | §11.3 "Create queries: No" tests |
| Saved SQL exposes nothing sensitive and stays in its own schema | reviewed reference SQL (§9.5) | check C10 (§9.7); §11.3 saved-SQL tests |
| The check's API key cannot leak | dedicated Administrators key, secret, rotated (§9.7) | review of the check's code: header only, redacted errors; no key in the repository (pre-commit scan) |
| No cached results after revocation or role change | site-wide "Don't cache results"; cache invalidation; collection access removed; account deactivated (§9.4, §9.6) | §11.3 caching and revocation; check C9 |
| Each person mapped to the right group, connection and collection only | one group, collection and connection per person (§9.3) | checks C1–C10 (§9.7); §11.3 with deliberate misconfigurations |
| Patients have no access | no role; no Metabase account; add script refuses patients; check C8 | §11.1, §11.3 |
| No patient identifiers or medical content | aggregate views, column whitelist, suppression | §11.4 |
| Exact money, Africa/Tunis, audited exports | §2.6, §2.7, §8 | §11.4 |
| Phases 0–6 unchanged | §13 | full regression suite; diff review before commit |

## 16. Implementation order (after approval)

1. Branch `phase-7-reporting` (it already exists, from `main`).
2. `02-reporting-roles.sh`; the add, remove and list scripts; the test-support additions (§13).
3. V25 and V26; the isolation, `current_user` and revocation tests (§11.1, §11.2) first.
4. Correctness, time-zone, suppression and identifier tests.
5. The CSV export endpoints and their tests.
6. The Metabase dev service, the configuration check and the Metabase integration test (§11.3); `reporting.md` with the
   dashboards' SQL, the revocation procedure and the checklist; the demo data scripts.
7. Docs; `mvn -B clean verify` and `-Pmetabase-it`; roles and V25–V26 on the development database; report. I'll commit
   only when you ask.

## 17. Changes from revision 2

| Area | Revision 2 | Revision 3 |
|---|---|---|
| Revocation (amendment 1) | remove script deleted the mapping and dropped the role | Ordered, verified procedure (§7.1): NOLOGIN and connection limit 0; mapping removed; sessions terminated; **polled until no session remains**; role dropped; final verification and report. Safe to run twice. Role-change handling written out. |
| Revocation test (amendment 1) | – | **§11.2**: an already-open JDBC connection is terminated (SQLState `57P01`); a new connection is refused; no session or role remains; with only the mapping removed, an open session already gets no rows; a role change cuts an open session's results. |
| Caching (amendment 2) | not addressed | **§3.2** investigation: in the open-source edition only the site-wide policy is available, and nothing says cached results are re-checked against permissions; sessions can't be revoked. **§9.4**: site-wide "Don't cache results", public sharing and embedding off, subscriptions off for personal connections. **§9.6**: revocation includes cache invalidation, collection-access removal, account deactivation and removal of the connection. The residual risk (an already-displayed browser tab) is stated. |
| Identity mapping (amendment 3) | manual checklist and monthly review | **§9.7**: an automated read-only configuration check (C1–C9) through the Metabase admin API: one member per personal group, matching connection per person and kind, every dashboard card on the person's own connection, no cross-person collection or dashboard access, All Users locked down, no doctor or secretary as Metabase admin, no patient accounts, cache and sharing settings. |
| Metabase test (amendments 2 and 3) | "Metabase configuration cannot be tested automatically" | **§11.3**: an integration test with a real Metabase, **two doctors and two secretaries**, checking own figures only, refusal of every other person's collection, dashboard, card and connection, the check failing on five deliberate misconfigurations, and caching and revocation end to end. |
| New proposals | – | **D16** (Metabase test in a separate Maven profile) and **D17** (admin API key for the check, stored as a secret). |
| Unchanged | | PostgreSQL per-user role and scoped-view architecture; dashboard content; D1–D15; views; CSV export; Phases 0–6 untouched (§13). |

## 18. Changes in the final version (from revision 3)

| # | Clarification | Where |
|---|---|---|
| 1 | The mapping deletion is its own transaction, **committed and checked before any session is terminated**. Every step commits before the next one. A failure never restores the mapping. | §7.1 step 2; test in §11.2 ("Commit before termination") |
| 2 | **Group membership revoked** (`REVOKE reporting_doctor/reporting_secretary FROM <role>`) and checked in `pg_auth_members`. `DROP OWNED BY` is followed by a check that `pg_shdepend` is empty; the script stops before `DROP ROLE` if a dependency remains. The final verification covers memberships and dependencies. | §7.1 steps 5–8; tests in §11.2 ("Membership and dependencies") |
| 3 | Metabase tests that each person can view and run their own saved questions with "Create queries: No", but cannot create native or query-builder questions, run ad hoc queries, edit SQL, or reach another person's or the admin connection. New check **C10** on saved SQL: own scoped schema only, no other reporting schema, `reporting_private`, `public` or catalogues, and no identifiers. | §9.7 C10; §11.3 ("Create queries: No", "Saved SQL"); §15 |
| 4 | The check's API key belongs to the **Metabase Administrators group** (needed to read permissions, memberships, collections and cards). It is dedicated, stored as the secret `METABASE_CHECK_API_KEY`, sent only in the `X-API-Key` header, redacted from errors, rotated, and its not-read-only nature is stated. | §9.7; D17; §15 |
| – | D16 and D17 marked approved; everything else unchanged. | §14 |
