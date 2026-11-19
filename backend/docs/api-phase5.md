# API reference: Phase 5 (notifications)

Audience: Member 2 (frontend), Member 3 (API review). Live contract: Swagger UI (`dev` profile). Conventions and errors:
`api-conventions.md`. Earlier phases: `api-phase1.md` … `api-phase4.md`. Design: `project-reference/phase-5-approved-plan.md`.

## What changes for the frontend

1. **Nothing in the appointment endpoints.** Booking, cancellation and rescheduling answer exactly as in Phase 3. The
   e-mail is now queued in the same transaction and sent a few seconds after the response; a mail problem never makes
   the request fail.
2. **Patients receive four kinds of e-mails** (plain-text French, no medical information, no links): confirmation,
   cancellation, rescheduling, and **one reminder 24 hours before** a confirmed appointment (not for appointments booked
   less than 24 hours ahead). Patients have no notification screen.
3. **Secretaries get a delivery follow-up**: the e-mails of an appointment with their status, a list of failed e-mails,
   and a "send again" action. Suggested UI: a small "E-mails" panel in the appointment details, and a "Failed e-mails" page
   for secretaries (filter `status=FAILED`).
4. **E-mail addresses are never shown** by these endpoints (they are not stored with the notifications). To fix a wrong
   address, edit the patient profile (Phase 2), then use "send again".

## Endpoints (base `/api/v1`)

| Method and path | Who | Result |
|---|---|---|
| `GET /appointments/{id}/notifications` | SECRETARY (any appointment); DOCTOR (own appointments, 404 otherwise) | `NotificationView[]`, oldest first |
| `GET /notifications?status=&from=&to=&page=&size=` | SECRETARY | page of `NotificationListItem`, newest first; `from`/`to` (ISO instants) filter the creation time |
| `POST /notifications/{id}/resend` | SECRETARY | 201 the new notification; **200 the same one** if it was already resent (double click); 409 `NOTIFICATION_NOT_RESENDABLE` |

Patients and admins get 403 on all three. Pages use the usual shape `{content, page, size, totalElements, totalPages}`
(`size` 1–100, default 20).

### Views

* `NotificationView`: `{id, type, status, attempts, scheduledFor, sentAt, lastErrorType, skipReason, resendOf, createdAt}`
* `NotificationListItem`: the same fields + `appointmentId`, `startAt`, `patient {id, fileNumber, firstName, lastName}`

| Field | Values |
|---|---|
| `type` | `APPOINTMENT_BOOKED`, `APPOINTMENT_CANCELLED`, `APPOINTMENT_RESCHEDULED`, `APPOINTMENT_REMINDER` |
| `status` | `PENDING` (waiting or between attempts), `SENDING`, `SENT`, `FAILED` (3 attempts failed), `SKIPPED`, `CANCELLED` (reminder of a cancelled or moved appointment) |
| `skipReason` | `NO_RECIPIENT` (no e-mail in the profile nor the account), `APPOINTMENT_CHANGED`, `TOO_LATE` (reminder less than 2 h before) |
| `attempts` | 0–3 |
| `lastErrorType` | technical error type of the last failed attempt (e.g. `MailSendException`), for support |
| `resendOf` | id of the failed notification this one re-sends |

Suggested French labels: En attente, Envoi en cours, Envoyé, Échec, Non envoyé (pas d'adresse / rendez-vous modifié /
trop tard), Annulé.

### Delivery rules

* Three attempts at most: immediately, then 5 minutes and 30 minutes after a failure. Then `FAILED`.
* **Send again** is allowed once per failed notification (a repeated request returns the existing one), and only while
  the e-mail is still true (otherwise 409 `NOTIFICATION_NOT_RESENDABLE`):

  | E-mail | Can be sent again only if the appointment is |
  |---|---|
  | Confirmation | still confirmed, at the same date, time and doctor as in the e-mail |
  | Rescheduling | still confirmed, at the new date, time and doctor given in the e-mail |
  | Cancellation | still cancelled |
  | Reminder | still confirmed at the same start time, and more than 2 hours away |

  On 409, show the message (the e-mail would no longer be true). The new notification gets three fresh attempts and uses the patient's current address.
* A rare duplicate e-mail is possible if the server stops in the middle of a send (accepted).

## New error code

| HTTP | `code` | When |
|---|---|---|
| 409 | `NOTIFICATION_NOT_RESENDABLE` | resend of a notification that is not `FAILED`, or whose e-mail is out of date (table above) |
