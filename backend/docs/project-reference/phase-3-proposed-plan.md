> Superseded: this proposal was approved with final decisions on 18 nov. 2026. The complete approved text below is identical to `phase-3-approved-plan.md`, which is the reference.

# Phase 3 plan: appointments and scheduling (APPROVED)

Proposed and approved 18 nov. 2026. Approval record: §14. Implementation follows this document; any deviation is recorded in
`docs/decisions.md`. Consistency with the code and the Phase 1/2 plans: §13.

Sources: cahier §3.2 (working hours, breaks, unavailability, available slots, booking, FullCalendar, e-mail confirmation,
past/upcoming appointments, statuses planifié/confirmé/terminé/annulé/absent, no double booking even with simultaneous
requests, cancellation and rescheduling), AC-05, AC-06; project brief §10 Phase 3; decisions.md; the Phase 2 code
(`PatientAccessService`, `PatientSelfService.requireOwnPatient`, `DoctorService`, reserved error codes).

## 1. Scope

In scope: weekly working hours (breaks = gaps), unavailability periods with a conflict-resolution workflow, computed free
slots, booking by patients, secretaries and doctors, the appointment lifecycle, cancellation, rescheduling (including a change
of doctor by secretaries), an appointment history, simple confirmation e-mails, FullCalendar-shaped endpoints, and
appointments as the second ground of doctor access.

Out of scope: the notification table, 24-hour reminders and the 3-retry mechanism (Phase 5); any reason-for-visit or other
health information (Phase 4, encrypted and audited); invoices (Phase 6); statistics (Phase 7).

## 2. Time rules

* Instants are stored as `timestamptz` (UTC) and returned as ISO-8601 with offset. Working hours are **local times** in the
  practice timezone (`app.timezone` = Africa/Tunis, already the `practiceZone` bean); slots are computed in that zone with
  `java.time`. The frontend displays calendars in Africa/Tunis.
* Slot grid: inside each working interval, slots start at the interval start and step by the doctor's
  `appointment_duration_minutes` (Phase 2); a slot must fit entirely in the interval.
* Each appointment stores its own `start_at` and `end_at`: changing a doctor's default duration never changes existing
  appointments. A rescheduled appointment takes the target doctor's current duration.
* Booking windows (booking and rescheduling): **patients** from now + 2 hours to 90 days ahead; **secretaries and doctors**
  from now to 365 days ahead. Nothing can be booked in the past.

## 3. Data model (Flyway V11–V13, run by cabinet_owner)

### V11: availability
**`doctor_working_hours`**: `id`, `doctor_id` (FK `doctor`), `day_of_week` (1 = Monday … 7 = Sunday), `start_time`,
`end_time` (local `time`), `updated_by`, `updated_at`; CHECK `start_time < end_time`, CHECK day 1–7. Several intervals per
day; the gaps are the breaks (no break entity). Intervals of one doctor and day must not overlap (the weekly schedule is
replaced as a whole and validated by the service). Replacing the week deletes and re-inserts the rows (schedule data, not
history).

**`doctor_unavailability`**: `id`, `doctor_id`, `start_at`, `end_at` (timestamptz), `created_by`, `created_at`;
CHECK `end_at > start_at`. No free-text reason (minimisation). Removing an unavailability deletes the row.

### V12: appointments
**`appointment`**
| Column | Notes |
|---|---|
| `id`, `doctor_id` (FK `doctor`), `patient_id` (FK `patient`) | |
| `start_at`, `end_at` | CHECK `end_at > start_at` |
| `status` | `PLANIFIE`, `CONFIRME`, `TERMINE`, `ANNULE`, `ABSENT`; CHECK on the list |
| `created_by`, `created_at`, `updated_by`, `updated_at` | |
| `version` | optimistic locking (concurrent status changes or reschedules → 409 `CONFLICT`) |

