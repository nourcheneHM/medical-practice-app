# API reference: Phase 4 (medical records and consultations)

Audience: Member 2 (frontend), Member 3 (API review). Live contract: Swagger UI (`dev` profile). Conventions and errors:
`api-conventions.md`. Earlier phases: `api-phase1.md`, `api-phase2.md`, `api-phase3.md`. Design and decisions:
`project-reference/phase-4-approved-plan.md`.

## Rules the frontend must implement

1. **Who sees what.** Medical endpoints are for **doctors** (`/api/v1/patients/{id}/...`, `/consultations/...`, ...) and
   for the **patient's own record** (`/api/v1/patients/me/...`). Secretaries and admins always get `403 ACCESS_DENIED`:
   do not show medical menus to them.
2. **404 is normal for doctors** who are not (or no longer) authorized for a patient (no active assignment and no
   PLANIFIE/CONFIRME/TERMINE appointment). Show "patient not found or not accessible".
3. **Drafts and finalization.** A consultation is created as `DRAFT`; only its author sees, edits and finalizes it.
   `POST /consultations/{id}/finalize` makes it visible to colleagues and to the patient, and locks it: after that, `PUT`
   answers `409 CONSULTATION_FINALIZED` and corrections go through **addenda**. Ask for confirmation before finalizing.
4. **Nothing is deleted.** History entries are set `INACTIVE`, prescriptions are `CANCELLED`, documents are `WITHDRAWN`.
   There is no DELETE endpoint.
5. **Patients never see clinical notes** (`notes`, and addenda on `NOTES`/`GENERAL`), drafts, prescriptions of drafts,
   or withdrawn documents. The patient views below simply do not contain those fields.
