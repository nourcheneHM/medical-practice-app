# Frontend–backend gap analysis

Audience: the whole team (Members 1–4). Companion handoffs: `member-1-backend-owner.md`,
`member-2-frontend-remediation.md`, `member-3-backend-testing.md`, `member-4-integration-testing.md`.

Audit date: 23 nov. 2026. Read-only audit: no source code, schema or requirement was changed.

> **Historical document.** The frontend findings below (every "Frontend" column, §2, §4 and the frontend remarks of §7)
> describe the frontend of commit `a103941`, **before** the remediation and integration work. They are kept as written and
> must not be read as the current state. Present tense ("today", "cannot talk to this backend") refers to the audit date.
>
> Afterwards: commit `03c7835` (23 nov. 2026) aligned the frontend with the backend contract, and commit `defb6fc`
> (25 nov. 2026) corrected defects found while verifying it (G-08, G-18, G-19, G-29). The acceptance criteria of G-18,
> G-19 and G-29, and the G-29 correction, were updated in `defb6fc`.
>
> This document does not record which findings are closed. The status declared per item, with its evidence, is in
> `frontend/docs/REMEDIATION-STATUS.md`; items marked there "Done, not run" still need a live check, and G-33 and G-34
> remain open decisions.

**Revision 23 nov. 2026 (rule change)**: patients may now cancel their own appointments until 24 hours before the start
(implemented in the backend, `backend/docs/decisions.md` "Rule change: patient cancellation"). G-18 was reassessed and
G-19, G-35, B-03 and §6 adjusted; nothing else changed.

**Revision 23 nov. 2026 (B-01, B-02, B-03 resolved)**: pagination table in `backend/docs/api-conventions.md` (B-01);
the two patient phone numbers documented as independent (B-02); practice phone for patients through the frontend
variable `VITE_PRACTICE_PHONE` (B-03). G-08, G-10, G-15, G-18, G-40, §4, §5.5 and §6 updated accordingly.

## 1. What was compared

| Side | Version inspected | Notes |
|---|---|---|
| Backend | branch `phase-7-reporting`, commit `0096dc1` (Phases 0–7 complete) | Controllers, DTOs, security and CORS configuration, `backend/docs/api-conventions.md`, `auth.md`, `api-phase1.md` … `api-phase7.md`, `reporting.md`, `decisions.md`, approved plans in `backend/docs/project-reference/` |
| Frontend | `frontend/` as merged in `main` (commit `a103941`), identical on this branch | All 60 files of `frontend/src`, `frontend/README.md`, `frontend/docs/API-CONTRACT.md`, `.env.example`, `vite.config.ts`, the tests in `src/test/` |

**Order of authority** used for every finding: (1) approved requirements and decisions, (2) the actual backend
implementation and its security rules, (3) the backend OpenAPI/Swagger and API documents, (4) the existing frontend.
The backend is not changed to follow a frontend assumption.

**Limits of this audit** (see §7):
* The cahier des charges is not in the repository. The frontend cites requirement numbers (`FR-…`, `CDC 3.x`, `AC-…`)
  that could not be checked; backend decisions come from the approved plans and project instructions.
* The frontend tests were not run (`frontend/node_modules` is absent; installing packages was out of scope).
* No browser test was performed; CORS and runtime findings are read from the code and the backend configuration.

## 2. Root cause

