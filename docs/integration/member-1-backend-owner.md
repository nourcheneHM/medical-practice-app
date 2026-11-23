# Member 1 — backend owner

Audience: Member 1 (backend). Ids refer to `frontend-backend-gap-analysis.md`.

## 1. Result of the audit for the backend

* **No backend code defect was confirmed.** Every mismatch found comes from the frontend following its own proposed
  contract (`frontend/docs/API-CONTRACT.md`) instead of this backend.
* The backend contract (Phases 0–7) stays authoritative. Do **not** change endpoints, payloads, security rules, CORS or
  the session model to fit frontend assumptions, in particular:
  * do not add a refresh token, cookies, `/auth/refresh`, `/auth/logout` or `/auth/me` (G-03, decision Phase 1);
  * do not add `X-Requested-With` to the CORS allowed headers or enable credentials (G-02);
  * do not add appointment types, patient rescheduling, a configurable cancellation deadline, invoice due dates, KPI or
    assistant endpoints, consents or reminder-rule APIs (G-16, G-18, G-27, G-32, G-33, G-34, G-11);
  * do not enable Metabase public sharing or embedding (G-32, check C9).
* The documentation corrections B-01 and B-02 and the decision B-03 are **done** (§2). What remains for the backend is
  support during the integration (§4) and, only if the team approves them, G-33 or G-34 (§3).
* Do not add a backend endpoint for the practice phone: decision B-03 uses the frontend variable `VITE_PRACTICE_PHONE`.
* Do not synchronise the account phone and the patient-file phone: decision B-02 keeps them independent.

## 1b. Implemented rule change: patient cancellation (23 nov. 2026) — done

* **Rule**: a patient cancels their own appointment, whoever booked it, until 24 hours before the start (exactly 24 h
  allowed). Rescheduling by patients stays forbidden; staff permissions unchanged. Supersedes the Phase 3 rule.
* **Contract**: `PATCH /api/v1/appointments/{id}/status {status: "ANNULE"}` now accepts PATIENT. Answers: 200 (patient
  view); 409 `CANCELLATION_TOO_LATE` + `cancellableUntil` (new code); 409 `INVALID_STATUS_TRANSITION`; 403 (other
  target); 404 (another patient's appointment).
* **Code**: `scheduling/service/PatientCancellationPolicy.java` (new), `AppointmentService.changeStatus`,
  `AppointmentController` (role), `ErrorCode.CANCELLATION_TOO_LATE`. No migration.
* **Docs**: `api-phase3.md` (rule 5, endpoint table), `api-conventions.md` (code), `decisions.md` (rule change entry),
  `security.md` §5c, README test list.
* **Tests**: `PatientCancellationPolicyTest` (3), `PatientCancellationIT` (11), `AppointmentLifecycleIT` adjusted; full
  `mvn -B clean verify` green (see the report of 23 nov. 2026).
* **Follow-up for Member 1**: answer Member 2/3/4 questions on the new code; keep the rule in the backend if the
  frontend changes (a hidden button is not the protection).

## 2. Documentation and decisions — resolved (23 nov. 2026)

No backend code or schema changed for these items.

### B-01 Lists: paged vs plain arrays — done
* `backend/docs/api-conventions.md` now has "Lists: paged vs plain arrays": 17 paged endpoints in two shapes (**Page**
  `{content, page, size, totalElements, totalPages}`, size default 20 / max 100; **Audit page** `{content, page, size,
  totalElements}` without `totalPages`, size default 50 / max 200, for `/audit` and `/patients/me/access-log`), 15
  plain-array endpoints, and the objects that contain arrays. Out-of-range `page`/`size` → 400 `VALIDATION_FAILED`.
* Verified against every controller signature and the generated `/v3/api-docs` (all list endpoints match).
* The phase list now goes up to `api-phase7.md`.
* **Keep it true**: any new list endpoint must be added to that table in the same change.

### B-02 Two phone numbers — done
* Decision: the account phone (`User.phone`, Firebase-verified, account screen) and the patient-file phone (practice
  contact; edited by the secretary and by the patient in their contact details; never verified) are independent;
  changing one never changes the other.
* Documented in `api-phase1.md` "Two phone numbers for a patient", `api-phase2.md` rule 8, `decisions.md`, including the
  existing one-time copy when a file is created automatically at e-mail verification.

### B-03 Practice phone for patients — done
* Decision: no endpoint. The frontend uses the public variable `VITE_PRACTICE_PHONE` (added, empty, to
  `frontend/.env.example`); recorded in `decisions.md` and `api-phase3.md` rule 5.

## 3. Decisions that may create backend work later (owner of the decision: Member 4 with the team)
* **G-33 AI assistants**: deferred in the approved scope. Only if approved: aggregates only, predefined read-only
  functions, no arbitrary SQL, no identifiers or medical data; new plan required.
* **G-34 GDPR consents and data requests**: only if the requirement is confirmed; new plan required (consent history
  must stay append-only).

## 4. Support for the integration

| Task | For | Priority |
|---|---|---|
| Keep `http://localhost:5173` in `APP_CORS_ALLOWED_ORIGINS` for development; provide the value for each deployed frontend origin | M2, M4 | P1 |
| Keep Swagger (`/swagger-ui.html`, `dev` profile) running on the integration environment | M2, M3 | P1 |
| Answer contract questions within the day; confirm when Swagger and the docs disagree | M2, M3 | P1–P4 |
| Provide synthetic data for integration: `docker/demo/seed-demo.sql` (development database only), plus staff accounts created through `POST /users` | M4 | P5 |
| Set `APP_FRONTEND_BASE_URL` to the frontend origin (links in e-mails, Stripe return URLs `/patient/invoices/{id}?checkout=…`) | M4 | P5 |
| Review the Phase 8 hardening items raised by M3's security regression | M3 | P5 |
| Triage defects reported by M3 and M4: confirm real backend defects, fix with tests, update docs | M3, M4 | P5–P6 |

## 5. Dependencies

* Member 2 no longer waits for the backend: B-01, B-02 and B-03 are resolved and the cancellation rule is implemented.
* Any backend change that results from G-33 or G-34 goes through the usual cycle: proposed plan, approval,
  implementation with tests, `mvn -B clean verify`, documentation.

## 6. Acceptance criteria for Member 1

- [x] B-01 table, B-02 phone documentation and B-03 decision written in the backend docs (23 nov. 2026; to be committed
      with the rest of the change when approved).
- [ ] Member 3 confirms the B-01 table independently (black-box); any difference corrected the same day.
- [ ] Integration environment answers with CORS for the frontend origin and Swagger available.
- [ ] Every defect reported by M3/M4 is classified (backend defect, frontend defect, documentation) within one working
      day; backend defects fixed with a regression test.
- [ ] `mvn -B clean verify` and `mvn -B verify -Pmetabase-it` green after every backend change.
