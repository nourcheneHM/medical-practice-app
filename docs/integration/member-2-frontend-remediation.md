# Member 2 — frontend remediation

Audience: Member 2 (frontend developer). Ids `G-xx` and `B-xx` refer to `frontend-backend-gap-analysis.md`.

Read first: `backend/docs/api-conventions.md`, `auth.md`, `api-phase1.md` … `api-phase7.md`. The live contract is the
Swagger UI of the backend (`http://localhost:8080/swagger-ui.html`, `dev` profile). When this document and Swagger
disagree, tell Member 1: Swagger reflects the code.

## 0. Ground rules

* **The backend is the contract.** Do not ask for backend changes to fit an existing screen; adapt the screen. Requests
  for new backend capabilities go to Member 1 and need an approved plan.
* **Hiding is not security.** Keep the route guards for navigation, but every rule is enforced by the backend. Never
  compute access decisions from the JWT `role` claim beyond choosing menus.
* **No secrets in the frontend.** Every `VITE_*` value is compiled into the JavaScript bundle. Firebase Web settings are
  public identifiers (fine); tokens, API keys and passwords are not.
* **No medical content outside the medical screens**, never in logs, `console.*`, URLs, local storage or toasts.
* **Money is a string** (`"120.500"`), never a `number`.
* Work in the order of §9. Steps 1 and 2 are prerequisites for everything else.

## 1. Step 1 — make the client reach the backend (P1)

### G-01 Base URL and prefix
* **Files**: `frontend/.env.example`, `frontend/src/config.ts`, `frontend/src/services/live.ts`,
  `frontend/src/services/assistant.ts`, `frontend/src/utils/invoicePrint.ts`.
* **Now**: `VITE_API_URL=http://localhost:8081`; paths `/api/...`.
* **Correct**: `VITE_API_URL=http://localhost:8080`; every path starts with `/api/v1`.
* **Change**: in `config.ts` default `apiUrl` to `http://localhost:8080`; add `apiBase = apiUrl + "/api/v1"` and use it in
  `http()` so call sites pass `/doctors`, `/appointments`, …
* **Acceptance**: with the backend running (`mvn spring-boot:run "-Dspring-boot.run.profiles=dev,local"`), the login page
  reaches `POST /api/v1/auth/login`.

### G-02 CORS
* **File**: `frontend/src/services/http.ts`.
* **Now**: header `X-Requested-With: XMLHttpRequest` on every request; `credentials: "include"`.
* **Correct** (backend `SecurityConfig`): allowed request headers are `Authorization`, `Content-Type`, `Accept`,
  `Idempotency-Key`; credentials are not allowed (no cookies). Response headers readable by JavaScript:
  `Content-Disposition`, `Location`, `Retry-After`.
* **Change**: delete the `X-Requested-With` header and `credentials: "include"`. Add an optional `headers` option so the
  payment form can send `Idempotency-Key`.
* **Acceptance**: no CORS error in the browser console for login, an authenticated GET, a multipart upload and a
  download.

### G-03 Session model
* **Files**: `services/session.ts`, `services/http.ts`, `services/live.ts`, `contexts/AuthContext.tsx`,
  `routes/guards.tsx`, `types/domain.ts`.
* **Now**: access token in memory, refresh cookie, `POST /api/auth/refresh`, `POST /api/auth/logout`, login answer
  `{accessToken, expiresIn, user}`, `restoreSession()` calls refresh.
* **Correct** (`auth.md`, `api-phase1.md`):
  * `POST /api/v1/auth/login {email, password}` → 200 `{accessToken, tokenType: "Bearer", expiresAt, user: User}`.
  * Store `{accessToken, expiresAt, user}` in **`sessionStorage`** (cleared when the tab closes). Not `localStorage`, not
    a cookie, never in a URL.
  * No refresh token: when the token expires (60 min) or any call answers **401 `UNAUTHENTICATED`**, drop the session
    and go to `/login` (keep the intended path in router state).
  * Logout = delete the stored session. There is no logout endpoint.
  * Page load: if a session is stored and `expiresAt` is in the future, call `GET /api/v1/users/me`; 200 → refresh the
    stored `user`; 401 → drop it.
  * `user.mustChangePassword === true` or **403 `PASSWORD_CHANGE_REQUIRED`** on any call → go to the change-password
    screen (G-07). Until then only `GET /users/me` and `PUT /users/me/password` work.
* **Change**:
  * `session.ts`: persist in `sessionStorage` in all modes (keep the listener mechanism).
  * `http.ts`: remove `refreshSession()` and the retry-after-refresh; on 401 (except on `/auth/login`) clear the session
    and emit a "session ended" event; on 403 `PASSWORD_CHANGE_REQUIRED` emit "password change required".
  * `live.ts`: `login` stores the answer; `logout` only clears; `restoreSession` = `GET /users/me`.
  * `AuthContext.tsx`: `ready` becomes true after the `/users/me` check; listen to the two events and navigate.
* **Acceptance**: login → reload → still logged in; logout → `sessionStorage` empty; tamper the token → next call sends
  the user to `/login`; bootstrap admin is redirected to change password.

### G-05 Live mode by default
* **Files**: `config.ts`, `.env.example`, `components/DemoBanner.tsx`, `pages/public/Login.tsx` (demo buttons),
  `pages/patient/MyInvoices.tsx` (`CheckoutDemo`), `routes/AppRoutes.tsx` (`checkout-demo` route),
  `services/api.ts` (`confirmDemoPayment`).
* **Change**: default `VITE_API_MODE=live`. Keep mock only behind an explicit dev flag and make sure mock-only code
  (demo accounts, demo checkout route, `confirmDemoPayment`) is not reachable in `live` builds. The mock must not be
  presented as the backend's behaviour (its rules differ, see §8).
* **Acceptance**: `npm run build` with no `.env.local` produces a bundle that calls the backend and contains no demo
  account e-mails.

### G-04 Error body
* **File**: `services/http.ts`.
* **Now**: `fieldErrors = body.errors` typed as `Record<string, string>`.
* **Correct**: `errors` is an array `[{ "field": "email", "message": "…" }]`, present only on 400 `VALIDATION_FAILED`.
  Other useful body fields: `duplicateFileNumbers` (409 `DUPLICATE_PATIENT`), `conflictingAppointments` (409
  `UNAVAILABILITY_CONFLICT`), `balance` (409 `AMOUNT_EXCEEDS_BALANCE`), `reason` (409 `ONLINE_PAYMENT_NOT_AVAILABLE`).
* **Change**: build `fieldErrors` with `Object.fromEntries(errors.map(e => [e.field, e.message]))`; keep the raw body on
  `ApiError` (`extra`) for the special fields; read `Retry-After` from the response headers.
* **Acceptance**: unit test of `http()` with a mocked problem+json body; registration shows the message under the field.

