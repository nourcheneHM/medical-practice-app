# Backend security design

Audience: Member 3 (security testing), Member 4 (deployment), future maintainers. State: end of Phase 1.
This document states what each mechanism protects against **and what it does not**. It does not claim GDPR compliance.

## 1. Authentication and sessions

* Stateless Bearer JWT (HS256, 60 min, no refresh token, no cookies). Passwords: Argon2id (m=19 MiB, t=2, p=1), 10–128 characters with a letter and a digit.
* On **every** authenticated request the account is reloaded from the database by primary key (no cache), in this order:
  1. signature, expiry and issuer (Spring Security);
  2. the token has a valid user id and a `tv` (token version) claim. Tokens issued before Phase 1 have none and are rejected;
  3. the account exists and is enabled;
  4. the token's `tv` equals `users.token_version`;
  5. the principal gets the role and the `must_change_password` flag **from the database** (the `role` claim is ignored);
  6. forced password change check (§3);
  7. URL rules, `@PreAuthorize`, service-level checks.

  Failures at steps 1–4 all return the same 401 `UNAUTHENTICATED`; the response never says which check failed.

| Event | `token_version` | Effect |
|---|---|---|
| Password reset (e-mailed link) | +1 | All sessions end. Also clears the lockout and the forced-change flag, marks the e-mail verified, consumes every other outstanding link |
| Password change (logged in) | +1 | All other sessions end; the response carries a new token for the current session |
| Account disabled | +1 | All sessions end at once. Re-enabling does **not** revive old tokens |
| Role change | — | Immediate, because the role is read from the database on each request |
| Login lockout | — | Option B: existing sessions are unaffected |
| Logout | — | Client-side only: a copied token stays valid until it expires (≤ 60 min) or one of the events above happens |

The version bump is in the same transaction as the password/status change, so no old token works after commit (a request already past step 4 at that instant can finish).
**Limits:** sessions cannot be ended per device (all devices share one version); logout does not end a session on the server.

## 2. Login and account enumeration

* Unknown e-mail, wrong password, locked account and pending account (no password yet) all give the same **401 `INVALID_CREDENTIALS`** (same body, no `Retry-After`), and each non-matching case runs a dummy Argon2 check so timing does not reveal which one it was.
* 5 consecutive failures (configurable) lock **new logins** for 15 minutes; a locked account rejects even the correct password. The counter is updated with one atomic SQL `UPDATE`, so concurrent attempts are all counted. A success resets it.
* Only after a correct password on an unlocked account: 403 `EMAIL_NOT_VERIFIED` or 403 `ACCOUNT_DISABLED`.
* Registration, resend-verification and forgot-password always answer 202. Registration hashes the password even for an existing e-mail, so timing is similar.
* E-mailed links: 256-bit random tokens, **only the SHA-256 hash is stored**, single use (conditional `UPDATE ... WHERE used_at IS NULL`, so simultaneous redemptions succeed once), verification 24 h, reset 60 min, staff setup 24 h, at most one e-mail per account and type per 60 s.
* **Accepted risk:** a holder of a stolen valid token can try passwords through `PUT /users/me/password`. Argon2's cost and the 60-minute lifetime limit this; these attempts do not count toward the login lockout.

## 3. Bootstrap administrator and forced password change

* Created at startup only if `APP_BOOTSTRAP_ADMIN_EMAIL` and `APP_BOOTSTRAP_ADMIN_PASSWORD` are both set, the password satisfies the policy (otherwise **startup fails**), and **no ADMIN exists at all** (a disabled one counts). A transaction-scoped PostgreSQL advisory lock prevents two instances from creating two admins.
* It never modifies an existing account: if the e-mail already belongs to anyone, it logs a warning and creates nothing (no promotion, no password reset). Only "Bootstrap administrator created" is logged; the password is stored only as an Argon2 hash.
* The account: names "Administrateur Initial" (editable), e-mail verified, `must_change_password = true`.
* **Server-side enforcement:** while the flag is set, every authenticated request returns 403 `PASSWORD_CHANGE_REQUIRED` except `GET /api/v1/users/me` and `PUT /api/v1/users/me/password` (a filter right after Bearer authentication). The change clears the flag, bumps the version and returns a fresh token.
* **Remove both variables after the first start.** If every admin is ever lost, recovery is manual SQL on the owner connection (e.g. `UPDATE users SET role = 'ADMIN' WHERE email = '...'`).

