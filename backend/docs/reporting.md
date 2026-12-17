# Reporting and Metabase (Phase 7)

Audience: practice admins and Member 4 (Metabase, Docker), Member 3 (testing). Design and decisions:
`project-reference/phase-7-approved-plan.md`, `decisions.md` (Phase 7). Security model: `security.md` §5g. Admin CSV
export API: `api-phase7.md`. In-app statistics API: `api-obs-25.md`.

> **Since OBS-25 (1 Dec. 2026), every role has its statistics inside the application**, with its usual account. There
> are four pages:
>
> - **ADMIN:** the whole practice, from the `reporting` views below.
> - **DOCTOR:** their own figures, filtered on their `doctor_id`, with the columns of §1.2.
> - **SECRETARY:** practice-wide operations, with no amounts.
> - **PATIENT:** their own records.
>
> The backend reads the views as `cabinet_app` and takes the scope only from the access token. k = 5 is unchanged.
> Metabase is now an **optional back-office tool of the administrator**: the application links to it only from the
> admin statistics page (« Ouvrir Metabase »). Everything below still applies to Metabase and is unchanged. This includes
> the personal connections of §3.3, which stay available but are no longer linked from the application.

Phase 7 put all statistics dashboards in **Metabase** (open-source edition, pinned **v0.65.3**), with no analytics page
in the React application (decision D1, superseded for the in-app pages by OBS-25). Three dashboards exist:

- **ADMIN:** the whole practice.
- **DOCTOR:** each doctor's own activity.
- **SECRETARY:** each secretary's own activity.

Patients have no Metabase access.

**The restriction is enforced in PostgreSQL, not in Metabase.** Each doctor and secretary has their own database role
and their own Metabase connection; that role can only read views that return that person's rows. Metabase groups and
collections only decide who sees which dashboard.

---

## 1. Views

Every view is an aggregate (no row per patient, appointment, invoice or payment), uses Africa/Tunis days, ISO weeks
(Monday) and months, and exposes no patient identifier or free text. Amounts are integer `*_millimes` with an exact
`*_tnd` (`NUMERIC(14,3)` = millimes / 1000); Stripe amounts also in `provider_amount_cents` / `provider_amount_usd`.
Rates are rounded to 4 decimals.

### 1.1 ADMIN: schema `reporting` (connection "Cabinet – admin", role `metabase_ro`; also the CSV export)

| View | Grain | Notes |
|---|---|---|
| `doctors` | doctor | `doctor_id`, `display_name` ("Dr First Last"), specialty, duration, `enabled` |
| `appointments_daily` | day × doctor × status | count |
| `appointment_outcomes_monthly` | month × doctor | booked (all statuses), completed (`TERMINE`), no_show (`ABSENT`), cancelled (`ANNULE`); `no_show_rate` = no_show / (completed + no_show); `cancellation_rate` = cancelled / booked |
| `booking_lead_time_monthly` | month × doctor | median and 90th percentile of start − booking time, in hours |
| `doctor_workload_weekly` | ISO week × doctor | booked minutes (not cancelled), working minutes (working hours minus unavailability), utilisation |
| `reschedules_monthly` | month × doctor | reschedules, of which moved to another doctor |
| `patients_monthly` | month | new patient files, with an online account, inactive (as now) |
| `patient_age_bands` | age band | age today; **k = 5**: a band below 5 has `patients` NULL and `suppressed` true (§1.4) |
| `notifications_monthly` | month × type × status | e-mails and delivery attempts |
| `medical_activity_monthly` | month × doctor | consultations finalised / drafts, prescriptions issued / cancelled, documents uploaded by doctors (counts only) |
| `invoicing_monthly` | month of issue × doctor | issued, cancelled; invoiced (not cancelled), paid, outstanding, cancelled amounts |
| `payments_monthly` | month × method | payments and amount collected (corrected payments excluded), corrected payments apart |
| `receivables_aging` | bucket | outstanding balance of `ISSUED` invoices today by days since issue: 0-30, 31-60, 61-90, 91+ |
| `online_payments_monthly` | month | credited Stripe payments (TND and USD cents), checkout attempts by outcome |

