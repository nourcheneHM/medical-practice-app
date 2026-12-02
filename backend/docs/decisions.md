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
* No overlapping appointments for the same doctor **or** the same patient. No patient self-cancel/reschedule yet (cancellation superseded on 23 nov. 2026: see "Rule change: patient cancellation"). Per-doctor appointment duration.
* Lockout after 5 failed logins for 15 minutes (configurable).
* One email reminder 24 h before; bookings made <24 h ahead get a confirmation only. **Three attempts in total** (initial + 2 retries, after 5 and 30 min; clarified 19 nov. 2026, Phase 5). A rare duplicate email after a server failure is acceptable.
* Patient-account linking: automatic only with verified email and a reliable match; otherwise manual link by Admin (sees only id, name, date of birth, masked email).
* GDPR limited to the cahier: consent at registration, minimisation, confidentiality, encryption, audit, documented retention.

## Billing
Currency is configurable (`APP_BILLING_CURRENCY`) with **no default**. Phase 6 (19 nov. 2026) requires it to be `TND`:
amounts are kept in millimes (3 decimals), and Stripe is charged the same number in USD cents (`NOMINAL_1_TO_1`). This is
a test-mode demonstration only. See "Phase 6" below.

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

## Phase 3 (approved plan: `project-reference/phase-3-approved-plan.md`)
* Appointments start `CONFIRME`; transitions and timing as in the plan §6; patients never cancel or reschedule (cancellation
  superseded on 23 nov. 2026, see "Rule change: patient cancellation"; rescheduling unchanged); admins have no
  access to appointments or schedules. Doctors book only in their own agenda, for patients they can access (confirmed 18 nov. 2026).
* Double booking prevented by PostgreSQL exclusion constraints (`btree_gist`) per doctor and per patient; cancelled slots are freed.
* Unavailability: conflicts are listed (`409 UNAVAILABILITY_CONFLICT` / preview), resolved explicitly by staff, never automatically;
  a database guard (triggers + doctor-row lock) serialises bookings and unavailability saves.
* Rescheduling in place (same id), history in the append-only `appointment_change`; confirmation e-mails after commit, never
  rolling back the operation (Phase 5 adds the notification table, reminders and retries).
* Doctor access now also comes from appointments `PLANIFIE`/`CONFIRME`/`TERMINE` (same `PatientAccessService`).

### Phase 3 deviations and implementation choices
* **Concurrent changes of the same appointment** are serialised with a row lock (`SELECT … FOR UPDATE`) and each request is
  re-validated against the latest state (e.g. a reschedule arriving after a concurrent cancellation gets 409
  `INVALID_STATUS_TRANSITION`). The plan said the second request would get an optimistic-lock 409 `CONFLICT`; the `version`
  column is kept and any optimistic-lock failure still maps to 409 `CONFLICT`. Outcome is never a lost update either way.
* Unavailability periods are limited to 366 days and cannot start in the past; a weekly schedule holds at most 70 intervals.
* Booking or rescheduling to a disabled or non-doctor account: 400 `NOT_A_DOCTOR` (Phase 2 code); booking an archived patient:
  409 `CONFLICT`.
* Constraint names are now also read from PostgreSQL's error fields (exclusion constraints and trigger errors), in addition to
  Hibernate's extraction, so they map to their documented codes. Optimistic-lock failures map to 409 `CONFLICT` (new handler).
* `appointment_change` stores every change (`CREATED`, `RESCHEDULED`, `STATUS_CHANGED`); the history endpoint is staff-only.
* E-mails go to the profile's e-mail, else the linked account's; none is sent without an address.

## Phase 4 (approved plan: `project-reference/phase-4-approved-plan.md`, approved 19 nov. 2026)
* Medical data encrypted with the new format `v2` (AAD binds key id, column **and record id**); `v1` unchanged. Closes the
  v1 row-swap limitation for every medical column and file.
* Itemised history entries (antecedents, allergies…), shared by the authorized doctors, `ACTIVE`/`INACTIVE`, every version kept.
* Consultations: drafts visible to their author only; explicit finalization by the author; then locked (service + trigger) and
  corrected by append-only addenda naming the field. A consultation linked to an appointment does not change its status.
* Nothing medical is deleted (revisions, addenda, cancelled prescriptions, withdrawn documents kept). No prescription PDF.
* Patients see allergies/antecedents, finalized consultations (date, doctor, reason, diagnosis, patient summary and the
  REASON/DIAGNOSIS/PATIENT_SUMMARY addenda), prescriptions of finalized consultations, available documents; never notes.
* Documents ≤ 10 MB, PDF/JPEG/PNG detected from content; patients may upload to their own record; only the uploader withdraws.
* Audit: one row per request (lists included) with `patient_id`; admin view (metadata only, no IP) and patient access log.
* Out of scope: emergency access, ICD-10, e-prescribing, antivirus (recommended at deployment, `security.md` §8).