Double-booking protection (AC-05) by PostgreSQL (`btree_gist`, created here by cabinet_owner):
```sql
CONSTRAINT appointment_doctor_no_overlap EXCLUDE USING gist
    (doctor_id WITH =, tstzrange(start_at, end_at, '[)') WITH &&)
    WHERE (status IN ('PLANIFIE', 'CONFIRME', 'TERMINE', 'ABSENT')),
CONSTRAINT appointment_patient_no_overlap EXCLUDE USING gist
    (patient_id WITH =, tstzrange(start_at, end_at, '[)') WITH &&)
    WHERE (status IN ('PLANIFIE', 'CONFIRME', 'TERMINE', 'ABSENT'))
```
A cancelled (`ANNULE`) appointment releases its slot. Indexes on (doctor_id, start_at), (patient_id, start_at).
DELETE and TRUNCATE are revoked from `cabinet_app`: appointments are never deleted.

### V13: history and the availability guard
**`appointment_change`** (append-only history): `id`, `appointment_id`, `change_type` (`CREATED`, `RESCHEDULED`,
`STATUS_CHANGED`), `changed_by`, `changed_at`, `previous_doctor_id`, `previous_start_at`, `previous_end_at`,
`previous_status`, `new_doctor_id`, `new_start_at`, `new_end_at`, `new_status`. One row per change, written in the same
transaction as the change; `CREATED` has no previous values. UPDATE, DELETE and TRUNCATE are revoked from `cabinet_app`, so
the previous scheduling information can never be silently overwritten.

**Availability guard (decision 6, concurrency)**: two triggers coordinate through the doctor's row in `doctor`:
* on `appointment` INSERT, or UPDATE of `doctor_id`/`start_at`/`end_at`, when the new status is `PLANIFIE` or `CONFIRME`:
  `SELECT … FROM doctor WHERE user_id = NEW.doctor_id FOR SHARE`, then refuse if an unavailability of that doctor overlaps
  (`RAISE … USING ERRCODE = 'check_violation', CONSTRAINT = 'appointment_doctor_unavailable'`);
* on `doctor_unavailability` INSERT/UPDATE: `SELECT … FOR UPDATE` on the same doctor row, then refuse if a `PLANIFIE` or
  `CONFIRME` appointment overlaps (`CONSTRAINT = 'unavailability_appointment_conflict'`).

SHARE and UPDATE locks conflict, and each check runs after the lock is obtained with a fresh snapshot (READ COMMITTED), so a
booking and an unavailability for the same doctor are serialised whatever their order: the first to commit wins, the other is
refused. Concurrent bookings only take SHARE locks and do not block each other (the exclusion constraints handle them). The
service performs the same checks first to return friendly errors; the triggers are the final authority.

## 4. Roles and permissions

| Action | PATIENT | SECRETARY | DOCTOR | ADMIN |
|---|---|---|---|---|
| Read free slots of a doctor | Yes | Yes | Yes | **No** |
| Book | Self only | Any active patient | Own agenda, authorized patients only | **No** |
| Read appointments | Own (past and upcoming) | All | Own agenda | **No** |
| Cancel | **No** | Any | Own | **No** |
| Mark `TERMINE` / `ABSENT` | No | Any | Own | No |
| Reschedule | **No** | Any (time and doctor) | Own (time only, same doctor) | No |
| Appointment history | No | Any | Own | No |
| Working hours | No | Any doctor | Own | **No** |
| Unavailability (read, create, remove) | No | Any doctor | Own | **No** |

