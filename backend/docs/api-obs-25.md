# API reference: OBS-25 (in-app statistics)

Audience: Member 2 (frontend), Member 3 (API review). Live contract: Swagger UI (`dev` profile), tag "Statistics".
Conventions and errors: `api-conventions.md`. Views: `reporting.md` §1.

## What it does

Each role gets a statistics page inside the application, with its existing account. There is no Metabase login and no
external page. There is one endpoint per role. **The role and the person come only from the access token.**

- No endpoint takes a role, user, doctor, patient or dashboard identifier.
- Any query parameter other than `months` is refused with `400 VALIDATION_FAILED`. For example, `?doctorId=…` cannot
  widen the scope.
- Every endpoint is guarded by `@PreAuthorize` and by the same role check in the service. Another role gets `403`; an
  anonymous call gets `401`.
- A role change or a disabled account takes effect at the next request (database role lookup, `token_version`).

This supersedes Phase 7 decision D1 ("no in-app dashboard") for the four pages below.

**Metabase is unchanged.** It stays an optional back-office tool for the administrator, with the same views, personal
connections, embedding and public sharing off, and checks C1–C10.

## Data rules (unchanged from Phase 7)

- **Aggregates only.** There is no row per patient, appointment, invoice or payment, and no free text.
- **No patient identifier and no clinical content.** Staff pages come from the `reporting` views read by `cabinet_app`.
- **k = 5:** age bands come from `reporting.patient_age_bands` unchanged. A band with fewer than 5 patients, and its
  complementary band, has `patients: null` and `suppressed: true`.
- **Amounts** are exact decimal strings in TND (`"120.500"`); Stripe amounts are in USD (`"12.00"`). Never convert
  them to floating point.
- **Rates** are fractions rounded to 4 decimals (`0.2500` = 25 %); `null` when the denominator is 0.
- **Time zone:** days, ISO weeks (Monday) and months are in Africa/Tunis.
- **Reads are not audited**, like the other list pages, and nothing is written.

## Period

`months` (optional, integer 1–24, default 12): the last `months` calendar months, the current month included.

```json
"period": {"from": "2025-12-01", "to": "2026-11-30", "months": 12}
```

Weekly rows are included when the week starts within the period, or contains its first day. `0`, `25`, `abc` or `1.5`
gives `400`.

## `GET /api/v1/statistics/admin` (ADMIN)

| Field | Source view | Row |
|---|---|---|
| `doctors` | `doctors` | `doctorId, displayName, specialty, enabled` (to label the other rows) |
| `appointmentsByStatus` | `appointments_daily`, summed per month | `month, status, appointments` (practice-wide) |
| `outcomes` | `appointment_outcomes_monthly` | `month, doctorId, booked, completed, noShow, cancelled, noShowRate, cancellationRate` |
| `leadTimes` | `booking_lead_time_monthly` | `month, doctorId, appointments, medianLeadHours, p90LeadHours` |
| `workload` | `doctor_workload_weekly` | `week, doctorId, bookedMinutes, workingMinutes, utilisationRate` |
| `reschedules` | `reschedules_monthly` | `month, doctorId, reschedules, doctorChanges` |
| `patients` | `patients_monthly` | `month, newFiles, withOnlineAccount, inactive` |
| `ageBands` | `patient_age_bands` (no period) | `bandOrder, ageBand, patients` (null when suppressed), `suppressed` |
| `notifications` | `notifications_monthly` | `month, type, status, notifications, deliveryAttempts` |
| `medicalActivity` | `medical_activity_monthly` | `month, doctorId, consultationsFinalized, consultationDrafts, prescriptionsIssued, prescriptionsCancelled, documentsUploaded` |
| `invoicing` | `invoicing_monthly` | `month, doctorId, invoicesIssued, invoicesCancelled, invoicedTnd, paidTnd, outstandingTnd, cancelledTnd` |
| `payments` | `payments_monthly` | `month, method, payments, collectedTnd, correctedPayments, correctedTnd` |
| `receivables` | `receivables_aging` (today, no period) | `bucketOrder, bucket` (`0-30`, `31-60`, `61-90`, `91+`), `invoices, outstandingTnd` |
| `onlinePayments` | `online_payments_monthly` | `month, payments, amountTnd, providerAmountUsd, checkoutAttempts, attemptsCompleted, attemptsExpired, attemptsFailed, attemptsOpen` |