### 1.2 DOCTOR: schema `reporting_doctor` (the doctor's own figures; no `doctor_id`, no amounts)

| View | Columns |
|---|---|
| `my_appointments_daily` | day, status, appointments |
| `my_appointment_outcomes_monthly` | month, booked, completed, no_show, cancelled, no_show_rate, cancellation_rate |
| `my_booking_lead_time_monthly` | month, appointments, median_lead_hours, p90_lead_hours |
| `my_workload_weekly` | week, booked_minutes, working_minutes, utilisation_rate |
| `my_clinical_activity_monthly` | month, consultations_finalized, consultation_drafts, prescriptions_issued, prescriptions_cancelled |

### 1.3 SECRETARY: schema `reporting_secretary` (the secretary's own actions, counts only)

| View | Columns | Counted from |
|---|---|---|
| `my_booking_activity_monthly` | month, bookings_created, reschedules, cancellations, other_status_changes | `appointment.created_by`, `appointment_change.changed_by` (reschedule; status → `ANNULE`; status → `TERMINE`/`ABSENT`) |
| `my_billing_activity_monthly` | month, invoices_created, invoices_issued, invoices_cancelled, desk_payments_recorded | `invoice.created_by`, `invoice_event.actor_id` (`ISSUED`, `CANCELLED`), `payment.recorded_by` (desk methods) |
| `notifications_monthly` | month, type, status, notifications, delivery_attempts | practice-wide, no doctor, no patient |

### 1.4 How scoping works

* `reporting_private.metabase_scope (pg_role, user_id, kind)` maps each personal role to one application account. Only
  `cabinet_owner` (and the superuser scripts) can read or write it; no reporting role and not `cabinet_app`.
* Each scoped view joins the mapping on `pg_role = current_user`, and on the account being **enabled** and still having
  the role of the mapping. The views run with the owner's rights, but `current_user` is the role running the query, so
  the same view returns different rows for different roles (tested).
* The scoped views are `security_barrier` views: no condition written by the caller is evaluated before that filter.
* A missing mapping, a disabled account or a changed application role gives **no rows at the next query**, also on a
  connection that is already open.
* Suppression (k = 5) applies to `patient_age_bands` only. When exactly one band is suppressed, the smallest other band
  is suppressed too, so that the hidden count cannot be derived from the total number of files.

### 1.5 Limits

* `doctor_workload_weekly` / `my_workload_weekly`: working hours have no history, so the **current** weekly template is
  applied to every week, including past weeks.
* `patients_monthly`: "with online account" and "inactive" are the current state of the files created that month.
* Amounts are as recorded now (an invoice issued in March and paid in May counts as paid in March's invoicing row; the
  payment itself is in May in `payments_monthly`).
* The practice stamp (`practice_stamp`, OBS-30) is not exposed: `metabase_ro` has no privilege on it, and no view reads it.

---

## 2. Database roles and scripts

| Role | Used by | Reads |
|---|---|---|
| `metabase_ro` | connection "Cabinet – admin" | `reporting` views |
| `cabinet_app` | backend (CSV export) | `reporting` views (and its usual tables) |
| `reporting_doctor`, `reporting_secretary` | NOLOGIN group roles | `reporting_doctor` / `reporting_secretary` views |
| `mb_doc_<8 hex>`, `mb_sec_<8 hex>` | one personal connection per person | through their group only |

The group roles need a superuser and are created by `docker/postgres/init/02-reporting-roles.sh` on an empty data
directory. Migration V25 fails with a clear message if they are missing.

### Existing database (once, before the first start with V25)

```powershell
cd backend
docker compose -f docker-compose.dev.yml --env-file .env exec postgres bash /docker-entrypoint-initdb.d/02-reporting-roles.sh
```

(The init directory is already mounted; the script reads `POSTGRES_USER`/`POSTGRES_DB` from the container and is safe
to run twice.) Then start the backend: Flyway applies V25–V26.

### Scripts (run as the superuser inside the database container)

The dev compose file mounts `docker/postgres/reporting` at `/reporting` (read-only).