### G-40 Pagination
* **New file**: `src/components/PagedList.tsx` (or a `usePaged` hook).
* **Correct** (B-01, resolved): the authoritative, verified list is the table **"Lists: paged vs plain arrays" in
  `backend/docs/api-conventions.md`**. Use it for every list screen. In short:
  * **Page** `{content, page, size, totalElements, totalPages}`, query `page` (from 0) and `size` (default 20, max 100):
    `/users`, `/patients`, `/doctors/me/patients`, `/admin/patients`, `/patient-links`, `/assignments`,
    `/patients/{id}/consultations`, `/patients/{id}/prescriptions`, `/patients/{id}/documents`,
    `/patients/me/consultations`, `/patients/me/prescriptions`, `/patients/me/documents`, `/notifications`, `/invoices`,
    `/billing/payments`.
  * **Audit page** `{content, page, size, totalElements}` — **no `totalPages`**: compute
    `Math.ceil(totalElements / size)`; `size` default 50, max 200: `/audit`, `/patients/me/access-log`.
  * **Plain arrays** (no paging parameters): `/doctors`, `/doctors/{doctor}/slots`, `/doctors/{doctor}/working-hours`,
    `/doctors/{doctor}/unavailabilities`, `/appointments`, `/appointments/{id}/history`,
    `/appointments/{id}/notifications`, `/patients/{id}/history-entries`, `/patients/me/history-entries`,
    `/history-entries/{id}/revisions`, `/consultations/{id}/revisions`, `/billing/items`, `/billing/alerts`,
    `/patients/me/invoices`, `/reporting/datasets`.
  * Never send `size` above the maximum (400 `VALIDATION_FAILED`).
* **Acceptance**: a list of 25 patients shows page 1 of 2 and loads page 2; the audit log shows the right page count
  without `totalPages`; no array endpoint is called with `page`/`size`.

## 2. Step 2 — shared models and helpers

### Replace `frontend/src/types/domain.ts`
Delete the invented fields and enums. Use these shapes (from the backend DTOs; `string` ids are UUIDs, `Instant` = ISO
UTC string, `LocalDate` = `YYYY-MM-DD`, money = decimal string):

```ts
export type Role = "PATIENT" | "DOCTOR" | "SECRETARY" | "ADMIN";
export interface User { id: string; email: string; firstName: string; lastName: string; role: Role; phone: string | null;
  phoneVerified: boolean; emailVerified: boolean; enabled: boolean; mustChangePassword: boolean; passwordSet: boolean;
  createdAt: string }
export interface LoginResponse { accessToken: string; tokenType: "Bearer"; expiresAt: string; user: User }
export interface Page<T> { content: T[]; page: number; size: number; totalElements: number; totalPages: number }
export interface AuditPage<T> { content: T[]; page: number; size: number; totalElements: number }  // /audit, /patients/me/access-log

export interface Doctor { id: string; firstName: string; lastName: string; specialty: string | null; appointmentDurationMinutes: number }

// Patient: fields depend on the caller's role (api-phase2.md "Patient views")
export interface PatientBase { id: string; fileNumber: string; firstName: string; lastName: string; birthDate: string }
export interface PatientSecretaryView extends PatientBase { phone: string | null; email: string | null;
  addressLine: string | null; city: string | null; postalCode: string | null; active: boolean; linked: boolean;
  createdAt: string; updatedAt: string }
export interface PatientOwnView extends PatientBase { phone: string | null; email: string | null; addressLine: string | null;
  city: string | null; postalCode: string | null; active: boolean }
export type PatientDoctorView = PatientBase;
export interface PatientAdminView extends PatientBase { maskedEmail: string | null; active: boolean; linked: boolean }

export type AppointmentStatus = "PLANIFIE" | "CONFIRME" | "TERMINE" | "ABSENT" | "ANNULE";
export interface Appointment { id: string; start: string; end: string; status: AppointmentStatus;
  doctor: { id: string; firstName: string; lastName: string; specialty: string | null };
  patient?: { id: string; fileNumber: string; firstName: string; lastName: string; birthDate?: string } }  // absent for patients
export interface Slot { start: string; end: string }
export interface WorkingInterval { dayOfWeek: number; startTime: string; endTime: string }   // 1 = Monday; "08:00"
export interface Unavailability { id: string; doctorId: string; startAt: string; endAt: string }

export type HistoryCategory = "ALLERGY" | "MEDICAL_ANTECEDENT" | "SURGICAL_ANTECEDENT" | "FAMILY_ANTECEDENT" | "TREATMENT" | "OTHER";
export type DocumentCategory = "LAB_RESULT" | "IMAGING" | "REPORT" | "PRESCRIPTION_SCAN" | "OTHER";
// Consultation, prescription, document, history views: copy the field lists of api-phase4.md "Doctor views"
// and "Patient endpoints" exactly (doctor and patient views differ; the patient view has no notes).

export type NotificationType = "APPOINTMENT_BOOKED" | "APPOINTMENT_CANCELLED" | "APPOINTMENT_RESCHEDULED" | "APPOINTMENT_REMINDER";
export type NotificationStatus = "PENDING" | "SENDING" | "SENT" | "FAILED" | "SKIPPED" | "CANCELLED";

export type InvoiceStatus = "DRAFT" | "ISSUED" | "PAID" | "CANCELLED";
export type PaymentState = "UNPAID" | "PARTIALLY_PAID" | "PAID";
export type PaymentMethod = "CASH" | "CHEQUE" | "CARD_TERMINAL" | "BANK_TRANSFER" | "STRIPE_CHECKOUT";
export type PaymentStatus = "VALID" | "CORRECTED";
export interface LineView { id: string; position: number; itemId: string | null; label: string; quantity: number;
  unitPrice: string; lineTotal: string }
export interface PatientInvoiceListItem { id: string; number: string; status: InvoiceStatus; paymentState: PaymentState;
  serviceDate: string; issuedAt: string; currency: "TND"; total: string; balance: string; paymentInProgress: boolean }
export interface PatientInvoiceView { id: string; number: string; status: InvoiceStatus; paymentState: PaymentState;
  serviceDate: string; issuedAt: string; doctorName: string; currency: "TND"; total: string; paidTotal: string;
  balance: string; lines: LineView[]; payments: { id: string; method: PaymentMethod; amount: string; currency: string;
  paidAt: string; status: PaymentStatus }[]; onlinePaymentAvailable: boolean;
  onlinePaymentUnavailableReason: "BELOW_MINIMUM" | "NOT_CENT_EXACT" | "PAYMENT_UNDER_REVIEW" | null;
  paymentInProgress: boolean; cancelledAt: string | null }
// Staff: InvoiceListItem, InvoiceDetail, PaymentView, ItemView, AlertView, LedgerEntry: see api-phase6.md and Swagger.
```

Remove: `AppointmentType`, `Channel`, `Availability` (breaks), `TimeOff`, `MedicalRecord` (blood type …),
`Consultation.prescription`, `MedicalDocument.sharedWithPatient`, `InvoiceLine.description`, `Payment` with
`PENDING/SUCCEEDED/FAILED/REFUNDED`, `NotificationChannel`, `ReminderRule`, `Kpis`, `Consent`, `DataSubjectRequest`,
`PracticeSettings` (replace by the five fields of G-10), `StaffAccount.lockedUntil/lastLoginAt`, `Patient.gender`,
`emergencyContact`, `nationalIdMasked`, `anonymized`.

