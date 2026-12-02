# API conventions

Audience: Member 2 (frontend), Member 3 (API review and backend testing).

## General
* Base path `/api/v1`. JSON in and out (`Content-Type: application/json`). Ids are UUIDs.
* Instants are ISO-8601 UTC (`2026-11-18T09:30:00Z`); dates are `YYYY-MM-DD`. The practice timezone is `Africa/Tunis`.
* Phone numbers are E.164 (`+21612345678`).
* Authentication: see `auth.md`. Authorization is always enforced by the backend.
* Lists are either **paged** or **plain JSON arrays**, depending on the endpoint: see "Lists" below. Never assume one
  or the other.
* `POST` that creates a resource answers 201 with a `Location` header; actions without a body answer 204; requests whose
  outcome is deliberately not revealed (registration, resend, forgot password) answer 202.
* The live contract is the OpenAPI document: `http://localhost:8080/swagger-ui.html` (dev profile). Endpoints per phase:
  `api-phase1.md` … `api-phase7.md`.

## Lists: paged vs plain arrays
Verified on 23 nov. 2026 against the controllers and the generated OpenAPI document (`/v3/api-docs`).

**Paged responses** come in two shapes. The query parameters are `page` (from 0, default 0) and `size` (default and
maximum per endpoint below); a value outside the limits answers 400 `VALIDATION_FAILED`.

* **Page**: `{ "content": [...], "page": 0, "size": 20, "totalElements": 42, "totalPages": 3 }`
* **Audit page** (no `totalPages`; compute it as `ceil(totalElements / size)`): `{ "content": [...], "page": 0,
  "size": 50, "totalElements": 42 }`

| Endpoint | Role | Shape | `size` default / max |
|---|---|---|---|
| `GET /users` | ADMIN | Page | 20 / 100 |
| `GET /patients` | SECRETARY | Page | 20 / 100 |
| `GET /doctors/me/patients` | DOCTOR | Page | 20 / 100 |
| `GET /admin/patients` | ADMIN | Page | 20 / 100 |
| `GET /patient-links` | ADMIN | Page | 20 / 100 |
| `GET /assignments` | ADMIN | Page | 20 / 100 |
| `GET /assignments/patients` (OBS-19, 30 nov. 2026) | ADMIN | Page | 20 / 100 |
| `GET /patients/{patientId}/consultations` | DOCTOR | Page | 20 / 100 |
| `GET /patients/{patientId}/prescriptions` | DOCTOR | Page | 20 / 100 |
| `GET /patients/{patientId}/documents` | DOCTOR | Page | 20 / 100 |
| `GET /patients/me/consultations` | PATIENT | Page | 20 / 100 |
| `GET /patients/me/prescriptions` | PATIENT | Page | 20 / 100 |
| `GET /patients/me/documents` | PATIENT | Page | 20 / 100 |
| `GET /notifications` | SECRETARY | Page | 20 / 100 |
| `GET /invoices` | SECRETARY | Page | 20 / 100 |
| `GET /billing/payments` (ledger) | ADMIN | Page | 20 / 100 |
| `GET /audit` | ADMIN | **Audit page** | 50 / 200 |
| `GET /patients/me/access-log` | PATIENT | **Audit page** | 50 / 200 |

**Plain JSON arrays** (no `page`/`size` parameters, the whole list at once):

| Endpoint | Role | Element | Notes |
|---|---|---|---|
| `GET /doctors` | any authenticated | doctor | active doctors |
| `GET /doctors/{doctor}/slots` | PATIENT, DOCTOR, SECRETARY | `{start, end}` | `from`/`to` range ≤ 31 days |
| `GET /doctors/{doctor}/working-hours`, `PUT` (same) | DOCTOR (own), SECRETARY | `{dayOfWeek, startTime, endTime}` | the whole week |
| `GET /doctors/{doctor}/unavailabilities` | DOCTOR (own), SECRETARY | `{id, doctorId, startAt, endAt}` | `from`/`to` |
| `GET /appointments` | PATIENT (own), DOCTOR (own), SECRETARY | appointment (view by role) | `from`/`to` range ≤ 62 days |
| `GET /appointments/{id}/history` | DOCTOR (own), SECRETARY | change | oldest first |
| `GET /appointments/{id}/notifications` | DOCTOR (own), SECRETARY | notification | oldest first |
| `GET /patients/{patientId}/history-entries` | DOCTOR | history entry | |
| `GET /patients/me/history-entries` | PATIENT | history entry (patient view) | |
| `GET /history-entries/{id}/revisions` | DOCTOR | revision | |
| `GET /consultations/{id}/revisions` | DOCTOR | revision | |
| `GET /billing/items` | SECRETARY, ADMIN | price list item | `active` filter |
| `GET /billing/alerts` | SECRETARY, ADMIN | alert | newest first |
| `GET /patients/me/invoices` | PATIENT | invoice list item | |
| `GET /reporting/datasets` | ADMIN | `{name, period, description}` | |