## 4. Staff password setup

Admins create staff accounts (`POST /users`) with **no password** (`password_hash` NULL) and `email_verified = false`. A `PASSWORD_RESET` link valid 24 h is e-mailed ("Définissez votre mot de passe"). Redeeming it (`POST /auth/reset-password`) sets the password and `email_verified = true` in one transaction. The database CHECK `password_hash IS NOT NULL OR (role <> 'PATIENT' AND email_verified = FALSE)` guarantees that patients always have a password and that a verified account can never be left without one. A pending account cannot log in by any route. An expired link is replaced through "forgot password".

## 5. Phone numbers

* Stored in E.164 (`^\+[1-9][0-9]{0,14}$`, database CHECK); the API additionally asks libphonenumber whether the number is *possible*.
* `POST /auth/phone/verify` takes a Firebase ID token, verified by the Firebase Admin SDK (signature, expiry, project). The number comes from the token's `phone_number` claim; the sign-in provider must be `phone` and the sign-in must be less than 5 minutes old. The client never sends a "verified" flag.
* A **verified** number belongs to at most one account (partial unique index; races give 409 `PHONE_ALREADY_VERIFIED`). Any change or clearing of a number resets its verification (single entity method; no setter).
* Firebase not configured: the app starts with a warning and the endpoint answers 503. A configured but unreadable credentials file stops startup.

## 5b. Patient data access (Phase 2)

* Patient profiles hold **administrative data only**; medical content (antecedents, allergies, consultations) arrives in Phase 4.
* Each role receives its own response type, so fields cannot leak: secretary = full administrative profile; patient = own profile;
  doctor = identity only (id, file number, names, birth date) of patients they may access; admin = minimal view with a masked e-mail,
  only in the linking and assignment screens. Tests assert the exact field set of every view.
* Doctor access goes through one service (`PatientAccessService`): an active assignment on an active profile (Phase 3 adds
  appointments). Anything else is **404**, so a doctor cannot probe which patients exist.
* Assignments and admin account links are written to `audit_log`; their rows, the profiles and the link requests cannot be deleted by
  `cabinet_app`. Linking an online account to a file is automatic only on a reliable match (`api-phase2.md`), otherwise an admin decides.

## 5c. Appointments (Phase 3)

* **Double booking (AC-05)** is refused by PostgreSQL itself: exclusion constraints forbid two occupying appointments of the
  same doctor, or of the same patient, from overlapping, whatever the timing of the requests.
* **Availability guard**: triggers on `appointment` and `doctor_unavailability` lock the doctor's row (SHARE for bookings,
  UPDATE for unavailability) and re-check under the lock, so a booking can never land in an unavailability saved
  concurrently, and an unavailability can never be saved over an appointment booked concurrently. These protections hold
  against `cabinet_app` and application bugs; like every trigger, the owner or a superuser can disable them (section 7).
* **Competing writes** (bug fix after Phase 5): bookings and reschedules take transaction-scoped advisory locks on the
  doctor(s) and the patient (one global order, so they cannot deadlock each other) just before writing. Simultaneous
  requests for the same slot therefore run one after the other: one wins, the others get 409, never a 500. If
  PostgreSQL still aborts one as a deadlock victim (e.g. against a write made outside the service), it is retried once
  as a new transaction. The locks only order writers; the constraints above remain the final authority.
* **Patient cancellation** (rule of 23 nov. 2026): a patient may cancel only their own appointment (others: 404), only
  with `ANNULE` (other statuses: 403), and only until 24 hours before the start (409 `CANCELLATION_TOO_LATE`). The check
  runs in the backend on the locked appointment row; a frontend that hides the button is only a convenience.
* Appointments cannot be deleted and their history (`appointment_change`) cannot be modified by `cabinet_app`.
* Appointment data is administrative (no reason for visit, no health information) and is not written to `audit_log`;
  its own history records who changed what. Admins have no access to appointments.
* Confirmation e-mails contain the date, time and doctor only; delivery failures are logged with the appointment id and the
  error type, never the address or the patient's name.

## 5d. Medical records (Phase 4)

* **Who**: doctors authorized for the patient (Phase 2/3 rule) and the patient for their own record. Secretaries and admins
  get 403 on every medical endpoint (role check on the controller, re-checked in the service); unauthorized doctors get 404.