### Phase 4 implementation choices (not specified by the plan)
* Prescriptions can be issued in a draft consultation (by its author); patients only see them once it is finalized.
* An addendum on a draft answers 409 `CONFLICT` (edit the draft instead); finalizing twice answers 409 `CONSULTATION_FINALIZED`.
* An empty upload answers 400 `DOCUMENT_TYPE_NOT_ALLOWED`.
* Doctor record summary: active entries, the 10 latest visible consultations, active prescriptions (up to 100), the 20 latest
  documents (documented in `api-phase4.md`); the list endpoints page through everything.
* Items 1, 2, 4 and 6 of the six choices reported after implementation were accepted by the user on 19 nov. 2026; items 3
  and 5 were revised at the user's request:
  * **Integrity failures are audited** (revised): a download whose file fails decryption or the SHA-256 check, or whose file
    is missing, answers 500 `DOCUMENT_INTEGRITY_FAILED` with no content, and records an `INTEGRITY_FAILURE` row (actor,
    document, patient) in a separate committed transaction (`REQUIRES_NEW`), since the request itself rolls back.
  * **Access to the audit log is audited** (revised): audit queries keep the 366-day limit; each successful one records a
    `READ` row with target `AUDIT_LOG` or `PATIENT_ACCESS_LOG`, without `patient_id` and after the query, so there is no
    recursion. The admin view gained a `targetType` filter to list these rows.
* Medical text limits: history entry 2000 characters; consultation fields and addenda 10 000; prescriptions 1–30 items.
* The automated re-encryption job for key rotation (mentioned in `security.md` as arriving in Phase 4) is **not**
  implemented: it was not part of the approved Phase 4 plan. The rotation procedure stays manual and documented.

## Phase 5 (approved plan: `project-reference/phase-5-approved-plan.md`, approved 19 nov. 2026)
* Appointment e-mails go through an outbox (`notification`) written in the appointment transaction; sending is always
  outside it. Types: confirmation, cancellation, rescheduling, reminder 24 h before (only if booked > 24 h ahead).
* Three attempts in total, retries after 5 and 30 minutes, then `FAILED`. Late reminders only while > 2 h before the start.
* No e-mail address stored (not even masked), logged or exposed: resolved from the profile (else the account) at each attempt.
* Reminders are checked and sent under a `FOR SHARE` lock on the appointment: never sent after a cancellation or reschedule.
* Secretaries see all delivery statuses and can resend a failed notification (new row, idempotent, one resend per failed
  row); doctors see their own appointments' notifications; admins and patients have no access.
* Account e-mails (Phase 1) unchanged and outside the outbox. No notifications to doctors. Rows kept 10 years, no deletion.
  Existing confirmed appointments > 24 h away got reminders through migration V19.

### Phase 5 implementation choices (not specified by the plan)
* Extra setting `app.notifications.polling` (default `true`): turns off only the periodic poll; the after-commit wake-up
  still runs. The test profile sets it to `false` so tests drive the dispatcher themselves. `enabled=false` stops both.
* Both the wake-up and the poll run on Spring Boot's scheduler thread (one thread), so dispatch passes never overlap
  inside one instance; `SKIP LOCKED` covers several instances and direct calls.
* A third attempt interrupted by a server stop (lease expired) becomes `FAILED` with `lastErrorType = INTERRUPTED` instead of
  being tried a fourth time.
