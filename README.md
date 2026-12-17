# Cabinet médical - backend

[![CI](https://github.com/nourcheneHM/medical-practice-app/actions/workflows/ci.yml/badge.svg)](https://github.com/nourcheneHM/medical-practice-app/actions/workflows/ci.yml)

Spring Boot backend of the medical practice management application (lives in `backend/` of the team repository).
**Current state: Phase 7 (reporting and analytics) implemented and tested.**
* Phase 0: database roles + Flyway, JWT/Argon2 security, error handling, OpenAPI.
* Phase 1: registration with consent, e-mail verification, login with lockout, password reset/change, Firebase phone verification,
  profile, admin user management, bootstrap administrator, practice settings, session invalidation (`token_version`), encryption
  keyring and audit-log infrastructure.
* Phase 2: administrative patient profiles (file numbers, duplicates, archiving, consent recorded by the secretary), role-specific
  patient views, account ↔ profile linking with an admin queue, doctor profiles, doctor–patient assignments and the doctor access service.
* Phase 3: working hours (breaks as gaps), unavailability with explicit conflict resolution, free slots in Africa/Tunis, booking by
  patients, secretaries and doctors, status lifecycle, rescheduling with an append-only history, confirmation e-mails, and
  database-enforced protection against double booking (AC-05) and against booking into an unavailability.
* Phase 4: medical history entries (antecedents, allergies), consultations with drafts, finalization and addenda, prescriptions,
  encrypted medical documents (PDF/JPEG/PNG, ≤ 10 MB), the patient's own record view, record-bound encryption (`v2`), audit of
  every medical read and change with an admin view and a patient access log.
* Phase 5: appointment e-mails through a transactional outbox (confirmation, cancellation, rescheduling, reminder 24 h
  before), three delivery attempts, failed-delivery follow-up and idempotent resend for secretaries; no e-mail address stored.
* Phase 6: price list, invoices (drafts, gapless yearly numbers, immutable issued content, PDFs), desk payments and
  receipts, admin corrections, Stripe Checkout in **test mode** (TND invoices charged as the same number in USD, verified
  webhooks, safe recovery of interrupted attempts), payment alerts, metadata-only billing administration and CSV export.
  Stripe set-up: `docs/external-services.md` section 5.
* Phase 7: aggregate reporting views for Metabase (open-source v0.65.3) with three dashboards: ADMIN (practice), DOCTOR and
  SECRETARY (each person's own figures only, enforced in PostgreSQL by one role and one connection per person), immediate
  revocation scripts, an automated Metabase configuration check (C1–C10), and an audited anonymised CSV export for admins.
  Set-up and procedures: `docs/reporting.md`.

## Quick start (Windows)
Once the two configuration files exist (see "First run"), with Docker Desktop running, from this folder:
```powershell
.\start.ps1          # containers, backend and frontend in their own windows, then the browser
.\start.ps1 -Seed    # the same, and loads the demo data (4 doctors, 230 patients, 6 months of activity)
.\start.ps1 -Stop    # stops everything; the database is kept
```
If PowerShell refuses to run scripts: `powershell -ExecutionPolicy Bypass -File .\start.ps1`. The script names whatever is missing.
The first start downloads Maven and the dependencies (several minutes). It is safe to run again when everything is already running.

### Demo accounts
Loaded by `.\start.ps1 -Seed`. Everyone is fictitious and the passwords are public: development database only.

| Role | E-mail | Password |
|---|---|---|
| Patient | `patient@demo.cabinet.invalid` | `Demo-patient-2026` |
| Doctor | `doctor@demo.cabinet.invalid` | `Demo-doctor-2026` |
| Secretary | `secretary@demo.cabinet.invalid` | `Demo-secretary-2026` |
| Administrator | `admin@demo.cabinet.invalid` | `Demo-admin-2026` |

The dates are relative to the day of loading. To load the data again (or to replace an older version of it), remove it first:
```powershell
docker compose -f backend\docker-compose.dev.yml --env-file backend\.env cp backend\docker\demo\remove-demo.sql postgres:/tmp/remove-demo.sql
docker compose -f backend\docker-compose.dev.yml --env-file backend\.env exec postgres sh -c 'psql -q -v ON_ERROR_STOP=1 -v confirm_dev=yes -U $POSTGRES_USER -d $POSTGRES_DB -f /tmp/remove-demo.sql'
.\start.ps1 -Seed
```

The commands below do the same by hand; they run from the `backend/` folder.

## Prerequisites
* JDK 25 (Maven is optional: `..\mvnw.cmd` downloads it) and Node.js 22+
* Docker (PostgreSQL and Mailpit for development, and **required by the integration tests**)

## First run
```bash
cp .env.example .env         # fill in the PostgreSQL passwords (generate them: openssl rand -base64 48, in Git Bash on Windows)
docker compose -f docker-compose.dev.yml --env-file .env up -d      # PostgreSQL + Mailpit
```
The containers must be healthy before the backend starts: `docker compose -f docker-compose.dev.yml --env-file .env ps`.

Create your personal, git-ignored configuration from the committed template:
```bash
cp config/application-local.example.yml config/application-local.yml   # then edit it with your own values
```
It holds your database URLs/passwords (`spring.datasource.password` = `CABINET_APP_PASSWORD` and `spring.flyway.password` =
`CABINET_OWNER_PASSWORD` of `.env`), your JWT secret (at least 32 characters), the encryption keyring
(`app.encryption.active-key-id` / `app.encryption.keys.k1`, Base64 of 32 bytes) and, optionally, the Firebase credentials path.
Spring Boot loads `config/application-local.yml` automatically when the `local` profile is active **and the working directory is
`backend/`** (in an IDE, set the run configuration's working directory to the `backend` folder).
The file lives outside `src/`, so it is never packaged into the jar or the Docker image. Run with both profiles, **keeping
the quotes** (without them PowerShell splits the argument and Maven answers "Unknown lifecycle phase"):
```bash
mvn spring-boot:run "-Dspring-boot.run.profiles=dev,local"
```
Maven is not installed? `..\mvnw.cmd` (Windows) or `../mvnw` replaces `mvn`.
* Health: http://localhost:8080/actuator/health
* Swagger UI (dev profile only): http://localhost:8080/swagger-ui.html
* Mailpit (e-mails sent by the app): http://localhost:8025

**First administrator:** add `app.bootstrap-admin.email` and `app.bootstrap-admin.password` to `config/application-local.yml`
(or `APP_BOOTSTRAP_ADMIN_EMAIL` / `APP_BOOTSTRAP_ADMIN_PASSWORD`), start once, log in, change the password when asked, then remove
both settings. Nothing happens if an administrator already exists. See `backend/docs/security.md` section 3.

**If it does not start**
* `Migration checksum mismatch` / `Migrations have failed validation`: the database was created by another version of the project.
  Docker Compose names the containers and the volume after the folder (`backend`), so another project whose compose file is also
  in a `backend` folder uses the same database. Add `COMPOSE_PROJECT_NAME=cabinetcare` to `.env` (already in `.env.example`),
  run `docker compose -p backend stop`, then `up -d` again: this project gets its own, empty database and the other one is kept.
  Do not run `flyway repair`, and do not use `down -v` while the name is shared: it would delete the other project's data.
* `port is already allocated` (5433, 1025, 8025) or `Port 8080 was already in use`: the other project is still running; stop it.
* `Connection to localhost:5433 refused`: Docker Desktop or the containers are not running.

The PostgreSQL role script only runs on an empty data directory. After changing role passwords, recreate the volume:
`docker compose -f docker-compose.dev.yml --env-file .env down -v` (this deletes the dev database). The dev database runs PostgreSQL 18.6
(volume `<project name>_pgdata18`), like the tests. The former PostgreSQL 17 volume `backend_pgdata` is kept, unused, until its
deletion is explicitly approved. Database dumps go to the git-ignored `backups/` folder.

## Tests
```bash
mvn verify                    # unit tests (Surefire) then integration tests (Failsafe)
mvn verify -Pmetabase-it      # only the integration test with a real Metabase container (slow; see docs/reporting.md §6)
```
* **Unit tests (no Docker), 86:** `PasswordHashingTest` (2), `JwtTokenServiceTest` (4), `FieldEncryptorTest` (14), `KeyringTest` (3),
  `ValidationRulesTest` (3), `MatchingRulesTest` (2), `AccountEmailComposerTest` (4), `PhoneVerificationConfigTest` (2),
  `BootstrapAdminValidationTest` (4), `AppointmentEmailComposerTest` (4), `FieldEncryptorV2Test` (6), `DocumentTypesTest` (3), `DeadlockRetryTest` (5), `SlotWriteLocksTest` (2), `MoneyTest` (16), `BillingUnitTest` (6), `ReportingCsvTest` (3), `PatientCancellationPolicyTest` (3).
* **Integration tests (Docker; PostgreSQL 18.6 container started with the project's own role scripts), 316:**
  `FoundationIT` (5), `DatabasePermissionsIT` (4), `MigrationIT` (5), `UserSchemaConstraintsIT` (4), `AuditLogIT` (3), `JwtSecurityIT` (17),
  `RegistrationIT` (6), `LoginIT` (6), `PasswordResetIT` (6), `SessionInvalidationIT` (4), `PhoneVerificationIT` (7), `AdminUsersIT` (10),
  `BootstrapAdminIT` (5), `PatientManagementIT` (7), `PatientAccessIT` (7), `PatientLinkingIT` (9), `DoctorProfileIT` (4), `AssignmentIT` (5),
  `BookingIT` (14), `AppointmentLifecycleIT` (4), `PatientCancellationIT` (11), `RescheduleIT` (7), `UnavailabilityIT` (5), `ScheduleVisibilityIT` (4), `WorkingHoursTimeIT` (6), `SlotConcurrencyIT` (5), `SlotDeadlockIT` (2),
  `MedicalAccessIT` (6), `PatientMedicalViewIT` (4), `MedicalEncryptionIT` (4), `MedicalLifecycleIT` (5), `MedicalDocumentIT` (4),
  `MedicalAuditIT` (5), `NotificationOutboxIT` (5), `ReminderIT` (6), `NotificationDispatcherIT` (5), `NotificationApiIT` (10),
  `InvoiceLifecycleIT` (9), `DeskPaymentIT` (5), `CheckoutIT` (21), `StripeWebhookIT` (9), `PaymentAlertIT` (3), `BillingPermissionsIT` (4),
  `BillingDatabaseIT` (7), `BillingExportIT` (2), `BillingConcurrencyIT` (2), `BillingLoggingIT` (1),
  `ReportingIsolationIT` (8), `ReportingRevocationIT` (7), `ReportingViewsIT` (7), `ReportingExportIT` (5).
* **Metabase integration test (`-Pmetabase-it` only), 6:** `MetabaseIT` (Metabase v0.65.3 container, two doctors and two secretaries).
* Tests never contact SMTP, Firebase or Stripe (recording e-mail sender, stub phone provider, Stripe test double) and use only fictitious data.

## Layout
`common/` shared kernel (config, crypto, exception, mail, security, validation) · one package per module:
`auth user settings consent audit patient doctor scheduling medical notification billing reporting`
(each with `api/ service/ domain/` as it is implemented). Migrations: `src/main/resources/db/migration` (V1–V26). Medical documents: `APP_DOCUMENTS_STORAGE_DIR` (dev: `backend/storage/documents`, git-ignored).
Role setup: `docker/postgres/init/01-roles.sh`, `02-reporting-roles.sh`; reporting provisioning scripts: `docker/postgres/reporting/`;
synthetic demo data: `docker/demo/`.

## Docs (`backend/docs/`)
* `api-phase1.md` … `api-phase7.md`: every endpoint per phase, for the frontend (Member 2)
* `reporting.md`: reporting views, Metabase set-up, dashboards, revocation, configuration check, demo data
* `data-retention.md`: what is kept and for how long (to be confirmed by the practice)
* `auth.md`: tokens, storage, logout, what ends a session
* `api-conventions.md`: error format and all error codes
* `security.md`: sessions, bootstrap, encryption and key rotation, audit-log limits, deployment notes (Member 4)
* `external-services.md`: Mailpit, Firebase, encryption keyring, Stripe (test mode), Metabase, configuration reference
* `assistant.md`: optional AI help and statistics assistants (local Ollama), off by default
* `decisions.md`: approved decisions; `project-reference/`: the approved plans of each phase

## Docker image
`docker build -t cabinet-backend .` - configured only through environment variables (see `.env.example`). The team's Docker Compose
file is owned by Member 4 (see `backend/docs/security.md` section 8 for the recommended migration/runtime credential split).