These are the same figures as the CSV export (`GET /reporting/export`), which is unchanged.

## `GET /api/v1/statistics/doctor` (DOCTOR)

The calling doctor's own figures: the `reporting` views filtered on `doctor_id` = the token's user. The columns are
those of the Phase 7 `reporting_doctor` views: **no `doctorId`, no amounts, no other doctor.**

| Field | Row |
|---|---|
| `appointmentsByStatus` | `month, status, appointments` |
| `outcomes` | `month, booked, completed, noShow, cancelled, noShowRate, cancellationRate` |
| `leadTimes` | `month, appointments, medianLeadHours, p90LeadHours` |
| `workload` | `week, bookedMinutes, workingMinutes, utilisationRate` |
| `clinicalActivity` | `month, consultationsFinalized, consultationDrafts, prescriptionsIssued, prescriptionsCancelled` |

## `GET /api/v1/statistics/secretary` (SECRETARY)

These are practice-wide totals per month, with **no breakdown by doctor**. They cover scheduling, patient files and
e-mail delivery.

The page has **no amounts, no billing counts, no medical activity, no age bands** and **no personal-action figures**.
This is the D13 restriction, kept by decisions 1–2 of OBS-25.

| Field | Row |
|---|---|
| `appointmentsByStatus` | `month, status, appointments` |
| `outcomes` | `month, booked, completed, noShow, cancelled, noShowRate, cancellationRate` (summed over doctors, rates recomputed) |
| `leadTimes` | `month, appointments, medianLeadHours, p90LeadHours`. This is a practice-wide median, computed with the formula of the Phase 7 view over every appointment, because per-doctor medians cannot be combined. |
| `reschedules` | `month, reschedules, doctorChanges` |
| `patients` | `month, newFiles, withOnlineAccount, inactive` |
| `notifications` | `month, type, status, notifications, deliveryAttempts` |

## `GET /api/v1/patients/me/statistics` (PATIENT)

The endpoint takes no parameter at all.

The patient is resolved from the token, as for every `/patients/me/*` endpoint. An account whose file is not linked yet
gets the same answer as `GET /patients/me/invoices`.

The figures cover only records that the patient can already list, with no clinical content:

```json
{
  "nextAppointment": {"start": "2026-12-05T09:00:00Z", "end": "2026-12-05T09:30:00Z", "status": "CONFIRME", "doctorName": "Dr Sami Ben Ali"},
  "upcomingAppointments": 2,
  "totalAppointments": 5,
  "appointmentsByYear": [{"year": 2026, "status": "TERMINE", "appointments": 2}],
  "completedVisits": 2,
  "invoices": {"invoices": 1, "cancelled": 0, "invoicedTnd": "120.500", "paidTnd": "20.250", "outstandingTnd": "100.250"},
  "documents": 1
}
```

**Appointment fields**

- `nextAppointment` is `null` when nothing is planned.
- **Upcoming** means `PLANIFIE` or `CONFIRME` with a start after now.
- `appointmentsByYear` counts every status, by calendar year in Africa/Tunis.
- `completedVisits` counts `TERMINE` appointments.

**Invoice fields**

- The invoices are those listed by `GET /patients/me/invoices`: every invoice issued at least once, so drafts are
  never counted.
- `invoices` counts them all, cancelled included.
- `invoicedTnd` and `paidTnd` exclude cancelled invoices.
- `outstandingTnd` is the unpaid balance of the `ISSUED` invoices.

**Documents:** `documents` counts the available (not withdrawn) documents of `GET /patients/me/documents`.

## Tests

`StatisticsIT` covers the following.

**Access and scope**

- Each endpoint is for its own role only: `403` for the other three roles, `401` anonymous.
- Identifier and unknown parameters are refused, and the period is bounded.
- A role change gives `403`, and a disabled account gives `401`, at the next request.

**Figures for each role**

- **Doctors:** two doctors' figures are isolated, with no amounts or identifiers, and are equal to the doctor's own
  `reporting_doctor` views read with a provisioned personal role.
- **Secretary:** totals equal the sum of the ADMIN view, with no amounts, medical activity or doctor breakdown.
- **Admin:** exact amounts, and age bands identical to the view (k = 5).
- **Patients:** two patients' figures are isolated, and drafts and cancelled invoices are counted as the invoice list
  does.
- **Patient account without a linked file:** gets the same answer as on the patient's other pages.

**Side effects:** nothing is written (no audit row, no export log row).