### Helpers (G-39, G-30) — `frontend/src/utils/format.ts`
* `toInstantParam(dateKey, time = "00:00")` → `"2026-11-20T00:00:00+01:00"` (Africa/Tunis has no DST: `+01:00`).
  Use it for every `from`/`to` of `/appointments`, `/slots`, `/unavailabilities`, `/notifications`, `/audit`,
  `/access-log`, and for `startAt`.
* Keep `fmtDate/fmtTime/fmtDay` (already Africa/Tunis). Add `fmtTnd(s: string)` that inserts thousands separators and
  appends " TND" **without converting to a number**.
* Money inputs: accept `^\d+(\.\d{1,3})?$`, send the string as typed.
* FullCalendar (`pages/staff/Agenda.tsx`): add `timeZone="Africa/Tunis"`; feed events from instants as returned.
  A named time zone needs a FullCalendar time-zone plugin (for example the Luxon connector) to be rendered correctly:
  check the FullCalendar 6 documentation and verify with the two-time-zone test of §10.

### Practice phone (B-03, resolved) — `frontend/.env.example`, `frontend/src/config.ts`
* Decision: patients get the practice phone from the public build-time variable **`VITE_PRACTICE_PHONE`** (already
  added, empty, to `frontend/.env.example`). There is no backend endpoint for it; patients must never call `/settings`.
* Configure: put the real number in `frontend/.env.local` for development and in the build environment for each
  deployment (Member 4). International format, e.g. `+216XXXXXXXX` (placeholder: the real number is provided by the
  practice; never invent one and never commit a real value in `.env.example`). It is compiled into the bundle, which
  is fine: it is public information.
* Code: in `config.ts` add `practicePhone: (import.meta.env.VITE_PRACTICE_PHONE ?? "").trim()`, and declare it in
  `src/vite-env.d.ts`. One component `<PracticePhone />` renders it as a `tel:` link (`href="tel:+216…"`, spaces
  removed) or renders nothing when empty, so messages read correctly with or without a number.
* Use it wherever a patient must contact the practice: after the 24-hour cancellation limit and for any change of
  date (G-18), on the late-cancellation error (409 `CANCELLATION_TOO_LATE`), and in the pending-profile message (G-15)
  if useful.
* Acceptance: with `VITE_PRACTICE_PHONE=+216XXXXXXXX` the number appears as a link in those places; with it empty the
  sentences still read correctly; no request to `/settings` from patient pages.

### Downloads (G-31) — new `frontend/src/services/download.ts`
`download(path)` → `fetch(apiBase + path, { headers: { Authorization } })` → `blob()` → filename from
`Content-Disposition` → temporary object URL → click → `revokeObjectURL`. Use for every PDF, receipt, document and CSV.
Never `window.open` an API URL. Replace `utils/invoicePrint.ts` in live mode.

## 3. Step 3 — corrections by module (P2)

Format of each item: files · now · endpoint · request · response · who · UI · errors · changes · acceptance.

### 3.1 Authentication and account

**G-06 Registration** — `pages/public/Register.tsx`, `services/api.ts` (`RegisterInput`)
* Now: `dateOfBirth`, `consentAccepted`; password ≥ 8 with a common-password list.
* Endpoint: `POST /auth/register` (public). Body `{email, password, firstName, lastName, birthDate, phone?, consent: true}`.
  Response **202** with no body, also when the e-mail exists (do not say "account created", say "check your inbox").
* Rules (show them, check them client-side, the backend checks again): password 10–128 characters with at least one
  letter and one digit; names 1–100, letters/spaces/`-'’.`; phone optional E.164 (`+21612345678`, no spaces);
  `birthDate` past, ≥ 1900-01-01.
* Errors: 400 `VALIDATION_FAILED` → field messages.
* Acceptance: `Abcdefghi1` accepted; `password1` refused; `consent` unchecked blocks submit.

**G-07 Account flows** — `pages/public/Login.tsx`, `pages/public/AccountPages.tsx`, new `pages/account/Account.tsx`
* Login errors: 401 `INVALID_CREDENTIALS` → always the same message plus the hint *"Email ou mot de passe incorrect. Après
  plusieurs échecs, le compte est temporairement bloqué."*; 403 `EMAIL_NOT_VERIFIED` → offer **"Renvoyer l'e-mail"** →
  `POST /auth/resend-verification {email}` (202); 403 `ACCOUNT_DISABLED` → "compte désactivé, contactez le cabinet".
  Remove the `ACCOUNT_LOCKED` branch (that code no longer exists; locks expire after 15 minutes or by password reset).
* `/verify-email?token=` → `POST /auth/verify-email {token}` → 204; 400 `INVALID_TOKEN` → offer resend.
* `/reset-password?token=…[&setup=1]` → `POST /auth/reset-password {token, newPassword}` → 204, then the login page
  (all sessions ended). With `setup=1` title "Définissez votre mot de passe" (new staff member).
* Account screen (all roles): `GET /users/me`; `PUT /users/me {firstName, lastName, phone}` (`phone: null` clears;
  a changed phone becomes unverified); `PUT /users/me/password {currentPassword, newPassword}` → 200
  `{accessToken, tokenType, expiresAt}` → **replace the stored token**; 400 `INVALID_CURRENT_PASSWORD` → field error,
  stay logged in.
* Forced change: route `/account/password` reachable when `mustChangePassword`; all other routes redirect there.
* Acceptance: the four flows above, plus the bootstrap admin scenario of M4.

**G-08 Phone verification** — `components/PhoneVerification.tsx`, `services/phoneAuth.ts`, `pages/patient/PrivacyAndProfile.tsx`
* Now: verifies the patient-file phone; expects 204; codes 401/422.
* Correct: verification applies to the **account** phone (`User.phone`, set with `PUT /users/me`; see B-02). Flow:
  Firebase `signInWithPhoneNumber` → `confirm(code)` → `getIdToken()` → `POST /auth/phone/verify {idToken}` **within
  5 minutes** with the user's Bearer token → 200 `{phone, phoneVerified: true}` → sign out of Firebase.
* Errors: 400 `PHONE_VERIFICATION_FAILED`, 409 `PHONE_ALREADY_VERIFIED` (number verified on another account), 503
  `PHONE_VERIFICATION_UNAVAILABLE` (server not configured).
* **Two phone numbers (B-02, resolved)**: the account phone (`User.phone`) and the patient-file phone are independent;
  changing one never changes the other. Show and edit the **account phone** with its verification status and the OTP
  flow only on the **Account** screen; show the **patient-file phone** (practice contact) in the patient's contact
  details (G-15) and in the secretary's patient file (G-14), **without** any verification badge or OTP button. Label
  them clearly, e.g. "Téléphone du compte (vérifié par SMS)" and "Téléphone de contact du cabinet". After a successful
  verification, reload `GET /users/me` only (the patient file is unaffected).
* Move the component to the Account screen (all roles; optional for users). Remove the text "needed for SMS
  reminders" (no SMS reminders).