* **Resend eligibility (revised before commit, at the user's request, 19 nov. 2026)**: every type is checked, not only
  reminders. Confirmation and rescheduling: appointment still `CONFIRME` with the start and doctor recorded in the
  notification; cancellation: still `ANNULE`; reminder: still `CONFIRME`, same start, more than 2 hours away.
* To check "same doctor", the notification records the doctor named in the e-mail (`appointment_doctor_id`, migration
  **V20**, back-filled from the appointment; V19 was already applied to the dev database, so it was not edited). The
  e-mail uses that recorded doctor and the recorded date, so its content is exactly what the resend check compares.
* Notifications are administrative records, not medical data: no `audit_log` rows are written for them.
* A reminder is sent at most one poll interval (30 s) after its due time.

## Bug fix after Phase 5: deadlock between concurrent writes of the same slot (approved 19 nov. 2026)
* **Defect (Phase 3)**: two requests writing overlapping appointments at the same moment (booking or reschedule into the
  same slot) could each wait for the other inside PostgreSQL's exclusion-constraint check. PostgreSQL then aborts one
  of them (SQLState `40P01`), which was answered 500 instead of the 409 required by the approved plan. Intermittent
  (seen once in about seven runs of the concurrent-reschedule test).
* **Fix (approved by the user, option 1)**:
  * **Serialised writes** (`scheduling.service.SlotWriteLocks`): just before its INSERT/UPDATE, a booking or reschedule
    takes PostgreSQL transaction-scoped advisory locks on the doctor(s) involved (booking: the doctor; reschedule: old
    and new doctor, i.e. old and new slot) and on the patient, always in one global order (doctors, then patient, by
    lock key), released at commit or rollback. Two writes that could conflict share a doctor or the patient, so they run
    one after the other and the second meets the committed first: 409 `SLOT_CONFLICT` (or `PATIENT_OVERLAP` for the same
    patient with another doctor). The exclusion constraints and triggers are unchanged and remain the final authority.
    Writes that cannot conflict (other doctors, other patients) do not wait for each other. Cancellations, status
    changes and unavailability saves are unchanged.
  * **Safety net** (`common.persistence.DeadlockRetry`, called by `AppointmentController` outside the transaction):
    if PostgreSQL still reports a deadlock (`40P01`, e.g. with a write made outside this service), booking and
    reschedule are run once more as a whole new transaction (the first attempt is fully rolled back: appointment,
    history, outbox rows). Only one retry; other errors are never retried; never retried inside an active transaction;
    each retry is logged at WARN.
* **Tests**: `SlotWriteLocksTest` (lock order), `DeadlockRetryTest` (retry rules), `SlotConcurrencyIT` (6 simultaneous
  requests, 4 rounds per scenario: bookings of one slot, reschedules into one slot, reschedules from other doctors mixed
  with bookings, one patient with several doctors, crossed reschedules; exactly one winner, every loser 409 with the
  expected code, never a 500, and PostgreSQL's deadlock counter unchanged), `SlotDeadlockIT` (a real deadlock with a
  write outside the service, for a booking and a reschedule: the retry ends with 409 `SLOT_CONFLICT`, nothing of the
  aborted attempt remains). Measured without the locks (retry only): 55 deadlocks and up to 5 of 6 requests per race
  answered 500; with the locks: no deadlock and no retry needed.
* **Change to an approved Phase 3 design point** (approved): bookings of the same doctor or patient now wait for each
  other for the duration of the write (milliseconds), where V13 only took a shared lock on the doctor row so that
  bookings never blocked each other.
* No API change: the documented outcomes of `POST /appointments` and `PATCH /appointments/{id}/reschedule` were already
  201/200 or 409; they now hold under this race too.
* **Unrelated test correction found during this work**: `JwtSecurityIT.tamperedSignatureGives401` (Phase 0/1) changed the
  last character of the token to tamper with it. That character of a 32-byte HS256 signature carries 2 padding bits
  that decoders ignore, so about once in 16 runs the "tampered" token was still valid and the test failed. The test now
  changes the first character of the signature. Test-only change; the security code was already correct.

## Phase 6 (approved plan: `project-reference/phase-6-approved-plan.md`, revision 8, approved 19 nov. 2026)
* **Currency**:
  * TND everywhere in the application, as integer millimes.
  * Stripe charges the same number in USD cents (`NOMINAL_1_TO_1`: 120.000 TND → 120.00 USD); there is no exchange rate.
  * Both amounts and currencies are stored with each online payment.
  * Nothing is ever rounded: balances that are not cent-exact, or are under 0.500 TND, are paid at the desk.
  * **Test-mode demonstration only.** Live keys and live events are refused. The production limitations of plan §20.2
    are to be reviewed separately: Tunisia is not a Stripe country, USD presentment, foreign-exchange rules,
    accounting, invoice mentions, and the residual case.
* **Invoices**:
  * One invoice per completed appointment, created by a secretary.
  * `DRAFT → ISSUED → PAID`, or `CANCELLED` while nothing is paid.
  * Gapless yearly numbers `F-<year>-<6 digits>`; a cancelled issued invoice keeps its number.
  * Issue-time snapshot of names and practice details; price snapshot on the lines.
  * No medical data, no taxes, no invented wording.
* **Desk payments**: four methods; partial and multiple payments; no overpayment; idempotent; no card data.
* **Corrections**: admin only, desk payments only, mandatory reason, append-only. A correction is not a refund.
* **Access** (the "view billing" interpretation of plan §4, confirmed by approval):
  * doctors and admins have no invoice access;
  * admins get metadata-only billing administration.
* **Online payment timing** (plan §9):
  * `expires_at = T0 + 40 min`, the same in every request of an attempt (one idempotency key per attempt);
  * creates are started only before `T0 + 5 min`;
  * attempts are closed only on Stripe's confirmation, when every send was rejected, or by a complete list lookup once
    Stripe's `Date` header shows `expires_at + 10 min`; the server clock is never used for that decision;
  * accepted residual risk: a possible double charge (online and at the desk) if a payment made just before expiry is
    invisible to Stripe's list and webhooks for 10 minutes. It is never credited twice and is always flagged
    (`LATE_PAYMENT`).
* **Uncredited Stripe payments** (mismatch, late payment, invalid event, missing webhook):
  * they raise an alert that blocks desk payments, cancellation and new online attempts until an admin resolves it
    with a note;
  * resolution never credits;
  * money questions are handled in the Stripe Dashboard (no refunds in the application).
* **Practice settings extension** (explicit scope change, plan §13): `practice_tax_id` and `invoice_footer`, admin-only,
  copied into each invoice at issue time.
* **Open confirmations** for the practice and its accountant (plan §13): mandatory invoice mentions, VAT, stamp duty,
  numbering, treatment of USD receipts and Stripe fees, retention period of accounting records.
* **Libraries** (added after approval):
  * `com.stripe:stripe-java` **34.2.0**, pinned Stripe API version **`2026-11-18.endive`**;
  * `org.apache.pdfbox:pdfbox` **3.0.8** (Apache License 2.0).
  * The SDK exposes the response `Date` header (`StripeResponse.date()`, also on list pages through `getLastResponse()`),
    so the prerequisite of plan §9.10 is met.

### Phase 6 implementation choices (not specified by the plan)
* **Webhook idempotency without UPDATE**:
  * `stripe_webhook_event` stays append-only (UPDATE revoked, as planned), so the event row is inserted once, at the end
    of the transaction, with its final outcome.
  * Concurrent deliveries of the same event are serialised by a transaction-scoped advisory lock on the event id, taken
    first (lock order position 1); the second delivery then sees the row and answers 200.
  * Same guarantees as "insert first, conflict waits" in plan §9.7.
* **"Every answer was a definite rejection"** (plan §9.4) is tracked by an extra column `all_answers_rejected` on
  `stripe_checkout_session`. It turns false at the first session, 409, 429 or 5xx answer, and a CHECK requires it for
  `FAILED`.
* **Completed event that is not `paid` or has no PaymentIntent**: not credited, alert `REJECTED_INVALID` (the plan lists
  only amount, currency and invoice mismatches), outcome `NOT_CREDITED_MISMATCH`. It blocks the invoice like any other
  uncredited payment.
* **Payment method**: card only, with `allowed_payment_method_types=[card]`. In API version `2026-11-18.endive` this
  replaces `payment_method_types`; same effect: no asynchronous methods.
* **A session found `complete` by the list** before its webhook: its id is stored and the attempt stays `CREATING`
  (non-final, 409). The sweep raises **one** `WEBHOOK_MISSING` alert per attempt (unique index) once
  `expires_at + 10 min` has passed on the server clock. This only raises an alert; it never closes anything.
* **`Retry-After` values**:

  | Situation | Seconds |
  |---|---|
  | 409 or 429 from Stripe | 5 |
  | Session complete, waiting for its webhook | 30 |
  | Incomplete list operation, or no usable `Date` header | 60 |
  | Otherwise | until `expires_at + 10 min`, by Stripe's clock |
* **Return URLs**: `APP_FRONTEND_BASE_URL/patient/invoices/{invoiceId}?checkout=success|cancel`. They are derived from
  existing configuration, so no new setting is needed.
* **Online payments**:
  * `paid_at` of an online payment is the creation time of the verified Stripe event;
  * the line on Stripe's page is "Facture F-YYYY-NNNNNN" (no medical wording).
* **Desk payments**: `paidAt` must not be after the server's current time, and its date (Africa/Tunis) must not be
  before the issue date.
* **Card-number guard**: any run of 13-19 digits (spaces or dashes allowed between them) passing the Luhn check, anywhere
  in the reference, is refused.
* **Invoices**:
  * draft lines must reference an **active** price list item (`itemId` required, as in the plan's request body);
  * a draft may be saved with no line, but issuing needs at least one;
  * the secretary list filters `from`/`to` on the service date.
* **PDFs**:
  * standard PDF fonts (Helvetica, WinAnsi), with no font file added; a character they cannot draw (e.g. Arabic script
    in a name) is printed as `?`;
  * each document id is derived from the invoice or payment, so the invoice PDF is byte-identical before and after
    payments (tested).
* **Billing not configured**: an interceptor answers 503 `BILLING_NOT_CONFIGURED` on billing paths after authentication.
* **CORS**: `Idempotency-Key` added to the allowed request headers, `Retry-After` to the exposed response headers.
* **Practice settings**: `PUT /settings` keeps its "replace every value" behaviour, so a client that does not send the
  two new fields clears them. This is documented for Member 2 in `api-phase6.md`.
* **Database names that are not in the plan**:
  * `invoice_line.position` keeps the line order;
  * `invoice_event.related_id` links the payment, attempt or alert concerned.
* **Tests**:
  * the Stripe calls are exercised against a test double that models Stripe's documented rules (`FakeStripe`, test code
    only, not a gateway in the product);
  * **no real Stripe call was made** (no test key was provided);
  * webhook signatures are generated with the test secret and verified by the real SDK.

## Bug fix after Phase 6: working hours shifted by the JVM's time zone (approved 19 nov. 2026)
* **Defect (Phase 3)**: `doctor_working_hours.start_time`/`end_time` (`TIME`, `LocalTime` in `WorkingHours`) were
  written through Hibernate's `TimeJdbcType`.
  * Because `hibernate.jdbc.time_zone=UTC` is set, it converts the `LocalTime` to a `java.sql.Time` in the **JVM's
    default zone** and binds it with a UTC calendar. Each value was stored shifted by the JVM's UTC offset (−1 h on a
    UTC+1 machine; no shift in the UTC Docker image).
  * Reads applied the opposite shift, so normal hours looked right through the API.
  * A day starting at 00:00 was stored as 23:00, broke the CHECK `start_time < end_time`, and was refused with a
    generic 409 `CONFLICT`.
  * The stored values also depended on which JVM wrote them, which would matter to a database shared between
    environments and to Phase 7 reporting.
  * Found during the Phase 6 Stripe Sandbox test.