The frontend was built in **mock mode** against its own proposed contract (`frontend/docs/API-CONTRACT.md`). That
document says so itself: almost every endpoint is marked *proposed*, and it refers to a different backend history
(`main 8b52d77`, PRs #8–#10, branch `feature/assistant-rag`, port 8081, refresh cookies). The real backend of this
repository was never used by the `live` client (`frontend/src/services/live.ts`).

Consequences:
1. **Nothing in `live` mode can talk to this backend today** (wrong port, wrong path prefix, CORS rejection, session
   model that does not exist). These are the critical blockers.
2. The mock (`frontend/src/services/mock/mockApi.ts`) re-implements business rules that **differ** from the approved
   backend rules (for example patient rescheduling, a configurable cancellation deadline, invoice statuses,
   appointment types). Screens and tests built
   on the mock therefore encode the wrong rules.
3. The frontend contains features that are **outside the approved scope** or have no backend (AI assistants, in-app
   analytics, SMS reminders, GDPR request workflow, reminder rules).

## 3. Priorities and ownership

| Priority | Meaning |
|---|---|
| **P1** | Critical blocker: the frontend cannot communicate with the backend |
| **P2** | Functional mismatch: wrong endpoint, payload, model, rule or missing feature |
| **P3** | UI and user-experience correction |
| **P4** | Validation and error-handling correction |
| **P5** | Integration and end-to-end testing |
| **P6** | Final acceptance |

| Classification | Meaning |
|---|---|
| FE defect | The frontend does not follow the backend contract or an approved rule; fix in the frontend |
| BE doc | Backend documentation is incomplete or inconsistent; the code is correct |
| Requirement | Unresolved requirement or scope decision; needs a team decision before anyone implements |

Members: **M1** backend owner, **M2** frontend developer, **M3** backend testing and API review, **M4** integration,
E2E testing, Docker, Metabase, acceptance.

## 4. Summary

| Count | Classification |
|---|---|
| 38 | FE defects (G-01 … G-40 except G-33 and G-34); G-32 and G-35 follow scope decisions already taken (D1, removed features) |
| 2 | Open requirement decisions: G-33 (AI assistants), G-34 (GDPR consents and requests) |
| 3 | Resolved documentation/decision items: B-01 (lists), B-02 (two phone numbers), B-03 (`VITE_PRACTICE_PHONE`) |
| 0 | Backend code defects confirmed |

Critical path: **G-01 → G-02 → G-03 → G-05** (M2) unblock all communication; G-04 and G-40 are needed by every screen.

## 5. Discrepancies

Each row: feature · frontend implementation · actual backend contract · exact difference · classification · owner ·
correction · priority · acceptance criteria. Full instructions for M2 are in `member-2-frontend-remediation.md`, with the
same ids.

### 5.1 Critical blockers (P1)

| Id | Feature | Frontend | Backend | Difference | Class | Owner | Correction | Acceptance |
|---|---|---|---|---|---|---|---|---|
| G-01 | Base URL and path prefix | `config.ts`/`.env.example`: `http://localhost:8081`; every path `/api/...` (`live.ts`, `http.ts`, `assistant.ts`) | Port **8080** (Spring default, no `server.port`); every endpoint under **`/api/v1`** | Port and prefix | FE defect | M2 | `VITE_API_URL=http://localhost:8080`; prefix `/api/v1` | `GET /api/v1/doctors` with a token answers 200 from the running backend |
| G-02 | CORS | `http.ts`: sends `X-Requested-With: XMLHttpRequest` on every request and `credentials: "include"` | `SecurityConfig.corsConfigurationSource`: allowed headers `Authorization, Content-Type, Accept, Idempotency-Key`; `allowCredentials(false)`; exposed `Content-Disposition, Location, Retry-After`; origin `http://localhost:5173` | The preflight answers HTTP 200, but its `Access-Control-Allow-Headers` does not include `X-Requested-With` and it sends no `Access-Control-Allow-Credentials: true` (verified 23 nov. 2026), so the browser still blocks every request: the header is not allowed and credentialed requests are rejected | FE defect | M2 | Remove `X-Requested-With` and `credentials: "include"`; do **not** ask the backend to widen CORS (no cookies by design) | Browser devtools: preflight 200, no CORS error on login and on an authenticated GET |
| G-03 | Session and tokens | Access token in memory + httpOnly **refresh cookie**; `POST /api/auth/refresh`, `/api/auth/logout`, `GET /api/auth/me`; login answer `{accessToken, expiresIn, user}`; `restoreSession()` calls refresh on page load | `auth.md`, `AuthDtos.LoginResponse`: `{accessToken, tokenType, expiresAt, user}`; **no refresh token, no cookie, no logout or refresh endpoint**; 60-minute token; store in **`sessionStorage`**; logout = delete the token; current user = `GET /api/v1/users/me` | Endpoints and model do not exist; every page reload logs the user out | FE defect | M2 | Bearer token in `sessionStorage`; restore with `GET /users/me`; on 401 `UNAUTHENTICATED` drop the token and go to login | Login, reload (still logged in), logout (token gone), expired/invalid token → login page |
| G-05 | Live mode | `VITE_API_MODE` defaults to `mock`; `DemoBanner`, demo login buttons, `CheckoutDemo`, demo `confirmDemoPayment` | Real backend only | A default build talks to no backend; mock rules differ from the backend | FE defect | M2 (M4 for builds) | Default to `live` for integration and production builds; keep mock only as an explicit dev option; never ship demo flows | Production build contains no mock data, demo accounts or demo checkout route |

### 5.2 Functional mismatches (P2)

**Authentication and account**

| Id | Feature | Frontend | Backend | Difference | Class | Owner | Correction | Acceptance |
|---|---|---|---|---|---|---|---|---|
| G-06 | Registration | `Register.tsx`: body `firstName, lastName, email, password, phone?, dateOfBirth, consentAccepted`; password rule ≥ 8 chars, common-password list | `POST /auth/register`: `email, password, firstName, lastName, birthDate, phone?, consent` (`consent` must be `true`); password **10–128 characters, at least one letter and one digit**; 202 empty | Field names and password policy | FE defect | M2 | Rename fields; align the client-side rule with the backend | Registration with a valid 10-char password → 202; `password1` (9 chars) refused client-side and server-side |
| G-07 | Account flows | No resend-verification, no change-password screen, no `mustChangePassword` / `PASSWORD_CHANGE_REQUIRED` handling; handles `ACCOUNT_LOCKED` (removed code); no `setup=1` wording | `POST /auth/resend-verification`; `PUT /users/me/password` returns a **new token to store**; 403 `PASSWORD_CHANGE_REQUIRED`; `user.mustChangePassword`; locked = `INVALID_CREDENTIALS`; `/reset-password?token=…&setup=1` for new staff | Missing flows; obsolete code | FE defect | M2 | Implement the four flows of `api-phase1.md` "Rules the frontend must implement" | Bootstrap admin is forced to change password; after a change the new token is used; EMAIL_NOT_VERIFIED offers "resend" |
| G-08 | Phone verification | `PrivacyAndProfile.tsx` verifies the **patient-file** phone; `POST /api/auth/phone/verify` expected 204; errors 401 `INVALID_PHONE_TOKEN`, 422 `PHONE_MISMATCH` | `POST /auth/phone/verify` `{idToken}` → **200** `{phone, phoneVerified: true}`; verifies the **account** phone (set with `PUT /users/me`); errors 400 `PHONE_VERIFICATION_FAILED`, 409 `PHONE_ALREADY_VERIFIED`, 503 `PHONE_VERIFICATION_UNAVAILABLE`; send within 5 min; sign out of Firebase after | Wrong phone, response and error codes | FE defect (contract clarified by B-02, resolved) | M2 | Verify the **account** phone from an "Account" screen using `GET/PUT /users/me`; never verify or badge the patient-file phone (separate, independent value) | A patient sets `+216…` on the account, verifies it with the Firebase test number, `GET /users/me` shows `phoneVerified: true`; the patient-file phone (`GET /patients/me`) is unchanged |

**Administration**

| Id | Feature | Frontend | Backend | Difference | Class | Owner | Correction | Acceptance |
|---|---|---|---|---|---|---|---|---|
| G-09 | Staff accounts | `AdminPages.tsx` `Users`: `GET/POST /api/admin/users`, `PATCH /api/admin/users/{id}` `{role?, enabled?}`, `POST …/unlock`; fields `lockedUntil`, `lastLoginAt`; create with `phone`, `specialty`; `LAST_ADMIN` | `/users` (ADMIN): `GET` paged with `role, enabled, q`; `POST {email, firstName, lastName, role}` (201, setup e-mail); `PATCH /users/{id}` (names, phone); `PATCH /users/{id}/role`; `PATCH /users/{id}/enabled`; **no unlock** (lock ends after 15 min or by password reset); `CANNOT_MODIFY_SELF`, `ROLE_CHANGE_NOT_ALLOWED`, `EMAIL_ALREADY_EXISTS`; doctor specialty/duration via `PUT /doctors/{id}` | Paths, body, separate role/enabled endpoints, missing fields, nonexistent unlock | FE defect | M2 | Rebuild the page on `/users` and `/doctors/{id}` | Create a secretary (setup e-mail in Mailpit), change a role, disable/enable; self-disable shows CANNOT_MODIFY_SELF |
| G-10 | Practice settings | `SettingsPage`: `practiceName, timezone, cancellationDeadlineHours, retentionYears, sessionTimeoutMinutes`; `getSettings()` also called by patient pages | `GET/PUT /settings` ADMIN only: `practiceName, practiceAddress, practicePhone, practiceTaxId, invoiceFooter`; PUT replaces all five | Different model; patients get 403 | FE defect | M2 | Use the five backend fields; never call `/settings` from patient pages (the practice phone for patients comes from `VITE_PRACTICE_PHONE`, B-03) | Admin saves the five fields; patient pages make no `/settings` call |
| G-11 | Reminder rules | `GET/PUT /api/admin/reminder-rules` (delay, EMAIL/SMS) | Not configurable: one e-mail reminder 24 h before (Phase 5); SMS reminders are out of scope | Feature does not exist | FE defect | M2 | Remove the reminder-rules UI | No call to `reminder-rules` remains |
| G-12 | Audit log | `GET /api/admin/audit?action&actor&patientId&limit`; fields `actorName, entityType, success, details` | `GET /audit?from&to&patientId&actorId&action&targetType&page&size` (ADMIN), paged `{occurredAt, actorId, actorRole, action, targetType, targetId, patientId}`, metadata only; the consultation itself is audited | Path, filters, fields, paging | FE defect | M2 | Rebuild on `/audit` | Admin filters by period and patient; no names or content shown |
| G-13 | Doctors, assignments, account linking | `GET /api/doctors` expects `userId, defaultFee, active`; own doctor found by `userId`; no assignment UI; no account-linking queue | `GET /doctors` `[{id, firstName, lastName, specialty, appointmentDurationMinutes}]` (id = the doctor's user id); `GET/PUT /doctors/me`; `{doctor}` = id or `me`; `/assignments` (ADMIN); `/admin/patients`, `/patient-links` queue (ADMIN) | Missing fields; missing admin features | FE defect | M2 | Use `/doctors/me`; add the assignment and patient-link screens | Admin assigns a doctor to a patient and resolves a pending account |

**Patients**

| Id | Feature | Frontend | Backend | Difference | Class | Owner | Correction | Acceptance |
|---|---|---|---|---|---|---|---|---|
| G-14 | Patient files (staff) | `Patients.tsx`: `GET /api/patients?q` for doctor and secretary (array); fields `dateOfBirth, gender, address, emergencyContact, nationalIdMasked, anonymized, phoneVerified, userId`; create without consent; no duplicate flow; no archive | Secretary: `GET /patients?q&active&page&size` (paged), `POST /patients` with `consentRecorded: true`, `confirmDuplicate?`, `PUT /patients/{id}`, `PATCH /patients/{id}/active`; doctor: `GET /doctors/me/patients` (paged); fields `fileNumber, birthDate, phone, email, addressLine, city, postalCode, active, linked, createdAt, updatedAt` (view depends on role) | Model, endpoints, role views, consent and duplicate rules | FE defect | M2 | Rebuild list, form and detail on the role views of `api-phase2.md` | Secretary creates a file (consent box), handles DUPLICATE_PATIENT, archives/restores; doctor sees only authorized patients |
| G-15 | Patient's own profile | `Profile` edits through `PUT /api/patients/{id}` (secretary-only endpoint) | `GET/PUT /patients/me` (`phone, addressLine, city, postalCode`); 409 `PATIENT_PROFILE_PENDING` | Wrong endpoint (403); verification badge shown on the file phone | FE defect | M2 | Use `/patients/me`; show the pending-profile message; label the phone as the practice's contact number, without verification status (B-02) | Patient edits contact details; pending account sees "dossier en cours de vérification" |

**Scheduling**

| Id | Feature | Frontend | Backend | Difference | Class | Owner | Correction | Acceptance |
|---|---|---|---|---|---|---|---|---|
| G-16 | Appointment types and slots | `BookAppointment`, `SlotPicker`, `Agenda`, `Availability`, `Home`, `Invoices` use `GET /api/appointment-types` (name, duration, price, colour); slots `?typeId&from=YYYY-MM-DD&days` | No appointment types: duration is per doctor (`appointmentDurationMinutes`); `GET /doctors/{doctor}/slots?from&to` with **ISO instants with offset**, range ≤ 31 days → `[{start, end}]` | Concept and parameters do not exist | FE defect | M2 | Remove appointment types everywhere; request slots by instant range | Week view shows the doctor's slots; no `appointment-types` call remains |
| G-17 | Booking and appointment view | `POST /api/appointments {doctorId, typeId, start, patientId?}`; view `patientName, doctorName, typeId, typeName, channel, tags, cancellationReason`; statuses `SCHEDULED, CONFIRMED, COMPLETED, CANCELLED, NO_SHOW`; staff "Confirm" step | `POST /appointments`: patient `{doctorId, startAt}`, secretary `{doctorId, patientId, startAt}`, doctor `{patientId, startAt}` → 201; view `{id, start, end, status, doctor{id, firstName, lastName, specialty}, patient{…} (staff only)}`; statuses **`CONFIRME, TERMINE, ABSENT, ANNULE`** (`PLANIFIE` never created): every booking is already confirmed | Body, view, enum values, no confirm step | FE defect | M2 | Map the French enums; remove `typeName/channel/tags/cancellationReason`; remove "Confirm" | Booking returns 201 `CONFIRME`; SLOT_CONFLICT refreshes the slots |
| G-18 | Patient cancellation (24 h) and rescheduling | `MyAppointments.tsx`: patients **cancel and reschedule** until a configurable `cancellationDeadlineHours` read from `GET /settings` (403 for patients; default 24 used); cancel = `POST /api/appointments/{id}/cancel`; reschedule = `POST …/reschedule`; mock error 422 `DEADLINE_PASSED`; `PatientHome.tsx` and `BookAppointment.tsx` promise cancellation **or rescheduling** online | **Rule of 23 nov. 2026**: a patient cancels their **own** appointment (whoever booked it) until **24 h before the start, inclusive**: `PATCH /appointments/{id}/status {status: "ANNULE"}` → 200 patient view; less than 24 h or after the start → 409 **`CANCELLATION_TOO_LATE`** + `cancellableUntil`; cancelled/done/absent → 409 `INVALID_STATUS_TRANSITION`; other target → 403; another patient's appointment → 404. The limit is fixed (no setting) and computed on instants. **Patients still cannot reschedule** (`PATCH …/reschedule` → 403) | Wrong endpoint and method, deadline source and value, error code; rescheduling exposed to patients | FE defect | M2 | "Annuler" for own `CONFIRME` appointments while `now ≤ start − 24 h`, with confirmation; handle 409 `CANCELLATION_TOO_LATE`; remove patient rescheduling; after the limit show "appelez le cabinet" with the number from `VITE_PRACTICE_PHONE` (B-03) | (1) 3 days ahead: button shown, confirmation, 200, status Annulé, cancellation e-mail. (2) 23 h ahead: no button, call-the-practice text. (3) Page left open past the limit: click → message from `CANCELLATION_TOO_LATE`, list reloaded. (4) No reschedule action for patients. (5) Same result with the PC in another time zone. (6) Booking limit: the patient is offered slots up to 90 days ahead only. (7) Visibility: an appointment booked by the staff 300 days ahead (up to 365) is listed and can be cancelled by the patient. (8) Account not linked to a file: pending-profile message, one "upcoming" call only |
| G-19 | Agenda and appointment actions | `GET /api/appointments?from&to&doctorId` with `YYYY-MM-DD` dates; `/api/appointments/mine`; `POST …/cancel {reason}`; `POST …/reschedule {start}`; `PATCH …/status`; admin read-only agenda; FullCalendar without `timeZone` | `GET /appointments?from&to` (ISO instants, ≤ 62 days, list) `&doctorId&patientId&status` for patient (own), doctor (own), secretary (all); **admin 403**; cancel = `PATCH /appointments/{id}/status {status: "ANNULE"}` (staff: any time before start; patients: see G-18; no reason field); `TERMINE`/`ABSENT` after start; `PATCH /appointments/{id}/reschedule {startAt, doctorId?}` (doctor: time only); `GET /appointments/{id}/history`; FullCalendar `timeZone: 'Africa/Tunis'` | Paths, methods, bodies, ranges, admin access, time zone | FE defect | M2 | Rebuild agenda calls; remove admin agenda; set the calendar time zone | Secretary cancels before start, marks TERMINE/ABSENT after start; admin has no agenda menu; times identical on a machine set to another time zone; appointments outside 07:00–20:00 visible in the day and week views |
| G-20 | Working hours and unavailability | `Availability.tsx`: one row per day with `breakStart/breakEnd`; time off with `reason`, whole days; `GET/PUT /api/doctors/{id}/availability`, `/time-off`; doctor only | `GET/PUT /doctors/{doctor}/working-hours` `[{dayOfWeek, startTime, endTime}]` (several intervals per day; breaks are gaps); `GET /doctors/{doctor}/unavailabilities?from&to`, `POST …/unavailabilities/preview`, `POST …/unavailabilities {startAt, endAt}` (409 `UNAVAILABILITY_CONFLICT` + `conflictingAppointments`), `DELETE …/{id}`; no reason (data minimisation); doctor (own) **and secretary** | Model, paths, conflict workflow, secretary access | FE defect | M2 | Interval editor; preview-then-save conflict workflow; secretary can manage a chosen doctor | A conflicting unavailability lists the appointments; saved after they are moved |

**Medical records**

| Id | Feature | Frontend | Backend | Difference | Class | Owner | Correction | Acceptance |
|---|---|---|---|---|---|---|---|---|
| G-21 | Medical record | `PatientDetail` `RecordTab`: one editable record `bloodType, allergies, medicalHistory, chronicConditions` via `GET/PUT /api/patients/{id}/medical-record` | `GET /patients/{id}/medical-record` = aggregate `{patientId, historyEntries[], consultations[], prescriptions[], documents[]}`; history entries `{category, content, status}` with `POST /patients/{id}/history-entries`, `PUT /history-entries/{id}`, revisions; categories `ALLERGY, MEDICAL_ANTECEDENT, SURGICAL_ANTECEDENT, FAMILY_ANTECEDENT, TREATMENT, OTHER`; no PUT on the record | Different model | FE defect | M2 | Replace the record form by a history-entry list and editor | Doctor adds an ALLERGY entry, sets an entry INACTIVE, sees revisions |
| G-22 | Consultations and prescriptions | One-step consultation with an embedded `prescription {instructions, items[{medication, dosage, frequency, durationDays}]}`; field `date`; toast says the appointment is marked completed | `POST /patients/{id}/consultations` creates a **DRAFT** `{appointmentId?, consultedAt?, reason?, notes?, diagnosis?, patientSummary?}`; `PUT` (author's draft), `POST /consultations/{id}/finalize`, addenda, revisions; prescriptions **separate**: `POST /consultations/{id}/prescriptions {items:[{medication, dosage?, frequency?, duration?, instructions?}]}` (author), `PATCH /prescriptions/{id}/cancel`; a consultation does **not** change the appointment status | Lifecycle, fields, prescription model, wrong user message | FE defect | M2 | Draft → finalize workflow with addenda; separate prescription form; set `TERMINE` through the agenda | A finalized consultation cannot be edited (409 CONSULTATION_FINALIZED); an addendum appears; a prescription is cancelled, not deleted |
| G-23 | Medical documents | Upload `file, category, shareWithPatient`; categories `LAB_RESULT, SCAN, REPORT, OTHER`; field `fileName`; download button disabled | Multipart `file, category, title` (≤ 200); categories `LAB_RESULT, IMAGING, REPORT, PRESCRIPTION_SCAN, OTHER`; PDF/JPEG/PNG ≤ 10 MB detected by content; view `title, originalFilename, …, status`; download `GET /documents/{id}/content` (doctor) with the Authorization header; `PATCH …/withdraw`; no sharing flag | Parts, enum, fields, download | FE defect | M2 | Add `title`, fix categories, remove sharing, implement authenticated blob download and withdraw | Upload a PDF, download it, withdraw it; a 12 MB file is refused client-side and with 413 server-side |
| G-24 | Patient's own health record | `MyHealth.tsx` calls the doctor endpoints `/api/patients/{id}/medical-record` and `/consultations` with the patient's own id, and `/api/documents/mine` | Patient endpoints: `/patients/me/medical-record`, `/patients/me/history-entries`, `/patients/me/consultations` (paged, finalized only, no notes), `/patients/me/prescriptions`, `/patients/me/documents` (+ upload, withdraw own, content), `/patients/me/access-log` | Wrong endpoints (403); missing upload and access log | FE defect | M2 | Rebuild on `/patients/me/*` | Patient sees finalized consultations without clinical notes, downloads a document, sees who accessed the record |

**Notifications**

| Id | Feature | Frontend | Backend | Difference | Class | Owner | Correction | Acceptance |
|---|---|---|---|---|---|---|---|---|
| G-26 | E-mail follow-up | `Notifications.tsx` (secretary **and admin**): array with `channel (EMAIL/SMS), recipient, patientName, retryCount, lastError`; types `CONFIRMATION, REMINDER, FOLLOW_UP, CANCELLATION, WAITING_LIST, RECEIPT`; statuses `PENDING, SENT, FAILED`; no resend | `GET /notifications?status&from&to&page&size` **SECRETARY only** (paged `NotificationListItem`); `GET /appointments/{id}/notifications` (secretary, doctor own); `POST /notifications/{id}/resend` (201 / 200 / 409 `NOTIFICATION_NOT_RESENDABLE`); types `APPOINTMENT_BOOKED, APPOINTMENT_CANCELLED, APPOINTMENT_RESCHEDULED, APPOINTMENT_REMINDER`; statuses + `SENDING, SKIPPED, CANCELLED`; e-mail addresses never returned | Role, model, enums, missing resend | FE defect | M2 | Rebuild the page; add resend and the per-appointment panel; remove admin access and SMS | Secretary resends a FAILED e-mail; admin has no notifications menu |

**Billing and payments**

| Id | Feature | Frontend | Backend | Difference | Class | Owner | Correction | Acceptance |
|---|---|---|---|---|---|---|---|---|
| G-27 | Invoices | `Invoices.tsx`: free invoice `{patientId, doctorId, lines[{description, quantity, unitPrice}], dueInDays}`; statuses `DRAFT, SENT, PAID, PARTIALLY_PAID, OVERDUE, CANCELLED`; `dueDate`; doctors and admins use the page; doctors create and issue | Secretary only: `POST /invoices {appointmentId (TERMINE), lines[{itemId, quantity, unitPrice?}]}` with the price list `GET /billing/items`; `PUT /invoices/{id}` (draft lines), `/issue`, `/cancel {reason}`; statuses `DRAFT, ISSUED, PAID, CANCELLED` + `paymentState UNPAID / PARTIALLY_PAID / PAID`; no due date; **doctors: 403 on billing**; admins: price list, ledger, alerts, corrections, export only (no invoice access) | Model, statuses, roles | FE defect | M2 | Rebuild invoice creation from a completed appointment; restrict roles | Secretary invoices a TERMINE appointment, issues `F-2026-…`; a doctor sees no billing menu |
| G-28 | Desk payments | `POST /api/invoices/{id}/payments {amount (number), method CASH/CARD/TRANSFER}` | Header **`Idempotency-Key: <UUID>`**; body `{method: CASH/CHEQUE/CARD_TERMINAL/BANK_TRANSFER, amount: "45.500", paidAt?, reference?}` → 201 `PaymentView` (200 on repeat); errors `INVALID_AMOUNT`, `AMOUNT_EXCEEDS_BALANCE` (+`balance`), `CARD_NUMBER_NOT_ALLOWED`, `ONLINE_PAYMENT_IN_PROGRESS` (+`Retry-After`), `PAYMENT_ALERT_UNRESOLVED`; receipt `GET /payments/{id}/receipt` | Header, enum, amount type, errors | FE defect | M2 | New UUID per form submission, reused on retry; string amount; reference field without card numbers | A double-submitted payment creates one payment; a card-like reference is refused |
| G-29 | Patient invoices and Stripe | `MyInvoices.tsx`: `GET /api/invoices/mine`; `POST /api/invoices/{id}/checkout`; return `/patient/invoices?payment=success|failed|cancelled`; payment statuses `PENDING/SUCCEEDED/FAILED/REFUNDED` | `GET /patients/me/invoices`, `GET /patients/me/invoices/{id}` (`onlinePaymentAvailable`, `onlinePaymentUnavailableReason`, `paymentInProgress`, `balance`); `POST /patients/me/invoices/{id}/checkout → {checkoutUrl}`; return route **`/patient/invoices/{invoiceId}?checkout=success|cancel`**; poll after `checkout=success` only (after `cancel`, the abandoned attempt keeps `paymentInProgress` true and can be resumed); only the webhook credits | Paths, return route, state model | FE defect | M2 | Add the `/patient/invoices/:id` route with `checkout` handling and polling | Stripe test payment ends on the invoice page, shows "vérification", then PAID; after a cancellation on Stripe the patient can pay again at once, without polling |
| G-30 | Money | Amounts are JavaScript `number`s; balances computed as `total - paid`, `Math.round(...*1000)/1000` | Amounts are **decimal strings** with exact scale (`"120.000"` TND, `"120.00"` USD); `balance` provided; inputs at most 3 decimals | Float arithmetic on money; wrong types | FE defect | M2 | Keep strings; display as received; use `balance`; never compute money in floating point | `"0.100" + "0.200"` style amounts display exactly; no `NaN` or rounding drift |
| G-31 | PDF and CSV downloads | `invoicePrint.ts`: `window.open(apiUrl + "/api/invoices/{id}/pdf")` (no token); patient uses the same path | Downloads require `Authorization`; staff `GET /invoices/{id}/pdf`, patient `GET /patients/me/invoices/{id}/pdf`, receipts, `/billing/export`, `/reporting/export` (`Content-Disposition` exposed) | Unauthenticated URL; wrong patient path | FE defect | M2 | `fetch` with the token → blob → object URL / download | Secretary and patient download the PDF; the token never appears in a URL |

**Reporting, assistants and scope**

| Id | Feature | Frontend | Backend | Difference | Class | Owner | Correction | Acceptance |
|---|---|---|---|---|---|---|---|---|
| G-32 | In-app analytics and KPIs | `Analytics.tsx` (doctor, admin), `Dashboard.tsx` KPI tiles (`GET /api/analytics/kpis`), Metabase **iframe** from `VITE_METABASE_DASHBOARD_URL` (public or signed link) | Decision **D1**: no React analytics pages; all dashboards in **Metabase** (ADMIN, DOCTOR own, SECRETARY own), each person with their own Metabase account; **public sharing and embedding are disabled** (check C9); no `/kpis` endpoint; admin CSV via `GET /reporting/datasets`, `/reporting/export` | Forbidden page and embedding; nonexistent endpoint | Requirement (decided: D1) → FE defect | M2 | Remove analytics page, KPI tiles and iframe; add a "Statistiques (Metabase)" link opening Metabase in a new tab; optional admin CSV export screen | No `kpis` call, no iframe; the link opens Metabase's own login |
| G-33 | AI assistants | `HelpAssistant` (every page, visitors included) → `POST /api/assistant/help`; `AnalyticsAssistant`, `AssistantPage` → `/api/assistant/ask`; `VITE_ASSISTANT_LIVE=true` by default (calls the backend even in mock mode); dev tokens `VITE_DEV_TOKEN_*` | No assistant endpoint. Project scope: the AI assistant is **deferred**; if ever approved it must use aggregates only and predefined functions | Feature outside approved scope; calls fail | Requirement | M4 to obtain the decision; M2 to disable | Disable and hide both assistants (default off) unless the team obtains approval; never ship dev tokens | No `/assistant` request in the network log; no dev token in the built bundle |
| G-34 | GDPR consents and requests | `PrivacyConsent`: `GET/PUT /api/patients/me/consents` (data processing, e-mail and SMS reminders); export/erasure requests `/api/patients/me/privacy-requests`, staff `/api/privacy-requests` | Consent is recorded at registration (`consent`) and by the secretary (`consentRecorded`), with policy version and history; no consent-management or data-request endpoints; SMS reminders out of scope; retention policy in `backend/docs/data-retention.md` | No backend; requirement not confirmed | Requirement | M4 to obtain the decision; M1 only if approved | Hide the privacy-request and consent toggles until decided; keep a static privacy notice | Decision recorded; no call to nonexistent endpoints |
| G-35 | Removed-scope remnants | SMS channel and SMS reminders, `WAITING_LIST`, `FOLLOW_UP`, `RECEIPT` notification types, `REFUNDED` payment status, the *configurable* cancellation deadline setting (the 24-hour limit of G-18 is fixed in the backend), emergency contact, national ID, gender | Removed or never approved: SMS reminders, waiting list, refunds; data minimisation on the patient file | Dead or misleading features | Requirement (decided) → FE defect | M2 | Remove them from types, mock and UI | No SMS, waiting list or refund wording remains |

### 5.3 UI and user experience (P3)

| Id | Feature | Frontend | Backend | Difference | Class | Owner | Correction | Acceptance |
|---|---|---|---|---|---|---|---|---|
| G-25 | Role menus and tabs | `AppLayout.tsx` NAV: admin sees Agenda, Invoices, Notifications; doctor sees Invoices; secretary has no Availability; `PatientDetail` shows locked medical tabs to secretaries (and calls the API), "Edit file" to doctors, an Invoices tab to doctors | Admin: no appointments, no invoices (metadata pages only), no notifications; doctor: no billing, no patient edit; secretary: may manage working hours and unavailability; `api-phase4.md` rule 1: do not show medical menus to secretaries and admins | Menus lead to 403 pages; secretaries trigger audited 403s | FE defect | M2 | Role-based menus and tabs per §6 of the M2 handoff | Each role sees only menus whose calls succeed |
| G-36 | Missing screens | – | Endpoints with no screen: assignments, patient-link queue, price list, payments ledger, payment corrections, billing alerts and resolution, billing CSV export, reporting CSV export, notification resend, appointment history, consultation revisions/addenda, prescriptions, document withdraw, patient access log, patient document upload, account screen (`/users/me`, password, phone) | Coverage | FE defect | M2 | Add the screens listed in the M2 handoff | Every backend capability for a role is reachable from that role's UI |
| G-37 | Wording and texts | English UI; generic messages | Backend docs give required French wordings (login hint, pending profile, unavailable online payment, payment under review, staff setup) and the French enum labels; e-mails are French | Inconsistent language for users | FE defect | M2 | Use the documented French texts and labels | Wording checklist in the M2 handoff ticked |

### 5.4 Validation and error handling (P4)

| Id | Feature | Frontend | Backend | Difference | Class | Owner | Correction | Acceptance |
|---|---|---|---|---|---|---|---|---|
| G-04 | Error body | `http.ts`: `fieldErrors?: Record<string, string>` from `body.errors` | `errors` is an **array** `[{field, message}]` (problem+json, `api-conventions.md`) | Field errors never displayed | FE defect | M2 | Convert the array to a map | A registration with a weak password shows the message under the password field |
| G-38 | Code-based handling | Several screens show `detail`; handle obsolete codes (`ACCOUNT_LOCKED`, `DEADLINE_PASSED` — replaced by 409 `CANCELLATION_TOO_LATE`, `LAST_ADMIN`, `INVALID_PHONE_TOKEN`) | Switch on `code` (stable); full list in `api-conventions.md`; 401 = session over; 404 = also "not in your scope" | Missing and obsolete codes | FE defect | M2 | Central error mapping per the M2 handoff §4 | Every code of `api-conventions.md` has a defined UI behaviour |
| G-39 | Dates, time zone, enums | Date keys `YYYY-MM-DD` sent where instants are required; FullCalendar uses the browser zone; `dateOfBirth`; English enums | Instants ISO-8601 with offset in requests, UTC in responses; dates `YYYY-MM-DD` only for birth and service dates and export periods; practice zone Africa/Tunis; French appointment enums | Wrong formats | FE defect | M2 | Format helpers per the M2 handoff §3 | Same agenda display under two different machine time zones |
| G-40 | Pagination | Every list is an array | Verified table in `backend/docs/api-conventions.md` "Lists: paged vs plain arrays" (B-01, resolved): **Page** `{content, page, size, totalElements, totalPages}` (size default 20, max 100) for users, patients, doctor's patients, admin patients, patient links, assignments, consultations, prescriptions, documents (doctor and patient), notifications, invoices, ledger; **Audit page** `{content, page, size, totalElements}` without `totalPages` (size default 50, max 200) for `/audit` and `/patients/me/access-log`; **plain arrays** for doctors, slots, working hours, unavailabilities, appointments, appointment history and notifications, history entries (doctor and patient), history and consultation revisions, price list, alerts, patient invoices, reporting datasets | Lists show nothing or the wrong data | FE defect | M2 | Paged list component handling both page shapes; arrays used as they are | Lists show page counts (audit pages: computed from `totalElements`) and load the next page; `size` above the maximum is never sent |

### 5.5 Backend documentation and decisions

All three items are **resolved** (23 nov. 2026). No backend code or schema changed.

| Id | Feature | Finding | Resolution | Where | Status |
|---|---|---|---|---|---|
| B-01 | List formats | `api-conventions.md` said "Lists are paged" in general, but many endpoints return arrays; phase list stopped at `api-phase6.md` | Complete table of the 17 paged endpoints (two shapes: Page, and Audit page without `totalPages`, with `size` default/max) and the 15 plain-array endpoints, verified against the controllers and `/v3/api-docs`; phase list up to `api-phase7.md` | `backend/docs/api-conventions.md` "Lists: paged vs plain arrays" | Resolved (M1) |
| B-02 | Two phone numbers | Account phone and patient-file phone were separate in the code, but undocumented for the frontend | Decision: they stay **separate and independent**. Account phone (`User.phone`): the account's number, the only one verified by Firebase OTP. Patient-file phone: managed by the secretary (and by the patient in their own contact details), used by the practice to contact the patient, never verified. Changing one never changes the other; a file created automatically at e-mail verification starts with the registration phone (one-time copy) | `api-phase1.md` "Two phone numbers", `api-phase2.md` rule 8, `decisions.md` | Resolved (decision; M1 docs) |
| B-03 | Practice contact for patients | Patients must call the practice to move an appointment, or to cancel after the 24-hour limit, but `/settings` is ADMIN only | Decision: **no backend endpoint**. The frontend shows the public build-time variable **`VITE_PRACTICE_PHONE`** (no number stored in the repository; set per environment) | `frontend/.env.example`, `api-phase3.md` rule 5, `decisions.md` | Resolved (decision) |

## 6. Recommended order and dependencies

```
Step 0  (now)        M4: decisions G-33 and G-34 with the team (B-01, B-02, B-03: done)
Step 1  P1           M2: G-01, G-02, G-03, G-05, G-04, G-40 (+ G-39 helpers)
                     M3: contract and security test suite against the backend (no frontend dependency)
                     M4: integration environment (backend dev profile, frontend live, Mailpit, Stripe CLI, Metabase)
Step 2  P2 by module M2: account/auth (G-06..G-08) → admin (G-09..G-13) → patients (G-14, G-15)
                     → scheduling (G-16..G-20) → notifications (G-26) → medical (G-21..G-24)
                     → billing (G-27..G-31) → reporting link (G-32) → scope clean-up (G-33..G-35)
                     M4: E2E for each module as soon as it is merged
Step 3  P3, P4       M2: G-25, G-36, G-37, G-38
Step 4  P5           M4: full E2E regression per role; M3: security regression; M1: support
Step 5  P6           M4 leads acceptance; all members sign off
```

Dependencies:
* Every M2 module depends on **Step 1** (the client must reach the backend).
* G-33 and G-34 depend on the team decisions (M4). G-32 and G-35 follow decisions already taken. G-08, G-15, G-18 and
  G-40 no longer wait for anything: B-01, B-02 and B-03 are resolved.
* M4 E2E for a module depends on the M2 work for that module; M3 contract tests depend on nothing in the frontend.
* No backend change is required for Steps 1–3. If G-33 or G-34 lead to new backend work, it goes through an approved
  plan first (M1).

## 7. Information that could not be verified

* **Requirements**: the cahier des charges is not in the repository. The frontend's references (`FR-1.2`, `CDC 3.4`,
  `AC-5`, …) and features such as GDPR export/erasure requests or reminder rules could not be checked against it.
  Backend scope was taken from the approved plans and project decisions.
* **Frontend tests**: not executed (no `node_modules`). The 38 tests target the mock and the assistants; they will need
  rework (see the M2 and M4 handoffs).
* **Runtime behaviour**: CORS, Firebase and Stripe findings are read from code and configuration, not observed in a
  browser.
* **Launcher**: `frontend/README.md` refers to `launch/Start app.bat`, Ollama and an assistant backend; none of these
  exist in this repository.
