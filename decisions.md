# Approved decisions (backend)

Source of requirements: the updated cahier des charges only.
Phase 0 was formally approved after `mvn verify` (unit + integration tests) passed on the developer's machine.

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
* Append-only audit log enforced by database privileges. Medical data encrypted at rest (AES-256-GCM, see `external-services.md`).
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
* Committed: `application.yml`, `application-dev.yml` (springdoc + logging only), `.env.example`, `config/application-local.example.yml` (template, no values), `.dockerignore`.
* **Never committed:** `.env`, `config/application-local.yml` (personal DB URL/port, passwords, JWT secret; outside `src/` so it can never end up in the jar or Docker image), `secrets/` (Firebase credentials), any key material.
* Run locally with profiles `dev,local`.

## Phase 0 deviations from the written plan (for transparency)
* `btree_gist` moved out of Phase 0 (created by the scheduling migration). The baseline migration is therefore `V1__create_users.sql`.
* Spring Boot 4.1.1 pinned (latest stable; 3.5 is end-of-life). Boot 4 uses renamed starters.
* Tests use Testcontainers `GenericContainer` (no Postgres module) and a manually built `MockMvc`, avoiding test-annotation packages that moved in Boot 4.
* Integration tests are named `*IT` and run by the Failsafe plugin during `mvn verify`.
