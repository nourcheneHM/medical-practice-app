# API reference: Phase 3 (appointments and scheduling)

Audience: Member 2 (frontend), Member 3 (API review). Live contract: Swagger UI (`dev` profile). Conventions and errors:
`api-conventions.md`. Earlier phases: `api-phase1.md`, `api-phase2.md`.

## Rules the frontend must implement

1. **Time zone.** Every instant is ISO-8601 UTC in responses (`2026-11-20T08:30:00Z`); send instants with an offset
   (`2026-11-20T09:30:00+01:00`). Configure FullCalendar with `timeZone: 'Africa/Tunis'`.
2. **Book only from the slot list.** Get free slots with `GET /doctors/{id}/slots`, then `POST /appointments` with one of the
   returned `start` values. Anything else answers `409 SLOT_UNAVAILABLE`.
3. **Someone else may have just taken the slot**: on `409 SLOT_CONFLICT`, refresh the slots and let the user pick again.
   `409 PATIENT_OVERLAP` means the patient already has an appointment at that time (with any doctor).
4. **Pending accounts** (`409 PATIENT_PROFILE_PENDING`): same message as in Phase 2; the patient cannot book yet.
5. **Patients may cancel their own appointment until 24 hours before its start** (rule of 23 nov. 2026, replacing
   "patients cannot cancel"), whoever booked it: `PATCH /appointments/{id}/status` with `{"status": "ANNULE"}`.
   * Exactly 24 hours before the start is still allowed; later answers **409 `CANCELLATION_TOO_LATE`** with
     `cancellableUntil` (the last allowed instant, ISO UTC). The limit is computed on instants: show it converted to
     Africa/Tunis time, never compute it from local dates.
   * Show the "Annuler" button only while `now ≤ start − 24 h` and the status is `CONFIRME` (hide it otherwise), ask for
     confirmation, and still handle 409 `CANCELLATION_TOO_LATE` (the backend decides, e.g. when the page was left open).
     After the limit, tell the patient to call the practice, using the frontend setting `VITE_PRACTICE_PHONE`
     (decision B-03: no backend endpoint provides the practice phone to patients).
   * Patients **cannot move** an appointment, nor set any other status (403).
6. **Unavailability workflow** (doctor or secretary): call `.../unavailabilities/preview` (or try to save); if
   `conflictingAppointments` is not empty, display them, let staff cancel or reschedule each one, then save again. The
   server never cancels or moves an appointment by itself, and refuses the save while one conflict remains.
7. **E-mails** are sent automatically to the patient after booking, cancellation and rescheduling. An e-mail problem never
   makes the request fail: a 201/200 means the operation is done.

## Booking windows

| Who books or reschedules | Earliest | Latest |
|---|---|---|
| Patient | now + 2 hours | now + 90 days |
| Secretary, doctor | now | now + 365 days |

## Appointment views (by role)

| Field | Patient | Doctor | Secretary |
|---|---|---|---|
| `id`, `start`, `end`, `status` | ✓ | ✓ | ✓ |
| `doctor` `{id, firstName, lastName, specialty}` | ✓ | ✓ | ✓ |
| `patient` | – | `{id, fileNumber, firstName, lastName, birthDate}` | `{id, fileNumber, firstName, lastName}` |

`status`: `CONFIRME` (all new appointments), `TERMINE`, `ABSENT`, `ANNULE` (`PLANIFIE` exists but is never created).
Admins have no access to appointments or schedules (403).

## Slots and schedules

`{doctor}` is a doctor id, or `me` for the logged-in doctor.