* Release each reCAPTCHA verifier **exactly once** (`clear()` throws the second time) and render every new attempt in a
  new element ("Renvoyer un code").
* Acceptance: Firebase test number verifies; `GET /users/me` shows `phoneVerified: true`; the page stays usable after a
  success and after "Renvoyer un code".

### 3.2 Administration (ADMIN)

**G-09 Staff accounts** — `pages/admin/AdminPages.tsx` (`Users`, `CreateStaff`)
* `GET /users?role&enabled&q&page&size` (paged User). `POST /users {email, firstName, lastName, role}` → 201 User
  (`passwordSet: false`; a setup e-mail is sent). `PATCH /users/{id}` (names, phone). `PATCH /users/{id}/role {role}`.
  `PATCH /users/{id}/enabled {enabled}`.
* Doctor details: `PUT /doctors/{id} {specialty?, appointmentDurationMinutes}` (10–120, multiple of 5). Remove the
  `specialty`/`phone` fields from the create form; after creating a DOCTOR, open the doctor form.
* Remove "Unlock", "Last login", "Locked" (no such data). State chips: `enabled`, `emailVerified`, `passwordSet`.
* Errors: 409 `EMAIL_ALREADY_EXISTS`, `ROLE_CHANGE_NOT_ALLOWED`, `CANNOT_MODIFY_SELF`; 400 `NOT_A_DOCTOR`.
* Acceptance: create, role change, disable/enable, edit doctor duration; self-disable refused with a clear message.

**G-10 Practice settings** — `AdminPages.tsx` (`SettingsPage`)
* `GET/PUT /settings {practiceName, practiceAddress, practicePhone, practiceTaxId, invoiceFooter}` (≤ 200/500/30/50/500;
  PUT replaces all five, empty or null clears). Remove time zone, cancellation deadline, retention, session timeout.
* Remove every `api.getSettings()` call from patient pages (`BookAppointment.tsx`, `MyAppointments.tsx`): they get 403.
* Acceptance: the five fields round-trip; patient pages make no `/settings` call.

**G-11 Reminder rules** — `AdminPages.tsx` (`SettingsPage`): delete the reminder-rules card and the API functions.

**G-12 Audit log** — `AdminPages.tsx` (`AuditLog`)
* `GET /audit?from&to&patientId&actorId&action&targetType&page&size` (ADMIN; `from`/`to` instants). Rows
  `{occurredAt, actorId, actorRole, action, targetType, targetId, patientId}`. Actions: `READ, CREATE, UPDATE, DELETE,
  DOWNLOAD, ASSIGN, REVOKE, LINK, INTEGRITY_FAILURE` (+ billing actions `ISSUE, CANCEL, RECORD_PAYMENT, CORRECT_PAYMENT,
  RESOLVE_ALERT, EXPORT, WEBHOOK`). Remove "Who" names, "Result", "Context".
* Each consultation of the audit is itself audited: no auto-refresh loops.

**G-13 Doctors, assignments, account linking** — `AdminPages.tsx` (new tabs), `Availability.tsx`, `Agenda.tsx`, `Invoices.tsx`
* Own doctor: `GET /doctors/me` (not `doctors.find(d => d.userId === user.id)`); `{doctor}` path parameter may be `me`.
* New admin screens: assignments (`POST /assignments {doctorId, patientId}`, `PATCH /assignments/{id}/revoke`,
  `GET /assignments?doctorId&patientId&active&page&size`; patient picker `GET /admin/patients?q&active`, replaced on
  30 nov. 2026 (OBS-19) by `GET /assignments/patients?q&active`, which sends no e-mail), account-link
  queue (`GET /patient-links`, `POST /patient-links/{userId}/link {patientId}`,
  `POST /patient-links/{userId}/create-profile {confirmDuplicate?}`). Admin views show `maskedEmail`, never contact data.
* Errors: 409 `ASSIGNMENT_EXISTS`, `PATIENT_ALREADY_LINKED`, `PATIENT_BIRTH_DATE_MISSING`, `DUPLICATE_PATIENT`, `CONFLICT`
  (archived), 400 `NOT_A_DOCTOR`.

### 3.3 Patients

**G-14 Patient files** — `pages/staff/Patients.tsx` (`Patients`, `PatientForm`), `pages/staff/PatientDetail.tsx`
* Secretary: `GET /patients?q&active&page&size`; `POST /patients {firstName, lastName, birthDate, phone?, email?,
  addressLine?, city?, postalCode?, consentRecorded: true, confirmDuplicate?}` → 201; `PUT /patients/{id}` (same without
  `consentRecorded`); `PATCH /patients/{id}/active {active}`. Doctor: `GET /doctors/me/patients?q&page&size`.
  `GET /patients/{id}` returns the caller's view (secretary, doctor or own patient).
* Form: remove gender, emergency contact, national ID; split address into `addressLine`, `city`, `postalCode`; add the
  mandatory checkbox **"Le patient a donné son consentement"**; show `fileNumber`.
* 409 `DUPLICATE_PATIENT`: show `duplicateFileNumbers`, ask "Est-ce bien une autre personne ?", resend with
  `confirmDuplicate: true`.
* No delete; "Archiver"/"Restaurer". A doctor never gets "New patient" or "Edit file" (secretary only).
* 404 for a doctor = "patient introuvable ou non accessible".
* Acceptance: create with consent, duplicate flow, archive/restore; a doctor lists only authorized patients.

**G-15 Patient's own profile** — `pages/patient/PrivacyAndProfile.tsx` (`Profile`, `ContactForm`)
* The `phone` here is the **patient-file phone** used by the practice to contact the patient (B-02): no "verified" /
  "not verified" chip, no OTP button (remove them from `Profile`); editing it does not change the account phone, and a
  hint may say so ("Ce numéro sert au cabinet pour vous contacter. Le téléphone de votre compte se modifie dans Mon
  compte.").
* `GET /patients/me` (own view), `PUT /patients/me {phone, addressLine, city, postalCode}`. Name, birth date and e-mail
  are corrected by the practice.
* 409 `PATIENT_PROFILE_PENDING` on any `/patients/me…` call: show *"Votre dossier est en cours de vérification par le
  cabinet"*; account features keep working.
* Acceptance: contact update; pending account message.

### 3.4 Scheduling

**G-16 Remove appointment types** — `BookAppointment.tsx`, `SlotPicker.tsx`, `Agenda.tsx` (`BookForPatient`),
`Availability.tsx` (types card), `pages/public/Home.tsx`, `Invoices.tsx`, `services/api.ts`, `live.ts`, mock.
* The duration is the doctor's `appointmentDurationMinutes`. No price at booking (prices come from the price list at
  invoicing).

**SlotPicker** — `components/SlotPicker.tsx`
* `GET /doctors/{doctor}/slots?from=<instant>&to=<instant>` (range ≤ 31 days) → `[{start, end}]`, already limited to
  the caller's booking window (patient: now + 2 h … now + 90 days; staff: now … now + 365 days).
* Drop `typeId`; compute `from`/`to` from the visible week with `toInstantParam`.