**Objects that contain arrays** (not lists themselves): `POST /doctors/{doctor}/unavailabilities/preview` →
`{ "conflictingAppointments": [...] }`; `GET /patients/{patientId}/medical-record` and `GET /patients/me/medical-record`
→ an object with `historyEntries`, `consultations`, `prescriptions`, `documents` arrays (latest items only; use the
list endpoints above for more); `GET /invoices/{id}` → `lines`, `payments`, `attempts`, `alerts` arrays.

## Errors: RFC 7807 problem+json
Every error, whether raised by a controller or by the security layer, has `Content-Type: application/problem+json`:
```json
{
  "type": "about:blank",
  "title": "Bad Request",
  "status": 400,
  "detail": "Request validation failed.",
  "code": "VALIDATION_FAILED",
  "errors": [ { "field": "email", "message": "must be a well-formed email address" } ]
}
```
* **Use `code` in the frontend.** It is stable. `title`/`detail` are English, human-readable and may change.
* `errors` is present only for validation failures (one entry per invalid field).
* Server errors never contain stack traces or internal messages.

## Error codes
| HTTP | `code` | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` | Body or parameter fails validation (see `errors`), e.g. weak password, missing consent, invalid name or phone |
| 400 | `MALFORMED_REQUEST` | Unreadable JSON, wrong parameter type, unknown enum value |
| 400 | `BAD_REQUEST` | Other client errors (e.g. missing required query parameter) |
| 400 | `INVALID_TOKEN` | E-mail verification or reset link unknown, expired or already used |
| 400 | `INVALID_CURRENT_PASSWORD` | Wrong current password on password change (400, so the frontend does **not** log out) |
| 400 | `PHONE_VERIFICATION_FAILED` | Firebase ID token invalid, too old, not a phone sign-in, or without a phone number |
| 401 | `INVALID_CREDENTIALS` | Login: wrong password, unknown e-mail or locked account (indistinguishable on purpose) |
| 401 | `UNAUTHENTICATED` | Missing/invalid/expired/revoked token, unknown or disabled account |
| 403 | `EMAIL_NOT_VERIFIED` | Login with the correct password, e-mail not verified |
| 403 | `ACCOUNT_DISABLED` | Login with the correct password, account disabled |
| 403 | `PASSWORD_CHANGE_REQUIRED` | A forced password change is pending: go to the change-password screen |
| 403 | `ACCESS_DENIED` | Authenticated, but not allowed |
| 404 | `NOT_FOUND` | Unknown route or resource |
| 405 | `METHOD_NOT_ALLOWED` | Wrong HTTP method |
| 406 | `NOT_ACCEPTABLE` | Unsupported `Accept` |
| 409 | `EMAIL_ALREADY_EXISTS` | Admin creates a user with an e-mail already in use |
| 409 | `PHONE_ALREADY_VERIFIED` | The number is already verified on another account |
| 409 | `ROLE_CHANGE_NOT_ALLOWED` | Role change involving a patient |
| 409 | `CANNOT_MODIFY_SELF` | An admin disabling or changing the role of their own account |
| 409 | `DUPLICATE_PATIENT` | Same names and birth date as an existing profile; body has `duplicateFileNumbers`; resend with `confirmDuplicate: true` |
| 409 | `PATIENT_PROFILE_PENDING` | The patient account is not yet attached to a patient file (admin queue) |
| 409 | `PATIENT_ALREADY_LINKED` | The profile already belongs to another account |
| 409 | `PATIENT_BIRTH_DATE_MISSING` | Admin "create profile" for an account without a birth date |
| 409 | `ASSIGNMENT_EXISTS` | The doctor is already assigned to this patient |
| 400 | `NOT_A_DOCTOR` | The account is not an (enabled) doctor |
| 409 | `CONFLICT` | Other conflict with the current data |
| 415 | `UNSUPPORTED_MEDIA_TYPE` | Wrong `Content-Type` |
| 500 | `INTERNAL_ERROR` | Unexpected error (logged server-side) |
| 503 | `PHONE_VERIFICATION_UNAVAILABLE` | Phone verification is not configured on the server |

Phase 3 (appointments):

| HTTP | `code` | When |
|---|---|---|
| 409 | `SLOT_UNAVAILABLE` | Not a free slot of the doctor: outside working hours, off the slot grid, in an unavailability, or outside the caller's booking window |
| 409 | `SLOT_CONFLICT` | The doctor already has an appointment at that time (e.g. booked a moment earlier by someone else) |
| 409 | `PATIENT_OVERLAP` | The patient already has an appointment at that time, with any doctor |
| 409 | `INVALID_STATUS_TRANSITION` | Status change not allowed (or not at that time), or reschedule of an appointment that is not confirmed or already started |
| 409 | `UNAVAILABILITY_CONFLICT` | Upcoming appointments overlap the requested unavailability; body has `conflictingAppointments` |
| 409 | `CANCELLATION_TOO_LATE` | A patient cancels their own appointment less than 24 hours before its start (or after it); body has `cancellableUntil` (ISO instant) |

Phase 4 (medical records):

| HTTP | `code` | When |
|---|---|---|
| 409 | `CONSULTATION_FINALIZED` | Editing or finalizing a consultation that is already finalized (add an addendum instead) |
| 403 | `NOT_AUTHOR` | Editing, cancelling or withdrawing an item created by another user |
| 409 | `MEDICAL_RECORD_READ_ONLY` | Adding medical data to an archived patient file |
| 400 | `DOCUMENT_TYPE_NOT_ALLOWED` | Uploaded file is empty or its content is not PDF, JPEG or PNG |
| 413 | `DOCUMENT_TOO_LARGE` | Uploaded file over 10 MB |
| 500 | `DOCUMENT_INTEGRITY_FAILED` | A stored document failed its integrity check (or its file is missing); nothing is returned and the incident is recorded |

Phase 5 (notifications):

| HTTP | `code` | When |
|---|---|---|
| 409 | `NOTIFICATION_NOT_RESENDABLE` | Resend of a notification that is not `FAILED`, or whose e-mail no longer matches the appointment (changed date, time or doctor; no longer confirmed or no longer cancelled; reminder within 2 hours) |

Phase 6 (billing and payments):

| HTTP | `code` | When |
|---|---|---|
| 400 | `INVALID_AMOUNT` | Amount not a positive TND value with at most 3 decimals (field in `errors`) |
| 400 | `CARD_NUMBER_NOT_ALLOWED` | A payment reference looks like a card number (13-19 digits passing the Luhn check) |
| 409 | `INVOICE_NOT_EDITABLE` | Changing the lines of an invoice that is no longer a draft |
| 409 | `INVOICE_ALREADY_EXISTS` | The appointment already has a non-cancelled invoice |
| 409 | `INVALID_INVOICE_STATUS` | Operation not allowed in the invoice's current status (e.g. issue twice, pay a paid invoice) |
| 409 | `APPOINTMENT_NOT_BILLABLE` | The appointment is not `TERMINE` |
| 409 | `AMOUNT_EXCEEDS_BALANCE` | A desk payment above the balance (body has `balance`) |
| 409 | `ONLINE_PAYMENT_NOT_AVAILABLE` | Online payment refused for this balance; body `reason`: `BELOW_MINIMUM`, `NOT_CENT_EXACT` |
| 409 | `ONLINE_PAYMENT_IN_PROGRESS` | An online payment attempt is not yet provably closed; header `Retry-After` (seconds) |
| 409 | `PAYMENT_ALERT_UNRESOLVED` | An unresolved payment alert blocks desk payments, cancellation and online payment until an admin resolves it |
| 409 | `INVOICE_HAS_PAYMENTS` | Cancelling an invoice that received a payment |
| 409 | `PAYMENT_NOT_CORRECTABLE` | Correcting an online payment or a payment already corrected |
| 409 | `ALERT_ALREADY_RESOLVED` | Resolving an alert twice |
| 503 | `BILLING_NOT_CONFIGURED` | `APP_BILLING_CURRENCY` is not set on the server |
| 503 | `PAYMENT_PROVIDER_UNAVAILABLE` | Stripe is not configured or did not answer while it was needed |
| 503 | `ASSISTANT_DISABLED` | The AI assistants are not enabled on the server (`APP_ASSISTANT_ENABLED`, see `assistant.md`) |
| 503 | `ASSISTANT_UNAVAILABLE` | The local model server (Ollama) did not answer |

OBS-30 (practice stamp, `api-obs-30.md`):

| HTTP | `code` | When |
|---|---|---|
| 400 | `STAMP_FILE_INVALID` | Stamp not a readable PNG/JPEG of 50-2000 px (at most 4 MP); body `reason`: `EMPTY`, `TYPE`, `DIMENSIONS`, `UNREADABLE` |
| 413 | `STAMP_FILE_TOO_LARGE` | Stamp above 512 KB, as sent or after conversion to PNG |
| 404 | `STAMP_NOT_SET` | No active practice stamp |

A 404 on a patient, an appointment or a medical item also covers "not in your scope" (existence is not revealed).
Endpoints per phase: `api-phase1.md` … `api-phase6.md`, and `api-obs-30.md`. `ACCOUNT_LOCKED` was removed in Phase 1 (a locked account answers `INVALID_CREDENTIALS`).
Each phase documents its new codes here.
