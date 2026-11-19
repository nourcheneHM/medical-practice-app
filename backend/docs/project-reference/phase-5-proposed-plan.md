> Superseded: this proposal was approved with decisions and clarifications on 19 nov. 2026. The complete approved text below is identical to `phase-5-approved-plan.md`, which is the reference.

# Phase 5 plan: notifications (APPROVED)

Proposed 19 nov. 2026 and approved the same day with clarifications. Approval record: §16. Implementation follows this
document; any deviation is recorded in `docs/decisions.md`. Consistency with the existing code: §13.

Sources: project brief §10 Phase 5 (appointment notification e-mails, one reminder 24 h before, retry limit of three attempts,
handling of failed deliveries, asynchronous delivery, no SMS); `decisions.md` "Business rules" (one reminder 24 h before,
bookings made less than 24 h ahead get a confirmation only, a rare duplicate after a server failure is acceptable); the
Phase 3 approved plan §10 (confirmation e-mails, "Phase 5 replaces this sender with the full system"); the existing code.
The updated cahier des charges is not in the repository; nothing here goes beyond the sources above.

## 1. Scope

In scope: a persistent notification table (outbox) for appointment e-mails to patients; the existing confirmation,
cancellation and rescheduling e-mails moved onto it; one reminder e-mail 24 hours before each confirmed appointment;
delivery status tracking; automatic retries (three attempts in total); handling of failed deliveries (status, logs, a staff
view and an idempotent manual resend); asynchronous delivery that never affects the appointment operation.

Out of scope (approved): SMS of any kind; push or in-app notifications; notifications to doctors or secretaries (unless the
cahier explicitly requires them); patient preferences or opt-out (transactional e-mails about the patient's own
appointments); HTML e-mails; account e-mails (verification, password reset, staff setup), which keep their Phase 1 path
unchanged (§13); billing e-mails (Phase 6).

## 2. Which e-mails

| Type | When it is created | Sent | Condition at send time |
|---|---|---|---|
| `APPOINTMENT_BOOKED` | booking committed | immediately | none (it reports an event that happened) |
| `APPOINTMENT_CANCELLED` | cancellation committed | immediately | none |
| `APPOINTMENT_RESCHEDULED` | reschedule committed | immediately | none |
| `APPOINTMENT_REMINDER` | booking or reschedule, only if the start is more than 24 h away | at start − 24 h | strict check under lock (§5) |

* **Recipient, never stored**: the patient profile's current e-mail, otherwise the linked account's e-mail (Phase 3 rule),
  read from the database **at each delivery attempt**, used only for that SMTP send and then discarded. It is never written to
  the notification table (not even masked), never logged and never returned by an API. No address → `SKIPPED`
  (`NO_RECIPIENT`), nothing sent.
* Content: plain-text French, as in Phase 3: date and time (Africa/Tunis), doctor's name, practice name, address and phone;
  for a reschedule, the previous date/doctor. The reminder says to call the practice to cancel or move (patients cannot
  cancel online). **No medical information** of any kind, no links, no tokens.
* `TERMINE`, `ABSENT` and consultations send nothing.

## 3. Outbox: atomic with the appointment change

The notification row is inserted **in the same transaction** as the appointment change (booking, cancellation, reschedule):
a committed change always has its notification, a rolled-back one never has. Sending always happens **outside** the
appointment transaction. This replaces the Phase 3 `@TransactionalEventListener`, which lost the e-mail if the server
stopped between commit and send.

After commit, an event wakes the dispatcher at once, so confirmations still leave within seconds; the periodic poll (§4) is
the safety net.

Cancellation and reschedule also set the appointment's pending reminder to `CANCELLED` (in the same transaction); a
reschedule creates a new reminder for the new start if it is more than 24 h away.

## 4. Dispatcher, retries and duplicates

* A scheduled job polls every 30 s (configurable) for due rows (`status = PENDING`, `next_attempt_at <= now`), at most 20
  per run, oldest first, claiming them with `SELECT … FOR UPDATE SKIP LOCKED` in a short transaction that sets
  `status = SENDING`, increments `attempts` and sets a lease (`locked_until = now + 5 min`). Safe with several instances.