**G-17 Booking** — `BookAppointment.tsx`, `Agenda.tsx` (`BookForPatient`)
* `POST /appointments`: patient `{doctorId, startAt}`; secretary `{doctorId, patientId, startAt}`; doctor
  `{patientId, startAt}` (doctorId omitted). `startAt` = one of the returned slot `start` values (send it as received).
  → 201 appointment, status **`CONFIRME`** (no confirmation step; remove "Confirm" buttons and "scheduled" texts).
* Errors: 409 `SLOT_CONFLICT` → "ce créneau vient d'être pris", reload slots; `SLOT_UNAVAILABLE` → reload slots;
  `PATIENT_OVERLAP` → "le patient a déjà un rendez-vous à cette heure"; `PATIENT_PROFILE_PENDING`; 400 `NOT_A_DOCTOR`;
  404 patient not authorized (doctor).
* The success screen may say *"Annulation en ligne possible jusqu'au <date heure>"* (start − 24 h, shown in
  Africa/Tunis time) and must not mention online rescheduling (G-18).
* Labels: `CONFIRME` Confirmé, `TERMINE` Terminé, `ABSENT` Absent, `ANNULE` Annulé.

**G-18 Patient cancellation until 24 hours before; no patient rescheduling** (rule of 23 nov. 2026) —
`pages/patient/MyAppointments.tsx`, `pages/patient/PatientHome.tsx`, `pages/patient/BookAppointment.tsx`,
`services/live.ts`, `services/api.ts`, `utils/format.ts`
* **Now**: patients get "Cancel" and "Reschedule" until `settings.cancellationDeadlineHours` (from `GET /settings`, which
  answers 403 to patients, so the code falls back to 24); cancel calls `POST /api/appointments/{id}/cancel`; texts
  promise cancellation *or rescheduling* online; mock error 422 `DEADLINE_PASSED`.
* **Endpoint**: `PATCH /api/v1/appointments/{id}/status`, role PATIENT, Bearer token, body `{"status": "ANNULE"}`. The
  backend checks ownership (404 otherwise), the status and the 24-hour limit on its own clock: **the backend is
  authoritative**, the button rule below is only a convenience.
* **Response**: 200 with the patient view of the appointment (`{id, start, end, status: "ANNULE", doctor}`).
* **Errors**:

  | Answer | Meaning | UI |
  |---|---|---|
  | 409 `CANCELLATION_TOO_LATE` (+ `cancellableUntil`) | less than 24 h before the start, or already started | *"L'annulation en ligne n'est plus possible (limite : <cancellableUntil en heure de Tunis>). Appelez le cabinet"* + `<PracticePhone />` (`VITE_PRACTICE_PHONE`); reload the list; hide the button |
  | 409 `INVALID_STATUS_TRANSITION` | already cancelled, done or absent (e.g. the secretary cancelled meanwhile) | *"Ce rendez-vous a déjà été modifié."*; reload |
  | 404 `NOT_FOUND` | not the patient's appointment, or no longer visible | *"Rendez-vous introuvable."*; reload |
  | 403 `ACCESS_DENIED` | a status other than `ANNULE` was sent | must not happen: only `ANNULE` is ever sent |
  | 409 `PATIENT_PROFILE_PENDING` | account not yet attached to a file | pending-profile message (G-15) |

* **Cancel button** (one per row of the "À venir" list):
  * shown only when `status === "CONFIRME"` **and** `now ≤ cancellableUntil`, where
    `cancellableUntil = Date.parse(start) − 24 × 3 600 000` (milliseconds; exactly 24 h is still allowed);
  * computed on **instants** (UTC milliseconds), never from local dates or a `Date` built from date parts: the result is
    then the same whatever the browser's time zone; display times with the existing Africa/Tunis formatters;
  * re-evaluated when the list loads and every minute while the page is open (a row crossing the limit loses its
    button);
  * otherwise show under the row: *"Annulation en ligne possible jusqu'à 24 h avant le rendez-vous. Pour annuler ou
    déplacer, appelez le cabinet au <VITE_PRACTICE_PHONE>"* (see "Practice phone" in §2; without the number when
    the variable is empty).
* **Confirmation dialog** (before any request): title *"Annuler ce rendez-vous ?"*; text with the doctor, the date and
  the time in Tunis time, and *"Cette action est définitive. Un e-mail de confirmation vous sera envoyé."*; buttons
  *"Annuler le rendez-vous"* (danger) and *"Garder le rendez-vous"*. Disable the confirm button while the request runs
  (no double submission); on success close the dialog, toast *"Rendez-vous annulé. Un e-mail de confirmation vous a été
  envoyé."* and reload.
* **Remove** patient rescheduling (button, `Modal` with `SlotPicker`, `rescheduleAppointment` for patients): patients get
  403 on `PATCH …/reschedule`. Remove every use of `cancellationDeadlineHours` and of `GET /settings` from patient pages.
* **Texts** to update: `PatientHome.tsx` ("cancel or reschedule online until 24 hours before" → cancellation only),
  `MyAppointments.tsx` subtitle, `BookAppointment.tsx` success screen and side note.
* **Helper** (`utils/format.ts` or `services/appointments.ts`): `cancellableUntil(start: string): number` and
  `canPatientCancel(a: Appointment, nowMs = Date.now()): boolean`; unit-test them at the exact boundary (`=` allowed,
  `+1 ms` refused) and with `process.env.TZ` set to two different zones.
* **List**: `GET /appointments?from&to` (own scope; ≤ 62 days per call). Two different limits:
  * **booking**: patients book up to **90 days** ahead (backend rule, unchanged);
  * **visibility**: patients see and may cancel all their appointments up to **365 days** ahead, because staff may book for
    them that far.

  "Upcoming" = days 0 to 365 included, in six calls of at most 62 days sent **one after the other** and merged by `id`, in
  `MyAppointments` **and** `PatientHome`. The first error stops the sequence: on 409 `PATIENT_PROFILE_PENDING` no other
  call is sent. "Recent" = the past 62 days. *(Corrected 25 nov. 2026: the earlier text asked for 62 days only.)*
* **Acceptance**: the eight criteria of G-18 in the gap analysis.

