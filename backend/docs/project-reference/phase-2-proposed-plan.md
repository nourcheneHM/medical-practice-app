> Superseded: this proposal was approved with decisions and clarifications on 18 nov. 2026. The complete approved text below is identical to `phase-2-approved-plan.md`, which is the reference.

# Phase 2 plan: patient and doctor management (APPROVED)

Proposed and approved 18 nov. 2026. Approval record: section 11. Implementation follows this document; any deviation is
recorded in `docs/decisions.md`.

Sources: cahier §2 (Secrétaire "gérer les patients… sans accès au contenu médical"), §3.3, AC-02/03/04; project brief §6 and §10;
decisions.md (patient-account linking, doctor access rule, per-doctor appointment duration); reserved codes `DUPLICATE_PATIENT`,
`PATIENT_PROFILE_PENDING`; Phase 1 left `consent.patient_id` without its foreign key.

## 1. Scope

In scope:
* **Patient profiles** (administrative data only): created by a secretary (walk-in, phone call) or from an online registration.
* **Linking** a patient user account to a patient profile: automatic when reliable, otherwise an admin queue.
* **Doctor profiles**: specialty and per-doctor appointment duration, created automatically for every DOCTOR account.
* **Doctor–patient assignments** by an admin (one of the two grounds for doctor access; the other, appointments, arrives in Phase 3).
* **A single access service** answering "may this doctor see this patient?", used by Phase 3 and Phase 4.
* Consent recorded on a profile created by a secretary; `consent.patient_id` foreign key.

Out of scope: appointments and working hours (Phase 3); **antecedents and allergies** and all medical content (Phase 4).

## 2. Data model (Flyway V7–V10, run by cabinet_owner)

**`patient`** (administrative profile)
| Column | Notes |
|---|---|
| `id` UUID | |
| `file_number` | Unique, generated automatically from a database sequence, format `P-000123` (6 digits, zero-padded; widens beyond 999 999). Never reused, never edited |
| `user_id` | Nullable, unique, FK `users`: the linked PATIENT account |
| `first_name`, `last_name` | Required. Same name rules as Phase 1 |
| `birth_date` | **Required (NOT NULL)**, past date, from 1900-01-01. See §3 |
| `phone` (E.164), `email`, `address_line`, `city`, `postal_code` | Optional contact data |
| `active` | Archiving instead of deletion (§6) |
| `created_at/by`, `updated_at/by` | |

No sex/gender field (data minimisation). Indexes for search on lower(last_name, first_name), birth_date, phone, lower(email),
file_number. A linked account must have role PATIENT (checked in the service).

**`doctor`** (1:1 with a DOCTOR user): `user_id` (PK/FK), `specialty` (optional text, ≤ 100), `appointment_duration_minutes`
(default 30, 10–120, multiple of 5; database CHECK), `updated_at/by`. Created automatically when an account becomes DOCTOR
(admin creation or role change). Kept if the role changes away from DOCTOR (history for appointments), but then hidden from lists.

**`doctor_patient_assignment`**: `id`, `doctor_id`, `patient_id`, `assigned_by`, `assigned_at`, `revoked_by`, `revoked_at`.
At most one *active* assignment per doctor–patient pair (partial unique index). Revoking keeps the row (history).

**`patient_link_request`** (admin queue): `user_id` (unique while open), `reason` (`AMBIGUOUS_MATCH` or
`MISSING_BIRTH_DATE`), `created_at`, `resolved_at`, `resolved_by`, `resolution` (`LINKED`, `PROFILE_CREATED`).

**`consent`**: add the FK on `patient_id`. When an online account is linked to a profile, its registration consent stays on
`user_id` (history is never rewritten); the profile's consent history is read through both columns.

## 3. Birth date: registration, profile creation and linking

The rule is: **a patient profile always has a birth date, and the system never creates an incomplete profile or guesses one.**

