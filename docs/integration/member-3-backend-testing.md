# Member 3 — backend API contract and security testing

Audience: Member 3 (liaison and backend testing). Ids refer to `frontend-backend-gap-analysis.md`.

## 1. Goal

Prove, independently of the frontend, that the backend contract the frontend will now follow is exactly what the
backend does: endpoints, payloads, enums, paging, validation, authorization, business rules and security. Your results
are the reference Member 2 and Member 4 rely on. This work has **no dependency on the frontend** and can start at once.

## 2. Sources and environment

* Contract: `backend/docs/api-conventions.md`, `auth.md`, `api-phase1.md` … `api-phase7.md`; Swagger
  `http://localhost:8080/swagger-ui.html` and `/v3/api-docs` (`dev` profile). Rules: `backend/docs/security.md`,
  `decisions.md`, `reporting.md`.
* Environment: the development stack (`backend/docker-compose.dev.yml`: PostgreSQL + Mailpit; Metabase with
  `--profile metabase`), backend started with `dev,local`. **Never** a production database or live Stripe keys
  (the backend refuses live keys).
* Data: synthetic only. Create accounts through the API (`POST /auth/register`, `POST /users`); optional development
  seed `backend/docker/demo/seed-demo.sql` (see `reporting.md` §7). No real names, phones or e-mails.
* Tooling: any HTTP test tool that can be versioned and replayed (for example a Postman collection run with Newman).
  Keep tokens in tool variables, never in committed files.

## 3. Contract tests (P1–P2)

For each endpoint of `api-phase1.md` … `api-phase7.md`:
1. Path, method, success status (201 + `Location` for creations, 204 for actions without body, 202 for deliberately
   uninformative requests).
2. Request field names and types exactly as documented (e.g. `birthDate`, `consent`, `startAt`, `consentRecorded`,
   `Idempotency-Key`).
3. Response field names, nullability and enum values; role-dependent views (`GET /patients/{id}` as secretary, doctor,
   patient, admin; appointment views by role).
4. Paged vs array responses: the table "Lists: paged vs plain arrays" in `api-conventions.md` (B-01, resolved and
   verified by Member 1 against the code and `/v3/api-docs`) is the expectation. Check it black-box for every listed
   endpoint: the shape (Page with `totalPages`; Audit page **without** `totalPages` for `/audit` and
   `/patients/me/access-log`; plain array), the `size` default (20, or 50 for the two audit pages) and maximum (100, or
   200), and that `size` above the maximum or a negative `page` answers 400 `VALIDATION_FAILED`. Report any difference
   to Member 1.
5. Formats: instants ISO-8601 UTC in responses, instants with offset accepted in requests; dates `YYYY-MM-DD`; money as
   decimal strings with exact scale (`"120.000"`, USD `"120.00"`).
6. Swagger vs documentation vs observed behaviour: any mismatch is a documentation defect for Member 1.

Priority endpoints (they unblock the frontend first): `/auth/*`, `/users/me`, `/doctors`, `/doctors/me`,
`/doctors/{doctor}/slots`, `/appointments`, `/patients`, `/patients/me`.

## 4. Authorization matrix (P2)

Test every cell; expected status in brackets. "own" = the caller's own data; "auth." = doctor authorized for the
patient (active assignment or a PLANIFIE/CONFIRME/TERMINE appointment).