```powershell
docker compose -f docker-compose.dev.yml --env-file .env exec postgres bash /reporting/add-metabase-user.sh dr.x@example.org
docker compose -f docker-compose.dev.yml --env-file .env exec postgres bash /reporting/remove-metabase-user.sh dr.x@example.org
docker compose -f docker-compose.dev.yml --env-file .env exec postgres bash /reporting/list-metabase-users.sh
```

* **add**: refuses unless the account is an **enabled DOCTOR or SECRETARY** (patients and admins are refused), refuses a
  second provisioning, creates the login role (no special attribute, connection limit 5, member of its group with
  `INHERIT TRUE, SET FALSE`), inserts the mapping in the same transaction, and **prints the generated password once**.
  Put it straight into the person's Metabase connection; it is not stored anywhere else.
* **remove** (e-mail or role name): the immediate revocation of §4, step 1. Safe to run twice; an unknown name exits 1.
* **list**: roles, mapped accounts, `mapping_ok` and open sessions. `--csv` and `--staff` are the inputs of the
  configuration check (§5).

---

## 3. Metabase set-up

### 3.1 Development service

```powershell
docker compose -f docker-compose.dev.yml --env-file .env --profile metabase up -d
```

Open http://127.0.0.1:3000 (bound to this machine only). The service is pinned to `metabase/metabase:v0.65.3`, keeps its
application database (H2) in the `metabase-data` volume, and sets through the environment: public sharing off, AI
features and Metabot off, no anonymous tracking, no sample content, report time zone Africa/Tunis.
Production belongs to Member 4 and must use the same settings.

> Adding the `/reporting` mount means `docker compose up -d` recreates the `postgres` container once. The data volume
> (`pgdata18`) is kept.

### 3.2 First configuration (admin)

1. **Admin account**: the first Metabase account is a practice admin, with the e-mail of their application ADMIN account.
   Doctors and secretaries are never Metabase admins.
2. **Settings** (Admin > Settings):
   * Public sharing **off**, every embedding option **off** (static, SDK, interactive, simple, modular).
   * AI features / Metabot **off**. Model persistence (Admin > Performance > Models) **off**. Uploads off.
   * Admin > Performance > Database caching > **Default policy: "Don't cache results"**. In the open-source edition this
     is the only cache setting; per-database, per-dashboard and per-question policies and cache invalidation are paid
     features.
3. **Admin connection** "Cabinet – admin": PostgreSQL, user `metabase_ro`, schema filter **only** `reporting`.
4. **All Users group**: Admin > Permissions > Data: **"Create queries: No"** on every connection (a new connection
   gives All Users full query rights by default: change it every time a connection is added). Collections: **no
   access** to any collection, including "Our analytics".
5. **Admin collection** "Admin": Administrators only. ADMIN dashboard there (§3.4).

### 3.3 Each doctor or secretary

*Optional since OBS-25.* Doctors and secretaries have their statistics in the application. Provision a personal
Metabase access only when the practice decides to give one; the application does not link to it.

1. `add-metabase-user.sh <email>`; note the role name and password.
2. **Connection** "Dr <name> – personal" / "<name> – personal": user = the role, password = the printed one, schema
   filter **only** `reporting_doctor` (doctor) or `reporting_secretary` (secretary).
3. **Metabase account** with the same e-mail as the application account. Not an admin.
4. **Group** "Dr <name>" / "<name>" containing **only that person**. Data: "Create queries: No" on their connection and
   on every other one. All Users stays at "No" everywhere.
5. **Collection** "Dr <name>" / "<name>": **View** for that group only (not Curate), no access for All Users.
6. **Dashboard** in that collection, built from the SQL of §3.4 with **that person's connection**, as an admin.
7. Run the configuration check (§5). It must pass.

### 3.4 Dashboards (reference SQL)

Native SQL questions, saved by an admin. They contain no id and no name: the connection already scopes them. The
configuration check (C10) refuses any other schema, `reporting_private`, `public`, a catalogue, a UUID, an e-mail, a
file or invoice number, an id column, `current_user`, or a staff member's name.