| Path | Birth date source | Missing birth date |
|---|---|---|
| Online registration (`POST /auth/register`) | Required by the API since Phase 1 (`@NotNull`, past, ≥ 1900-01-01), stored in `users.reg_birth_date` | Impossible: 400 `VALIDATION_FAILED`, no account is created |
| Secretary creates a profile (`POST /patients`) | Required field | 400 `VALIDATION_FAILED`; nothing is created |
| Secretary edits a profile (`PUT /patients/{id}`) | Required field | 400; a birth date can be corrected but never removed |
| Automatic linking / creation (§4) | `users.reg_birth_date` | **No automatic action at all** (no link, no profile). The account goes to the admin queue with reason `MISSING_BIRTH_DATE` |
| Admin "create profile from account" | `users.reg_birth_date` | **Refused** (409 `PATIENT_BIRTH_DATE_MISSING`). The admin instead asks a secretary to create the profile (with the birth date confirmed by the patient), then links the account to it |

Why `users.reg_birth_date` stays nullable: staff accounts never have one, and rows created before Phase 1 had none. A PATIENT
account without it can only exist through manual SQL or pre-Phase 1 data (the dev database currently has no users). A
database CHECK is deliberately not added: it would also be evaluated on unrelated updates (login counters) of such legacy
rows and lock those users out.

A birth date is never used alone for matching, and a missing one is never treated as a wildcard.

## 4. Account ↔ profile linking (decisions.md: "automatic only with verified email and a reliable match")

Runs when a patient **verifies their e-mail** (Phase 1 hook), and lazily on first access to `GET /patients/me` for accounts
verified before Phase 2 is deployed. Names are compared case- and accent-insensitively and with collapsed spaces
("Bén  Sálah" = "ben salah"). E-mails are compared in their stored normalised form.

| Situation (account has a verified e-mail **and** a birth date) | Result |
|---|---|
| Exactly one unlinked, active profile with the same e-mail **and** same birth date **and** same first and last name | **Auto-link** |
| No profile matches on e-mail, and none on (first name + last name + birth date) | **Create a new profile** from the registration data (names, birth date, phone, e-mail) and link it |
| Anything else (partial match, several candidates, a candidate already linked or archived) | **Pending**: request `AMBIGUOUS_MATCH` in the admin queue |
| The account has no birth date | **Pending**: request `MISSING_BIRTH_DATE` (§3) |

Linking is idempotent and concurrency-safe (unique `patient.user_id`, unique open request per account).

**Pending accounts** can log in and use every account-management feature (`/users/me`, password, phone verification), but
every patient feature (`/patients/me` now, booking in Phase 3, own documents and invoices later) answers
**409 `PATIENT_PROFILE_PENDING`** until an admin resolves the request. The frontend shows "your file is being verified by the
practice".

Admin queue: for each pending account, the account's id, names, birth date (or "missing") and **masked e-mail**
(`a***@gmail.com`: first character, `***`, full domain), plus candidate profiles with: id, file number, names, birth date, masked
e-mail. Actions: **link to profile X** (refused with 409 `PATIENT_ALREADY_LINKED` if X is linked), or **create a new profile**
from the account (refused if the birth date is missing, §3).

## 5. Access rules and visible fields

### 5.1 Who may do what (server-side, every endpoint + service checks)
| Action | PATIENT | SECRETARY | DOCTOR | ADMIN |
|---|---|---|---|---|
| Read a patient profile | Own (full view) | All (full view) | Authorized patients only (doctor view) | Never the full profile; minimal view in linking/assignment screens |
| Create, edit, archive a profile | Own contact fields only | Yes | No | No |
| Search patients | – | All (full view) | Own authorized patients (doctor view) | Minimal search for assignment |
| Doctor list | Yes | Yes | Yes | Yes |
| Edit doctor specialty | – | – | Own | All doctors |
| Set appointment duration | – | – | **No** | Yes (only admins) |
| Assignments | – | – | Read own | Create, revoke, list |
| Link queue | – | – | – | Yes |