* **Drafts** are visible to their author only; finalization locks a consultation (service check **and** a database trigger
  raising `consultation_finalized_locked` for `cabinet_app`); later corrections are append-only addenda.
* **Patients never receive** clinical notes, `NOTES`/`GENERAL` addenda, drafts, prescriptions of drafts or withdrawn
  documents: the patient views are separate DTOs without those fields.
* **Nothing is deleted**: DELETE and TRUNCATE are revoked from `cabinet_app` on all medical tables; UPDATE is also revoked on
  revisions and addenda. Every save of a history entry or draft writes an encrypted revision.
* **Documents** (untrusted, also from patients): type detected from the content only (PDF/JPEG/PNG magic bytes; declared
  MIME type and name ignored), ≤ 10 MB (multipart limit and service check), SHA-256 of the plaintext stored, file encrypted
  (v2) under a random server-side name outside the web root (`app.documents.storage-dir`); the original name is encrypted
  and only used, sanitised, in `Content-Disposition`. Downloads verify GCM and SHA-256. A tampered, substituted or missing
  file returns 500 `DOCUMENT_INTEGRITY_FAILED` with no content; the attempt is logged (ERROR, ids only) and recorded as an
  `INTEGRITY_FAILURE` audit row in its own transaction (see section 7). Successful downloads are sent as `attachment` with `X-Content-Type-Options: nosniff` and `Cache-Control: no-store`. **No antivirus
  scanning** (out of scope): recommended at deployment (e.g. ClamAV in front of the upload endpoints) – see section 8.
* **Logs** never contain medical text: request records override `toString`; refusals are logged at WARN with ids only.

## 5e. Notifications (Phase 5)

* **Outbox in the same transaction** as the appointment change: no e-mail for a change that rolled back, no lost e-mail
  for a committed one. Sending always happens later, outside that transaction, on the scheduler thread.
* **No e-mail address is stored** in `notification` (not even masked) and none is logged or returned by the API: the
  patient profile's current address (else the linked account's) is read at each attempt and used only for that send. The
  e-mail body is not stored either. The records prove what was handed to the SMTP server and when, not to which address;
  that would be in the SMTP server's own logs.
* **Content**: plain text, date/time, doctor, practice details; no medical information, no links, no tokens. Account
  e-mails (verification, password reset, staff setup) are unchanged from Phase 1 and stay out of the outbox, so their
  one-time tokens are never stored in clear.
* **Stale reminders cannot be sent**: the reminder is checked (still `CONFIRME`, same start, more than 2 h away) and sent
  while the appointment row is locked `FOR SHARE`; a cancellation or reschedule waits for that send (bounded by the 5 s
  SMTP timeouts) and cancels pending reminders in its own transaction. Lock order is always appointment, then
  notification.
* **Integrity of the delivery history**: `cabinet_app` cannot DELETE or TRUNCATE `notification`; results are written with
  conditional updates (`status = 'SENDING'`); a manual resend is a new row (unique `resend_of`, row lock), the failed
  row is never rewritten. `metabase_ro` has no access. Notifications are administrative, not medical: they are not written
  to `audit_log`.
* **Duplicates**: a crash between the SMTP hand-off and the result update leads to a retry after the 5-minute lease, so the
  patient may get the same e-mail twice (accepted). Never more than three automatic attempts.

## 5f. Billing and payments (Phase 6)

* **Permissions** (`project-reference/phase-6-approved-plan.md` §4). Enforced by `@PreAuthorize` on the controllers and
  again in the services.
  * Invoice access (invoice, lines, PDFs, receipts, payment history): secretaries, and each patient for their own issued
    invoices; another patient's invoice is 404.
  * Admins: no invoice access. They get billing administration on metadata only (invoice number, patient file number,
    amounts, Stripe ids): price list, payments ledger, alerts, corrections, alert resolution, CSV export.
  * Doctors: nothing. No billing data, PDF, CSV, log or response contains medical data.
* **Immutability.**
  * Triggers on `invoice`: issued content, number, issue date and the issue-time snapshot never change. Status moves only
    along `DRAFT→ISSUED|CANCELLED`, `ISSUED→PAID|CANCELLED` and `PAID→ISSUED` (admin correction). Cancellation data is set
    once.
  * Append-only (UPDATE/DELETE/TRUNCATE revoked for `cabinet_app`, plus blocking triggers): `invoice_event`, `payment`,
    `payment_correction`, `stripe_webhook_event`, `billing_export_log`.
  * DELETE is revoked on every billing table **except `invoice_line`**: this is the single DELETE privilege. A trigger
    allows INSERT, UPDATE and DELETE of a line only while its invoice is a `DRAFT` (checked on the locked invoice row).
  * `billing_alert`: only the resolution, once. `stripe_checkout_session`: identity, timing and session id are fixed;
    counters never go back; a final attempt can only become `COMPLETED`.
  * Same limits as `audit_log`: the owner and superusers can bypass triggers (section 7).
