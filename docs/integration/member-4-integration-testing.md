# Member 4 — integration, end-to-end testing and acceptance

Audience: Member 4 (liaison and integration testing). Ids refer to `frontend-backend-gap-analysis.md`.

## 1. Role in this integration

* Obtain and record the **scope decisions** that block other members (§2).
* Build and maintain the **integration environment** (§3).
* Run **end-to-end tests** per module as Member 2 delivers them, then a full regression per role (§4).
* Integrate **Metabase** for real users (§5) and prepare **Docker and deployment** (§6).
* Lead **final acceptance** (§8).

## 2. Decisions to obtain first (Step 0)

| Id | Question | Context | Needed by |
|---|---|---|---|
| G-33 | Are the AI assistants (help RAG, analytics assistant) part of the project? | Deferred in the approved scope; no backend; removed from the frontend on 23 nov. 2026 | M2, M1 (plan only if approved) |
| G-34 | Are GDPR consent toggles and export/erasure requests required? | No backend; consent is recorded at registration and by the secretary | M2, M1 |
| G-35 | Confirm removal of SMS, waiting list, refunds, the configurable cancellation-deadline setting (the 24-hour patient cancellation limit is fixed, decided 23 nov. 2026), gender/emergency contact/national ID | Removed or not approved | M2 |


Already decided (23 nov. 2026, recorded in `backend/docs/decisions.md`; nothing to obtain): B-01 list formats
documented; B-02 account phone and patient-file phone independent; B-03 practice phone for patients = frontend variable
`VITE_PRACTICE_PHONE` (no backend endpoint); patient cancellation until 24 hours before the start.

Record each answer (date, who decided) in `backend/docs/decisions.md` via Member 1, and tell Member 2. The cahier des
charges is not in the repository: if a decision depends on it, attach the relevant extract.

## 3. Integration environment (Step 1, P1)