### 5.2 Exact fields per view (minimum necessary)
| Field | Full view (secretary, patient's own) | Doctor view | Admin minimal view |
|---|---|---|---|
| `id` | ✓ | ✓ | ✓ |
| `fileNumber` | ✓ | ✓ | ✓ (needed to tell homonyms apart when assigning or linking) |
| `firstName`, `lastName` | ✓ | ✓ | ✓ |
| `birthDate` | ✓ | ✓ (identity check and age) | ✓ |
| `phone` | ✓ | – | – |
| `email` | ✓ | – | masked only |
| `addressLine`, `city`, `postalCode` | ✓ | – | – |
| `active` | ✓ | – (doctors only see active patients) | ✓ |
| `linked` (has an account) | ✓ (secretary only) | – | ✓ |
| `createdAt`, `updatedAt` | ✓ (secretary only) | – | – |

Rationale for the doctor view: identity (file number, names, birth date) is what a doctor needs to identify the right patient;
contacting patients and managing addresses is administrative work done by the secretary. If doctors later need the phone
number (e.g. to call back a patient), it is a one-field change requiring an explicit decision.
Each view is a separate DTO, so no field can leak by accident; tests assert the exact JSON keys of each view.

## 6. Doctor access service

`PatientAccessService.canDoctorAccess(doctorId, patientId)`: true if an **active assignment** exists and the patient is
active. Phase 3 adds "or an appointment in status PLANIFIE, CONFIRME or TERMINE" (ANNULE/ABSENT do not count). Every
doctor-facing patient endpoint goes through it, and Phase 4's medical endpoints will too. A doctor asking for a patient they
cannot access gets **404 `NOT_FOUND`** (not 403), so patient existence is not revealed.

## 7. Duplicates, archiving, retention

* Creating a profile (or changing names/birth date) so that it has the same normalised names and birth date as another profile
  returns **409 `DUPLICATE_PATIENT`** with the candidate's file number; the secretary resends with `"confirmDuplicate": true`
  for a genuine homonym.
* No deletion endpoint and no deletion in the database role's normal use: profiles are **archived** (`active = false`), hidden
  from default searches, restorable by a secretary.
* Retention is documented in `docs/data-retention.md` (new): the applicable retention period for patient files is stated
  there with its legal basis, to be confirmed by the practice; archived profiles are kept for that period. **No automatic
  purge is implemented in this phase.** The document does not claim legal compliance.

## 8. API (base `/api/v1`)

| Endpoint | Access | Notes |
|---|---|---|
| `GET /patients?q=&active=&page=&size=` | SECRETARY (full view) | q: name, file number, phone, e-mail |
| `POST /patients` | SECRETARY | Requires `consentRecorded: true`: consent stored with `patient_id`, policy version and `recorded_by` = the secretary. 409 `DUPLICATE_PATIENT` |
| `GET /patients/{id}` | SECRETARY (full); DOCTOR if authorized (doctor view, else 404); PATIENT if own (full) | |
| `PUT /patients/{id}` | SECRETARY | Birth date required |
| `PATCH /patients/{id}/active` | SECRETARY | Archive / restore |
| `GET /patients/me`, `PUT /patients/me` | PATIENT | Full view; edit phone and address only. 409 `PATIENT_PROFILE_PENDING` |
| `GET /doctors`, `GET /doctors/{id}` | Any authenticated | Active doctors: id, names, specialty, appointment duration |
| `PUT /doctors/{id}` | ADMIN | specialty, appointmentDurationMinutes |
| `GET /doctors/me`, `PUT /doctors/me` | DOCTOR | PUT: specialty only |
| `GET /doctors/me/patients?q=&page=&size=` | DOCTOR | Authorized active patients, doctor view |
| `GET /admin/patients?q=` | ADMIN | Minimal view, for assignments |
| `POST /assignments`, `PATCH /assignments/{id}/revoke`, `GET /assignments?doctorId=&patientId=&active=` | ADMIN | Changes are written to `audit_log` (they grant access to medical data) |
| `GET /patient-links`, `POST /patient-links/{userId}/link`, `POST /patient-links/{userId}/create-profile` | ADMIN | Minimal view, masked e-mail |

New error codes: `DUPLICATE_PATIENT` (409), `PATIENT_PROFILE_PENDING` (409), `PATIENT_ALREADY_LINKED` (409),
`PATIENT_BIRTH_DATE_MISSING` (409), `ASSIGNMENT_EXISTS` (409), `NOT_A_DOCTOR` (400).

## 9. Tests

* Linking matrix: auto-link, auto-create, every ambiguous case, accent/case/space-insensitive names, missing birth date (no
  automatic action, refused admin creation), lazy linking, two simultaneous verifications.
* Access matrix per role and endpoint; doctor without or with a revoked assignment → 404; archived patient → 404 for doctors;
  **exact JSON field sets** of the full, doctor and admin views; admin never receives a full profile; pending account → 409 on
  patient features but 200 on account features.
* Duplicate detection and override; archiving and restore; no delete route.
* Doctor profile auto-creation (admin creation, role change), duration only by admins (doctor attempt → 403), duration bounds.
* Assignment uniqueness, revoke history, audit entries.
* Consent rows for secretary-created profiles (`recorded_by` = secretary).
* Migration test from V6 with existing users; masked e-mail format. Phase 0/1 suites keep passing.

## 10. Development database: PostgreSQL 17 vs 18.6

**Finding (18 nov. 2026, read-only checks).** The approved version is 18.6 and the tests use 18.6, but `docker-compose.dev.yml`
runs `postgres:17`. The running dev database is PostgreSQL 17.12, Flyway at V6, no users, about 8 MB, stored in the Docker
volume `backend_pgdata` mounted at `/var/lib/postgresql/data`.

**Why not just change the image tag.** A PostgreSQL major version cannot open another major version's data directory, and the
18 images also expect the volume at `/var/lib/postgresql` (not `.../data`). Pointing 18.6 at the existing volume would fail
or, worse, initialise a new cluster next to the old one. In-place `pg_upgrade` needs both binaries in one container and is
not worth the risk for a dev database.

**Safest path: dump and restore into a NEW volume, keeping the old one untouched.**
1. Back up while 17 still runs: `pg_dumpall --globals-only` (roles, for reference) and `pg_dump -Fc` of `cabinet` as the
   superuser, copied out of the container to a git-ignored folder (`backend/backups/`, added to `.gitignore`).
2. In `docker-compose.dev.yml`: image `postgres:18.6`, a **new** volume name (`pgdata18`) mounted at `/var/lib/postgresql`.
   The old volume `backend_pgdata` is no longer mounted but is **not deleted**.
3. Start 18.6: the init script creates the three roles on the empty volume with the passwords from `.env`.
4. Restore the dump with `pg_restore` as the superuser (objects keep `cabinet_owner` as owner; grants, default privileges and
   the Flyway history come with it).
5. Verify: `select version()`, Flyway history at V6, row counts, the app starts with `dev,local`, and `DatabasePermissionsIT`-style
   checks (cabinet_app cannot create tables, metabase_ro cannot read).
6. Rollback at any time: switch the compose file back to `postgres:17` + `backend_pgdata`; the old data was never modified.
7. Deleting `backend_pgdata` happens **only on your explicit approval**, after a period of normal use.

Since the dev database has no users today, an empty 18.6 database rebuilt by Flyway would also work, but the dump/restore path
is used anyway because it loses nothing. This is done as a separate, approved step, not silently during Phase 2.

## 11. Approval record (18 nov. 2026)

1. Antecedents and allergies remain in Phase 4.
2. Pending patient accounts can log in and use account-management features, but not patient features until an admin resolves the link.
3. Only secretaries view and edit full administrative patient profiles; admins see only the minimum needed for linking and assignments.
4. Unique, automatically generated file number `P-000123`.
5. No sex field.
6. Doctors edit their own specialty; only admins set or change the appointment duration.
7. Unauthorized doctors get 404, not 403.
8. 409 `DUPLICATE_PATIENT` with an explicit `confirmDuplicate` option.
9. Archive only, no deletion; retention period documented, no automatic deletion in this phase.
10. Secretaries creating a profile confirm consent was obtained; the secretary is recorded as `recorded_by`.

Clarifications requested at approval and answered above: missing birth date (§3), doctor-visible fields (§5.2),
PostgreSQL 17 vs 18.6 (§10).