* Confirmation, cancellation and reschedule e-mails are then sent with **no database transaction open**; a second short
  transaction records the result. Reminders follow §5.
* Success → `SENT`, `sent_at`. Failure → if `attempts < 3`: back to `PENDING`, `next_attempt_at = now + 5 min` after the
  1st failure, `+ 30 min` after the 2nd. After the 3rd failed attempt → `FAILED`. Only the error **type** is stored and
  logged (e.g. `MailSendException`), never the address or the message. Result updates are conditional on
  `status = 'SENDING'` (a row cancelled meanwhile is not overwritten).
* Server stopped during a send: the lease expires and the row is picked up again (the interrupted attempt counts). If the
  first send had reached the SMTP server, the patient gets the e-mail twice: the accepted "rare duplicate". A row is never
  attempted more than three times automatically.

## 5. Reminders

* Created at booking (and reschedule) with `scheduled_for = start − 24 h`, only when `start − now > 24 h`; bookings made less
  than 24 h ahead get the confirmation only. The planned start is stored on the row (`appointment_start_at`).
* **Strict validation immediately before sending, under lock.** For a reminder, the dispatcher opens a short transaction,
  locks the appointment row `FOR SHARE`, checks that it is still `CONFIRME`, that its start equals `appointment_start_at`,
  that the reminder row is still `SENDING`, and that the start is more than 2 hours away; only then does it send, record
  `SENT` and commit. While the share lock is held, a cancellation or reschedule of that appointment waits (bounded by the
  SMTP timeouts, 5 s each); once it commits, the reminder is `CANCELLED` and the check fails. So a reminder can never be sent
  after its appointment was cancelled or moved: either it was sent while the appointment was still valid, or it is not sent.
  Lock order is the same everywhere (appointment, then notification), so this cannot deadlock with the appointment flows.
* Failed checks → `SKIPPED` with `APPOINTMENT_CHANGED` (cancelled, moved or another status) or `TOO_LATE` (server outage:
  the appointment is now 2 hours away or less). Retries of a reminder go through the same check.
* At most one active reminder per appointment (partial unique index).
* **Existing appointments**: the migration creates reminders for `CONFIRME` appointments starting more than 24 h after the
  migration runs.

## 6. Handling failed deliveries

* `FAILED` rows are kept (never deleted, §11) and logged at WARN (notification id, appointment id, type, error type).
* Secretaries see the notifications of any appointment and the list of failed ones, so they can phone the patient or
  correct the e-mail address in the patient profile (Phase 2).
* **Manual resend, idempotent.** `POST /notifications/{id}/resend` on a `FAILED` notification creates a **new** row (fresh
  three attempts, `resend_of` = the failed one, `requested_by` = the secretary); the failed row itself is never modified.
  Each failed notification can have **at most one** resend: the request locks the failed row and a unique index on
  `resend_of` enforces it in the database. A repeated request or a double click returns the **existing** resend (200)
  instead of creating another (the first one answers 201). If the resend fails in turn, it can itself be resent (a chain).
  Refused (409 `NOTIFICATION_NOT_RESENDABLE`) if the row is not `FAILED`, or if the e-mail is no longer relevant
  (amended 19 nov. 2026, see §16): confirmation and rescheduling only while the appointment is still `CONFIRME` with the
  date, time and doctor of the e-mail; cancellation only while it is still `ANNULE`; reminder only while it is `CONFIRME`
  at the same start and more than 2 hours away. The address is resolved again at send time.
* No alert e-mail to staff.

## 7. Asynchronous delivery and robustness

* Sending never runs on the request thread nor inside the appointment transaction; an SMTP outage cannot slow down or fail
  a booking.
* The dispatcher uses the injected `Clock` and its own small scheduler thread, separate from the `@Async` executor of the
  account e-mails.
* `app.notifications.enabled` (default `true`) switches the dispatcher off (e.g. in a migration-only container); the outbox
  keeps filling and is delivered once switched back on. Disabled in the test profile (tests drive the dispatcher directly).
* The existing SMTP timeouts (connection/read/write 5 s, Phase 1) bound every send.

## 8. Phase 3 code changes (necessary, behaviour preserved)

* `AppointmentService` (booking, cancellation, reschedule): `publishEvent(AppointmentEmailEvent…)` is replaced by
  `NotificationService.enqueue…` in the same transaction. Responses, status codes, rules and history are unchanged.