| Endpoint | Who | Body / query | Success | Errors |
|---|---|---|---|---|
| `GET /doctors/{doctor}/slots` | PATIENT, SECRETARY, DOCTOR | `from`, `to` (≤ 31 days) | 200 `[{start, end}]`, free slots in the caller's booking window | 400, 404 (inactive doctor) |
| `GET /doctors/{doctor}/working-hours` | DOCTOR (own), SECRETARY | – | 200 `[{dayOfWeek, startTime, endTime}]` | 404 (another doctor's, for a doctor) |
| `PUT /doctors/{doctor}/working-hours` | DOCTOR (own), SECRETARY | the whole week: `[{dayOfWeek: 1–7 (Monday = 1), startTime: "08:00", endTime: "12:00"}, …]` | 200 the saved week | 400 (overlapping intervals, invalid day/time) |
| `GET /doctors/{doctor}/unavailabilities` | DOCTOR (own), SECRETARY | `from`, `to` | 200 `[{id, doctorId, startAt, endAt}]` | |
| `POST /doctors/{doctor}/unavailabilities/preview` | DOCTOR (own), SECRETARY | `startAt, endAt` | 200 `{conflictingAppointments: [appointment view]}`, nothing saved | 400 |
| `POST /doctors/{doctor}/unavailabilities` | DOCTOR (own), SECRETARY | `startAt` (not in the past), `endAt` | **201** | **409 `UNAVAILABILITY_CONFLICT`** + `conflictingAppointments`; 400 |
| `DELETE /doctors/{doctor}/unavailabilities/{id}` | DOCTOR (own), SECRETARY | – | 204 | 404 |

Working hours are local times; breaks are the gaps between intervals of the same day (e.g. 08:00–12:00 and 13:00–18:00).
Slots start at the beginning of each interval and last the doctor's appointment duration (set by an admin, Phase 2).
Changing the working hours never cancels or moves existing appointments.

## Appointments

| Endpoint | Who | Body / query | Success | Errors |
|---|---|---|---|---|
| `POST /appointments` | PATIENT | `doctorId`, `startAt` | **201** + `Location` | 409 `SLOT_UNAVAILABLE`, `SLOT_CONFLICT`, `PATIENT_OVERLAP`, `PATIENT_PROFILE_PENDING`; 400 `NOT_A_DOCTOR` |
| | SECRETARY | `doctorId`, `patientId`, `startAt` | 201 | same; 404 patient; 409 `CONFLICT` (archived patient) |
| | DOCTOR | `patientId`, `startAt` (`doctorId` omitted or = self) | 201 | same; 404 (patient not authorized for this doctor); 403 (another doctor) |
| `GET /appointments` | PATIENT (own), DOCTOR (own agenda), SECRETARY (all) | `from`, `to` (≤ 62 days), `doctorId?`, `patientId?`, `status?` | 200 list (FullCalendar events source) | 400 |
| `GET /appointments/{id}` | same scope | – | 200 | 404 outside the scope |
| `PATCH /appointments/{id}/status` | SECRETARY, DOCTOR (own) | `status`: `ANNULE` (before the start), `TERMINE` or `ABSENT` (after the start) | 200 | **409 `INVALID_STATUS_TRANSITION`**; 404 |
| | PATIENT (own) | `status`: `ANNULE` only, at least 24 hours before the start | 200 (patient view) | **409 `CANCELLATION_TOO_LATE`** (+ `cancellableUntil`); 409 `INVALID_STATUS_TRANSITION` (already cancelled, done or absent); 403 (any other status); 404 (not the patient's appointment) |
| `PATCH /appointments/{id}/reschedule` | SECRETARY (time and doctor), DOCTOR (own, time only) | `startAt`, `doctorId?` (secretary only) | 200 (same `id`) | 409 `SLOT_UNAVAILABLE`, `SLOT_CONFLICT`, `PATIENT_OVERLAP`, `INVALID_STATUS_TRANSITION` (not `CONFIRME` or already started); 403 (doctor changing the doctor) |
| `GET /appointments/{id}/history` | SECRETARY, DOCTOR (own) | – | 200 `[{changeType, changedAt, changedBy, previous, next}]` | 404 |

History: `changeType` is `CREATED`, `RESCHEDULED` or `STATUS_CHANGED`; `previous` and `next` are
`{doctorId, start, end, status}` (`previous` is `null` for `CREATED`). A failed reschedule changes nothing: the appointment
keeps its old slot.

## Effect on patient access

A doctor can see a patient (Phase 2 doctor view) while an appointment with them is `CONFIRME`, `PLANIFIE` or `TERMINE`, in
addition to admin assignments. A cancelled or missed appointment does not grant access. Doctors can only book patients they
can already see (assignment or previous/current appointment).