* **Money.** Integers only: TND millimes and USD cents, `BigDecimal` text with exact scale, no rounding, no floating
  point. Overpayment is checked under the invoice lock and by a CHECK (`paid_total <= total`). Desk payments are
  idempotent (`Idempotency-Key`, unique per invoice).
* **Stripe, test mode only.** `STRIPE_SECRET_KEY` must be `sk_test_…`/`rk_test_…`, otherwise startup fails; a
  `livemode: true` webhook event is never credited (alert `REJECTED_LIVE_MODE`). The SDK runs with network retries
  disabled and a 30-second timeout. No card data ever reaches the backend: the patient pays on Stripe's page.
* **Webhook** (`POST /api/v1/payments/stripe/webhook`). Public, no JWT. Authenticated by the Stripe signature over the raw
  body (official SDK, 5-minute tolerance, body ≤ 64 KB); a bad or missing signature gets 400 and stores nothing.
  * One transaction per event. A transaction-scoped advisory lock on the event id serialises concurrent deliveries; the
    event row is written once, with its final outcome.
  * A payment is credited only if invoice id, currency (`usd`), amount (nominal 1:1), payment status and the session
    all match, and the invoice still has exactly that balance.
  * Anything else is not credited and raises an alert. An event for an unknown session gets 500 so Stripe delivers it
    again; after one hour it is recorded and flagged.
* **Checkout attempts and the 50-minute limit** (plan §9.2-§9.9). This is how the backend avoids accepting a desk payment,
  cancellation or new online attempt while an earlier attempt could still be paid.
  * Each attempt has one idempotency key and one absolute `expires_at = T0 + 40 min`, sent identically in every create
    request. Creates are started only before `T0 + 5 min`.
  * Stripe itself guarantees two facts:
    * **F1**: a session whose `expires_at` is less than 30 minutes away is refused and nothing is created.
    * **F2**: nobody can pay a session after its `expires_at`.
  * An HTTP timeout is **never** treated as evidence. Sends are counted before they leave and answers when they come
    back, and `FAILED` requires every send answered with a definite rejection.
  * After the send window, an attempt with no known session is closed only by a **complete** list lookup: every page
    retrieved successfully, and Stripe's own time (the `Date` header of the last page) past `expires_at + 10 min`. Without
    a usable `Date` header nothing is closed. The server clock is never used for this decision.
  * **G1–G4**: no session with an invalid expiry; at most one session per attempt; no desk payment, cancellation or new
    attempt while an earlier request could still produce a payable session; late payments are flagged, never credited
    twice.
  * **Residual case (accepted for the test-mode demonstration)**: a session paid just before `expires_at` that is neither
    visible in Stripe's list nor delivered by webhook within 10 minutes. The invoice may then also be paid at the desk;
    the late webhook raises `LATE_PAYMENT` and nothing is credited twice.
* **Uncredited payments block the invoice.** Mismatch, late payment, invalid event or missing webhook set
  `invoice.alert_flag`. Desk payments, cancellation and online payment then answer 409 `PAYMENT_ALERT_UNRESOLVED` until
  an admin resolves every alert with a note. Resolution never credits the disputed payment and never calls Stripe.
  Money questions are handled in the Stripe Dashboard (no refunds in the application).
* **Lock order** (every billing transaction):
  1. the webhook event lock;
  2. the invoice row;
  3. its checkout attempt(s);
  4. new rows;
  5. the yearly number counter.

  No transaction is open during a Stripe call. Billing never locks appointment, doctor or patient rows. This is tested
  by racing desk payment, webhook, checkout, cancellation and sweep, with PostgreSQL's deadlock counter unchanged.
* **CSV.** Patient file numbers only (no names, contact details or medical data). Cells starting with `=`, `+`, `-`,
  `@`, tab or carriage return are prefixed with `'`. Correction reasons (free text) are not exported. Every export is
  logged and audited.