| Endpoint group | PATIENT | DOCTOR | SECRETARY | ADMIN | No token |
|---|---|---|---|---|---|
| `/users` (admin user management) | 403 | 403 | 403 | 200 | 401 |
| `/users/me`, `/users/me/password` | 200 | 200 | 200 | 200 | 401 |
| `/settings` | 403 | 403 | 403 | 200 | 401 |
| `/audit` | 403 | 403 | 403 | 200 | 401 |
| `/assignments`, `/admin/patients`, `/patient-links` | 403 | 403 | 403 | 200 | 401 |
| `GET /patients`, `POST/PUT /patients`, `PATCH …/active` | 403 | 403 | 200/201 | 403 | 401 |
| `GET /patients/{id}` | own 200, other 404 | auth. 200, else 404 | 200 | 403 | 401 |
| `/patients/me` | 200 (409 if pending) | 403 | 403 | 403 | 401 |
| `/doctors/me/patients` | 403 | 200 | 403 | 403 | 401 |
| `/appointments` GET | own | own agenda | all | **403** | 401 |
| `POST /appointments` | own | auth. patients | 201 | 403 | 401 |
| `PATCH /appointments/{id}/status` | own + `ANNULE` + ≥ 24 h before start: 200; < 24 h or started: 409 `CANCELLATION_TOO_LATE`; other target: 403; other patient's: 404 | own | 200 | 403 | 401 |
| `PATCH /appointments/{id}/reschedule` | **403** (unchanged) | own | 200 | 403 | 401 |
| `/doctors/{doctor}/working-hours`, `/unavailabilities` | 403 | own (`me`), other 404 | 200 | 403 | 401 |
| `/doctors/{doctor}/slots` | 200 | 200 | 200 | 403 | 401 |
| Medical doctor endpoints (`/patients/{id}/medical-record`, consultations, prescriptions, documents, history) | 403 | auth. 200, else 404 | **403** | **403** | 401 |
| `/patients/me/medical-record`, `/consultations`, `/documents`, `/access-log` | 200 | 403 | 403 | 403 | 401 |
| `/notifications`, `/notifications/{id}/resend` | 403 | 403 | 200 | **403** | 401 |
| `/appointments/{id}/notifications` | 403 | own 200, else 404 | 200 | 403 | 401 |
| `/invoices/**`, `/payments/{id}/receipt` | 403 | **403** | 200 | **403** | 401 |
| `/billing/items` GET | 403 | 403 | 200 | 200 | 401 |
| `/billing/items` POST/PUT, `/billing/payments`, `/payments/{id}/corrections`, `/billing/alerts/{id}/resolve` | 403 | 403 | 403 | 200 | 401 |
| `/billing/alerts` GET, `/billing/export` | 403 | 403 | 200 | 200 | 401 |
| `/patients/me/invoices/**`, `/patients/me/payments/{id}/receipt` | own; other patient's 404 | 403 | 403 | 403 | 401 |
| `/reporting/datasets`, `/reporting/export` | 403 | 403 | 403 | 200 | 401 |

Also: an unknown URL without a token answers 401 (not 404); a pending forced password change answers 403
`PASSWORD_CHANGE_REQUIRED` everywhere except `GET /users/me` and `PUT /users/me/password`.

## 5. Validation and business rules (P2–P4)

