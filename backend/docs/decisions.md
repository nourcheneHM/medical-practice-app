# Approved decisions (backend)

Source of requirements: the updated cahier des charges only.
Phase 0 was formally approved after `mvn verify` (unit + integration tests) passed on the developer's machine; its lost sources
were rebuilt from the compiled classes on 2026-11-18 and re-verified. Phase 1 follows `project-reference/phase-1-approved-plan.md`.

## Stack (fixed)
Java 25 · Spring Boot **4.1.1** · PostgreSQL **18.6** · Spring Data JPA/Hibernate · Spring Security + JWT + Argon2 · Flyway · OpenAPI/Swagger ·
Spring Mail/SMTP (Mailpit locally) · Firebase Authentication (phone OTP only) · Stripe (test mode) · Metabase (read-only) · Docker Compose · React/Vite/FullCalendar (frontend).
Build: Maven. Base package: `com.cabinet`. Architecture: modular monolith, layered per module (`api`, `service`, `domain`), DTOs only.
Backend files live in the `backend/` folder of the team repository (not connected yet; nothing is pushed until access is provided).

## Security & auth
* Bearer JWT, no cookies, no CSRF. HS256, 60-minute access token, no refresh token, `sessionStorage` on the frontend, client-side logout (see `auth.md`).
* The issuer is a URL-shaped identifier (`app.jwt.issuer`, default `http://localhost:8080`), because Spring's `Jwt.getIssuer()` expects a URL.
* Argon2id. Per-request account reload; the role always comes from the database.
* **Lock behaviour (Option B):** a login lockout blocks new login attempts only; existing authenticated sessions stay valid until normal expiry. Disabling an account still invalidates existing sessions immediately.
* Append-only audit log enforced by database privileges and triggers (limits in `security.md`). Medical data encrypted at rest (AES-256-GCM keyring, see `security.md`).
* Secretary/Admin: 403 on all medical content. Doctor access = appointment (PLANIFIE/CONFIRME/TERMINE) or explicit Admin assignment (ANNULE/ABSENT do not grant access).

## Business rules
* New appointments are CONFIRME. Transitions: PLANIFIE→CONFIRME|ANNULE · CONFIRME→TERMINE|ABSENT|ANNULE · TERMINE/ABSENT/ANNULE are terminal. PLANIFIE stays in the enum (listed in the cahier) but no flow creates it.
* No overlapping appointments for the same doctor **or** the same patient. No patient self-cancel/reschedule yet. Per-doctor appointment duration.
* Lockout after 5 failed logins for 15 minutes (configurable).
* One email reminder 24 h before; bookings made <24 h ahead get a confirmation only. Up to 3 email retries. A rare duplicate email after a server failure is acceptable.
* Patient-account linking: automatic only with verified email and a reliable match; otherwise manual link by Admin (sees only id, name, date of birth, masked email).
* GDPR limited to the cahier: consent at registration, minimisation, confidentiality, encryption, audit, documented retention.

## Billing
Currency is configurable (`APP_BILLING_CURRENCY`) with **no default**; decision postponed to Phase 6. Support and decimal precision are verified before Stripe code is written.

## Database roles
`cabinet_owner` (Flyway DDL, owns database and schema) · `cabinet_app` (runtime DML only, no DDL, no update/delete on `audit_log`) · `metabase_ro` (read-only, `reporting` schema only). Verified by automated tests and manual checks.

## Local configuration
* Committed: `application.yml`, `application-dev.yml` (springdoc, logging, Mailpit and frontend URL defaults; no secrets), `.env.example`, `config/application-local.example.yml` (template, no values), `.dockerignore`.
* **Never committed:** `.env`, `config/application-local.yml` (personal DB URL/port, passwords, JWT secret; outside `src/` so it can never end up in the jar or Docker image), `secrets/` (Firebase credentials), any key material.
* Run locally with profiles `dev,local`.

## Phase 0 deviations from the written plan (for transparency)
* `btree_gist` moved out of Phase 0 (created by the scheduling migration). The baseline migration is therefore `V1__create_users.sql`.
* Spring Boot 4.1.1 pinned (latest stable; 3.5 is end-of-life). Boot 4 uses renamed starters.
* Tests use Testcontainers `GenericContainer` (no Postgres module) and a manually built `MockMvc`, avoiding test-annotation packages that moved in Boot 4.
* Integration tests are named `*IT` and run by the Failsafe plugin during `mvn verify`.
* (Restore, 2026-11-18) The restored converter does not reject tokens of locked accounts, to match Option B; the lost build did.