* `AppointmentEmailListener` and `AppointmentEmailEvent` are removed; `AppointmentEmailComposer` moves to the
  `notification` module and gains the reminder template. The Phase 3 e-mail tests are kept (same subjects and contents)
  and adapted to the dispatcher.
* The unavailability workflow is untouched. Phase 0–4 behaviour, including Phase 1 account e-mails, is preserved.

## 9. Data model (Flyway V19, run by `cabinet_owner`)

`notification`:

| Column | Notes |
|---|---|
| `id` UUID PK | |
| `type` | `APPOINTMENT_BOOKED`, `APPOINTMENT_CANCELLED`, `APPOINTMENT_RESCHEDULED`, `APPOINTMENT_REMINDER` (CHECK) |
| `appointment_id` FK, `patient_id` FK | |
| `status` | `PENDING`, `SENDING`, `SENT`, `FAILED`, `SKIPPED`, `CANCELLED` (CHECK) |
| `scheduled_for`, `next_attempt_at` | due time; next attempt |
| `attempts` | 0–3 (CHECK) |
| `locked_until` | lease of a `SENDING` row |
| `last_error` | error type only, ≤ 100 characters |
| `skip_reason` | `NO_RECIPIENT`, `APPOINTMENT_CHANGED`, `TOO_LATE` |
| `previous_doctor_id`, `previous_start_at` | reschedule e-mails only (what changed) |
| `appointment_start_at` | start the reminder was planned for (strict check, §5) |
| `resend_of` FK (UNIQUE), `requested_by` | manual resend (§6) |
| `created_at`, `sent_at`, `updated_at` | |

**No recipient column.** Storing the address is not needed for delivery (it is read at send time) nor for retries (each
attempt reads it again). What the records can prove: that an e-mail of a given type for a given appointment was handed to
the SMTP server at a given time, or why it was not. They cannot prove to which address it went; if that is ever needed, the
practice's SMTP server logs are the place, under their own retention.

Indexes: due rows (`status`, `next_attempt_at`); per appointment; partial unique "one active reminder per appointment"
(`type = 'APPOINTMENT_REMINDER' AND status IN ('PENDING','SENDING')`); unique `resend_of`.
`cabinet_app`: SELECT, INSERT, UPDATE; DELETE and TRUNCATE revoked. Not readable by `metabase_ro`. The e-mail body is not
stored (composed at send time).

## 10. API (base `/api/v1`)

| Endpoint | Access | Result |
|---|---|---|
| `GET /appointments/{id}/notifications` | SECRETARY (any appointment); DOCTOR (own appointments only, else 404) | `[{id, type, status, attempts, scheduledFor, sentAt, lastErrorType, skipReason, resendOf, createdAt}]` |
| `GET /notifications?status=&from=&to=&page=&size=` | SECRETARY | page of the same view + `appointmentId`, `startAt`, patient `{id, fileNumber, firstName, lastName}` |
| `POST /notifications/{id}/resend` | SECRETARY | 201 the new notification; 200 the existing resend on a repeated request; 409 `NOTIFICATION_NOT_RESENDABLE` |

* No view ever contains an e-mail address or body. Patients: no endpoint. Admins: 403 everywhere (approved).
* New error code: `NOTIFICATION_NOT_RESENDABLE` (409).

## 11. Retention

Notification rows are administrative delivery records linked to the appointment: kept 10 years with the patient file, no
automatic deletion (approved). They contain no medical data and no e-mail address.

## 12. Tests

* **Outbox atomicity**: booking/cancel/reschedule create exactly the expected rows in the same transaction; a rolled-back
  operation creates none; no e-mail is sent before commit.
* **Reminders**: created only when start − now > 24 h; cancelled on cancellation; replaced on reschedule; skipped when
  cancelled, moved or another status; `TOO_LATE` within 2 hours; a reminder claimed just before a cancellation is never
  sent after the cancellation commits (concurrency test with the share lock); backfill for existing appointments
  (MigrationIT from V18).