| Area | Cases (expected code) |
|---|---|
| Registration | password 9 chars / no digit / no letter (400 `VALIDATION_FAILED`); `consent` false (400); existing e-mail (202, no disclosure); `birthDate` future or < 1900 (400) |
| Two phone numbers (B-02) | Register a patient with phone A; after e-mail verification creates a **new** file, `GET /patients/me` phone = A (one-time copy). Then: `PUT /users/me {phone: B}` → `GET /patients/me` still A; `PUT /patients/me {phone: C}` → `GET /users/me` still B; secretary `PUT /patients/{id}` phone D → account still B. Account phone verified via `POST /auth/phone/verify` → `phoneVerified: true`; changing the **file** phone leaves `phoneVerified` true; changing the **account** phone resets it to false. A patient account linked to an **existing** file keeps the file's phone (nothing copied). Patient views never contain a verification flag for the file phone |
| Login | wrong password, unknown e-mail, locked account → identical 401 `INVALID_CREDENTIALS`; 5 failures → locked 15 min; correct password + unverified → 403 `EMAIL_NOT_VERIFIED`; disabled → 403 `ACCOUNT_DISABLED` |
| Sessions | password change returns a new token, old one 401; reset ends all sessions; disabling ends sessions at once; re-enabling does not revive old tokens; role change effective on the next request |
| Patients | missing `consentRecorded` (400); duplicate (409 `DUPLICATE_PATIENT` + `duplicateFileNumbers`, then `confirmDuplicate: true` → 201); archived patient cannot be booked (409 `CONFLICT`) |
| Booking | off-grid or outside hours (409 `SLOT_UNAVAILABLE`); concurrent booking of one slot (one 201, one 409 `SLOT_CONFLICT`); patient overlap (409 `PATIENT_OVERLAP`); patient window (< now + 2 h, > 90 days → 409); pending profile (409 `PATIENT_PROFILE_PENDING`) |
| Status | `ANNULE` after start, `TERMINE` before start (409 `INVALID_STATUS_TRANSITION`); reschedule of a non-CONFIRME appointment (409) |
| Patient cancellation (rule of 23 nov. 2026) | Own appointment booked by the secretary and one booked by the patient, 3 days ahead → 200 `ANNULE` (patient view, no `patient` field). **Boundary**: at exactly start − 24 h → 200; at start − 24 h + 1 s → 409 `CANCELLATION_TOO_LATE` with `cancellableUntil` = start − 24 h (ISO UTC); 23 h, 1 h, at the start, after the start → 409 `CANCELLATION_TOO_LATE`. Another patient's appointment → 404, unchanged. Targets `TERMINE`, `ABSENT`, `CONFIRME`, `PLANIFIE` → 403 `ACCESS_DENIED`. Already `ANNULE` (cancelled by staff), `TERMINE`, `ABSENT` → 409 `INVALID_STATUS_TRANSITION`. Patient reschedule → 403. Staff inside the 24 h → 200 (unchanged); admin → 403. After a patient cancellation: one `STATUS_CHANGED` row in `GET /appointments/{id}/history` with `changedBy` = the patient's account id, one `APPOINTMENT_CANCELLED` e-mail (Mailpit), the pending reminder no longer sent, the slot bookable again. A refused cancellation changes nothing (status, history, e-mails). **Concurrency**: patient and secretary cancel at the same moment → exactly one 200 and one 409 `INVALID_STATUS_TRANSITION`, one history row, one e-mail. **Time zone**: the result does not depend on the offset written in the test tool or on the server/client zone (compare instants only) |
| Unavailability | overlapping appointments (409 `UNAVAILABILITY_CONFLICT` + `conflictingAppointments`); preview saves nothing |
| Medical | edit finalized consultation (409 `CONSULTATION_FINALIZED`); addendum on draft (409 `CONFLICT`); other author (403 `NOT_AUTHOR`); 10 MB + 1 byte (413); a `.exe` renamed `.pdf` (400 `DOCUMENT_TYPE_NOT_ALLOWED`); archived file upload (409 `MEDICAL_RECORD_READ_ONLY`); patient never receives `notes`, drafts or withdrawn documents |
| Notifications | resend of a non-FAILED or outdated e-mail (409 `NOTIFICATION_NOT_RESENDABLE`); double resend returns the same (200) |
| Billing | invoice for a non-TERMINE appointment (409 `APPOINTMENT_NOT_BILLABLE`); second invoice (409 `INVOICE_ALREADY_EXISTS`); amount with 4 decimals (400 `INVALID_AMOUNT`); over balance (409 `AMOUNT_EXCEEDS_BALANCE` + `balance`); card-like reference (400 `CARD_NUMBER_NOT_ALLOWED`); same `Idempotency-Key` twice (201 then 200, one payment); cancel with payments (409 `INVOICE_HAS_PAYMENTS`) |
| Stripe (test mode) | webhook without/with a wrong signature (400, nothing stored); checkout while an attempt is open (409 `ONLINE_PAYMENT_IN_PROGRESS` + `Retry-After`); balance below 0.500 TND (`onlinePaymentAvailable: false`, `BELOW_MINIMUM`) |
| Reporting export | unknown dataset or a scoped view name (400); 367-day period (400); period on a snapshot dataset (400); export logged in `reporting_export_log` and audited |

Note on the 24-hour boundary: a black-box test cannot stop the server clock. Book (as secretary) a slot whose start
is a few minutes more than 24 h ahead and cancel it as the patient immediately (200), and book one a few minutes less
than 24 h ahead (409 `CANCELLATION_TOO_LATE`); compare `cancellableUntil` with start − 24 h. The exact-instant cases
(= allowed, + 1 ms refused) are covered by `PatientCancellationIT` with a frozen clock: attach its result.