"Own" for a doctor = `appointment.doctor_id` (or the doctor's own schedule). Anything outside the caller's scope answers
**404** (as in Phase 2); a forbidden role answers 403.

## 5. Booking

| Caller | Body | Patient rule |
|---|---|---|
| PATIENT | `doctorId`, `startAt` | Own profile via `requireOwnPatient` (409 `PATIENT_PROFILE_PENDING` while pending) |
| SECRETARY | `doctorId`, `patientId`, `startAt` | Any **active** profile, with or without an online account |
| DOCTOR | `patientId`, `startAt` (`doctorId` must be self or omitted) | `PatientAccessService.canDoctorAccess(self, patientId)`, else 404 |

Checks: target is an enabled DOCTOR account with a profile; patient active (archived → 409 `CONFLICT`); `startAt` on the
doctor's slot grid, inside working hours, outside any unavailability, inside the caller's booking window
(else **409 `SLOT_UNAVAILABLE`**); then the insert, where the database decides races:
`appointment_doctor_no_overlap` → **409 `SLOT_CONFLICT`**, `appointment_patient_no_overlap` → **409 `PATIENT_OVERLAP`**
(the patient already has an appointment at that time, with any doctor), `appointment_doctor_unavailable` → 409
`SLOT_UNAVAILABLE`. Result: status **`CONFIRME`**, `end_at = start_at +` the doctor's current duration, a `CREATED` history row,
and a confirmation e-mail after commit (§10).

## 6. Status lifecycle

```
PLANIFIE → CONFIRME | ANNULE          (kept for compatibility; no flow creates PLANIFIE)
CONFIRME → TERMINE | ABSENT | ANNULE
TERMINE, ABSENT, ANNULE: terminal
```
* `ANNULE`: only **before** the start time. `TERMINE` and `ABSENT`: only **after** the start time.
* Secretary: all appointments. Doctor: own appointments. Patient: never (no cancellation, no rescheduling).
* Any other transition, or the right transition at the wrong time: **409 `INVALID_STATUS_TRANSITION`**.
* Each change writes a `STATUS_CHANGED` history row; a cancellation sends an e-mail (§10).

## 7. Rescheduling

`PATCH /appointments/{id}/reschedule` with `startAt` and, for secretaries only, an optional `doctorId`.
* Only `CONFIRME` appointments whose start is still in the future (else 409 `INVALID_STATUS_TRANSITION`).
* Secretary: may change the time and the doctor; a new doctor must be an enabled DOCTOR, and the new slot must satisfy that
  doctor's working hours, unavailability, grid and the staff booking window. Doctor: own appointments, time only; a
  `doctorId` different from self → 403.
* The new end = new start + the (new) doctor's current duration.
* **Transactional, same id, new slot secured before the old is released**: one UPDATE of the row (doctor, start, end,
  version). The exclusion constraints compare the new range with the *other* rows, so if the new slot is taken the update
  fails (409 `SLOT_CONFLICT` / `PATIENT_OVERLAP` / `SLOT_UNAVAILABLE`) and the appointment keeps its old slot; if it
  succeeds, the old range is freed in the same commit. Concurrent reschedules of one appointment → optimistic lock, 409.
* A `RESCHEDULED` history row stores the previous doctor, start and end and the new ones, with who and when.
* Access consequence: if the doctor changes, the former doctor's access through this appointment ends (the row no longer
  links them); an assignment or another appointment can still grant access.

## 8. Unavailability workflow (decision 6)

1. A doctor (own) or a secretary sends `POST /doctors/{id}/unavailabilities` (`startAt`, `endAt`; start not in the past).
   A side-effect-free `POST /doctors/{id}/unavailabilities/preview` with the same body returns the conflicts without saving.
2. The backend lists every `PLANIFIE`/`CONFIRME` appointment of that doctor overlapping the period.
3. If there are any, nothing is saved: **409 `UNAVAILABILITY_CONFLICT`** with `conflictingAppointments` (staff appointment
   view), which the frontend displays.
4. Staff resolve each one explicitly with the normal endpoints (cancel, or reschedule to another time or, for secretaries,
   another doctor).
5. They resend the request; it is saved (201) only if **no** conflict remains. A single unresolved appointment refuses it.
6. The system **never** cancels or moves appointments by itself.
7. Concurrency: the final save re-checks inside the transaction, and the database guard (§3, V13) refuses an unavailability
   if a booking committed in between, and refuses a booking that would land in a committed unavailability.

Working hours: replacing the weekly schedule never cancels or moves appointments; appointments outside the new hours stay valid.

## 9. Visibility and access

* PATIENT: own appointments with `id, start, end, status, doctor {id, firstName, lastName, specialty}`.
* DOCTOR: own agenda; patient as the Phase 2 doctor view (`id, fileNumber, firstName, lastName, birthDate`).
* SECRETARY: all agendas; patient `id, fileNumber, firstName, lastName` (full profile through the Phase 2 endpoint).
* ADMIN: no appointment endpoint; 403 everywhere in this phase's scope.
* **`PatientAccessService` is extended**: access if an active assignment exists **or** an appointment of that doctor with that
  patient is `PLANIFIE`, `CONFIRME` or `TERMINE` (`ANNULE`/`ABSENT` never grant access); the patient must still be active.
* Free slots show times only, never who booked the other times.
* `data-retention.md`: "last consultation" = the latest `TERMINE` appointment until Phase 4 consultations exist.

## 10. Confirmation e-mails (AC-06)

