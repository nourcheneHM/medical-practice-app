# API contract used by the frontend

The frontend follows the backend of this repository; it has no contract of its own.

* **Reference**: `backend/docs/api-conventions.md` (base path, errors, paged lists), `backend/docs/auth.md` (session),
  `backend/docs/api-phase1.md` … `api-phase7.md` (endpoints and rules per module).
* **Live contract**: the Swagger UI of the backend, `http://localhost:8080/swagger-ui.html` (`dev` profile). When the
  documents and Swagger disagree, ask Member 1: the code is the reference.
* **In the code**: every endpoint is one function of `src/services/api/*.ts`, typed with `src/types/domain.ts`.

| Module | Frontend file | Backend document |
|---|---|---|
| Authentication, my account, users, settings | `services/api/account.ts` | `auth.md`, `api-phase1.md`, `api-phase6.md` (settings) |
| Doctors, patient files, assignments, account linking | `services/api/people.ts` | `api-phase2.md` |
| Slots, working hours, absences, appointments | `services/api/scheduling.ts` | `api-phase3.md`, `api-phase5.md` (e-mails of an appointment) |
| Medical record, consultations, prescriptions, documents, access log | `services/api/medical.ts` | `api-phase4.md` |
| Invoices, payments, price list, ledger, alerts, notifications, audit, reporting | `services/api/billing.ts` | `api-phase4.md` (audit), `api-phase5.md`, `api-phase6.md`, `api-phase7.md` |

## Doctor references in the OpenAPI document

Three schemas: `InvoiceDoctorRef` (`{id, name}`, `GET /invoices/{id}`), `AssignmentDoctorRef` (`{id, firstName, lastName}`,
`/assignments`) and `DoctorRef` (`{id, firstName, lastName, specialty}`, appointments and medical). They used to share one
name, so the document showed the last shape everywhere (corrected 25 nov. 2026; the answers did not change).