* **Dispatcher** (`MutableClock`, recording sender, scheduler disabled in tests): `SENT` on success; retries at +5 min and
  +30 min then `FAILED` after exactly 3 attempts; lease expiry re-picks a stuck `SENDING` row; `SKIP LOCKED` between two
  dispatchers; `NO_RECIPIENT`; the address is read at send time (a corrected address is used by the next attempt).
* **No address stored or exposed**: the table has no address column; no notification response contains `@`; logs of
  failures contain no address (checked with the recording sender's address).
* **Resend**: only `FAILED`; new row with fresh attempts; two requests in a row (and two concurrent requests) produce
  exactly one resend, the second answer is 200 with the same id; 409 for reminders no longer valid.
* **Content** (unit): subjects and bodies of the four types, French, Africa/Tunis, no medical data.
* **API**: secretary yes; doctor own appointments only (404 otherwise); patient and admin 403.
* **Database**: `cabinet_app` cannot DELETE/TRUNCATE `notification`; CHECK and unique constraints.
* Phase 0–4 suites keep passing; Phase 3 e-mail assertions kept; Phase 1 account e-mail tests unchanged.

## 13. Consistency with the existing code

* Reuses `EmailSender`/`SmtpEmailSender`, `EmailMessage`, the recording sender of the tests, `SettingsService`,
  `AppointmentViews.doctors`, `Clock`/`MutableClock`, the RFC 7807 handler and the role checks. The `notification` package
  exists (empty `package-info.java`).
* Account e-mails (`AccountEmailListener`, Phase 1) are unchanged: they carry one-time tokens stored only as hashes, which
  an outbox would have to store in clear.
* Adds `@EnableScheduling` with its own scheduler thread.
* Docs: `api-phase5.md` (new), `api-conventions.md`, `decisions.md`, `data-retention.md`, `external-services.md`,
  `security.md`, README.

## 14. Configuration

`app.notifications.enabled` (default `true`), `app.notifications.poll-interval` (default 30 s),
`app.notifications.batch-size` (default 20). Fixed by this plan (not configurable): 3 attempts, delays 5 min / 30 min,
lease 5 min, reminder 24 h before, late limit 2 h.

## 15. Implementation order

Branch `phase-5-notifications` from `phase-4-medical`. V19 + entity and repositories → composer (moved, reminder added) →
`NotificationService` (enqueue, cancel reminder, idempotent resend) → dispatcher (claim, send, record, retries, leases,
strict reminder check) → Phase 3 integration → API → tests throughout → `mvn -B clean verify` → docs → dev startup on
PostgreSQL 18.6 (applies V19) → report. Commit only when asked.

## 16. Approval record (19 nov. 2026)

1. Three attempts in total (initial attempt + two retries).
2. Retry delays: 5 minutes, then 30 minutes.
3. Late reminders sent only if the appointment is still more than 2 hours away; otherwise skipped.
4. Account e-mails (verification, password reset, staff setup) stay outside the notification table; Phase 1 behaviour
   preserved.
5. Secretaries see all notification statuses; doctors only those of their own appointments; admins have no access.
6. Secretaries can manually resend failed notifications; each resend creates a new record.
7. No notifications to doctors in Phase 5 unless the cahier des charges explicitly requires them.
8. Notification records retained 10 years, no automatic deletion.
9. Existing confirmed appointments receive reminders through the migration, if still more than 24 hours away.

Clarifications:
* No recipient e-mail address stored in the notification table, not even masked; the current address is resolved from the
  patient's profile (or linked account) at send time, used only for that attempt, never persisted, logged or exposed (§2,
  §9).
* Manual resends are idempotent: one resend per failed notification, enforced by a row lock and a unique index; repeated
  requests return the existing resend (§6).
* Strict reminder validation immediately before sending (still `CONFIRME`, same start), under a share lock on the
  appointment so a stale reminder can never be sent after a cancellation or reschedule (§5).
* Atomic outbox insertion with the appointment transaction; sending always outside that transaction (§3).
* All approved Phase 0–4 behaviour preserved (§8).

Amendment (19 nov. 2026, before the Phase 5 commit): manual resend eligibility applies to every type — confirmation
(still confirmed with unchanged details), rescheduling (still matching the new date, time and doctor), cancellation (still
cancelled), reminder (still confirmed, same start, more than 2 hours away). The notification records the doctor named in
the e-mail (migration V20) so that this can be checked.