| Component | How | Notes |
|---|---|---|
| PostgreSQL 18.6, Mailpit | `cd backend; docker compose -f docker-compose.dev.yml --env-file .env up -d` | Mailpit UI http://localhost:8025 (all e-mails: verification, reset, staff setup, appointment e-mails) |
| Backend | `cd backend; ..\mvnw.cmd spring-boot:run "-Dspring-boot.run.profiles=dev,local"` (port **8080**, base `/api/v1`) | Swagger http://localhost:8080/swagger-ui.html; `APP_CORS_ALLOWED_ORIGINS` must contain the frontend origin; `APP_FRONTEND_BASE_URL` = frontend origin |
| Frontend | `cd frontend; npm ci; npm run dev` (http://localhost:5173). Settings in `frontend/.env.local`, copied from `frontend/.env.example`, never committed: `VITE_API_URL=http://localhost:8080` (also the default), `VITE_PRACTICE_PHONE` = a fictitious test number in international format (never a real number in test environments), `VITE_METABASE_URL=http://127.0.0.1:3000` for the "Statistiques" link, `VITE_FIREBASE_*` for phone verification | The frontend always uses the backend: there is no mode setting and no mock. Restart `npm run dev` after a change |
| Firebase | Same project for frontend (`VITE_FIREBASE_API_KEY`, `_AUTH_DOMAIN`, `_PROJECT_ID`, `_STORAGE_BUCKET`, `_MESSAGING_SENDER_ID`, `_APP_ID`) and backend (service account in `backend/secrets/`, never committed); fictional test numbers | Phone verification only (no SMS reminders) |
| Stripe | Test mode only: `sk_test_…`, Stripe CLI `stripe listen --forward-to localhost:8080/api/v1/payments/stripe/webhook` | Test cards only; the backend refuses live keys and live events |
| Metabase | `docker compose … --profile metabase up -d`, http://127.0.0.1:3000 | Setup and accounts: `backend/docs/reporting.md` §3 |
| Data | Synthetic only: accounts created through the UI/API; optional `backend/docker/demo/seed-demo.sql` on the development database | Never real patient data |

Smoke test of the environment (P1 exit criterion):
1. Browser console: no CORS error when logging in (`POST /api/v1/auth/login`).
2. A reload keeps the session; logout clears it.
3. A patient registers, the verification e-mail arrives in Mailpit, the link works.

## 4. End-to-end tests (P5)

Write them with a browser automation tool of the team's choice (for example Playwright), against the integration
environment, with synthetic accounts. Each scenario lists the expected result; any 403/404/500 not listed is a defect.

### 4.1 Authentication and accounts
1. Registration (10-char password with a digit) → 202 screen → Mailpit link → login → patient home.
2. Login failures: wrong password and unknown e-mail show the same message; unverified e-mail offers "resend".
3. Bootstrap admin: forced password change; afterwards the new token works and the old one is rejected.
4. Admin creates a secretary and a doctor → setup e-mails → `/reset-password?token=…&setup=1` → first login.
5. Disable a user while they are logged in → their next action returns them to the login page.
6. Phone verification with a Firebase test number on the account screen.
7. Two phone numbers (B-02): the patient changes the **account** phone (account screen, then OTP) → the contact phone
   shown in "Mes coordonnées" is unchanged; the patient changes the **contact** phone → the account phone and its
   "vérifié" status are unchanged; the secretary changes the file phone → the patient's account phone is unchanged. Only
   the account phone ever shows a verification status.

### 4.2 Patients and doctors
1. Secretary creates a patient file with the consent box; a duplicate shows the existing file numbers; archive/restore.
2. Patient account with matching data is linked automatically; a non-matching one shows "dossier en cours de
   vérification" until the admin resolves it in the link queue.
3. Admin assigns a doctor to a patient; the doctor then sees the patient; after revoking (and without appointments) the
   doctor gets "introuvable ou non accessible".

### 4.3 Scheduling
1. Doctor (or secretary) sets working hours with two intervals per day; slots appear with the doctor's duration.
2. Patient books a slot → confirmation e-mail in Mailpit; the appointment is `CONFIRME`.
3. Two browsers book the same slot → one succeeds, the other is told the slot was just taken.
4. Patient cancellation (rule of 23 nov. 2026):
   * an appointment booked by the secretary more than 24 h ahead: the patient sees "Annuler", gets a confirmation
     dialog, confirms → status Annulé, cancellation e-mail in Mailpit, the slot is bookable again;
   * the same with an appointment the patient booked;
   * an appointment less than 24 h ahead (book one a few minutes under 24 h): no "Annuler" button, the "appelez le
     cabinet" text with the `VITE_PRACTICE_PHONE` number as a link, and the limit is displayed in Tunis time;
   * page left open across the limit (book a slot a couple of minutes over 24 h ahead, wait until it crosses the limit):
     clicking shows the late-cancellation message (409 `CANCELLATION_TOO_LATE`) with the practice phone, and the list reloads;
   * cancelling twice / after the secretary cancelled: "déjà modifié" message, one e-mail only;
   * the patient never sees another patient's appointments, and has **no reschedule** action;
   * repeat the first two cases with the test machine in another time zone: same button state and same limit.
5. Secretary cancels before the start, also inside the last 24 h (cancellation e-mail), reschedules (rescheduling
   e-mail), marks `TERMINE`/`ABSENT` after the start.
6. Unavailability over existing appointments → the conflict list is shown; after moving them it saves.
7. Agenda times are identical with the test machine set to Africa/Tunis and to another time zone.
8. Admin has no agenda.

### 4.4 Notifications
1. A failed e-mail (stop Mailpit) becomes `FAILED` after the retries; the secretary resends it once Mailpit is back.
2. The appointment modal lists the appointment's e-mails; no e-mail address is displayed anywhere.

### 4.5 Medical records
1. Doctor writes a draft consultation, finalizes it (confirmation), adds an addendum; editing the finalized one is
   refused.
2. Doctor creates a prescription, cancels it (not deleted).
3. Doctor uploads a PDF document, downloads it, withdraws it; a file over 10 MB is refused.
4. Patient sees the finalized consultation **without clinical notes**, the prescription, the documents, and the access
   log showing the doctor's reads.
5. Secretary and admin have no medical menu; forcing a medical URL as a secretary shows an error, never data.

### 4.6 Billing and payments
1. Secretary invoices a `TERMINE` appointment from the price list, issues it (`F-YYYY-NNNNNN`), downloads the PDF.
2. Desk payment, double-click on "save" → one payment; receipt PDF downloads.
3. Patient pays online with a Stripe test card → returns to `/patient/invoices/{id}?checkout=success` → "vérification"
   then `PAID` after the webhook; cancel on Stripe → `?checkout=cancel`, nothing paid, no polling, and
   "Reprendre le paiement en ligne" opens Stripe again at once.
4. A balance under 0.500 TND shows "à régler au cabinet".
5. Doctor has no billing menu; admin sees only the price list, ledger, alerts, corrections and exports.

### 4.7 Statistics (Metabase)
1. Each staff role's "Statistiques" link opens Metabase; after logging in with their own Metabase account, admin sees
   ADMIN – Cabinet, the doctor only DOCTOR – Mon activité with their own figures, the secretary only SECRETARY – Mon
   activité.
2. A doctor opening another doctor's dashboard URL is refused.
3. Admin CSV export ("Export statistiques") downloads a `statistiques-*.csv` file.

### 4.8 Cross-cutting
* No request outside `/api/v1`, no CORS error, no `/assistant` call (unless G-33 is approved) in the network log.
* No token or medical text in URLs, browser storage other than the session, or console logs.
* Accessibility smoke check on the main forms (labels, keyboard navigation).

## 5. Metabase integration (P5)

* Follow `backend/docs/reporting.md`: provisioning per person (`add-metabase-user.sh`), personal connection, group,
  collection and dashboard; ADMIN dashboard on the `metabase_ro` connection.
* Settings must stay: public sharing off, embedding off, AI features off, "Don't cache results" — the frontend must
  **not** embed Metabase (G-32).
* After every provisioning or revocation run the configuration check (`reporting.md` §5); keep its `RESULT: PASS` output
  as evidence (never the API key).
* Revocation drill: remove a test doctor (`remove-metabase-user.sh`, then the Metabase steps) and confirm their
  dashboard no longer returns data.

## 6. Docker and deployment preparation

* The team's production Compose file is yours (the backend's `docker-compose.dev.yml` is for development only).
* Frontend: a production build served by a static web server (or reverse proxy). The `VITE_*` values are read **when the
  build runs** (`npm run build`), not when it is served: `VITE_API_URL` = the production backend origin, without
  `/api/v1`; `VITE_METABASE_URL`; `VITE_PRACTICE_PHONE` (the practice's real number, supplied by the practice and set only
  in the deployment environment); `VITE_FIREBASE_*` if phone verification is used. Unknown paths must answer
  `index.html` (e-mail links, Stripe return). HTTPS is required: the desk-payment form needs a secure context.