* **Fix (approved: the smallest one)**:
  * `@JdbcTypeCode(SqlTypes.LOCAL_TIME)` on the two fields, so Hibernate binds and reads them as `java.time.LocalTime`
    (`setObject`/`getObject`, no time-zone conversion), and the times are stored exactly as entered.
  * `hibernate.jdbc.time_zone=UTC` is **unchanged**, so `TIMESTAMPTZ`/`Instant` handling is untouched.
  * `LocalDate` and `Instant` columns were checked and were never affected.
  * No API change.
* **Data: no migration (approved)**.
  * A migration cannot know which JVM wrote a row, so a fixed correction would corrupt databases written by a UTC JVM.
  * Any database whose working hours were saved by a non-UTC JVM before this fix must have them re-saved once
    (`PUT /doctors/{id}/working-hours`); after the fix they would read shifted by that offset.
  * The development database had a single such row (the synthetic doctor of the Stripe test), re-saved through the API.
  * Appointments, unavailability and every other table are `TIMESTAMPTZ`/`DATE` and needed nothing.
* **Tests**: `WorkingHoursTimeIT` (6). It checks:
  * midnight starts are accepted and stored as entered;
  * ordinary hours are stored without shift;
  * stored and returned values and the computed slots are identical under four JVM default zones (Asia/Tokyo,
    America/Sao_Paulo, UTC, Africa/Tunis);
  * the first slot is at 00:00 local and can be booked;
  * an interval ending at 23:59 keeps every slot inside the day;
  * invalid or overlapping intervals are still refused.

  Before the fix, 5 of these 6 failed.