* **Audit and logs.** `audit_log` rows with `patient_id` NULL, written in the operation's transaction: `ISSUE`, `CANCEL`,
  `RECORD_PAYMENT`, `CORRECT_PAYMENT`, `RESOLVE_ALERT`, `EXPORT`, and `WEBHOOK` (system actor). Logs contain ids,
  statuses and error types only: never keys, signing secrets, webhook bodies, payment references, names or card-like
  data (tested).
* **Metabase.** `metabase_ro` has no privilege on billing tables (tested).

## 5g. Reporting and Metabase (Phase 7)

Details: `reporting.md`; design: `project-reference/phase-7-approved-plan.md`.

* **Roles.**
  * `metabase_ro`: SELECT on the `reporting` views only (aggregates, no patient identifier). Still nothing on `public`.
  * `cabinet_app`: SELECT on the `reporting` views (CSV export); nothing on the scoped schemas or the scope table.
  * Group roles `reporting_doctor` / `reporting_secretary` (NOLOGIN) and one personal login role per doctor or
    secretary (`mb_doc_…` / `mb_sec_…`), created by superuser scripts: no special attribute, connection limit 5,
    member of its group only, without `SET` (no `SET ROLE` to the group or to another person's role).
  * `PUBLIC` has nothing on the four reporting schemas. No default privileges were added.
* **Scoping.** Scoped views keep the rows of the account mapped to `current_user` in `reporting_private.metabase_scope`,
  only while that account is enabled and still has the mapped role. They are `security_barrier` views and run with the
  owner's rights, so no reporting role has any privilege on a base table. A doctor's role cannot read another doctor's
  rows, the ADMIN views, the secretary views, the mapping or any table, cannot write, create objects or temporary
  tables (tested, `ReportingIsolationIT`).
* **No identifiers.** Aggregates only; no name, file number, e-mail, phone, address, birth date, patient or account id,
  free text or medical content. Doctors are named in ADMIN views (staff, decision D2). Age bands use k = 5 with
  complementary suppression. Column whitelist test over every view.
* **Revocation is immediate in the database** (`remove-metabase-user.sh`, tested with an already-open connection):
  no new login, mapping deleted and committed before any session is terminated (the data is cut from that commit, even
  on open sessions), sessions terminated and verified, membership revoked, dependencies checked, role dropped.
* **Open-source Metabase limits and how they are handled.**
  * No row-level security, no connection impersonation, no "Blocked" data level: hence one PostgreSQL role and one
    connection per person; Metabase collections are a convenience, never the boundary.
  * Caching can only be set site-wide, and cache invalidation is a paid feature (HTTP 402): the default policy is "Don't
    cache results", checked by C9; every dashboard view is a fresh query with the person's current role.
  * Existing Metabase sessions cannot be ended: revocation does not rely on it (role dropped, no cache, group and
    collection access removed, account deactivated).
  * Defaults that are unsafe here and are turned off: public sharing (on by default in v0.65.3), AI features/Metabot,
    All Users' query rights on new connections and Curate on new collections.
  * **Residual risk**: figures already displayed in an open browser tab stay visible until the tab is closed or
    refreshed; no new data can be fetched.
* **Configuration check** (C1–C10) verifies the person ↔ group ↔ collection ↔ connection mapping, permissions, settings
  and saved SQL. Its API key belongs to the Metabase **Administrators** group: it is dedicated
  (`configuration-check`), kept only in the `METABASE_CHECK_API_KEY` environment variable, sent only in the `X-API-Key`
  header, redacted from errors, rotated every 6 months and when an admin leaves. **It is not a read-only key**: the
  check only reads, but anyone holding the key has admin rights in Metabase.
* **CSV export** (ADMIN only, service-level check too): ADMIN views only, period ≤ 366 days, formula-injection
  protection, logged in `reporting_export_log` (append-only, same protections as `billing_export_log`) and audited.
* **Superuser and owner.** As for `audit_log`, the superuser scripts and `cabinet_owner` can bypass all of this; the
  demo removal script disables triggers for its own transaction (development only).

## 5h. Practice stamp (OBS-30)

Details: `api-obs-30.md`; design: `project-reference/obs-30-approved-plan.md`.

* **Access.** Upload, preview, replacement and retirement are ADMIN only (class-level `@PreAuthorize`, tested for every
  role and anonymous). Others meet the image only inside the PDFs they can already download: an issued invoice or a
  receipt. The image can be used to forge documents, so it never appears in logs, exports, Metabase or audit rows.
* **Uploads.** The type is decided from the file's bytes (PNG or JPEG signature) and decoded with that format's reader
  only; the dimensions are read from the header before decoding (decompression-bomb guard: 50-2,000 px, at most
  4 MP) and checked again on the decoded image; the pixels are re-encoded as a new PNG (no chunk, profile or metadata
  of the uploaded file is kept); 512 KB at most, also after conversion. Declared Content-Type and file name are ignored.
* **Integrity.** `practice_stamp` (V27): one active row (partial unique index), content and upload data locked by a
  trigger, retired once, never deleted (DELETE and TRUNCATE revoked from `cabinet_app`, trigger as well). Changes are
  serialised by a transaction-scoped advisory lock. `invoice.stamp_id` is locked once the invoice leaves DRAFT
  (`invoice_guard`, V27) and drafts cannot carry one (CHECK); `payment.stamp_id` is written at INSERT and `payment`
  stays append-only. Each document therefore keeps the version it printed.
* **Audit.** `CREATE` / `REVOKE` on `PRACTICE_STAMP`, in the change's transaction, without content.
* **Metabase.** `metabase_ro` has no privilege on `practice_stamp` (tested).
* **Not an electronic signature.** The stamp is an image; it proves nothing cryptographically and no legal value is
  claimed. As elsewhere, the superuser and `cabinet_owner` can bypass the database protections.

## 6. Encryption of sensitive data at rest

Infrastructure built in Phase 1, used by the medical entities from Phase 4.

* **AES-256-GCM**, 12-byte random IV per value, 128-bit tag (standard JCA).
* Stored text: `v1:<keyId>:<Base64(IV ‖ ciphertext ‖ tag)>`, e.g. `v1:k1:…`. Files: the ASCII header `v1:<keyId>:` then the raw `IV ‖ ciphertext ‖ tag` bytes.
* **Authenticated data (AAD)** = `<format>|<keyId>|<column>` (e.g. `v1|k1|consultation.notes`), built from the header as read. Format, key id and column name can never contain `|` or `:` (validated), so the AAD is unambiguous.
  * Layer 1: an unsupported format or an unknown key id is rejected with a specific error before decryption.
  * Layer 2: any other header change (e.g. a different existing key id) changes the AAD and GCM authentication fails. Tested even with two key ids sharing identical key bytes.
* **Known limit of v1: row swap.** The column is bound, the row id is not. Someone with write access to the database could swap two encrypted values *within the same column* and both would still decrypt. v1 is kept unchanged for existing callers.
* **Format v2 (Phase 4, all medical data)**: `v2:<keyId>:<payload>` with AAD `v2|<keyId>|<column>|<recordId>`. The record id
  is generated by the application before encryption, so a value copied to another row or column fails authentication
  (tested). Files use the same AAD with the document id. Every medical column has a `CHECK (… LIKE 'v2:%')` constraint, so
  plaintext cannot be stored even by mistake. Remaining limit: replacing a row's value by an *older value of the same row*
  (rollback) is not detected; revisions are kept in separate rows with their own ids.

### Keyring

```
APP_ENCRYPTION_ACTIVE_KEY_ID=k1
APP_ENCRYPTION_KEYS_K1=<Base64 of exactly 32 random bytes>
```
Encryption uses the active key; decryption uses the key named in the header. Startup fails if the keyring is empty, the active id is missing or unknown, an id is not lowercase letters/digits/underscores, a key is not Base64 of exactly 32 bytes, or two ids share the same key. Error messages name ids only, never key material.

### Rotation (procedure; an automated re-encryption job is not implemented yet: step 3 is a future, separately approved task)
1. Generate `k2` and **back it up** before deploying.
2. Add `APP_ENCRYPTION_KEYS_K2`, keep `k1`, set `APP_ENCRYPTION_ACTIVE_KEY_ID=k2`. New writes use k2; old data still reads with k1.
3. Re-encrypt existing data in batches (decrypt with the key named in each value, encrypt with k2, skip values already on k2; safe to repeat).
4. Check nothing is left on the old key: count values not starting with `v1:k2:` / `v2:k2:` per encrypted column, and the stored files.
5. Retire k1 only when no live data **and no backup you may restore** uses it; archive it offline while such backups exist.
6. If a key was exposed, rotate immediately; backups encrypted under it remain exposed.

### Key loss warning
**If an encryption key is lost, everything encrypted with it is permanently unrecoverable.** There is no backdoor. Database backups do not help: they contain only ciphertext.
* Back up every key id separately from database backups, in at least two secure offline places.
* Keep a **key register**: key id, creation date, status (active/retired), backup location — never the key itself.
* Test restoring from a backup before relying on it.

## 7. Audit log

`audit_log` records reads and modifications of medical data (from Phase 4): time, actor id and role, action, target type and id, patient id, IP. The entry joins the audited transaction, so a failed request leaves no entry. One row per request (a list is one `…_LIST` row, a download one `DOWNLOAD` row); never any medical content. Authentication events are not audited (the cahier requires medical access only). Exception for user management (OBS-08): a role change writes `UPDATE` on target `USER_ROLE` (target id = the user whose role changed; actor, time, IP; the roles themselves are not stored); refused or unchanged roles write nothing.

Two read-only views (Phase 4): admins `GET /api/v1/audit` (actor id, role, action, timestamp, target ids only: no IP, no
names, no content); patients `GET /api/v1/patients/me/access-log` (accesses to their own record, with the doctor's name or
"vous"). Both limit a query to 366 days.

* **Access to the audit log is audited** without recursion: each successful query adds exactly one `READ` row (target
  `AUDIT_LOG` or `PATIENT_ACCESS_LOG`), written after the query (a response never contains its own row) and with no
  `patient_id`, so it never appears in a patient's access log. Viewing those rows adds one more row of the same kind and
  triggers nothing else. Invalid or refused queries add nothing.
* **Security events of failing requests** (document integrity failures) cannot join the request's transaction, which rolls
  back. They are written with `REQUIRES_NEW`: a separate, committed transaction using the same INSERT, as `cabinet_app`.
  The append-only guarantees (revoked privileges, triggers) are unchanged; the event only adds a row. If the database is
  unavailable the event cannot be stored; the ERROR log line remains.

| Threat | Protected? | By what |
|---|---|---|
| Application bug or SQL injection running as `cabinet_app` | **Yes** | UPDATE, DELETE, TRUNCATE revoked; `cabinet_app` owns nothing, so it cannot disable the triggers or drop the table |
| Accidental UPDATE/DELETE/TRUNCATE by someone connected as `cabinet_owner` | **Yes** | Triggers raise an exception |
| Deliberate action by `cabinet_owner` | **No** | The owner can disable or drop the triggers, re-grant privileges or drop the table |
| A PostgreSQL superuser, or anyone with the server's files or backups | **No** | Superusers bypass triggers and privileges |
| Forged entries inserted by the application | **No** | Append-only is not authenticity (no hash chain or signature; not required by the cahier) |

Consent records (`consent`) are protected the same way at the privilege level (UPDATE/DELETE/TRUNCATE revoked from `cabinet_app`): a new decision is a new row.

## 8. Deployment recommendations (for Member 4)

Flyway currently runs **inside the backend at startup**, so the running backend holds the `cabinet_owner` password. A compromised application could use it, and the protections above that rely on `cabinet_app` would no longer hold. For a deployed environment:

1. Run migrations as a **separate one-shot step** (container) with the owner credentials; give the backend container only `cabinet_app` credentials and set `SPRING_FLYWAY_ENABLED=false` there.
2. Keep owner and superuser credentials out of every running service; keep PostgreSQL's port closed to anything but the backend and Metabase.
3. Optionally log DDL (`log_statement = ddl`) so a dropped trigger leaves a trace.
4. Protect database backups at the same level as the database; store encryption keys separately (§6).
5. HTTPS is terminated by the reverse proxy; the `prod` profile trusts its forwarded headers.
6. Mount the Firebase key read-only (`/run/secrets/...`) and pass secrets as environment variables, never in the image.
7. **Medical documents** (Phase 4) are files under `APP_DOCUMENTS_STORAGE_DIR`: mount a persistent volume writable only by
   the backend, never served by the web server or proxy. Back it up **together with** the database (a row without its file,
   or the reverse, is a broken record) and keep the encryption keys separately (§6).
8. **Antivirus** (out of scope of the application, recommended): scan uploads before they reach the backend or scan the
   storage volume (e.g. ClamAV). Files are already restricted to PDF/JPEG/PNG by content and are encrypted at rest, but a
   PDF may still carry malicious content for the person who opens it.

On a developer machine both sets of credentials exist locally; that is accepted.