* Sent to the patient after a successful **booking**, **cancellation** and **reschedule**; none for `TERMINE`/`ABSENT`.
* Recipient: the profile's e-mail, otherwise the linked account's e-mail; no e-mail address → nothing is sent.
* Plain-text French, using the Phase 1 `EmailSender`: date and time in Africa/Tunis, doctor name, practice name/address/phone
  from the settings when set. No health information, no reason, no other patient data.
* Published as an event and sent **@Async after commit** (like Phase 1 account e-mails): a failure can never roll back or
  cancel the appointment operation, and the API response is already the success response. Failures are logged with the
  appointment id and the error type only (no address, no names).
* No notification table, reminder or retries in this phase: Phase 5 replaces this sender with the full system.

## 11. API (base `/api/v1`)

| Endpoint | Access | Notes |
|---|---|---|
| `GET /doctors/{id}/working-hours`, `PUT …` (+ `/doctors/me/working-hours`) | SECRETARY, DOCTOR own | PUT body `[{dayOfWeek, startTime, endTime}]` replaces the week; overlapping intervals → 400 |
| `GET /doctors/{id}/unavailabilities?from=&to=` (+ `/me/`) | SECRETARY, DOCTOR own | |
| `POST /doctors/{id}/unavailabilities` (+ `/me/`) | SECRETARY, DOCTOR own | 201; 409 `UNAVAILABILITY_CONFLICT` + `conflictingAppointments`; 400 if in the past |
| `POST /doctors/{id}/unavailabilities/preview` (+ `/me/`) | SECRETARY, DOCTOR own | 200 `{conflictingAppointments: [...]}`, nothing saved |
| `DELETE /doctors/{id}/unavailabilities/{uid}` (+ `/me/`) | SECRETARY, DOCTOR own | 204 |
| `GET /doctors/{id}/slots?from=&to=` | PATIENT, SECRETARY, DOCTOR | Free slots `[{start, end}]` within the caller's booking window, range ≤ 31 days |
| `POST /appointments` | PATIENT, SECRETARY, DOCTOR | §5; 201 + `Location` |
| `GET /appointments?from=&to=&doctorId=&patientId=&status=` | PATIENT own, DOCTOR own, SECRETARY all | Range ≤ 62 days; FullCalendar events `id, start, end, status, doctor{…}, patient{…}` (view per role, §9) |
| `GET /appointments/{id}` | same scope | 404 outside scope |
| `PATCH /appointments/{id}/status` | SECRETARY, DOCTOR own | `{status}`; 409 `INVALID_STATUS_TRANSITION` |
| `PATCH /appointments/{id}/reschedule` | SECRETARY, DOCTOR own | `{startAt, doctorId?}` (doctorId: secretary only) |
| `GET /appointments/{id}/history` | SECRETARY, DOCTOR own | `[{changeType, changedAt, changedBy, previous{doctorId,start,end,status}, next{…}}]`, oldest first |

New error codes: `SLOT_UNAVAILABLE` (409), `UNAVAILABILITY_CONFLICT` (409). Activated: `SLOT_CONFLICT`, `PATIENT_OVERLAP`,
`INVALID_STATUS_TRANSITION`. Database constraint names map to codes in `GlobalExceptionHandler` (as in Phases 1–2).
Frontend (FullCalendar): `timeZone: 'Africa/Tunis'`; `/doctors/{id}/slots` for booking views, `/appointments` as events source.

## 12. Tests

* **Booking permissions** for all four roles (admin 403); doctor booking only authorized patients (404 otherwise) and only in
  their own agenda; pending patient 409; archived patient and disabled doctor refused; booking windows per role.
* **AC-05**: N threads booking the same doctor and slot → exactly one 201, the others 409 `SLOT_CONFLICT`; the same patient
  booking two doctors at overlapping times → `PATIENT_OVERLAP`; constraints checked directly in SQL.
* Slot generation: grid, breaks (gaps), unavailability, past, windows, duration change not affecting existing appointments,
  Africa/Tunis vs UTC.
* **Status matrix**: every transition × role × before/after start; patient cannot cancel or reschedule; terminal states; history rows.
* **Rescheduling**: by secretary (time, doctor change with the new doctor's hours/unavailability), by doctor (time only; other
  doctor → 403); history keeps previous and new values; target slot taken → 409 and the appointment keeps its old slot;
  concurrent reschedules → one success; the former doctor loses access after a doctor change.