## Phase 7 (approved plan: `project-reference/phase-7-approved-plan.md`, final version, approved 22 nov. 2026)
* **Dashboards in Metabase only** (D1, D8): ADMIN (practice), DOCTOR (own), SECRETARY (own). No React analytics page;
  patients have no Metabase access.
* **Restriction in PostgreSQL** (D10–D11): one login role per doctor and secretary (`mb_doc_`/`mb_sec_` + 8 hex of the
  account id), one Metabase connection per person, scoped views filtered on `current_user` through
  `reporting_private.metabase_scope`. Provisioning and revocation by superuser scripts. `metabase_ro` reads the ADMIN
  views; `cabinet_app` reads them for the CSV export.
* **Metabase open-source v0.65.3, pinned** (D6, D16, D17): site-wide "Don't cache results"; public sharing, embedding,
  model persistence and AI features off; "Create queries: No" for doctors and secretaries (D14); configuration check
  C1–C10 with a dedicated Administrators API key (`METABASE_CHECK_API_KEY`); integration test in `-Pmetabase-it`.
* **Other approved decisions**: doctors by name in ADMIN views (D2); k = 5 on age bands (D3); medical activity as counts
  (D4); export of aggregates only (D5); demo data by SQL script (D7); no per-city statistics (D9); practice-wide
  notification counts for secretaries (D12); secretary billing as counts only (D13); the two test-support changes
  (D15).

### Phase 7 implementation choices and deviations
* **Deviation: cache invalidation is not available in the open-source edition.** `POST /api/cache/invalidate` answers
  HTTP 402 ("paid feature") on v0.65.3 (verified; the test asserts it). Step 3 of the revocation procedure (plan §9.6)
  is therefore replaced by the enforced default policy "Don't cache results" (check C9), and the integration test
  verifies that a revoked person's dashboard returns no data at once.
* **Metabase defaults found during implementation** (v0.65.3, verified on the real image):
  * `enable-public-sharing` is **true** by default and the AI features / Metabot are on by default: the dev service
    turns them off by environment variables, the set-up procedure through the settings, and C9 checks them.
  * A newly added connection gives **All Users "query builder and native"**, and a new collection gives All Users
    **Curate**: the set-up procedure sets both to "No"/none every time, and C4/C5 check them.
  * "Create queries: No" is stored by Metabase as an absent `create-queries` key; the check treats absent as "No".
  * Cards use the stage-based query format (`dataset_query.stages[].native`); the check reads both formats.
* **Scoped views are `security_barrier` views** (not stated in the plan): a condition written by the caller (for
  example a function in a `WHERE`) can never be evaluated before the scope filter.