**DOCTOR – Mon activité** (the doctor's connection)

```sql
SELECT month, booked, completed, no_show, cancelled, no_show_rate, cancellation_rate
  FROM reporting_doctor.my_appointment_outcomes_monthly ORDER BY month;
SELECT day, status, appointments FROM reporting_doctor.my_appointments_daily
 WHERE day >= current_date - 90 ORDER BY day;
SELECT month, appointments, median_lead_hours, p90_lead_hours
  FROM reporting_doctor.my_booking_lead_time_monthly ORDER BY month;
SELECT week, booked_minutes, working_minutes, utilisation_rate
  FROM reporting_doctor.my_workload_weekly ORDER BY week;
SELECT month, consultations_finalized, consultation_drafts, prescriptions_issued, prescriptions_cancelled
  FROM reporting_doctor.my_clinical_activity_monthly ORDER BY month;
```

**SECRETARY – Mon activité** (the secretary's connection)

```sql
SELECT month, bookings_created, reschedules, cancellations, other_status_changes
  FROM reporting_secretary.my_booking_activity_monthly ORDER BY month;
SELECT month, invoices_created, invoices_issued, invoices_cancelled, desk_payments_recorded
  FROM reporting_secretary.my_billing_activity_monthly ORDER BY month;
SELECT month, type, status, notifications FROM reporting_secretary.notifications_monthly ORDER BY month, type, status;
```

**ADMIN – Cabinet** (connection "Cabinet – admin")

```sql
SELECT o.month, d.display_name, o.booked, o.completed, o.no_show, o.cancelled, o.no_show_rate
  FROM reporting.appointment_outcomes_monthly o JOIN reporting.doctors d USING (doctor_id) ORDER BY o.month, 2;
SELECT w.week, d.display_name, w.booked_minutes, w.working_minutes, w.utilisation_rate
  FROM reporting.doctor_workload_weekly w JOIN reporting.doctors d USING (doctor_id) ORDER BY w.week, 2;
SELECT month, new_files, with_online_account FROM reporting.patients_monthly ORDER BY month;
SELECT age_band, patients, suppressed FROM reporting.patient_age_bands ORDER BY band_order;
SELECT month, type, status, notifications FROM reporting.notifications_monthly ORDER BY month;
SELECT m.month, d.display_name, m.consultations_finalized, m.prescriptions_issued
  FROM reporting.medical_activity_monthly m JOIN reporting.doctors d USING (doctor_id) ORDER BY m.month, 2;
SELECT month, sum(invoiced_tnd) AS invoiced, sum(paid_tnd) AS paid, sum(outstanding_tnd) AS outstanding
  FROM reporting.invoicing_monthly GROUP BY month ORDER BY month;
SELECT month, method, payments, collected_tnd FROM reporting.payments_monthly ORDER BY month, method;
SELECT bucket, invoices, outstanding_tnd FROM reporting.receivables_aging ORDER BY bucket_order;
SELECT month, payments, amount_tnd, provider_amount_usd, checkout_attempts, attempts_completed
  FROM reporting.online_payments_monthly ORDER BY month;
```

---

## 4. Revocation (staff leaves, role changes, account disabled)

Disabling the application account or changing its role already empties the scoped views at the next query. Then, in
this order, recording each step:

1. **Database**: `remove-metabase-user.sh <email>`. It runs, each step committed before the next: NOLOGIN and connection
   limit 0; **mapping deleted and committed, then checked** (from here every scoped view returns no rows, even on an open
   session); open sessions terminated; polling until none remains; group membership revoked and checked; a stop if the
   role owns an object; `DROP OWNED BY` (revokes direct grants) and check that no dependency remains; `DROP ROLE`; final
   verification and a revocation report. Any failure stops with a non-zero exit; the mapping is never restored. Re-run
   to finish after fixing the cause.
2. **Metabase, collection access**: remove the person from their group; set the group's access to the collection and
   its data access to "No"/none.
3. **Metabase, cache**: nothing to clear, because the default policy is "Don't cache results" (checked by C9).
   *Cache invalidation (`POST /api/cache/invalidate`) is a paid feature in the open-source edition (HTTP 402 on
   v0.65.3), so this step of the approved plan is replaced by the enforced no-cache policy.*
4. **Metabase, account**: deactivate it (People > … > Deactivate). Existing Metabase sessions cannot be ended in the
   open-source edition, but after steps 1–3 they can fetch no data and open no collection.
5. **Metabase, connection**: delete the personal connection; archive the personal collection and dashboard; delete the
   personal group.
6. **Configuration check** (§5): it must pass. Until step 5 is done it reports the leftover connection (C2).

**Role change** (e.g. secretary → doctor): steps 1–3, then the provisioning of §3.3 for the new role with a **new**
group, collection and connection. The old collection is never reused.

**Residual risk**: figures already displayed in an open browser tab stay on screen until the tab is closed or
refreshed. No new data can be fetched.

---

## 5. Configuration check (C1–C10)

Read-only; compares Metabase (admin API) with the provisioning lists and fails on any violation:

| # | Check |
|---|---|
| C1 | Each personal group has exactly one member, the person mapped to the connection its collection uses; nobody is in two personal groups. |
| C2 | Each connection is the admin one (`metabase_ro`, schema `reporting` only) or a personal role with a valid mapping and the right schema; one connection per role; no sample database. |
| C3 | Every card of a personal collection and of its dashboards uses that person's connection; admin and root collections use the admin connection only; non-admins' own "personal collections" hold nothing. |
| C4 | All Users has no access to any collection (root included); a personal group has View (not Curate) on exactly one collection, and no other group can read it. |
| C5 | All Users and every personal group have "Create queries: No" and no data-model / details rights on every connection; the "Data Analysts" group has no member. |
| C6 | As each person (their own credentials): only their own collections are listed; every other collection, dashboard and card is refused; no ad hoc query runs on any connection; no other connection is listed or its metadata readable. |
| C7 | Metabase administrators are enabled application ADMINs only; the only API key is `configuration-check`. |
| C8 | Every active Metabase account is an enabled ADMIN, DOCTOR or SECRETARY (never a patient); every non-admin has a valid mapping and a personal group; a deactivated account is in no personal group. |
| C9 | Effective settings: public sharing, every embedding mode, model persistence, AI features and Metabot off; the root cache policy is "Don't cache results" and no other policy exists. |
| C10 | Saved SQL of every personal card reads its own scoped schema only and contains no identifier, id column, session function or staff name; admin cards read `reporting` only. Query-builder cards are refused in personal collections. |

### The API key (Metabase Administrators, dedicated)

* Admin > Settings > Authentication > API keys > Create: name **`configuration-check`**, group **Administrators** (reading
  permission graphs, memberships, every collection and card needs admin rights; an API key has its group's rights).
* Store it only as the environment variable **`METABASE_CHECK_API_KEY`** on the machine that runs the check: never in a
  file of the repository, a command line, a ticket or a log. The check sends it only in the `X-API-Key` header and
  redacts it from errors.
* Rotate it at least every 6 months and immediately when a practice admin leaves (Regenerate). Delete it if the check is
  no longer used. It is not a read-only key: the protection is that it is dedicated, secret and rotated.

### Running it

```powershell
cd backend
mvn -B -q -DskipTests package
docker compose -f docker-compose.dev.yml --env-file .env exec -T postgres bash /reporting/list-metabase-users.sh --csv > $env:TEMP\roles.csv
docker compose -f docker-compose.dev.yml --env-file .env exec -T postgres bash /reporting/list-metabase-users.sh --staff > $env:TEMP\staff.csv
$s = Read-Host -AsSecureString "API key"
$env:METABASE_CHECK_API_KEY = [Runtime.InteropServices.Marshal]::PtrToStringAuto([Runtime.InteropServices.Marshal]::SecureStringToBSTR($s))
java -cp target/backend-0.1.0-SNAPSHOT.jar "-Dloader.main=com.cabinet.reporting.check.MetabaseConfigCheck" `
     org.springframework.boot.loader.launch.PropertiesLauncher `
     --url http://127.0.0.1:3000 --provisioning $env:TEMP\roles.csv --staff $env:TEMP\staff.csv
Remove-Item Env:METABASE_CHECK_API_KEY; Remove-Variable s; Remove-Item $env:TEMP\roles.csv, $env:TEMP\staff.csv
```

Exit code 0: every check passed; 1: at least one failed (each failure is printed); 2: wrong arguments; 3: Metabase could
not be read. `staff.csv` contains staff e-mails and names: delete it afterwards, as above.

**C6** needs each person's Metabase credentials, so the command line runs C1–C5 and C7–C10. On a real instance the admin
checks C6 for a person by logging in as them (or with a temporary test account in their group): their collection list
shows only their collection; another person's dashboard URL is refused. The automated test runs C6 for everyone.

### When

After every provisioning or revocation, monthly (checklist below), and after every Metabase upgrade (with the
integration test, §6).

### Monthly review checklist

- [ ] Configuration check: RESULT PASS.
- [ ] `list-metabase-users.sh`: every role `mapping_ok = t`; nobody who has left or changed role.
- [ ] Metabase People: no unknown account; Administrators = practice admins only.
- [ ] Admin > Performance: default policy still "Don't cache results".
- [ ] API key older than 6 months? Regenerate.
- [ ] C6 spot check for one doctor and one secretary.

---

## 6. Tests

* `mvn -B clean verify`: `ReportingIsolationIT`, `ReportingRevocationIT`, `ReportingViewsIT`, `ReportingExportIT`,
  `ReportingCsvTest` (roles provisioned by the real scripts in the PostgreSQL test container).
* `mvn -B verify -Pmetabase-it`: `MetabaseIT` with a real Metabase v0.65.3 container (two doctors, two secretaries,
  configured through the API as in §3; checks C1–C10 and C6 as each person; five deliberate misconfigurations; saved-SQL
  rule; "Create queries: No"; role change; revocation end to end). Run it before committing Phase 7 work and after any
  Metabase upgrade (the Metabase API is not versioned; the check is written for v0.65.3).

---

## 7. Demo data (development database only)

`.\start.ps1 -Seed` (repository root) loads **synthetic** data: 4 doctors, 2 secretaries, 1 administrator, about 230 patient files and
six months of appointments with consultations, prescriptions, documents, invoices, payments and e-mails. Every e-mail ends
with `@demo.cabinet.invalid`. The accounts have public passwords (root README, "Demo accounts"): never load this anywhere
but on a development database.

Two files do it. `docker/demo/demo-data.mjs` writes the people and the medical texts, encrypted with the key of
`config/application-local.yml`, and the encrypted documents in `storage/documents`; `docker/demo/seed-demo.sql` turns them
into rows, refuses to run without the confirmation variable, and refuses if demo data already exists.

By hand:

```powershell
cd backend
node docker/demo/demo-data.mjs config/application-local.yml storage/documents demo-data.sql
docker compose -f docker-compose.dev.yml --env-file .env cp docker/demo/seed-demo.sql postgres:/tmp/seed-demo.sql
docker compose -f docker-compose.dev.yml --env-file .env cp demo-data.sql postgres:/tmp/demo-data.sql
docker compose -f docker-compose.dev.yml --env-file .env exec postgres `
    sh -c 'psql -q -v ON_ERROR_STOP=1 -v confirm_dev=yes -U $POSTGRES_USER -d $POSTGRES_DB -f /tmp/demo-data.sql'
Remove-Item demo-data.sql
# demo dashboards: provision one demo doctor and the demo secretary
docker compose -f docker-compose.dev.yml --env-file .env exec postgres bash /reporting/add-metabase-user.sh doctor@demo.cabinet.invalid
docker compose -f docker-compose.dev.yml --env-file .env exec postgres bash /reporting/add-metabase-user.sh secretary@demo.cabinet.invalid
```

Removal: run `remove-metabase-user.sh` for the demo roles first (the script refuses otherwise), then copy and run
`remove-demo.sql` the same way (`-f /tmp/remove-demo.sql`). It deletes only rows of the demo accounts and files (triggers are disabled for its
own transaction only, which is acceptable for synthetic development data and nothing else).
