# Frontend remediation status (Member 2)

Plan: `docs/integration/member-2-frontend-remediation.md`. Ids `G-xx` refer to `docs/integration/frontend-backend-gap-analysis.md`.

**Verification** (23 nov. 2026): end-to-end run in a browser against the backend of `main` (`dev,local` profiles,
PostgreSQL 18.6, e-mails captured locally), with the browser set to other time zones (Paris, New York, Tokyo) to check
that every time is shown in Tunis time; screens checked at desktop, tablet and phone widths; `npm run typecheck`,
`npm test` and `npm run build` green; the production bundle contains no demo account, dev token, assistant call or old path.

Legend: **Done** = implemented and exercised end to end; **Done, not run** = implemented, the scenario was not run
(missing external service or test data); **Decision** = waits for a team decision.

| Id | Subject | Status | Verified by |
|---|---|---|---|
| G-01 | `/api/v1` on port 8080 | Done | every screen; unit test of `http()` |
| G-02 | CORS: no `X-Requested-With`, no cookies | Done | no CORS error in the run; unit test |
| G-03 | Session in `sessionStorage`, `GET /users/me`, 401 → login | Done | run (login, reload, logout); unit tests |
| G-04 | `errors` array, `Retry-After`, raw body | Done | unit tests; registration field errors |
| G-05 | Live only, no mock or demo code | Done | bundle scan |
| G-06 | Registration fields and password rule | Done | run (refused then accepted, e-mail link) |
| G-07 | Account flows, forced change, setup links | Done | run: bootstrap admin forced change, staff `setup=1` links. Resend-verification: done, not run |
| G-08 | Account phone verification (Firebase) | Done, not run | needs the Firebase service account on the backend (503 otherwise) and a manual reCAPTCHA. Corrected 25 nov. 2026 (verifier released once, resend): tests with a Firebase double |
| G-09 | Staff accounts, roles, enable, doctor duration | Done | run: creation and doctor duration; role/enable change: done, not run |
| G-10 | Settings (five fields) | Done | run |
| G-11 | Reminder rules removed | Done | bundle scan |
| G-12 | Audit log | Done | run |
| G-13 | Doctors, assignments, account-link queue | Done | assignments: run; link queue: done, not run (no ambiguous account in the test data) |
| G-14 | Patient files (consent, duplicates, archive) | Done | run (list, detail); duplicate flow: done, not run |
| G-15 | Own contact details, pending profile | Done | run |
| G-16 | No appointment types | Done | bundle scan |
| G-17 | Booking (patient, secretary, doctor) | Done | run (patient and secretary) |
| G-18 | Patient cancellation until 24 h, no rescheduling | Done | run (button at 7 days, none under 24 h, confirmation, e-mail); component tests at the boundary. Visibility up to 365 days (booking stays 90) corrected 25 nov. 2026: component tests |
| G-19 | Agenda, status, reschedule, history, `Africa/Tunis` | Done | run (TERMINE, reschedule, other time zones). Hours outside 07:00–20:00 corrected 25 nov. 2026: unit and component tests |
| G-20 | Working hours (intervals) and absences with conflicts | Done | run (conflict listed, appointment moved, absence saved) |
| G-21 | History entries | Done | run (allergy banner) |
| G-22 | Consultation draft → finalize → addenda; prescriptions | Done | run (draft, prescription, finalize) |
| G-23 | Documents (title, categories, download, withdraw) | Done | run (upload, download); withdraw: done, not run |
| G-24 | Patient record via `/patients/me/*`, access log | Done | run (no clinical notes shown) |
| G-25 | Menus by role | Done | run, each role |
| G-26 | E-mail follow-up, resend, per appointment | Done | run (list, per-appointment panel); resend: done, not run (no failed e-mail) |
| G-27 | Invoices from a TERMINE appointment | Done | run (draft, issue `F-2026-000001`) |
| G-28 | Desk payment with Idempotency-Key | Done | run (payment, receipt) |
| G-29 | Patient invoices, Stripe return route and polling | Done, not run | needs Stripe test keys and the Stripe CLI; list, detail and PDF were run. Corrected 25 nov. 2026 (retry after a cancellation, polling after `success` only): component tests |
| G-30 | Money as strings | Done | unit tests; run |
| G-31 | Authenticated downloads | Done | run (PDF, receipt, document, CSV); unit test |
| G-32 | No in-app analytics; Metabase link; admin CSV | Done | run (CSV export) |
| G-33 | AI assistants | Decision | removed from this frontend; the code is kept on the `feature/frontend` branch of the former repository |
| G-34 | Consents and privacy requests | Decision | removed; static privacy notice (`/privacy`) |
| G-35 | Removed-scope remnants (SMS, waiting list, refunds…) | Done | bundle scan |
| G-36 | Missing screens | Done | see the screens of `frontend/README.md` |
| G-37 | French texts and labels | Done | run |
| G-38 | Error mapping by code | Done | `services/errors.ts`; unit tests |
| G-39 | Instants with offset, time zone | Done | unit tests; run in three time zones |
| G-40 | Paged lists (Page, audit page) | Done | component test; run |

## For Member 1

* `DoctorRef` name collision in the OpenAPI document (three records): **resolved 25 nov. 2026**. Schemas are now
  `InvoiceDoctorRef`, `AssignmentDoctorRef` and `DoctorRef` (appointments, medical); the JSON answers did not change.