* **Membership `WITH INHERIT TRUE, SET FALSE, ADMIN FALSE`**: a personal role receives its group's privileges but cannot
  `SET ROLE` to the group (tested).
* **Base aggregates in `reporting_private`** (views without grants), shared by the ADMIN and the scoped views, so both
  compute the same figures.
* **Complementary suppression on `patient_age_bands`** (stronger than plan §6): when exactly one band is below k = 5,
  the smallest other band is suppressed too, so the hidden count cannot be derived from the total number of files
  (`patients_monthly`). Empty bands count as below k.
* **Definitions** (plan §5 names the columns only): `no_show_rate` = no_show / (completed + no_show);
  `cancellation_rate` = cancelled / booked (all statuses); lead time = start − booking time, never negative; working
  minutes = weekly working hours (current template, no history: documented limit) minus unavailability (overlaps merged);
  invoicing by month of issue, drafts excluded; receivables = `ISSUED` invoices only, buckets 0-30, 31-60, 61-90, 91+
  days since issue.
* **Remove script robustness**: it refuses names not matching `^mb_(doc|sec)_[0-9a-f]{8}$` and roles with special
  attributes; checks ownership (`pg_shdepend` `deptype = 'o'`) **before** `DROP OWNED BY` (which would otherwise drop the
  objects) and stops there; an e-mail with no account or a role name matching no account is "unknown" (exit 1); an
  already revoked person is "nothing to remove" (exit 0).
* **Export**: `reporting_export_log.period_from/to` are nullable for the three snapshot datasets (`doctors`,
  `patient_age_bands`, `receivables_aging`), which take no period; a period given for them is a 400. Weeks and months
  are included when they start in the period or contain its first day. Own CSV writer (`ReportingCsv`): numbers are
  never formula-prefixed, so a negative number stays a number.
* **Configuration check** ties each personal group to its person through the data (member e-mail ↔ mapping of the
  connection its collection uses), not through group names. It also refuses query-builder cards in personal
  collections (C10 needs SQL to review), content in a non-admin's own "personal collection", members of the "Data
  Analysts" group, and any API key other than `configuration-check`. C10 applies the id-column and session-function
  rule to personal cards only: ADMIN cards must read only `reporting.` and carry no identifier literal, and the approved
  ADMIN SQL joins on `doctor_id` (fixed on 23 nov. 2026 after the first real set-up flagged it; `MetabaseIT` now uses
  that approved SQL). It runs from the application jar
  (`PropertiesLauncher`), with no Spring context.
* **Dev compose**: the reporting scripts are mounted at `/reporting` (read-only), which recreates the `postgres`
  container once (the data volume is kept); Metabase is behind the `metabase` profile, on `127.0.0.1:3000`.
* **Demo data**: staff accounts without password (cannot log in), e-mails `@demo.cabinet.invalid`, no clinical text,
  no prescriptions (a fake ciphertext would be undecryptable). `remove-demo.sql` disables triggers for its own
  transaction (append-only tables), development only.
* **Unchanged**: no Phase 0–6 code, endpoint, permission, table or migration changed. Additive test support only:
  `FoundationIT` migration list (V25, V26) and `PostgresContainerSupport` (init script, scripts, superuser connection,
  script execution); `ReportingTestSupport` is new.
* **Tests**: `ReportingIsolationIT` (8), `ReportingRevocationIT` (7), `ReportingViewsIT` (7), `ReportingExportIT` (5),
  `ReportingCsvTest` (3); `MetabaseIT` (6, `-Pmetabase-it`).

## Rule change: patient cancellation (decided 23 nov. 2026)
* **Rule**: a patient may cancel their own appointment, whoever booked it, until **24 hours before its start**. More than
  24 hours and exactly 24 hours: allowed; less: refused. This supersedes the Phase 3 rule "patients cannot cancel".
  Rescheduling by patients stays forbidden; doctor and secretary permissions are unchanged.
* **Contract**: the existing `PATCH /api/v1/appointments/{id}/status` now also accepts PATIENT, with `ANNULE` only (other
  targets 403 `ACCESS_DENIED`); another patient's appointment 404 (same scope rule as every patient read); a cancelled,
  done or absent appointment 409 `INVALID_STATUS_TRANSITION`; less than 24 hours before the start, or after it, 409
  **`CANCELLATION_TOO_LATE`** (new code) with `cancellableUntil`.
* **Time**: compared on instants (`now ≤ start − 24 h`, 86 400 seconds); no local calendar day is involved, so the
  practice time zone (Africa/Tunis, no daylight saving time) and the caller's zone do not affect the result.
* **Unchanged mechanics**: the row is locked (`SELECT … FOR UPDATE`) before the rule is checked, so a simultaneous staff
  change is seen first; the cancellation writes the usual `STATUS_CHANGED` history row (`changed_by` = the patient's
  account), queues the cancellation e-mail and cancels the pending reminder, and frees the slot. No migration: no
  database rule depended on the role that cancels.