## Phase 1 (approved plan and amendments: `project-reference/phase-1-approved-plan.md`)
* `token_version` on users, `tv` claim in every JWT, checked on each request. Reset, password change and disabling bump it; role change and lockout do not. Phase 0 tokens (no `tv`) are rejected.
* Login: unknown e-mail, wrong password, locked and pending accounts all give 401 `INVALID_CREDENTIALS` (dummy hash for timing); `ACCOUNT_LOCKED` removed. 403 `EMAIL_NOT_VERIFIED` / `ACCOUNT_DISABLED` only after a correct password.
* Registration: PATIENT only, consent required (policy version `1.0`, configurable), always 202. E-mail and reset links: SHA-256-hashed, single use, 24 h / 60 min, 60 s cooldown. French plain-text e-mails, English API messages.
* Password reset unlocks, marks the e-mail verified, ends all sessions, never logs in, never re-enables. Password change returns a new token.
* Staff setup reuses `PASSWORD_RESET` with a 24 h expiry; pending staff have a NULL hash, allowed only while unverified and not PATIENT.
* Bootstrap admin from `app.bootstrap-admin.*` only when no admin exists; names "Administrateur Initial"; forced password change enforced server-side.
* Admins cannot disable or demote themselves; patients cannot be created by admins and their role cannot change. Settings are admin-only.
* Names required (placeholders "Prénom à renseigner" / "Nom à renseigner" for pre-existing rows). E-mail cannot be changed in this version.
* Phones: general E.164 syntax (DB CHECK) plus a libphonenumber "possible number" check; a verified number belongs to one account; any change resets verification. Phone verification is optional for users.
* Encryption: `v1:<keyId>:<payload>`, AAD = `format|keyId|column`, keyring `APP_ENCRYPTION_ACTIVE_KEY_ID` + `APP_ENCRYPTION_KEYS_<ID>` (existing key kept as `k1`). Row-swap within a column: accepted limit, review in Phase 4.
* Audit log: privileges + triggers; owner/superuser bypass documented, not claimed. Flyway separation is a deployment recommendation for Member 4 (`security.md` section 8), not Phase 1 code.

### Phase 1 implementation choices (not specified by the plan)
* Added dependency `libphonenumber` (9.0.43) for the approved "proper application-level phone validation". `firebase-admin` 9.12.0 with Storage/Firestore excluded.
* `consent` is insert-only for `cabinet_app` (UPDATE/DELETE/TRUNCATE revoked), so history cannot be overwritten.
* Account e-mails are sent `@Async` after commit; no retry queue (that is Phase 5). The mail health indicator is disabled so an SMTP outage does not mark the container unhealthy.
* Database uniqueness violations map to stable codes (`EMAIL_ALREADY_EXISTS`, `PHONE_ALREADY_VERIFIED`) so concurrent requests resolve to documented answers.
* When both apply after a correct password, `EMAIL_NOT_VERIFIED` is reported before `ACCOUNT_DISABLED`.

## Phase 2 (approved plan: `project-reference/phase-2-approved-plan.md`)
* Administrative patient profiles (`patient`) separate from accounts; `user_id` links an online account. No sex field. Birth date required.
  File number `P-000123` generated by a sequence + trigger, never reused or edited. Profiles are archived, never deleted (`data-retention.md`).
* Only secretaries manage and see full profiles. Doctors see identity only (id, file number, names, birth date) of authorized, active
  patients, and get 404 otherwise. Admins only see a minimal view (adds masked e-mail, active, linked) for linking and assignments.
* Doctor access in Phase 2 = active admin assignment (`PatientAccessService`); Phase 3 adds appointments PLANIFIE/CONFIRME/TERMINE.
* Linking: automatic only with a verified e-mail, a birth date and exactly one full match (e-mail + birth date + names, accent/case/space
  insensitive) with no other candidate; no candidate at all → new profile from the registration; otherwise (or no birth date) → admin queue,
  and patient features answer 409 `PATIENT_PROFILE_PENDING`. Antecedents and allergies are Phase 4.
* Doctor profile auto-created for every DOCTOR account; doctors edit their specialty, only admins set the appointment duration (10–120, ×5).
* Secretaries attest consent when creating a profile (`consent.patient_id`, `recorded_by` = secretary).

### Phase 2 implementation choices (not specified by the plan)
* Registration consent stays on `consent.user_id` after linking (history is never rewritten); a profile's consents are read through both columns.
* Linking also runs after a password reset/staff-setup link (it also proves the e-mail), and lazily on the patient's first access to their file.
* The admin "create profile" action also checks duplicates and accepts `confirmDuplicate`, like the secretary's creation.
* Linking requests can only be resolved through the queue (no linking of accounts that are not pending).
* Assigning requires an **enabled** doctor and an active patient; revoking is idempotent. Assignments, their revocations and
  account links made by an admin are written to `audit_log` (actions `ASSIGN`, `REVOKE`, `LINK`): they grant or remove access to medical data.
* `patient`, `doctor`, `doctor_patient_assignment` and `patient_link_request`: DELETE/TRUNCATE revoked from `cabinet_app`.
* A profile's own e-mail is never changed by the patient (contact fields only: phone and address).

* Retention (practice decision, 18 nov. 2026): patient files are kept 10 years after the last consultation (`data-retention.md`); no automatic purge yet.

## Development database upgrade (18 nov. 2026, approved plan Phase 2 §10)
* Dev database moved from PostgreSQL 17.12 to **18.6** by dump/restore into a new volume (`backend_pgdata18`, mounted at `/var/lib/postgresql`).
  Verified: identical row counts and Flyway history (V1–V10), owners, triggers, default privileges, `cabinet_app`/`metabase_ro` restrictions, app startup.
* The old volume `backend_pgdata` is kept unmounted and is deleted only on explicit approval. Dumps are in the git-ignored `backend/backups/`.