**G-19 Agenda** — `pages/staff/Agenda.tsx`, `pages/staff/Dashboard.tsx`, `PatientDetail.tsx` (`PatientAppointments`)
* `GET /appointments?from&to[&doctorId][&patientId][&status]` with instants, ≤ 62 days (FullCalendar's visible range).
  Doctor: own agenda (omit `doctorId`); secretary: all doctors or a chosen one. **Admin: no agenda** (403); remove the
  admin view and the "without patient names" logic.
* Event title from `patient.firstName/lastName` (staff) and `doctor` — no type, channel or tags.
* Actions (secretary, doctor for own): before start: "Annuler" = `PATCH /appointments/{id}/status {status: "ANNULE"}`
  (no reason field: remove it), "Déplacer" = `PATCH /appointments/{id}/reschedule {startAt, doctorId?}` (doctorId:
  secretary only; a failed move keeps the old slot); after start: `TERMINE` or `ABSENT` via the same status endpoint.
  Errors 409 `INVALID_STATUS_TRANSITION`, `SLOT_*`, `PATIENT_OVERLAP`; 403 doctor changing the doctor.
* Add "Historique" = `GET /appointments/{id}/history` `[{changeType, changedAt, changedBy, previous, next}]` and the
  e-mail panel (G-26).
* `PatientDetail` appointments tab: `GET /appointments?patientId=…&from&to` by 62-day windows (not 2000–2100).
* Day and week views show 07:00–20:00 by default and widen automatically so that **every** appointment is visible
  (working hours are not limited to that range).
* Acceptance: create, move, cancel before start; TERMINE after start; same display with the PC set to another zone; an
  appointment at 06:00 or 21:00 is visible in the day and week views.

**G-20 Working hours and unavailability** — `pages/staff/Availability.tsx`, `routes/AppRoutes.tsx`, `layouts/AppLayout.tsx`
* `GET/PUT /doctors/{doctor}/working-hours` with the whole week `[{dayOfWeek, startTime, endTime}]`; several intervals
  per day (breaks are gaps). Replace the "break" columns by "add an interval".
* Unavailability: `GET /doctors/{doctor}/unavailabilities?from&to`; `POST …/unavailabilities/preview {startAt, endAt}` →
  `{conflictingAppointments: [appointment]}`; `POST …/unavailabilities {startAt, endAt}` → 201 or 409
  `UNAVAILABILITY_CONFLICT` (+ `conflictingAppointments`): list them with links to move/cancel each, then save again;
  `DELETE …/unavailabilities/{id}` → 204. No reason field.
* Who: doctor (`me`) and **secretary** (choose a doctor). Add the page to the secretary menu.
* Acceptance: the conflict workflow ends with a saved unavailability and no silent cancellation.

### 3.5 Medical (DOCTOR; patient own record)

Rules: medical menus and tabs only for DOCTOR (and the patient's own pages). Secretaries and admins never call medical
endpoints. 404 = not (or no longer) authorized. Ask confirmation before finalizing.

**G-21 Record** — `PatientDetail.tsx` (`RecordTab`)
* `GET /patients/{id}/medical-record` → `{patientId, historyEntries, consultations, prescriptions, documents}` (summary).
* History: `GET/POST /patients/{id}/history-entries {category, content (≤ 2000)}`; `PUT /history-entries/{id}
  {category, content, status ACTIVE|INACTIVE}`; `GET /history-entries/{id}/revisions`. Show ALLERGY entries in the
  allergy banner (replaces `record.allergies`).

**G-22 Consultations and prescriptions** — `PatientDetail.tsx` (`ConsultationsTab`, `ConsultationForm`)
* List `GET /patients/{id}/consultations?page&size` (finalized + own drafts). Create `POST /patients/{id}/consultations
  {appointmentId?, consultedAt?, reason?, notes?, diagnosis?, patientSummary?}` → 201 DRAFT. Edit draft
  `PUT /consultations/{id}`. **Finalize** `POST /consultations/{id}/finalize` (confirm dialog). After that: addenda
  `POST /consultations/{id}/addenda {field, content}`; 409 `CONSULTATION_FINALIZED` on edit. Revisions
  `GET /consultations/{id}/revisions`.
* Prescriptions: separate form after the consultation exists: `POST /consultations/{id}/prescriptions
  {items: [{medication, dosage?, frequency?, duration?, instructions?}]}` (1–30 items; `duration` is text, e.g.
  "7 jours"); list `GET /patients/{id}/prescriptions`; `PATCH /prescriptions/{id}/cancel` (author; no delete).
* Remove the toast "the appointment is marked as completed": set `TERMINE` from the agenda.
* 403 `NOT_AUTHOR` when editing someone else's item.

**G-23 Documents** — `PatientDetail.tsx` (`DocumentsTab`), `services/live.ts` (`uploadDocument`)
* Upload multipart parts `file`, `category`, `title` (≤ 200). Categories `LAB_RESULT, IMAGING, REPORT,
  PRESCRIPTION_SCAN, OTHER`. Accept PDF/JPEG/PNG; check ≤ 10 MB before sending. Remove "share with the patient".
* List `GET /patients/{id}/documents?page&size` (withdrawn included); download `GET /documents/{id}/content` with
  `download()`; withdraw `PATCH /documents/{id}/withdraw` (uploader).
* Errors: 400 `DOCUMENT_TYPE_NOT_ALLOWED`, 413 `DOCUMENT_TOO_LARGE`, 409 `MEDICAL_RECORD_READ_ONLY`, 500
  `DOCUMENT_INTEGRITY_FAILED` → "ce document ne peut pas être ouvert, le cabinet a été prévenu" (no retry loop).

**G-24 Patient's own record** — `pages/patient/MyHealth.tsx`
* Replace the doctor endpoints by `GET /patients/me/medical-record`, `/patients/me/history-entries`,
  `/patients/me/consultations` (paged; finalized only; fields `consultedAt, doctor, reason, diagnosis, patientSummary,
  addenda`; **no notes**), `/patients/me/prescriptions`, `/patients/me/documents` (+ `POST` upload, `GET …/{id}/content`,
  `PATCH …/{id}/withdraw` own uploads), `/patients/me/access-log?from&to&page&size` ("qui a consulté mon dossier").
* Remove blood type / chronic conditions fields; enable the download button.

### 3.6 Notifications (SECRETARY; DOCTOR read-only per appointment)

**G-26** — `pages/staff/Notifications.tsx`, `Agenda.tsx` (appointment modal), `Dashboard.tsx`
* `GET /notifications?status&from&to&page&size` (secretary only). Columns: `startAt`, patient (`fileNumber`, names),
  `type`, `status`, `attempts`, `sentAt`, `lastErrorType`, `skipReason`. No channel, no recipient (addresses are never
  returned; to fix an address, edit the patient file then resend).
* "Renvoyer" on FAILED rows: `POST /notifications/{id}/resend` → 201 new, 200 same (double click), 409
  `NOTIFICATION_NOT_RESENDABLE` → show the message.
* Appointment modal "E-mails": `GET /appointments/{id}/notifications` (secretary; doctor for own appointments).
* French labels: En attente, Envoi en cours, Envoyé, Échec, Non envoyé (pas d'adresse / rendez-vous modifié / trop tard),
  Annulé.
* Remove the page from the admin menu.

### 3.7 Billing

**G-27 Invoices (SECRETARY)** — `pages/staff/Invoices.tsx`, `components/InvoiceDetails.tsx`, `PatientDetail.tsx` (`PatientInvoices`)
* List `GET /invoices?status&paymentState&patientId&from&to&alert&page&size` (`from/to` = service dates).
* Create from a **completed appointment**: pick a `TERMINE` appointment (agenda or patient detail), then
  `POST /invoices {appointmentId, lines: [{itemId, quantity, unitPrice?}]}` with items from `GET /billing/items?active=true`
  (`unitPrice` optional override, string). Edit draft lines `PUT /invoices/{id} {lines}`. Issue
  `POST /invoices/{id}/issue` (confirm: final number `F-YYYY-NNNNNN`). Cancel `POST /invoices/{id}/cancel {reason}`.
  Detail `GET /invoices/{id}` (lines, payments, attempts, alerts).
* Statuses `DRAFT, ISSUED, PAID, CANCELLED` + `paymentState`; remove SENT/OVERDUE/due dates/"due in days".
* Roles: **doctors have no billing** (remove the menu, the doctor invoice tab and "New invoice" for doctors). Admins have
  no invoice access (see G-36 admin billing screens).
* Errors: 409 `APPOINTMENT_NOT_BILLABLE`, `INVOICE_ALREADY_EXISTS`, `INVOICE_NOT_EDITABLE`, `INVALID_INVOICE_STATUS`,
  `INVOICE_HAS_PAYMENTS`, `PAYMENT_ALERT_UNRESOLVED`, `ONLINE_PAYMENT_IN_PROGRESS`; 503 `BILLING_NOT_CONFIGURED`.

**G-28 Desk payment** — `Invoices.tsx` (`PaymentModal`)
* `POST /invoices/{id}/payments`, header `Idempotency-Key: <crypto.randomUUID()>` generated **when the form opens**,
  reused on retry; body `{method: "CASH"|"CHEQUE"|"CARD_TERMINAL"|"BANK_TRANSFER", amount: "45.500", paidAt?, reference?}`
  → 201 `PaymentView` (200 = already recorded with this key).
* Default amount = the invoice `balance` string. Reference label: *"N° de chèque / référence du virement (jamais de
  numéro de carte)"*.
* Errors: 400 `INVALID_AMOUNT`, `CARD_NUMBER_NOT_ALLOWED`; 409 `AMOUNT_EXCEEDS_BALANCE` (show `balance`),
  `ONLINE_PAYMENT_IN_PROGRESS` (wait `Retry-After` seconds: "paiement en ligne en cours de vérification, réessayez dans …
  minutes"), `PAYMENT_ALERT_UNRESOLVED` ("alerte de paiement à traiter par l'administrateur").
* Receipt: `download("/payments/{id}/receipt")`.

**G-29 Patient invoices and Stripe** — `pages/patient/MyInvoices.tsx`, `routes/AppRoutes.tsx`
* List `GET /patients/me/invoices` (array). New route **`/patient/invoices/:id`** with `GET /patients/me/invoices/{id}`.
* "Payer en ligne" whenever `onlinePaymentAvailable` (even with `paymentInProgress`), and only then; otherwise by `onlinePaymentUnavailableReason`: `BELOW_MINIMUM`
  / `NOT_CENT_EXACT` → "à régler au cabinet"; `PAYMENT_UNDER_REVIEW` → "paiement en cours de vérification".
* Click → `POST /patients/me/invoices/{id}/checkout` → `{checkoutUrl}` → `window.location.assign(checkoutUrl)`.
* Return: Stripe sends the patient to `/patient/invoices/{id}?checkout=success` or `?checkout=cancel`. The redirect proves
  nothing: reload the invoice; poll every few seconds, for about a minute, **only after `success`** and while the invoice
  is unchanged; then offer a manual refresh. After `cancel` (or a closed tab) do not poll: `paymentInProgress` may stay
  `true` because the abandoned attempt is still open, and the button stays available ("Reprendre le paiement en ligne"). Remove `?payment=…` handling, `CheckoutDemo` and `confirmDemoPayment` in live mode.
* Errors: 409 `ONLINE_PAYMENT_IN_PROGRESS` (+`Retry-After`), 409 `ONLINE_PAYMENT_NOT_AVAILABLE` (`reason`), 409
  `PAYMENT_ALERT_UNRESOLVED`, 503 `PAYMENT_PROVIDER_UNAVAILABLE` ("paiement en ligne indisponible, réessayez plus tard").
* PDF `download("/patients/me/invoices/{id}/pdf")`, receipt `download("/patients/me/payments/{id}/receipt")`.
* Stripe shows the same number in USD (120.000 TND → 120.00 USD); the application shows TND only.

**G-30 Money** — `utils/format.ts`, `Invoices.tsx`, `InvoiceDetails.tsx`, `MyInvoices.tsx`, `PatientHome.tsx`
* Display `total`, `paidTotal`, `balance` strings as received; never `total - paid`; never `Number()` money for
  arithmetic; sums of several invoices are not shown (or use integer millimes: `BigInt(s.replace(".", ""))`).

**G-31 Downloads**: replace `openInvoicePdf` by `download(...)` for all PDFs (see §2).

### 3.8 Reporting and statistics (decision D1)

**G-32** — `pages/staff/Analytics.tsx`, `pages/staff/Dashboard.tsx`, `components/BarChart.tsx`, `services/analytics.ts`,
`config.ts` (`metabaseUrl`)
* Remove the Analytics page, the KPI tiles (`GET /api/analytics/kpis` does not exist) and the Metabase iframe. Public
  links and embedding are **disabled** by the approved security design (check C9); an iframe would not work and must
  not be requested.
* Add a menu entry "Statistiques" for ADMIN, DOCTOR and SECRETARY that opens the Metabase URL (new config
  `VITE_METABASE_URL`, e.g. `http://127.0.0.1:3000`) in a new tab. Each person logs in to Metabase with their own
  Metabase account and sees only their dashboard.
* Keep the staff home page (`Dashboard.tsx`) as an operational page (today's agenda for secretary/doctor) without
  statistics; for ADMIN show administration shortcuts instead of the agenda (admins have no appointment access).
* Optional (ADMIN): CSV export screen: `GET /reporting/datasets` → `[{name, period: DAY|WEEK|MONTH|NONE,
  description}]`; `download("/reporting/export?dataset=…&from=…&to=…")` (period required for DAY/WEEK/MONTH, forbidden
  for NONE, ≤ 366 days). See `api-phase7.md`.

### 3.9 Out-of-scope features (decisions)

* **G-33 AI assistants** (`components/ai/*`, `services/assistant.ts`, `pages/staff/Analytics.tsx` `AssistantPage`,
  `config.ts` `assistantLive`, `devToken`, `.env.example` `VITE_DEV_TOKEN_*`): the AI assistant is **deferred** in the
  approved scope and the backend has no `/assistant` endpoint. Default `VITE_ASSISTANT_LIVE=false`, hide the help button,
  the analytics assistant and the assistant page, and remove the dev-token mechanism from builds. Keep the code on a
  branch if the team wants to propose it later (Member 4 obtains the decision).
* **G-34 Consents and privacy requests** (`PrivacyConsent`, `AdminPages.tsx` `PrivacyRequests`, `Dashboard.tsx`
  "Pending privacy requests"): no backend. Hide them until the team decides. Keep a static privacy notice page.
* **G-35 Removed scope**: remove SMS (channel, SMS reminders, "needed for SMS reminders"), waiting list, follow-up and
  receipt notification types, refunds, the configurable cancellation-deadline setting (the 24-hour limit of G-18 is
  fixed by the backend), gender, emergency contact, national ID from types, mock, i18n and UI.

## 4. Error handling (G-38) — `services/http.ts`, new `src/services/errors.ts`

One function `messageFor(error: ApiError, context)` used by every screen:

| Code | UI |
|---|---|
| `UNAUTHENTICATED` (401) | Drop session, go to `/login` ("session expirée") |
| `PASSWORD_CHANGE_REQUIRED` (403) | Go to `/account/password` |
| `ACCESS_DENIED` (403) | "Action non autorisée" (should not happen if menus are right; report it) |
| `NOT_FOUND` (404) | "introuvable ou non accessible" |
| `VALIDATION_FAILED` (400) | Field messages from `errors[]`; general message otherwise |
| `MALFORMED_REQUEST`, `BAD_REQUEST` (400) | Generic error; log for the developer (no personal data) |
| `CONFLICT` (409) | Show `detail` |
| `CANCELLATION_TOO_LATE` (409) | Patient cancellation after the 24-hour limit: message with `cancellableUntil` in Tunis time, "appelez le cabinet", reload (G-18) |
| Phase-specific codes | As listed in §3 for each module |
| `INTERNAL_ERROR` (500), network error | "Erreur technique, réessayez" (no stack, no detail) |

Remove the obsolete codes `ACCOUNT_LOCKED`, `DEADLINE_PASSED` (replaced by 409 `CANCELLATION_TOO_LATE`), `LAST_ADMIN`,
`INVALID_PHONE_TOKEN`, `PHONE_MISMATCH`.

## 5. Wording (G-37)

Use French for user-facing texts that the backend documents (login hint, pending profile, payment states, notification
labels, appointment statuses, staff setup). The e-mails sent by the backend are French.

## 6. Menus and tabs by role (G-25, G-36) — `layouts/AppLayout.tsx`, `layouts/PortalLayout.tsx`, `routes/AppRoutes.tsx`

| Menu / screen | PATIENT | DOCTOR | SECRETARY | ADMIN |
|---|---|---|---|---|
| Account (profile, password, phone) | ✓ | ✓ | ✓ | ✓ |
| Book, my appointments (with "Annuler" until 24 h before; no rescheduling), my invoices, my health record, my profile | ✓ | | | |
| Home (operational) | | ✓ today's agenda | ✓ today's agenda, failed e-mails | ✓ admin shortcuts |
| Agenda | | ✓ own | ✓ all | – |
| Patients (list, detail, create, edit, archive) | | ✓ list/detail of authorized patients only | ✓ | – |
| Medical tabs (record, consultations, prescriptions, documents) | own record only | ✓ | – | – |
| Working hours / unavailability | | ✓ own | ✓ any doctor | – |
| Notifications (e-mails) | | per appointment (read) | ✓ | – |
| Invoices, desk payments, receipts, billing CSV | | – | ✓ | – |
| Price list, payments ledger, corrections, alerts, billing CSV | | | alerts (read) | ✓ |
| Users, doctors, assignments, account-link queue, settings, audit | | | | ✓ |
| Statistics (link to Metabase) | | ✓ | ✓ | ✓ |
| Reporting CSV export | | | | ✓ (optional) |

## 7. Tests

* Replace the mock-based acceptance tests (`src/test/mockApi.test.ts`) that encode wrong rules (patient rescheduling, a
  configurable cancellation deadline with 422 `DEADLINE_PASSED` — the test "a patient cannot cancel after the deadline,
  staff can" must become the 24-hour rule with 409 `CANCELLATION_TOO_LATE`; invoice statuses, KPIs, consents) or delete
  them with the mock features.
* Component tests of `MyAppointments`: button shown at 25 h, shown at exactly 24 h, hidden at 23 h 59; confirmation
  dialog required; 409 `CANCELLATION_TOO_LATE` and `INVALID_STATUS_TRANSITION` messages; no reschedule action.
* Add unit tests: `http()` error mapping (array `errors`, 401/403 events, `Retry-After`), `toInstantParam`, `fmtTnd`
  (no float), pagination component, `download()` (header sent, no token in URL).
* Component tests per corrected screen with a mocked `fetch` returning the backend shapes of §2.
* End-to-end tests are owned by Member 4 (see `member-4-integration-testing.md`); give them stable `data-testid`s on
  primary actions.

## 8. Mock mode

If the mock is kept for offline work, update it to the backend contract of §2–3 (same paths, bodies, enums and rules),
or remove it. A mock that keeps the old rules will keep producing screens that do not work in live mode.

## 9. Order and dependencies

| Order | Items | Depends on |
|---|---|---|
| 1 | G-01, G-02, G-03, G-05, G-04, G-40, helpers of §2 | nothing (B-01 resolved: conventions table) |
| 2 | G-06, G-07, G-08 | Step 1 (B-02 resolved) |
| 3 | G-09 … G-13 | Step 1 |
| 4 | G-14, G-15 | Step 1 |
| 5 | G-16 … G-20 | Step 1 (B-03 resolved: `VITE_PRACTICE_PHONE`) |
| 6 | G-26 | Step 5 (appointment modal) |
| 7 | G-21 … G-24 | Step 4 |
| 8 | G-27 … G-31 | Step 5 (TERMINE appointments) |
| 9 | G-32 … G-35 | Team decisions (M4) for G-33, G-34 |
| 10 | G-25, G-36, G-37, G-38 | Throughout; finished last |

Hand each module to Member 4 for end-to-end testing as soon as it is merged.

## 10. Acceptance checklist (frontend)

- [ ] No request to a path outside `/api/v1`; no CORS error; no `X-Requested-With`, no cookies.
- [ ] Session in `sessionStorage`; reload keeps the session; 401 → login; forced password change works.
- [ ] No call to: `appointment-types`, `/auth/refresh`, `/auth/logout`, `/auth/me`, `/appointments/mine`,
      `/documents/mine`, `/invoices/mine`, `/admin/users`, `/admin/audit`, `/admin/settings`, `/admin/reminder-rules`,
      `/analytics/kpis`, `/assistant/*`, `/consents`, `/privacy-requests`, `/time-off`, `/availability`.
- [ ] Each role's menu matches §6; no screen of a role triggers a 403 in normal use.
- [ ] Money is never a JavaScript number; downloads never put the token in a URL.
- [ ] Patients cancel their own confirmed appointments until 24 h before (confirmation dialog, `PATCH …/status`
      `ANNULE`), see the limit in Tunis time, get a clear message on 409 `CANCELLATION_TOO_LATE`, and have no reschedule
      action.
- [ ] Times identical under two machine time zones; FullCalendar `timeZone: 'Africa/Tunis'`.
- [ ] No mock data, demo account, dev token or assistant call in the production bundle.
- [ ] Lists follow the `api-conventions.md` table (Page, Audit page without `totalPages`, plain arrays).
- [ ] Account phone (verified, Account screen) and patient-file phone (practice contact, no badge) shown and edited
      separately; editing one never shows the other as changed.
- [ ] `VITE_PRACTICE_PHONE` read from `config.ts`, shown wherever a patient must contact the practice; empty value
      handled; no real number committed.
- [ ] Every item G-01 … G-40 that is assigned to you is ticked in the gap analysis with the acceptance criterion met.