## 6. Security regression (P5)

* **CORS** (do not let it be widened by mistake): preflight from `http://localhost:5173` with `X-Requested-With` is
  refused; with `Authorization, Content-Type` it is allowed; no `Access-Control-Allow-Credentials: true`; an origin not
  in `APP_CORS_ALLOWED_ORIGINS` is refused.
* Tokens: missing, malformed, tampered signature, expired, token from before the last password change → 401
  `UNAUTHENTICATED` with `WWW-Authenticate: Bearer`, no detail on the reason.
* Errors: problem+json on every error; no stack trace, SQL or internal message in any 4xx/5xx body.
* Scope leaks: a doctor gets 404 (not 403) for a non-authorized patient; a patient gets 404 for another patient's
  invoice and for another patient's appointment (also when trying to cancel it); the 24-hour limit holds for direct
  API calls (no frontend involved); admins and secretaries get 403 on every medical endpoint; no endpoint returns another patient's data.
* Medical audit: each medical read and change adds an `audit_log` row (admin `GET /audit`, patient access log); a 403
  attempt on medical data is visible where documented.
* Downloads: `Content-Disposition: attachment` and `Cache-Control: no-store` (documented for medical documents and
  billing files); billing PDFs and CSV also send `X-Content-Type-Options: nosniff` (check whether medical document
  downloads do too and report the result to Member 1); a download URL without the `Authorization` header answers 401.
* Card data: no endpoint accepts or returns a card number; `reference` refuses card-like values.
* Reporting isolation (Phase 7): run the existing database tests (`ReportingIsolationIT`, `ReportingRevocationIT`) and the
  configuration check C1–C10 (`reporting.md` §5); as a doctor's Metabase account, another doctor's dashboard is refused.
* Secrets: no secret in responses, logs at INFO level, Swagger examples or error bodies.

## 7. Existing automated suites (run and attach the results)

```powershell
cd backend
mvn -B clean verify              # 86 unit + 316 integration tests (Docker required)
mvn -B verify -Pmetabase-it      # 6 tests with a real Metabase container
```
Last known result (23 nov. 2026, with the patient-cancellation rule, uncommitted on `phase-7-reporting`): all green.
The rule's own automated tests are `PatientCancellationPolicyTest` and `PatientCancellationIT`; your black-box cases
above must reach the same results independently. Attach the Surefire/Failsafe summaries to your report. Do not delete,
skip or weaken a test to obtain a green build.

## 8. Required evidence

For each test campaign (contract, authorization, validation, security):
1. A test report: date, backend commit, environment, number of cases run / passed / failed / blocked.
2. For each failure: endpoint, role, request (body without secrets), expected vs actual status/code/body, reproduction
   steps, classification proposal (backend defect, documentation defect, test error).
3. The replayable collection or scripts, with tokens and passwords as variables only.
4. The output of `mvn -B clean verify` and `-Pmetabase-it`.
5. The configuration-check output (`RESULT: PASS`, no key in the output).

No real personal data, tokens, passwords or API keys in any evidence. Use synthetic accounts only.

## 9. Dependencies and order

| Order | Work | Depends on |
|---|---|---|
| 1 | Contract tests for the priority endpoints (§3) | nothing |
| 2 | Black-box check of the paged/array table (B-01) and of the two-phone independence (B-02) | nothing; differences go to Member 1 |
| 3 | Authorization matrix (§4) | 1 |
| 4 | Validation and business rules (§5) | 1 |
| 5 | Security regression (§6) | 3 |
| 6 | Re-run 3–5 after every backend change and before acceptance | Member 1 fixes |

## 10. Acceptance criteria

- [ ] Every endpoint of `api-phase1.md` … `api-phase7.md` covered by at least one contract test.
- [ ] Authorization matrix fully executed; every cell matches.
- [ ] Every error code of `api-conventions.md` reproduced at least once or explained.
- [ ] Security regression executed with no open finding of high severity.
- [ ] Evidence package delivered (§8); defects classified with Member 1.