* **Implementation**: `PatientCancellationPolicy` (the 24-hour limit), `AppointmentService.changeStatus` (patient checks
  on the locked row), controller role `PATIENT` added. The reminder e-mail ("appelez le cabinet pour annuler ou
  déplacer") stays true: it is sent 24 hours before, when online cancellation has just closed.
* **Tests**: `PatientCancellationPolicyTest` (3), `PatientCancellationIT` (11: own appointment booked by staff or by the
  patient, exact 24-hour boundary, 1 ms later, inside 24 h and after the start, time-zone independence, another
  patient, other targets and rescheduling, terminal statuses, staff inside 24 h, simultaneous patient/secretary
  cancellation). `AppointmentLifecycleIT`: the assertion "the patient's own cancellation is refused" became "another
  patient's cancellation is refused (404)". Test support: `MutableClock.freezeAt` for exact boundaries.

## Integration decisions B-01, B-02, B-03 (decided 23 nov. 2026)
* **B-01 Lists**: the API keeps its two list formats. `api-conventions.md` "Lists: paged vs plain arrays" lists every
  list endpoint with its shape (Page, Audit page without `totalPages`, or plain array) and its `size` default/maximum,
  verified against the controllers and `/v3/api-docs`. No API change.
* **B-02 Two phone numbers**: the account phone (`User.phone`) and the patient-file phone stay separate and independent.
  The account phone belongs to the account and is the only number verified by Firebase OTP; the patient-file phone is
  managed by the secretary and used by the practice to contact the patient (the patient can also update it in their
  own contact details, `PUT /patients/me`, as since Phase 2; **confirmed on 23 nov. 2026: this patient edit is kept**,
  no backend change). Changing one never changes the other. Existing behaviour
  kept and documented: a file created automatically at a patient's e-mail verification starts with the account phone
  given at registration (one-time copy, no later synchronisation). No code change.
* **B-03 Practice phone for patients**: no backend endpoint. The frontend reads the public build-time variable
  `VITE_PRACTICE_PHONE` (set by whoever builds the frontend; no value is stored in the repository) and shows it
  whenever a patient must contact the practice: to move an appointment, and to cancel one after the 24-hour limit.

## Online payment messages after Stripe Checkout (decided 25 nov. 2026)
* **Rule**: "paiement en cours de vérification" and automatic reloading apply only after `?checkout=success`, while the
  invoice is unchanged and for a limited time (about a minute, then a manual refresh). After a cancellation on Stripe
  (`?checkout=cancel`) or a closed tab, nothing is reloaded automatically and the patient may resume the payment at once
  ("Reprendre le paiement en ligne") while `onlinePaymentAvailable` is `true`.
* **Why**: `paymentInProgress` is `true` while any attempt is not final, including an abandoned one that stays open at
  Stripe (attempts expire 40 minutes after their creation). Showing "en cours de vérification" for it hid the button.
* **Supersedes**, for the message only, Phase 6 approved plan §9.1 step 4 (message whenever an attempt is not final); the
  plan is kept unchanged as history. A 409 `ONLINE_PAYMENT_IN_PROGRESS` still shows the message with `Retry-After`.
* **Unchanged**: endpoints, fields, reuse and closing of attempts (§9.4–§9.6), and only the webhook credits a payment.
  A payment already made whose webhook is late is not charged twice: the same session is returned, or 409.
* **Documentation**: `api-phase6.md` (patient flow, step 4) and the OpenAPI description of `paymentInProgress`.

## OpenAPI names of the doctor references (25 nov. 2026)
* Three records are called `DoctorRef`; the OpenAPI document kept one schema for all. The invoice and assignment ones are
  now published as `InvoiceDoctorRef` and `AssignmentDoctorRef`; `DoctorRef` stays the appointment and medical one.
  Annotations only: the JSON answers are unchanged. Test: `OpenApiSchemaNamesTest`.

## OBS-30: practice stamp (30 nov. 2026)
* **Approved** (`project-reference/obs-30-approved-plan.md`, D1–D10 as proposed):
  * D1: each document keeps the version current when it became final (issue, or payment recording); replacing never
    changes an issued document.
  * D2: documents created before V27 have none.
  * D3: named « Cachet du cabinet (image) », with no electronic-signature or legal claim.
  * D4: only invoices and receipts (prescriptions are out of scope).
  * D5: stored in the database (bytea, at most 512 KB, not encrypted: not medical data).
  * D6: cancelled invoices keep their stamp and the watermark.
  * D7: PNG/JPEG, 50–2,000 px, at most 4 MP, re-encoded as PNG.
  * D8: last page, bottom right, at most 45 × 30 mm, proportions kept, no caption.
  * D9: ADMIN only.
  * D10: one active stamp; old versions are retired, never deleted.
* **Implementation choices:**
  * an advisory lock serialises stamp changes;
  * the 512 KB limit is checked by the service, while the global multipart limit stays 11 MB;
  * the stamp comes after all the content (total, footer, cancellation note), so it is always on the last page.

## OBS-05, OBS-08, OBS-09, OBS-14, OBS-18, OBS-19 (30 nov. 2026)
* **Approved** (C1-C5, consolidated assessment):
  * OBS-05: specialty **suggestions**, not an enforced list: common specialties plus those in use, without duplicates; free text (≤ 100) still accepted. Doctors edit their own specialty in « Mon compte » with the existing `PUT /doctors/me`.
  * OBS-08: role changes are audited (`UPDATE` / `USER_ROLE`: actor, target user, time) with the existing audit log; no migration, no role history table, no reason; restrictions and the OBS-29 confirmation unchanged.
  * OBS-09/18: `POST /auth/reset-password/check` (public, non-consuming, one generic `INVALID_TOKEN`, no account data); the set-up/reset page checks the link on opening and never shows the form for an unusable link.
  * OBS-14: live password-rules checklist and a success panel on the normal and forced screens; no extra confirmation step; OBS-15 session behaviour unchanged (new token for this session, other sessions ended).
  * OBS-19: confirmation with a side-by-side comparison before linking; the linking workflow keeps the full birth date and the masked e-mail; assignments use a smaller patient view without e-mail (`GET /assignments/patients`, assignment responses).
* **API changes:** two additions (`POST /auth/reset-password/check`, `GET /assignments/patients`) and one narrowed response (the `patient` of assignment responses no longer carries `maskedEmail` and `linked`). No migration.

## OBS-25: in-app statistics for every role (approved 1 Dec. 2026)

This is a later approved change of the Phase 7 scope. Phase 7 decision D1 ("dashboards in Metabase only, no React
analytics page") described the original scope and stays recorded above. For the statistics pages, OBS-25 supersedes it.
API: `api-obs-25.md`.

* **Architecture (option B):**
  * Native endpoints, one per role, and React pages inside the application layout. There is no Metabase embedding.
  * Metabase is unchanged, including embedding and public sharing off and checks C1–C10. It is now an optional
    back-office tool of the administrator only: « Ouvrir Metabase » on the admin statistics page, and no Metabase item
    in any role's menu.
* **Identity and scope:**
  * Taken only from the token (`CurrentUser`). No request carries a user, doctor, patient, role or dashboard
    identifier, and any parameter other than `months` (1–24) is refused.
  * `@PreAuthorize` and a service-level role check apply on every endpoint.
* **Doctor and admin figures:**
  * **ADMIN** reads the `reporting` views as `cabinet_app`, with the same figures as the CSV export. k = 5 is applied by
    `patient_age_bands` and passed through unchanged.
  * **DOCTOR** reads the same views filtered on their own `doctor_id`, with the columns of the `reporting_doctor` views
    (no amounts).
* **Secretary figures:**
  * **SECRETARY** sees practice-wide monthly totals only: scheduling, patient files and e-mail delivery.
  * Decision 1: no personal-action figures for now.
  * Decision 2: no billing counts or amounts (D13 kept). The page also has no medical activity, no age bands and no
    doctor breakdown.
* **Patient figures (decision 3):**
  * **PATIENT** sees counts and totals of their own records: upcoming appointment and count, appointments by status per
    year, completed visits, invoice totals (issued, paid, outstanding) and available document count.
  * These are the records already listed on their pages. There is no clinical content.
* **Implementation choices:**
  * **Lead time:** the secretary's practice-wide lead time is computed on `appointment` with the formula of the Phase 7
    view, because per-doctor medians cannot be combined.
  * **No writes:** statistics reads are not audited (aggregates, like other list pages) and write nothing.
  * **No migrations or new permissions:** no migration, no new grant, no Docker or Metabase change.
  * **Frontend:** Recharts 3.10.1 (with `react-is` 19.3.1, matching React 19), loaded only with the statistics pages.
    Every chart has its data table.

## Printable prescriptions (approved 2 Dec. 2026)

Doctors and patients can preview, print and download a prescription as a PDF (`api-phase4.md`).

* **Stamp frozen at issue:** the stamp active when the prescription is issued is recorded in `prescription.stamp_id`
  (migration V28) and printed for good, like the stamp of an issued invoice (OBS-30 D1). A trigger refuses any change of
  `stamp_id`. Prescriptions issued before V28 keep `NULL` and print without a stamp (as OBS-30 D2).
* **Cancelled prescriptions:** the doctor can still download one, watermarked « ANNULÉE »; the patient cannot (404, no
  button), so a cancelled prescription cannot reach a pharmacy.
* **Patient identification:** name and age on the issue date only.
* **Audit:** each download is one `EXPORT` / `PRESCRIPTION` row with the patient, visible in the patient's access log.
* **Practice header:** the current practice settings (unlike invoices, prescriptions have no issue-time snapshot of them).
* **Code:** the A4 page writer of the invoice PDFs moved to `common.pdf.PdfPage` and is shared; invoice and receipt PDFs
  are unchanged.