* **Unavailability**: no overlap → 201; overlap → 409 with the exact conflicting appointments and nothing saved; preview saves
  nothing; resolving by cancel and by reschedule then resending → 201; one unresolved appointment → still 409; concurrent
  booking and unavailability creation → never both committed (threads, both orders), checked in SQL.
* **E-mails**: sent after booking, cancellation and reschedule with the right content; an `EmailSender` that throws does not
  change the 201/200 response nor roll back the appointment; logs contain no address.
* Visibility matrix and exact field sets; `PatientAccessService` with appointments (`CONFIRME`/`TERMINE` grant, `ANNULE`/`ABSENT` do not).
* `appointment_change` cannot be updated or deleted by `cabinet_app`; appointments cannot be deleted.
* Migration test from V10 (existing data intact). Phase 0, 1 and 2 suites keep passing.

## 13. Consistency check with the implementation and earlier plans

* Uses existing pieces without changing their contracts: `doctor` (PK `user_id`, `appointment_duration_minutes`),
  `DoctorRepository.findActiveById` (enabled DOCTOR), `patient.active`, `PatientSelfService.requireOwnPatient`
  (`PATIENT_PROFILE_PENDING`), `PatientAccessService` (extended, same signature), the `practiceZone` bean and the injectable
  `Clock`, `EmailSender` + `@Async` after-commit pattern of Phase 1, `SettingsService` for the practice details, the
  constraint-name → error-code mapping of `GlobalExceptionHandler`, the reserved codes already in `ErrorCode`.
* Phase 0: `btree_gist` was deliberately moved to "the scheduling migration" and `cabinet_owner` was verified able to create
  it (`DatabasePermissionsIT`); V12 does exactly that. `cabinet_app` keeps DML only, and the lock in the triggers needs only
  its existing UPDATE right on `doctor`.
* Phase 1: no change to authentication; the forced-password-change filter and token versioning apply to the new endpoints;
  e-mails stay plain-text French, API messages English.
* Phase 2: doctors keep seeing only the identity view of patients; admins still never see patient details; appointments are
  the planned second ground of access; doctor booking reuses the same access rule; no hard deletes of patient-related data.
* decisions.md: new appointments `CONFIRME`, transitions, no overlap per doctor or patient, no patient self-cancel/reschedule,
  per-doctor duration, Africa/Tunis — all unchanged. Change from the roadmap: a simple confirmation e-mail is sent in Phase 3
  (AC-06); reminders and retries remain Phase 5.

## 14. Approval record (18 nov. 2026)

1. Booking: patient (self), secretary (any active patient, with or without account), doctor (patients authorized through
   `PatientAccessService`); admins cannot book. New appointments `CONFIRME`. **Confirmed (18 nov. 2026): doctors book only in their
   own agenda** (they cannot select another doctor); secretaries book for any doctor; patients book with any available doctor.
2. Booking windows: patients now + 2 h to 90 days; secretaries and doctors now to 365 days.
3. Admins have no access to appointment details or management endpoints (nor to availability management).
4. Status rules as in §6; invalid transitions → 409 `INVALID_STATUS_TRANSITION`; patients cannot cancel or reschedule.
5. Rescheduling included, with the rules of §7 and an appointment history (`appointment_change`).
6. Unavailability over existing appointments: detect and display, staff resolve explicitly, save only when no conflict remains,
   never automatic, transactional re-check and database guard against concurrent bookings (§8, §3).
7. Working hours in Africa/Tunis local time, several intervals per day, breaks = gaps; managed by the doctor (own) and
   secretaries, not admins; changes never cancel or move appointments.
8. No reason-for-visit field (Phase 4, encrypted and audited).
9. Simple confirmation e-mails after booking, cancellation and rescheduling, after commit, never rolling back the operation;
   full notification system, reminders and retries in Phase 5.
10. Other design elements of the proposal kept (UTC storage, own start/end, exclusion constraints for doctor and patient,
    cancelled slots released, no deletion, `PatientAccessService`, access by `PLANIFIE`/`CONFIRME`/`TERMINE`, pending and
    archived patients and disabled doctors cannot be booked, FullCalendar API).