* Backend: environment variables of `.env.example`; `APP_CORS_ALLOWED_ORIGINS` = the frontend origin;
  `APP_FRONTEND_BASE_URL` = the frontend origin (links in e-mails and Stripe return URLs); Flyway runs with
  `cabinet_owner`, the application with `cabinet_app` (see `backend/docs/security.md` §8).
* Database: init scripts `01-roles.sh` and `02-reporting-roles.sh` on an empty data directory; reporting scripts mounted
  read-only for the superuser.
* HTTPS in front of frontend, backend and Metabase; secrets only in the deployment environment; Stripe test mode unless
  a separate, approved decision changes it.
* Backups: `backend/backups/` is for local dumps only (git-ignored).

## 7. Documentation to deliver

* The integration environment guide (this section's commands, verified).
* E2E test scenarios and the latest run report.
* Updated `frontend/README.md` and `frontend/docs/API-CONTRACT.md` with Member 2 (the latter should point to the
  backend docs instead of a proposed contract).
* Decisions of §2 recorded.
* Acceptance report (§8).

## 8. Acceptance (P6)

| Criterion | Evidence |
|---|---|
| All P1–P4 items of the gap analysis closed or formally deferred | Gap analysis with status per id |
| E2E scenarios §4 pass for every role | Run report (date, commits of backend and frontend) |
| Patient cancellation: allowed until 24 h before (inclusive), refused after with a clear message, never on another patient's appointment, no patient rescheduling, same result in two time zones | §4.3 scenario 4 + Member 3 cases |
| Backend suites green: `mvn -B clean verify`, `mvn -B verify -Pmetabase-it` | Build output |
| Frontend: `npm run typecheck`, `npm test`, `npm run build` green; production bundle without mock or dev tokens | Build output |
| Member 3 security regression: no open high-severity finding | M3 report |
| Metabase configuration check `RESULT: PASS`; C6 checked for one doctor and one secretary | Check output |
| No patient identifier or medical content in analytics, logs, URLs or exports | E2E + M3 evidence |
| Synthetic data only in every environment used for the demonstration | Data seed scripts |

Sign-off by the four members.

## 9. Dependencies and order

| Order | Work | Depends on |
|---|---|---|
| 0 | Decisions §2 | team availability |
| 1 | Environment §3 and smoke test | Member 2 Step 1 (G-01…G-05) |
| 2 | E2E per module §4.1 → §4.7, as each is merged | Member 2 modules; Member 1 support |
| 3 | Metabase for real users §5 | backend Phase 7 (done) |
| 4 | Full regression and documentation §4, §7 | all modules |
| 5 | Deployment preparation §6 | regression green |
| 6 | Acceptance §8 | everything above |