6. **Uploads**: `multipart/form-data` with parts `file`, `category`, `title`; PDF, JPEG or PNG only, **≤ 10 MB**. The type
   is detected from the file content (the browser's MIME type and the file name are ignored): `400
   DOCUMENT_TYPE_NOT_ALLOWED`, `413 DOCUMENT_TOO_LARGE`. Check the size client-side first.
7. **Downloads** (`.../content`) return the file as an attachment with `Cache-Control: no-store`; fetch them with the
   `Authorization` header (e.g. `fetch` → `blob` → object URL), never by putting the token in a URL.
8. **Archived patient files** are read-only for the patient (`409 MEDICAL_RECORD_READ_ONLY` on upload); doctors lose
   access to archived files (404).
9. **Pending patient accounts** get `409 PATIENT_PROFILE_PENDING` on every `/patients/me/...` endpoint (as in Phase 2).

## Enumerations

| Name | Values |
|---|---|
| History `category` | `ALLERGY`, `MEDICAL_ANTECEDENT`, `SURGICAL_ANTECEDENT`, `FAMILY_ANTECEDENT`, `TREATMENT`, `OTHER` |
| History `status` | `ACTIVE`, `INACTIVE` |
| Consultation `status` | `DRAFT`, `FINALIZED` |
| Addendum `field` | `REASON`, `NOTES`, `DIAGNOSIS`, `PATIENT_SUMMARY`, `GENERAL` (patients see REASON, DIAGNOSIS, PATIENT_SUMMARY) |
| Prescription `status` | `ACTIVE`, `CANCELLED` |
| Document `category` | `LAB_RESULT`, `IMAGING`, `REPORT`, `PRESCRIPTION_SCAN`, `OTHER` |
| Document `status` | `AVAILABLE`, `WITHDRAWN` |
| `uploaderRole` | `DOCTOR`, `PATIENT` |

Pages use the Phase 2 shape `{content, page, size, totalElements, totalPages}` (`page` from 0, `size` 1–100, default 20).

## Doctor endpoints (role DOCTOR)

| Method and path | Body / params | Result |
|---|---|---|
| `GET /patients/{patientId}/medical-record` | – | `MedicalRecordView`: `{patientId, historyEntries[], consultations[], prescriptions[], documents[]}`: active entries, 10 latest visible consultations, active prescriptions, 20 latest documents (use the list endpoints for more) |
| `GET /patients/{patientId}/history-entries` | – | `HistoryEntryView[]` |
| `POST /patients/{patientId}/history-entries` | `{category, content}` (content ≤ 2000) | 201 `HistoryEntryView` |
| `PUT /history-entries/{id}` | `{category, content, status}` | `HistoryEntryView` (any authorized doctor) |
| `GET /history-entries/{id}/revisions` | – | `[{revision, category, content, status, changedBy, changedAt}]` |
| `GET /patients/{patientId}/consultations` | `page`, `size` | page of `ConsultationView`: finalized ones + your drafts, newest first |
| `POST /patients/{patientId}/consultations` | `{appointmentId?, consultedAt?, reason?, notes?, diagnosis?, patientSummary?}` | 201 `ConsultationView` (DRAFT) |
| `GET /consultations/{id}` | – | `ConsultationView` |
| `PUT /consultations/{id}` | same fields (without `appointmentId`) | `ConsultationView`; author's draft only |
| `POST /consultations/{id}/finalize` | – | `ConsultationView` (FINALIZED) |
| `POST /consultations/{id}/addenda` | `{field, content}` | `ConsultationView`; author, finalized only |
| `GET /consultations/{id}/revisions` | – | `[{revision, reason, notes, diagnosis, patientSummary, changedBy, changedAt}]` |
| `POST /consultations/{id}/prescriptions` | `{items: [{medication, dosage?, frequency?, duration?, instructions?}]}` (1–30 items) | 201 `PrescriptionView`; consultation author only |
| `GET /patients/{patientId}/prescriptions` | `page`, `size` | page of `PrescriptionView` |
| `GET /prescriptions/{id}` | – | `PrescriptionView` |
| `PATCH /prescriptions/{id}/cancel` | – | `PrescriptionView` (CANCELLED); author only; repeating is harmless |
| `GET /prescriptions/{id}/pdf` | – | Printable prescription (`application/pdf`, attachment `ordonnance-YYYY-MM-DD.pdf`); any prescription the doctor can see; a cancelled one is watermarked « ANNULÉE ». Added 2 Dec. 2026, see below |
| `POST /patients/{patientId}/documents` | multipart `file`, `category`, `title` (≤ 200) | 201 `DocumentView` |
| `GET /patients/{patientId}/documents` | `page`, `size` | page of `DocumentView` (withdrawn included) |
| `GET /documents/{id}` | – | `DocumentView` |
| `GET /documents/{id}/content` | – | the file (also withdrawn ones) |
| `PATCH /documents/{id}/withdraw` | – | `DocumentView`; uploader only |

Text limits: consultation fields ≤ 10 000 characters, addendum ≤ 10 000, medication/dosage/frequency/duration ≤ 200,
instructions ≤ 1000. `consultedAt` defaults to now and cannot be in the future. `appointmentId` must be one of your
appointments with this patient (`400` otherwise); it does **not** change the appointment status (set TERMINE separately,
Phase 3).

### Doctor views

* `HistoryEntryView`: `{id, category, content, status, createdAt, createdBy, updatedAt, updatedBy}`
* `ConsultationView`: `{id, patientId, doctor {id, firstName, lastName, specialty}, appointmentId, consultedAt, reason,
  notes, diagnosis, patientSummary, status, finalizedAt, addenda: [{id, field, content, authorId, createdAt}], createdAt,
  updatedAt}`
* `PrescriptionView`: `{id, consultationId, patientId, doctor, issuedAt, items[], status, cancelledAt}`
* `DocumentView`: `{id, patientId, category, title, originalFilename, contentType, sizeBytes, uploadedAt, uploaderRole,
  uploadedBy, status, withdrawnAt}`

## Patient endpoints (role PATIENT, own record)

| Method and path | Result |
|---|---|
| `GET /patients/me/medical-record` | `{historyEntries[], consultations[], prescriptions[], documents[]}` |
| `GET /patients/me/history-entries` | `[{id, category, content, status, updatedAt}]` |
| `GET /patients/me/consultations` | page of `{id, consultedAt, doctor, reason, diagnosis, patientSummary, addenda: [{field, content, createdAt}]}` (finalized only) |
| `GET /patients/me/consultations/{id}` | same view; 404 for drafts |
| `GET /patients/me/prescriptions` | page of `PrescriptionView` (finalized consultations only) |
| `GET /patients/me/prescriptions/{id}/pdf` | Printable prescription (PDF): own **active** prescriptions of finalized consultations only; any other id, a cancelled prescription included, is 404 |
| `GET /patients/me/documents` | page of `{id, category, title, originalFilename, contentType, sizeBytes, uploadedAt, uploaderRole, uploadedByMe}` (available only) |
| `POST /patients/me/documents` | multipart `file`, `category`, `title` → 201 (same view) |
| `GET /patients/me/documents/{id}/content` | the file |
| `PATCH /patients/me/documents/{id}/withdraw` | only documents you uploaded (`403 NOT_AUTHOR` otherwise) |
| `GET /patients/me/access-log?from=&to=&page=&size=` | who accessed my record (see below) |

## Audit views

* **Patient** `GET /patients/me/access-log` (`from`, `to` ISO instants, range ≤ 366 days; `size` ≤ 200, default 50):
  `{content: [{occurredAt, action, targetType, actorRole, actorName}], page, size, totalElements}`. `actorName` is
  `"vous"` for the patient's own accesses and `"Dr <first> <last>"` for doctors. No medical content.
* **Admin** `GET /audit?from=&to=&patientId=&actorId=&action=&targetType=&page=&size=`: `{content: [{occurredAt, actorId,
  actorRole, action, targetType, targetId, patientId}], ...}`. Metadata only (no IP, no names, no content). `action`:
  `READ`, `CREATE`, `UPDATE`, `DELETE`, `DOWNLOAD`, `ASSIGN`, `REVOKE`, `LINK`, `INTEGRITY_FAILURE`, `EXPORT`
  (prescription PDF).
* **Consulting the audit is itself recorded**: each successful call adds one `READ` row with `targetType` `AUDIT_LOG`
  (admin view; `targetId` = the `patientId` filter used, if any) or `PATIENT_ACCESS_LOG` (patient view; `targetId` = the
  patient). These rows have no `patientId`, so they never appear in a patient's access log, and a response never
  includes its own row. "Who consulted the audit log": `GET /audit?targetType=AUDIT_LOG&from=…&to=…`.

`targetType` values: `MEDICAL_RECORD`, `MEDICAL_HISTORY_LIST`, `MEDICAL_HISTORY_ENTRY`, `CONSULTATION`,
`CONSULTATION_LIST`, `CONSULTATION_ADDENDUM`, `PRESCRIPTION`, `PRESCRIPTION_LIST`, `MEDICAL_DOCUMENT`,
`MEDICAL_DOCUMENT_LIST`, `AUDIT_LOG`, `PATIENT_ACCESS_LOG`, plus the Phase 2 types.

**Printable prescriptions (added 2 Dec. 2026).** The PDF prints the practice name, address and phone (current
settings), the prescribing doctor and specialty, the issue date (Africa/Tunis), the patient's name and age on the issue
date (nothing else about the patient: no file number, no contact details), the items, and « Signature et cachet du
médecin » with the practice stamp **active when the prescription was issued** (`prescription.stamp_id`, V28, locked by
a trigger). Prescriptions issued before V28, or while no stamp was active, print without a stamp and leave room for a
handwritten signature. Never the consultation notes, reason or diagnosis. Same prescription and status: same bytes.
Response headers as the invoice PDFs (`nosniff`, `Cache-Control: no-store`). Each download records one `EXPORT` row,
target `PRESCRIPTION`, with the patient, so it appears in the patient's access log. SECRETARY and ADMIN: 403 on both
endpoints; a doctor without access to the patient: 404.

**Integrity failures**: if a stored document fails its integrity check, the download answers `500
DOCUMENT_INTEGRITY_FAILED` with no content, and an `INTEGRITY_FAILURE` row (actor, document, patient) is recorded; the
patient sees it in their access log. Show "this document cannot be opened, the practice has been notified" and do not retry
in a loop.

## New error codes

| HTTP | `code` | When |
|---|---|---|
| 409 | `CONSULTATION_FINALIZED` | editing or finalizing a finalized consultation |
| 409 | `CONFLICT` | addendum on a draft (edit the draft instead) |
| 403 | `NOT_AUTHOR` | editing, cancelling or withdrawing something another user created |
| 409 | `MEDICAL_RECORD_READ_ONLY` | adding data to an archived patient file |
| 400 | `DOCUMENT_TYPE_NOT_ALLOWED` | file content is not PDF, JPEG or PNG (or empty) |
| 413 | `DOCUMENT_TOO_LARGE` | file over 10 MB |
| 500 | `DOCUMENT_INTEGRITY_FAILED` | stored document failed decryption or its SHA-256 check, or its file is missing (no content returned; incident recorded) |
